package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.NmrSpectrometerPartBlock.PartRole;
import com.yourmod.chemlab.block.entity.NmrSpectrometerBlockEntity;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModBlocks;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 大型超导核磁共振波谱仪（600 MHz / 14.1 T，Bruker Avance NEO 600 风格）主控核心方块：
 * - 位于 (u=0, d=0, h=0)，整体占长 5（u=-2..+2）× 宽 2（d=0..1）× 高 4（h=0..3）
 * - 采用贴合实物高度的 L 形净空：左侧 u=-2..-1 高 2 格放置工作站/机柜/液氮杜瓦；右侧 u=0..+2 高 4 格放置 600 MHz 超导磁体与 SampleCase 自动进样系统
 * - 整机外观由 NmrSpectrometerRenderer 无缝绘制，主块与从属块仅提供精准碰撞箱与统一交互路由
 */
public class NmrSpectrometerBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final VoxelShape MASTER_SHAPE = Block.box(1.0, 0.0, 1.0, 15.0, 16.0, 15.0);

    public NmrSpectrometerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return MASTER_SHAPE;
    }

    @Nullable
    public static BlockPos findBlockingPos(Level level, BlockPos origin, Direction facing, BlockPlaceContext ctx) {
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();

        // L 形净空校验：左侧 u=-2..-1 高 2 格 (h=0..1)；右侧 u=0..+2 高 4 格 (h=0..3)
        for (int u = -2; u <= 2; u++) {
            int maxH = (u < 0) ? 1 : 3;
            for (int h = 0; h <= maxH; h++) {
                for (int d = 0; d <= 1; d++) {
                    BlockPos p = origin.relative(right, u).relative(back, d).above(h);
                    if (p.getY() >= level.getMaxBuildHeight() || p.getY() < level.getMinBuildHeight()) {
                        return p;
                    }
                    BlockState existing = level.getBlockState(p);
                    if (!existing.isAir() && !existing.canBeReplaced(ctx)) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Level level = ctx.getLevel();
        BlockPos origin = ctx.getClickedPos();
        Direction facing = ctx.getHorizontalDirection().getOpposite();
        if (findBlockingPos(level, origin, facing, ctx) != null) {
            return null;
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) return;

        Direction facing = state.getValue(FACING);
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        BlockState partBase = ModBlocks.NMR_SPECTROMETER_PART.get().defaultBlockState()
                .setValue(NmrSpectrometerPartBlock.FACING, facing);

        // 1. 左侧双屏工作站 (u=-2, d=0..1, h=0..1)
        for (int h = 0; h <= 1; h++) {
            for (int d = 0; d <= 1; d++) {
                BlockPos p = pos.relative(right, -2).relative(back, d).above(h);
                level.setBlock(p, partBase.setValue(NmrSpectrometerPartBlock.ROLE, PartRole.WORKSTATION), Block.UPDATE_ALL);
            }
        }

        // 2. 中后 AVANCE NEO 主控机柜 (u=-1, d=1, h=0..1) 与中前液氮杜瓦罐 (u=-1, d=0, h=0..1)
        for (int h = 0; h <= 1; h++) {
            level.setBlock(pos.relative(right, -1).relative(back, 1).above(h),
                    partBase.setValue(NmrSpectrometerPartBlock.ROLE, PartRole.CONSOLE), Block.UPDATE_ALL);
            level.setBlock(pos.relative(right, -1).above(h),
                    partBase.setValue(NmrSpectrometerPartBlock.ROLE, PartRole.DEWAR), Block.UPDATE_ALL);
        }

        // 3. 右侧 600 MHz 超导磁体与 SampleCase 自动进样系统 (u=0..+2, d=0..1, h=0..3)
        for (int u = 0; u <= 2; u++) {
            for (int d = 0; d <= 1; d++) {
                if (!(u == 0 && d == 0)) {
                    level.setBlock(pos.relative(right, u).relative(back, d),
                            partBase.setValue(NmrSpectrometerPartBlock.ROLE, PartRole.MAGNET_BASE), Block.UPDATE_ALL);
                }
                for (int h = 1; h <= 2; h++) {
                    level.setBlock(pos.relative(right, u).relative(back, d).above(h),
                            partBase.setValue(NmrSpectrometerPartBlock.ROLE, PartRole.MAGNET_BODY), Block.UPDATE_ALL);
                }
                level.setBlock(pos.relative(right, u).relative(back, d).above(3),
                        partBase.setValue(NmrSpectrometerPartBlock.ROLE, PartRole.MAGNET_TOP), Block.UPDATE_ALL);
            }
        }

        if (placer instanceof Player player) {
            player.displayClientMessage(
                    Component.literal("[600 MHz 超导核磁共振仪] 已就位！手持试剂瓶或试管右键即可进样采集 ¹H / ¹³C NMR 波谱")
                            .withStyle(ChatFormatting.AQUA),
                    true
            );
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level.getBlockEntity(pos) instanceof NmrSpectrometerBlockEntity be) {
            return be.handleInteract(player, hand);
        }
        return InteractionResult.PASS;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            destroyMultiblockParts(level, pos, state.getValue(FACING));
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    public static void destroyMultiblockParts(Level level, BlockPos masterPos, Direction facing) {
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        for (int u = -2; u <= 2; u++) {
            int maxH = (u < 0) ? 1 : 3;
            for (int h = 0; h <= maxH; h++) {
                for (int d = 0; d <= 1; d++) {
                    if (h == 0 && u == 0 && d == 0) continue;
                    BlockPos p = masterPos.relative(right, u).relative(back, d).above(h);
                    if (level.getBlockState(p).getBlock() instanceof NmrSpectrometerPartBlock) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
        }
    }

    public static void breakWholeFromPart(Level level, BlockPos masterPos, @Nullable Player player) {
        BlockState masterState = level.getBlockState(masterPos);
        if (!(masterState.getBlock() instanceof NmrSpectrometerBlock)) return;
        level.setBlock(masterPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (player == null || !player.getAbilities().instabuild) {
            Containers.dropItemStack(level, masterPos.getX() + 0.5, masterPos.getY() + 0.5, masterPos.getZ() + 0.5,
                    new ItemStack(ModItems.NMR_SPECTROMETER.get()));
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
        return new NmrSpectrometerBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide
                ? createTickerHelper(type, ModBlockEntities.NMR_SPECTROMETER.get(), NmrSpectrometerBlockEntity::clientTick)
                : createTickerHelper(type, ModBlockEntities.NMR_SPECTROMETER.get(), NmrSpectrometerBlockEntity::serverTick);
    }
}
