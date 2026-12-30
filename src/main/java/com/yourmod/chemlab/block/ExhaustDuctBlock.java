package com.yourmod.chemlab.block;

import com.yourmod.chemlab.core.tubing.ExhaustNetworkHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 实验室防腐蚀 PP/镀锌排气管（6 向自动连通）：
 * 可自动连接大型通风橱顶部排风法兰口、其他排气管与实验室排风风扇。
 */
public class ExhaustDuctBlock extends Block {
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;
    public static final BooleanProperty UP = BlockStateProperties.UP;
    public static final BooleanProperty DOWN = BlockStateProperties.DOWN;

    private static final VoxelShape CORE = Block.box(4.5, 4.5, 4.5, 11.5, 11.5, 11.5);
    private static final VoxelShape ARM_N = Block.box(4.8, 4.8, 0.0, 11.2, 11.2, 4.8);
    private static final VoxelShape ARM_S = Block.box(4.8, 4.8, 11.2, 11.2, 11.2, 16.0);
    private static final VoxelShape ARM_W = Block.box(0.0, 4.8, 4.8, 4.8, 11.2, 11.2);
    private static final VoxelShape ARM_E = Block.box(11.2, 4.8, 4.8, 16.0, 11.2, 11.2);
    private static final VoxelShape ARM_D = Block.box(4.8, 0.0, 4.8, 11.2, 4.8, 11.2);
    private static final VoxelShape ARM_U = Block.box(4.8, 11.2, 4.8, 11.2, 16.0, 11.2);

    public ExhaustDuctBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(NORTH, false).setValue(SOUTH, false)
                .setValue(EAST, false).setValue(WEST, false)
                .setValue(UP, false).setValue(DOWN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, SOUTH, EAST, WEST, UP, DOWN);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        VoxelShape shape = CORE;
        if (state.getValue(NORTH)) shape = Shapes.or(shape, ARM_N);
        if (state.getValue(SOUTH)) shape = Shapes.or(shape, ARM_S);
        if (state.getValue(WEST)) shape = Shapes.or(shape, ARM_W);
        if (state.getValue(EAST)) shape = Shapes.or(shape, ARM_E);
        if (state.getValue(DOWN)) shape = Shapes.or(shape, ARM_D);
        if (state.getValue(UP)) shape = Shapes.or(shape, ARM_U);
        return shape;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return computeConnections(ctx.getLevel(), ctx.getClickedPos());
    }

    private BlockState computeConnections(Level level, BlockPos pos) {
        return defaultBlockState()
                .setValue(NORTH, ExhaustNetworkHelper.isExhaustNode(level, pos.north()))
                .setValue(SOUTH, ExhaustNetworkHelper.isExhaustNode(level, pos.south()))
                .setValue(EAST, ExhaustNetworkHelper.isExhaustNode(level, pos.east()))
                .setValue(WEST, ExhaustNetworkHelper.isExhaustNode(level, pos.west()))
                .setValue(UP, ExhaustNetworkHelper.isExhaustNode(level, pos.above()))
                .setValue(DOWN, ExhaustNetworkHelper.isExhaustNode(level, pos.below()));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor levelAccessor, BlockPos pos, BlockPos neighborPos) {
        if (levelAccessor instanceof Level level) {
            BooleanProperty prop = dirToProp(dir);
            return state.setValue(prop, ExhaustNetworkHelper.isExhaustNode(level, neighborPos));
        }
        return super.updateShape(state, dir, neighborState, levelAccessor, pos, neighborPos);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        super.onPlace(state, level, pos, oldState, isMoving);
        if (!level.isClientSide && !state.is(oldState.getBlock())) {
            ExhaustNetworkHelper.notifyConnectedHoods(level, pos);
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        super.onRemove(state, level, pos, newState, isMoving);
        if (!level.isClientSide && !state.is(newState.getBlock())) {
            ExhaustNetworkHelper.notifyConnectedHoods(level, pos);
        }
    }

    private static BooleanProperty dirToProp(Direction dir) {
        return switch (dir) {
            case NORTH -> NORTH;
            case SOUTH -> SOUTH;
            case EAST -> EAST;
            case WEST -> WEST;
            case UP -> UP;
            case DOWN -> DOWN;
        };
    }
}
