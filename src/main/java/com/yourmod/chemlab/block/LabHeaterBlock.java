package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.LabHeaterBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 通用精密加热控温设备方块（加热磁力搅拌器 / 恒温水浴锅 / 硅油浴与沙浴锅）：
 * - 空手右键：升温 +20°C（超过上限回绕至 40°C，自动开启加热）
 * - 潜行+空手右键：切换电源开关（油/沙浴在关闭时潜行右键可切换硅油/石英砂介质）
 * - 左键/Shift 操作直观流畅，无需繁琐弹窗也能秒控温
 */
public class LabHeaterBlock extends BaseEntityBlock {
    public enum HeaterKind {
        HOTPLATE_STIRRER("加热磁力搅拌器", 7.0),
        WATER_BATH("恒温水浴锅", 10.5),
        CHILLER_BATH("低温恒温槽", 10.5),
        OIL_SAND_BATH("油浴 / 沙浴锅", 9.5);

        private final String nameZh;
        private final double heightPx;

        HeaterKind(String nameZh, double heightPx) {
            this.nameZh = nameZh;
            this.heightPx = heightPx;
        }
        public String getNameZh() { return nameZh; }
        public double getHeightPx() { return heightPx; }
    }

    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private final HeaterKind kind;
    private final VoxelShape shape;
    private final VoxelShape shapeLow;

    public LabHeaterBlock(HeaterKind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        this.shape = Block.box(1.5, 0.0, 1.5, 14.5, kind.heightPx, 14.5);
        this.shapeLow = Block.box(1.5, -8.0, 1.5, 14.5, kind.heightPx - 8.0, 14.5);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ACTIVE, false)
                .setValue(ON_BENCH, false));
    }

    public HeaterKind getKind() { return kind; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ACTIVE, ON_BENCH);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? shapeLow : shape;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        boolean onBench = FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below()));
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ACTIVE, false)
                .setValue(ON_BENCH, onBench);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (dir == Direction.DOWN) {
            return state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState));
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new LabHeaterBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof LabHeaterBlockEntity heater)) return InteractionResult.PASS;

        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                if (kind == HeaterKind.OIL_SAND_BATH && !heater.isPowerOn()) {
                    heater.toggleBathMedium();
                    level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.7f, 1.2f);
                    player.displayClientMessage(Component.literal(
                            "[" + heater.getHeaterLabel() + "] 已切换导热介质（上限 " + (int) heater.getMaxTempC() + "°C）")
                            .withStyle(ChatFormatting.GOLD), true);
                } else if ((kind == HeaterKind.HOTPLATE_STIRRER || kind == HeaterKind.CHILLER_BATH) && heater.isPowerOn()) {
                    heater.cycleRpm();
                    level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.3f);
                    player.displayClientMessage(Component.literal(
                            String.format("[%s] 设定 %.0f°C | 磁力搅拌 %d RPM",
                                    heater.getHeaterLabel(), heater.getTargetTempC(), heater.getMagneticStirRpm()))
                            .withStyle(ChatFormatting.AQUA), true);
                } else {
                    heater.togglePower();
                    level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, heater.isPowerOn() ? 1.2f : 0.85f);
                    player.displayClientMessage(Component.literal(
                            "[" + heater.getHeaterLabel() + "] 电源：" + (heater.isPowerOn()
                                    ? String.format("开启 (%.0f°C)", heater.getTargetTempC()) : "已关闭"))
                            .withStyle(heater.isPowerOn() ? ChatFormatting.GREEN : ChatFormatting.GRAY), true);
                }
            } else if (player instanceof ServerPlayer sp) {
                LabInstrumentMenu.open(sp, pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos.above()) instanceof com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity flask) {
                flask.setHeaterTargetTempK(com.yourmod.chemlab.core.model.Mixture.ROOM_TEMP_K);
                flask.setMagneticDrive(false, 0);
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
