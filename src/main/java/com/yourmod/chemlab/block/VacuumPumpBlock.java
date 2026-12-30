package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.VacuumPumpBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 循环水式多用真空泵方块：
 * - 右键打开真空度调试控制台
 * - 潜行右键快捷开关水泵
 * - 紧邻圆底烧瓶或三颈烧瓶放置即可实现低温减压蒸馏
 */
public class VacuumPumpBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty RUNNING = BooleanProperty.create("running");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(0.2, 0.0, 0.5, 15.8, 15.8, 15.5);
    private static final VoxelShape SHAPE_LOW = Block.box(0.2, -8.0, 0.5, 15.8, 7.8, 15.5);

    public VacuumPumpBlock(Properties properties) {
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

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new VacuumPumpBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        boolean low = FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below()));
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, low);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (dir == Direction.DOWN) {
            boolean low = FlaskMount.isLowSupport(neighborState);
            if (state.getValue(ON_BENCH) != low) {
                return state.setValue(ON_BENCH, low);
            }
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rot) {
        return state.setValue(FACING, rot.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof RubberTubingItem
                || player.getItemInHand(hand).getItem() instanceof com.yourmod.chemlab.item.LabToolItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof VacuumPumpBlockEntity pump)) {
            return InteractionResult.PASS;
        }

        if (player.isShiftKeyDown()) {
            boolean next = !pump.isPowerOn();
            pump.setPowerOn(next);
            String msg = next
                    ? String.format("[循环水真空泵] 已启动（目标 %.1f kPa）", pump.getTargetPressurePa() / 1000.0)
                    : "[循环水真空泵] 已停止（恢复常压）";
            player.displayClientMessage(
                    Component.literal(msg).withStyle(next ? ChatFormatting.AQUA : ChatFormatting.GRAY),
                    true
            );
            return InteractionResult.CONSUME;
        }

        if (player instanceof ServerPlayer serverPlayer) {
            NetworkHooks.openScreen(serverPlayer, pump, pos);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        super.onPlace(state, level, pos, oldState, isMoving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof VacuumPumpBlockEntity pump) {
            pump.pushToLinkedTargets();
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof VacuumPumpBlockEntity pump) {
                int removed = pump.releaseLinkedTargetsOnRemove();
                if (removed > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.RUBBER_TUBING.get(), removed));
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
