package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.GloveboxPartBlock.PartRole;
import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import com.yourmod.chemlab.item.ThickRubberTubingItem;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModBlocks;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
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
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 5×2×4 无水无氧惰性气体手套箱主控核心方块（位于前排底部中央 u=0, d=0, h=0）：
 * - 体积：长 5（横向 u=-2..+2）× 宽 2（进深 d=0..1）× 高 4（h=0..3）
 * - 左侧 3 格为主操作手套箱（底部支架+脚踏开关、h=1 半砖不锈钢操作台、h=2 留空 3×2 实验工位配全景视窗与双黑色丁基手套、h=3 顶盖照明）
 * - 右侧 2 格为独立式气体净化循环机柜（h=0..1）、大/小圆柱真空过渡舱（h=2）与 PLC 工业触摸屏（h=3）
 */
public class GloveboxBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    /** 左侧主操作台统一采用半砖高度 (Y=0..8px)，与实验台及大型通风橱完美齐平 */
    private static final VoxelShape BENCH_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 8.0, 16.0);
    /** 原地迁移旧存档手套箱结构时的防连带拆机锁 */
    public static boolean migratingLayout = false;

    public GloveboxBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        // 整个 5×2×4 工业手套箱由 GloveboxRenderer 统一高精度渲染
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return BENCH_SHAPE;
    }

    public int getMinU() { return -2; }

    public int getMaxU() { return 2; }

    public int getChamberMaxU() { return 0; }

    public int getBoxLength() { return getMaxU() - getMinU() + 1; }

    public boolean isLargeGlovebox() { return false; }

    public Item getDropItem() { return ModItems.GLOVEBOX.get(); }

    @Nullable
    public static BlockPos findBlockingPos(Level level, BlockPos origin, Direction facing, BlockPlaceContext ctx) {
        return findBlockingPos(level, origin, facing, ctx, -2, 2);
    }

    @Nullable
    public static BlockPos findBlockingPos(Level level, BlockPos origin, Direction facing, BlockPlaceContext ctx,
                                           int minU, int maxU) {
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();

        for (int h = 0; h <= 3; h++) {
            for (int d = 0; d <= 1; d++) {
                for (int u = minU; u <= maxU; u++) {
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
        if (findBlockingPos(level, origin, facing, ctx, getMinU(), getMaxU()) != null) {
            return null;
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) return;

        applyMultiblockLayout(level, pos, state.getValue(FACING), getMinU(), getMaxU(), getChamberMaxU());

        if (placer instanceof Player player) {
            String label = isLargeGlovebox()
                    ? "[大型无水无氧手套箱 长10×宽2×高4]"
                    : "[无水无氧手套箱 长5×宽2×高4]";
            player.displayClientMessage(
                    Component.literal(label + " 已安装！用「厚壁导气橡胶管」接高纯 Ar/N2 钢瓶，空手右键打开 PLC 面板启动净化")
                            .withStyle(ChatFormatting.AQUA),
                    true
            );
        }
    }

    /** 布置（或原地升级旧存档）5×2×4 半砖台面高度无水无氧手套箱从属方块布局 */
    public static void applyMultiblockLayout(Level level, BlockPos pos, Direction facing) {
        applyMultiblockLayout(level, pos, facing, -2, 2, 0);
    }

    /** 通用布置 5×2×4 或 10×2×4 半砖台面高度无水无氧手套箱从属方块布局 */
    public static void applyMultiblockLayout(Level level, BlockPos pos, Direction facing,
                                             int minU, int maxU, int chamberMaxU) {
        migratingLayout = true;
        try {
            Direction right = facing.getCounterClockWise();
            Direction back = facing.getOpposite();
            BlockState partBase = ModBlocks.GLOVEBOX_PART.get().defaultBlockState()
                    .setValue(GloveboxPartBlock.FACING, facing)
                    .setValue(GloveboxPartBlock.LIT, false);

            int plcU = chamberMaxU + 1;

            // h = 0: 左侧半砖高度不锈钢主操作台面（u=0,d=0 为主控核心自身，其余为 WORK_BENCH），右侧 2×2 为净化机柜底座
            for (int u = minU; u <= maxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    if (u == 0 && d == 0) continue;
                    BlockPos p = pos.relative(right, u).relative(back, d);
                    PartRole role = (u <= chamberMaxU) ? PartRole.WORK_BENCH : PartRole.PURIFIER;
                    level.setBlock(p, partBase.setValue(GloveboxPartBlock.ROLE, role), Block.UPDATE_ALL);
                }
            }

            // h = 1: 左侧留空为无水无氧主操作工作腔（若存在旧版遗留 WORK_BENCH 从属块则自动清除），右侧 2×2 为净化机柜上部与过渡舱
            for (int u = minU; u <= chamberMaxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    BlockPos p = pos.relative(right, u).relative(back, d).above(1);
                    if (level.getBlockState(p).getBlock() instanceof GloveboxPartBlock) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
            for (int u = plcU; u <= maxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    BlockPos p = pos.relative(right, u).relative(back, d).above(1);
                    level.setBlock(p, partBase.setValue(GloveboxPartBlock.ROLE, PartRole.ANTECHAMBER), Block.UPDATE_ALL);
                }
            }

            // h = 2: 左侧继续留空给高玻璃仪器（冷凝管/滴液漏斗），u=plcU 为平视高度 PLC 触摸屏，u=maxU 为过渡舱气弹簧门臂
            for (int u = plcU; u <= maxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    BlockPos p = pos.relative(right, u).relative(back, d).above(2);
                    PartRole role = (u == plcU) ? PartRole.PLC_PANEL : PartRole.ANTECHAMBER_ARM;
                    level.setBlock(p, partBase.setValue(GloveboxPartBlock.ROLE, role), Block.UPDATE_ALL);
                }
            }

            // h = 3: 左侧为主箱低矮顶盖与防爆照明（LIT=true），清理旧版右侧第 4 层遗留从属方块
            for (int u = minU; u <= chamberMaxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    BlockPos p = pos.relative(right, u).relative(back, d).above(3);
                    level.setBlock(p, partBase.setValue(GloveboxPartBlock.ROLE, PartRole.CHAMBER_TOP)
                            .setValue(GloveboxPartBlock.LIT, true), Block.UPDATE_ALL);
                }
            }
            for (int u = plcU; u <= maxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    BlockPos p = pos.relative(right, u).relative(back, d).above(3);
                    if (level.getBlockState(p).getBlock() instanceof GloveboxPartBlock) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
        } finally {
            migratingLayout = false;
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        // 仅空手右键才打开手套箱 PLC 面板；手持仪器方块、试剂瓶、导气管或工具时一律放行，避免放仪器/操作腔内烧瓶时误触弹窗
        if (!held.isEmpty() || held.getItem() instanceof ThickRubberTubingItem || held.getItem() instanceof BlockItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (level.getBlockEntity(pos) instanceof GloveboxBlockEntity be && player instanceof ServerPlayer sp) {
            NetworkHooks.openScreen(sp, be, pos);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof GloveboxBlockEntity be) {
                int tubes = be.disconnectAllTubing();
                if (tubes > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.THICK_RUBBER_TUBING.get(), tubes));
                }
                destroyMultiblockParts(level, pos, state.getValue(FACING), getMinU(), getMaxU());
                be.notifyInnerFlasks();
            } else {
                destroyMultiblockParts(level, pos, state.getValue(FACING), getMinU(), getMaxU());
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    public static void destroyMultiblockParts(Level level, BlockPos masterPos, Direction facing) {
        destroyMultiblockParts(level, masterPos, facing, -2, 2);
    }

    public static void destroyMultiblockParts(Level level, BlockPos masterPos, Direction facing, int minU, int maxU) {
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        for (int h = 0; h <= 3; h++) {
            for (int u = minU; u <= maxU; u++) {
                for (int d = 0; d <= 1; d++) {
                    if (h == 0 && u == 0 && d == 0) continue;
                    BlockPos p = masterPos.relative(right, u).relative(back, d).above(h);
                    if (level.getBlockState(p).getBlock() instanceof GloveboxPartBlock) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
        }
    }

    public static void breakWholeFromPart(Level level, BlockPos masterPos, @Nullable Player player) {
        BlockState masterState = level.getBlockState(masterPos);
        if (!(masterState.getBlock() instanceof GloveboxBlock gb)) return;
        Item dropItem = gb.getDropItem();
        level.setBlock(masterPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (player == null || !player.getAbilities().instabuild) {
            Containers.dropItemStack(level, masterPos.getX() + 0.5, masterPos.getY() + 0.5, masterPos.getZ() + 0.5,
                    new ItemStack(dropItem));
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
        return new GloveboxBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null
                : createTickerHelper(type, ModBlockEntities.GLOVEBOX.get(), GloveboxBlockEntity::serverTick);
    }
}
