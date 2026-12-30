package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.OilVacuumPumpBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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

/** 旋片式高真空油泵方块（高真空可达 200 Pa / 0.002 atm，搭配冷阱与 Schlenk 线首选） */
public class OilVacuumPumpBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty RUNNING = BooleanProperty.create("running");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(1.5, 0.0, 2.0, 14.5, 10.5, 14.0);
    private static final VoxelShape SHAPE_EW = Block.box(2.0, 0.0, 1.5, 14.0, 10.5, 14.5);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(1.5, -8.0, 2.0, 14.5, 2.5, 14.0);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(2.0, -8.0, 1.5, 14.0, 2.5, 14.5);

    public OilVacuumPumpBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(RUNNING, false)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, RUNNING, ON_BENCH);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        boolean ew = state.getValue(FACING).getAxis() == Direction.Axis.X;
        if (state.getValue(ON_BENCH)) return ew ? SHAPE_EW_LOW : SHAPE_NS_LOW;
        return ew ? SHAPE_EW : SHAPE_NS;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new OilVacuumPumpBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof RubberTubingItem
                || held.getItem() instanceof com.yourmod.chemlab.item.LabToolItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof OilVacuumPumpBlockEntity pump)) return InteractionResult.PASS;

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    if (pump.getOilHealth() < 100) {
                        pump.replacePumpOil();
                        player.displayClientMessage(Component.literal("[旋片油泵] 已更换透明高真空泵油 (100%)").withStyle(ChatFormatting.GREEN), true);
                    } else {
                        pump.cycleStage();
                        player.displayClientMessage(Component.literal(String.format(
                                "[旋片油泵] 切换真空档位 -> %.0f Pa (%.4f atm)",
                                pump.getTargetPressurePa(), pump.getTargetPressurePa() / 101325.0))
                                .withStyle(ChatFormatting.AQUA), true);
                    }
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide && level.getBlockEntity(pos) instanceof OilVacuumPumpBlockEntity pump) {
            int removed = pump.notifyAllRemoved();
            if (removed > 0) {
                Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                        new ItemStack(ModItems.RUBBER_TUBING.get(), removed));
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
