package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.LabSlidingDoorBlockEntity;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 实验室电动可伸缩推拉安全门（2 格高双半结构）：
 * - 右键或红石信号触发门扇水平平滑缩进侧边门框槽（BER 插值动画 + 动态碰撞箱让路）
 * - 相邻放置两扇左右对称伸缩门时，自动对开双门联动！
 */
public class LabSlidingDoorBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;

    private static final VoxelShape CLOSED_NS = Block.box(0.0, 0.0, 6.0, 16.0, 16.0, 10.0);
    private static final VoxelShape CLOSED_EW = Block.box(6.0, 0.0, 0.0, 10.0, 16.0, 16.0);

    // 开门后仅留极薄边柱用于再次点击关门，中央通道完全畅通无阻
    private static final VoxelShape OPEN_WEST_EDGE = Block.box(0.0, 0.0, 5.5, 2.5, 16.0, 10.5);
    private static final VoxelShape OPEN_EAST_EDGE = Block.box(13.5, 0.0, 5.5, 16.0, 16.0, 10.5);
    private static final VoxelShape OPEN_NORTH_EDGE = Block.box(5.5, 0.0, 0.0, 10.5, 16.0, 2.5);
    private static final VoxelShape OPEN_SOUTH_EDGE = Block.box(5.5, 0.0, 13.5, 10.5, 16.0, 16.0);

    public LabSlidingDoorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(POWERED, false)
                .setValue(HINGE, DoorHingeSide.LEFT)
                .setValue(HALF, DoubleBlockHalf.LOWER));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, POWERED, HINGE, HALF);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        Direction facing = state.getValue(FACING);
        boolean open = state.getValue(OPEN);
        if (!open) {
            return (facing.getAxis() == Direction.Axis.Z) ? CLOSED_NS : CLOSED_EW;
        }
        Direction slideDir = getSlideDirection(facing, state.getValue(HINGE));
        return switch (slideDir) {
            case WEST -> OPEN_WEST_EDGE;
            case EAST -> OPEN_EAST_EDGE;
            case NORTH -> OPEN_NORTH_EDGE;
            default -> OPEN_SOUTH_EDGE;
        };
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        if (state.getValue(OPEN)) {
            return Shapes.empty();
        }
        return getShape(state, level, pos, ctx);
    }

    /** 计算门扇打开时水平缩进的方向 */
    public static Direction getSlideDirection(Direction facing, DoorHingeSide hinge) {
        return (hinge == DoorHingeSide.LEFT) ? facing.getCounterClockWise() : facing.getClockWise();
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockPos pos = ctx.getClickedPos();
        Level level = ctx.getLevel();
        if (pos.getY() >= level.getMaxBuildHeight() - 1 || !level.getBlockState(pos.above()).canBeReplaced(ctx)) {
            return null;
        }
        Direction facing = ctx.getHorizontalDirection().getOpposite();
        DoorHingeSide hinge = computeHinge(level, pos, facing, ctx.getClickLocation());
        boolean powered = level.hasNeighborSignal(pos) || level.hasNeighborSignal(pos.above());
        return defaultBlockState()
                .setValue(FACING, facing)
                .setValue(HINGE, hinge)
                .setValue(POWERED, powered)
                .setValue(OPEN, powered)
                .setValue(HALF, DoubleBlockHalf.LOWER);
    }

    private DoorHingeSide computeHinge(Level level, BlockPos pos, Direction facing, Vec3 clickLoc) {
        Direction leftDir = facing.getCounterClockWise();
        Direction rightDir = facing.getClockWise();
        BlockState leftState = level.getBlockState(pos.relative(leftDir));
        BlockState rightState = level.getBlockState(pos.relative(rightDir));
        // 若旁边已有一扇同类伸缩门，自动镜像为对开滑门
        if (leftState.is(this) && leftState.getValue(HALF) == DoubleBlockHalf.LOWER) {
            return DoorHingeSide.RIGHT;
        }
        if (rightState.is(this) && rightState.getValue(HALF) == DoubleBlockHalf.LOWER) {
            return DoorHingeSide.LEFT;
        }
        double fx = clickLoc.x - pos.getX();
        double fz = clickLoc.z - pos.getZ();
        double localSide = switch (facing) {
            case NORTH -> 1.0 - fx;
            case SOUTH -> fx;
            case WEST -> fz;
            default -> 1.0 - fz;
        };
        return localSide > 0.5 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        DoubleBlockHalf half = state.getValue(HALF);
        if (dir.getAxis() == Direction.Axis.Y && (half == DoubleBlockHalf.LOWER) == (dir == Direction.UP)) {
            if (neighborState.is(this) && neighborState.getValue(HALF) != half) {
                return state.setValue(FACING, neighborState.getValue(FACING))
                        .setValue(OPEN, neighborState.getValue(OPEN))
                        .setValue(HINGE, neighborState.getValue(HINGE))
                        .setValue(POWERED, neighborState.getValue(POWERED));
            }
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && state.getValue(HALF) == DoubleBlockHalf.UPPER) {
            BlockPos lowerPos = pos.below();
            BlockState lowerState = level.getBlockState(lowerPos);
            if (lowerState.is(this) && lowerState.getValue(HALF) == DoubleBlockHalf.LOWER) {
                if (player.isCreative()) {
                    level.setBlock(lowerPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
                } else {
                    // 生存模式打掉上半截时，由下半截触发唯一一次战利品掉落（上半截 loot table 不掉落，避免双倍或零掉落）
                    level.destroyBlock(lowerPos, true, player);
                }
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        BlockPos lowerPos = state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
        BlockState lowerState = level.getBlockState(lowerPos);
        if (!lowerState.is(this)) return InteractionResult.PASS;

        boolean nextOpen = !lowerState.getValue(OPEN);
        setDoorOpen(level, lowerPos, lowerState, nextOpen);
        // 联动相邻的镜像对开伸缩门
        syncPairedDoor(level, lowerPos, lowerState, nextOpen);
        level.playSound(null, lowerPos,
                nextOpen ? SoundEvents.PISTON_EXTEND : SoundEvents.PISTON_CONTRACT,
                SoundSource.BLOCKS, 0.45f, nextOpen ? 1.45f : 1.25f);
        return InteractionResult.CONSUME;
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean isMoving) {
        if (level.isClientSide) return;
        BlockPos lowerPos = state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
        BlockState lowerState = level.getBlockState(lowerPos);
        if (!lowerState.is(this)) return;

        boolean powered = level.hasNeighborSignal(lowerPos) || level.hasNeighborSignal(lowerPos.above());
        if (powered != lowerState.getValue(POWERED)) {
            setDoorOpen(level, lowerPos, lowerState.setValue(POWERED, powered), powered);
            syncPairedDoor(level, lowerPos, lowerState, powered);
            level.playSound(null, lowerPos,
                    powered ? SoundEvents.PISTON_EXTEND : SoundEvents.PISTON_CONTRACT,
                    SoundSource.BLOCKS, 0.4f, powered ? 1.45f : 1.25f);
        }
    }

    private void setDoorOpen(Level level, BlockPos lowerPos, BlockState lowerState, boolean open) {
        BlockState updatedLower = lowerState.setValue(OPEN, open);
        level.setBlock(lowerPos, updatedLower, Block.UPDATE_ALL);
        BlockPos upperPos = lowerPos.above();
        BlockState upperState = level.getBlockState(upperPos);
        if (upperState.is(this)) {
            level.setBlock(upperPos, upperState.setValue(OPEN, open).setValue(POWERED, updatedLower.getValue(POWERED)), Block.UPDATE_ALL);
        }
    }

    private void syncPairedDoor(Level level, BlockPos lowerPos, BlockState lowerState, boolean open) {
        Direction facing = lowerState.getValue(FACING);
        DoorHingeSide hinge = lowerState.getValue(HINGE);
        Direction partnerDir = (hinge == DoorHingeSide.LEFT) ? facing.getClockWise() : facing.getCounterClockWise();
        BlockPos partnerPos = lowerPos.relative(partnerDir);
        BlockState partner = level.getBlockState(partnerPos);
        if (partner.is(this)
                && partner.getValue(HALF) == DoubleBlockHalf.LOWER
                && partner.getValue(FACING) == facing
                && partner.getValue(HINGE) != hinge
                && partner.getValue(OPEN) != open) {
            setDoorOpen(level, partnerPos, partner, open);
        }
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rot) {
        return state.setValue(FACING, rot.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // 仅下半部分持有 BlockEntity，负责渲染整扇 2 格高平滑伸缩门扇
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? new LabSlidingDoorBlockEntity(pos, state) : null;
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!level.isClientSide || state.getValue(HALF) != DoubleBlockHalf.LOWER) return null;
        return createTickerHelper(type, ModBlockEntities.LAB_SLIDING_DOOR.get(), LabSlidingDoorBlockEntity::clientTick);
    }
}
