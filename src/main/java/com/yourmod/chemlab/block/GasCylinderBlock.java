package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ThickRubberTubingItem;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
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
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 2 格高高压气体钢瓶方块（带减压阀双表头与侧向高压宝塔导气口）：
 * - LOWER 格持有 GasCylinderBlockEntity 并通过 BER 完整渲染 2 格高钢瓶与国标色标
 * - UPPER 格自动同步占位、碰撞箱与右键转发，防止上方方块穿模
 */
public class GasCylinderBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    /** 是否放置在半砖台面上（实验台 / 手套箱操作台 / 通风橱底座）：为 true 时整体下沉 0.5 格严丝合缝贴台且不顶手套箱天花板 */
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_LOWER = Block.box(3.0, 0.0, 3.0, 13.0, 16.0, 13.0);
    private static final VoxelShape SHAPE_UPPER = Block.box(3.0, 0.0, 3.0, 13.0, 15.0, 13.0);
    private static final VoxelShape SHAPE_LOWER_BENCH = Block.box(3.0, -8.0, 3.0, 13.0, 8.0, 13.0);
    private static final VoxelShape SHAPE_UPPER_BENCH = Block.box(3.0, -8.0, 3.0, 13.0, 7.0, 13.0);

    public GasCylinderBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(HALF, DoubleBlockHalf.LOWER)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF, ON_BENCH);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        // 由 GasCylinderRenderer 按气体国标色标动态渲染实体 3D 钢瓶与双压表头
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        boolean onBench = state.hasProperty(ON_BENCH) && state.getValue(ON_BENCH);
        if (state.getValue(HALF) == DoubleBlockHalf.LOWER) {
            return onBench ? SHAPE_LOWER_BENCH : SHAPE_LOWER;
        }
        return onBench ? SHAPE_UPPER_BENCH : SHAPE_UPPER;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockPos pos = ctx.getClickedPos();
        Level level = ctx.getLevel();
        if (pos.getY() < level.getMaxBuildHeight() - 1
                && level.getBlockState(pos.above()).canBeReplaced(ctx)) {
            boolean low = FlaskMount.isLowSupport(level.getBlockState(pos.below()));
            return defaultBlockState()
                    .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                    .setValue(HALF, DoubleBlockHalf.LOWER)
                    .setValue(ON_BENCH, low);
        }
        return null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) return;
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
        if (level.getBlockEntity(pos) instanceof GasCylinderBlockEntity be) {
            be.loadFromItemStack(stack);
        }
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        if (state.getValue(HALF) == DoubleBlockHalf.UPPER) {
            BlockState below = level.getBlockState(pos.below());
            return below.is(this) && below.getValue(HALF) == DoubleBlockHalf.LOWER;
        }
        return true;
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        DoubleBlockHalf half = state.getValue(HALF);
        if (dir.getAxis() == Direction.Axis.Y
                && (half == DoubleBlockHalf.LOWER) == (dir == Direction.UP)) {
            if (!neighborState.is(this) || neighborState.getValue(HALF) == half) {
                return Blocks.AIR.defaultBlockState();
            }
        }
        if (dir == Direction.DOWN) {
            if (half == DoubleBlockHalf.LOWER) {
                boolean low = FlaskMount.isLowSupport(neighborState);
                if (state.getValue(ON_BENCH) != low) {
                    return state.setValue(ON_BENCH, low);
                }
            } else if (neighborState.is(this) && neighborState.hasProperty(ON_BENCH)) {
                boolean low = neighborState.getValue(ON_BENCH);
                if (state.getValue(ON_BENCH) != low) {
                    return state.setValue(ON_BENCH, low);
                }
            }
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        // 手持厚壁导气橡胶管时放行给 ThickRubberTubingItem.useOn 处理连接
        if (player.getItemInHand(hand).getItem() instanceof ThickRubberTubingItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        BlockPos basePos = getBasePos(state, pos);
        if (level.getBlockEntity(basePos) instanceof GasCylinderBlockEntity cylinder) {
            if (player.isShiftKeyDown()) {
                cylinder.toggleValve();
                player.displayClientMessage(cylinder.getValveStatusMessage(), true);
                return InteractionResult.CONSUME;
            }
            if (player instanceof ServerPlayer sp) {
                NetworkHooks.openScreen(sp, cylinder, basePos);
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    public static BlockPos getBasePos(BlockState state, BlockPos pos) {
        if (state.hasProperty(HALF) && state.getValue(HALF) == DoubleBlockHalf.UPPER) {
            return pos.below();
        }
        return pos;
    }

    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            BlockPos basePos = getBasePos(state, pos);
            BlockState baseState = level.getBlockState(basePos);
            if (baseState.is(this) && level.getBlockEntity(basePos) instanceof GasCylinderBlockEntity cylinder) {
                if (!player.getAbilities().instabuild) {
                    ItemStack drop = cylinder.toItemStack();
                    Containers.dropItemStack(level, basePos.getX() + 0.5, basePos.getY() + 0.5, basePos.getZ() + 0.5, drop);
                }
                int tubes = cylinder.disconnectAllTargets();
                if (tubes > 0) {
                    Containers.dropItemStack(level, basePos.getX() + 0.5, basePos.getY() + 0.5, basePos.getZ() + 0.5,
                            new ItemStack(ModItems.THICK_RUBBER_TUBING.get(), tubes));
                }
                cylinder.markDropHandled();
            }
            if (state.getValue(HALF) == DoubleBlockHalf.UPPER && baseState.is(this)) {
                level.setBlock(basePos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide && state.getValue(HALF) == DoubleBlockHalf.LOWER) {
            if (level.getBlockEntity(pos) instanceof GasCylinderBlockEntity cylinder) {
                int tubes = cylinder.disconnectAllTargets();
                if (tubes > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.THICK_RUBBER_TUBING.get(), tubes));
                }
                if (!cylinder.isDropHandled()) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            cylinder.toItemStack());
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
        BlockPos basePos = getBasePos(state, pos);
        if (level.getBlockEntity(basePos) instanceof GasCylinderBlockEntity cylinder) {
            return cylinder.toItemStack();
        }
        return GasCylinderBlockItem.createEmpty();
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
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? new GasCylinderBlockEntity(pos, state) : null;
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || state.getValue(HALF) != DoubleBlockHalf.LOWER) return null;
        return createTickerHelper(type, ModBlockEntities.GAS_CYLINDER.get(), GasCylinderBlockEntity::serverTick);
    }
}
