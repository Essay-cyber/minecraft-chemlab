package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.PhotochemLampBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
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
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 专用光化学反应灯（高压汞灯 / 365 nm & 450 nm LED 光化学反应器）：
 * - 摆放在烧瓶、三颈烧瓶、烧杯或锥形瓶周围 3 格内，开启后自动为容器提供稳定光催化 (hν) 照射
 * - 支持 3 档专业光化学光源：
 *   1 = 365 nm 长波紫外 LED (UVA，40 W)：光氯代/溴代、NBS 自由基溴代、苯频哪醇偶联、[2+2] 环加成
 *   2 = 254 nm 高压汞灯 (UVC，300 W)：深紫外高能引发、烷烃/芳烃光卤代与难引发自由基链式反应
 *   3 = 450 nm 可见蓝光 LED (Blue，30 W)：温和可见光氧化还原与蓝光催化自由基反应
 * - 空手右键打开光化学反应控制台；潜行 + 空手右键快速切换波长/开关
 */
public class PhotochemLampBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    /** 0=关闭, 1=365nm UVA LED, 2=254nm 高压汞灯, 3=450nm 蓝光 LED */
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, 3);

    private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 15.5, 14.0);
    private static final VoxelShape SHAPE_LOW = Block.box(2.0, -8.0, 2.0, 14.0, 7.5, 14.0);

    public PhotochemLampBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(ON_BENCH, false)
                .setValue(MODE, 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH, MODE);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())))
                .setValue(MODE, 1);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN
                ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PhotochemLampBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : createTickerHelper(type, ModBlockEntities.PHOTOCHEM_LAMP.get(),
                PhotochemLampBlockEntity::serverTick);
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        int m = state.getValue(MODE);
        if (m == 0) return;
        if (random.nextFloat() < 0.35f) {
            Direction facing = state.getValue(FACING);
            double y = pos.getY() + (state.getValue(ON_BENCH) ? 0.28 : 0.78);
            double dx = facing.getStepX() * 0.25 + (random.nextDouble() - 0.5) * 0.16;
            double dz = facing.getStepZ() * 0.25 + (random.nextDouble() - 0.5) * 0.16;
            level.addParticle(m == 2 ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.END_ROD,
                    pos.getX() + 0.5 + dx, y, pos.getZ() + 0.5 + dz,
                    facing.getStepX() * 0.015, 0.005, facing.getStepZ() * 0.015);
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof PhotochemLampBlockEntity lamp)) return InteractionResult.PASS;

        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                lamp.cycleMode();
                level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, lamp.isLit() ? 1.35f : 0.85f);
                player.displayClientMessage(Component.literal("[光化学反应灯] " + lamp.getMode().getFullLabel())
                        .withStyle(lamp.isLit() ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.GRAY), true);
            } else if (player instanceof ServerPlayer sp) {
                LabInstrumentMenu.open(sp, pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
