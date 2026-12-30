package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.NmrSpectrometerBlockEntity;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 600 MHz 超导核磁共振波谱仪从属结构方块（零额外 BlockEntity，提供精细碰撞箱与统一交互路由）
 */
public class NmrSpectrometerPartBlock extends Block {
    public enum PartRole implements StringRepresentable {
        WORKSTATION("workstation"),
        CONSOLE("console"),
        DEWAR("dewar"),
        MAGNET_BASE("magnet_base"),
        MAGNET_BODY("magnet_body"),
        MAGNET_TOP("magnet_top");

        private final String id;
        PartRole(String id) { this.id = id; }
        @Override public String getSerializedName() { return id; }
    }

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<PartRole> ROLE = EnumProperty.create("role", PartRole.class);

    private static final VoxelShape WORKSTATION_SHAPE = Block.box(0.5, 0.0, 1.0, 15.5, 14.5, 15.0);
    private static final VoxelShape DEWAR_SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 14.0, 14.0);
    private static final VoxelShape CONSOLE_SHAPE = Block.box(0.5, 0.0, 0.5, 15.5, 15.0, 15.5);
    private static final VoxelShape MAGNET_BASE_SHAPE = Block.box(0.5, 0.0, 0.5, 15.5, 16.0, 15.5);
    private static final VoxelShape MAGNET_BODY_SHAPE = Block.box(0.5, 0.0, 0.5, 15.5, 16.0, 15.5);
    private static final VoxelShape MAGNET_TOP_SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 14.5, 14.0);

    public NmrSpectrometerPartBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ROLE, PartRole.MAGNET_BASE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ROLE);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return switch (state.getValue(ROLE)) {
            case WORKSTATION -> WORKSTATION_SHAPE;
            case DEWAR -> DEWAR_SHAPE;
            case CONSOLE -> CONSOLE_SHAPE;
            case MAGNET_BASE -> MAGNET_BASE_SHAPE;
            case MAGNET_BODY -> MAGNET_BODY_SHAPE;
            case MAGNET_TOP -> MAGNET_TOP_SHAPE;
        };
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        NmrSpectrometerBlockEntity master = findMaster(level, pos);
        if (master != null) {
            return master.handleInteract(player, hand);
        }
        return InteractionResult.PASS;
    }

    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            NmrSpectrometerBlockEntity master = findMaster(level, pos);
            if (master != null) {
                NmrSpectrometerBlock.breakWholeFromPart(level, master.getBlockPos(), player);
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            NmrSpectrometerBlockEntity master = findMaster(level, pos);
            if (master != null) {
                NmrSpectrometerBlock.breakWholeFromPart(level, master.getBlockPos(), null);
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
        return new ItemStack(ModItems.NMR_SPECTROMETER.get());
    }

    @Nullable
    public static NmrSpectrometerBlockEntity findMaster(Level level, BlockPos partPos) {
        BlockState st = level.getBlockState(partPos);
        if (!(st.getBlock() instanceof NmrSpectrometerPartBlock)) return null;
        Direction facing = st.getValue(FACING);
        Direction right = facing.getCounterClockWise();
        Direction front = facing;

        for (int dy = 0; dy >= -3; dy--) {
            for (int u = -2; u <= 2; u++) {
                for (int f = 0; f <= 1; f++) {
                    BlockPos cand = partPos.relative(right, u).relative(front, f).offset(0, dy, 0);
                    if (!level.isLoaded(cand)) continue;
                    if (level.getBlockEntity(cand) instanceof NmrSpectrometerBlockEntity be) {
                        BlockState ms = level.getBlockState(cand);
                        if (ms.getBlock() instanceof NmrSpectrometerBlock
                                && ms.hasProperty(NmrSpectrometerBlock.FACING)
                                && ms.getValue(NmrSpectrometerBlock.FACING) == facing) {
                            int localU = -u;
                            if (localU >= -2 && localU <= 2) {
                                return be;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }
}
