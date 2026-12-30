package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.LargeFumeHoodPartBlock.PartRole;
import com.yourmod.chemlab.block.entity.LargeFumeHoodBlockEntity;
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

import javax.annotation.Nullable;

/**
 * 2×5×4 大型实验室通风橱主控核心方块（位于前排底面正中，半砖高度 Y=0..8px）：
 * - 一键搭建 宽5 × 深2 × 高4 的工业级实验室通风橱（底座全为半砖耐腐蚀台面，中间操作腔完全镂空可自由放仪器）
 * - 正面配 5 格宽可平滑电动升降防爆玻璃视窗（全开 / 半开工作位 / 全关防爆）
 * - 顶部后中自带金属排风法兰口，可通过实验室排气管连接至实验室排风风扇实现真实负压抽风
 */
public class LargeFumeHoodBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final VoxelShape HALF_SLAB_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 8.0, 16.0);

    public LargeFumeHoodBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return HALF_SLAB_SHAPE;
    }

    public int getMinU() { return -2; }

    public int getMaxU() { return 2; }

    public boolean isExtraLarge() { return false; }

    public Item getDropItem() { return ModItems.LARGE_FUME_HOOD.get(); }

    @Nullable
    public static BlockPos findBlockingPos(Level level, BlockPos origin, Direction facing, BlockPlaceContext ctx) {
        return findBlockingPos(level, origin, facing, ctx, -2, 2);
    }

    @Nullable
    public static BlockPos findBlockingPos(Level level, BlockPos origin, Direction facing, BlockPlaceContext ctx,
                                           int minU, int maxU) {
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();

        // 校验 长(横向) × 宽2(进深) × 高4 净空区域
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

        int minU = getMinU();
        int maxU = getMaxU();
        boolean xl = isExtraLarge();
        Direction facing = state.getValue(FACING);
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        BlockState partBase = ModBlocks.LARGE_FUME_HOOD_PART.get().defaultBlockState()
                .setValue(LargeFumeHoodPartBlock.FACING, facing)
                .setValue(LargeFumeHoodPartBlock.LIT, true);

        // 1. 放置底层其余半砖操作台底座 (h=0)
        for (int u = minU; u <= maxU; u++) {
            for (int d = 0; d <= 1; d++) {
                if (u == 0 && d == 0) continue;
                BlockPos p = pos.relative(right, u).relative(back, d);
                level.setBlock(p, partBase.setValue(LargeFumeHoodPartBlock.ROLE, PartRole.BASE)
                        .setValue(LargeFumeHoodPartBlock.LIT, false), Block.UPDATE_ALL);
            }
        }

        // 2. 放置中部左右实体薄侧壁与后转角碰撞箱 (h=1, 2; u=minU 和 u=maxU)，中间完全贯通自由摆放仪器
        for (int h = 1; h <= 2; h++) {
            for (int d = 0; d <= 1; d++) {
                BlockPos leftPos = pos.relative(right, minU).relative(back, d).above(h);
                PartRole leftRole = (d == 0) ? PartRole.WALL_LEFT : PartRole.WALL_LEFT_BACK;
                level.setBlock(leftPos, partBase.setValue(LargeFumeHoodPartBlock.ROLE, leftRole)
                        .setValue(LargeFumeHoodPartBlock.LIT, false), Block.UPDATE_ALL);

                BlockPos rightPos = pos.relative(right, maxU).relative(back, d).above(h);
                PartRole rightRole = (d == 0) ? PartRole.WALL_RIGHT : PartRole.WALL_RIGHT_BACK;
                level.setBlock(rightPos, partBase.setValue(LargeFumeHoodPartBlock.ROLE, rightRole)
                        .setValue(LargeFumeHoodPartBlock.LIT, false), Block.UPDATE_ALL);
            }
        }

        // 3. 放置顶部第 4 层 (h=3) 集风罩与后排排风法兰口（10×2×4 为双排风口 u=-2,+3）
        for (int u = minU; u <= maxU; u++) {
            for (int d = 0; d <= 1; d++) {
                BlockPos p = pos.relative(right, u).relative(back, d).above(3);
                boolean isPort = xl ? ((u == -2 || u == 3) && d == 1) : (u == 0 && d == 1);
                PartRole role = isPort ? PartRole.EXHAUST_PORT : PartRole.HOOD_TOP;
                level.setBlock(p, partBase.setValue(LargeFumeHoodPartBlock.ROLE, role), Block.UPDATE_ALL);
            }
        }

        if (level.getBlockEntity(pos) instanceof LargeFumeHoodBlockEntity be) {
            be.refreshExhaustStatus();
        }
        if (placer instanceof Player player) {
            String msg = xl
                    ? "[超大型通风橱 长10×宽2×高4] 已安装！中央 8×2 双工位可放整套合成装置，顶部双排风口接排气管，空手右键升降玻璃，潜行右键开关照明"
                    : "[大型通风橱 长5×宽2×高4] 已安装！中央 3×2 工位可放仪器，空手右键升降玻璃，潜行右键开关照明";
            player.displayClientMessage(
                    Component.literal(msg).withStyle(ChatFormatting.AQUA),
                    true
            );
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        // 玩家手持方块（如烧瓶、电热套、旋蒸等）想放到通风橱半砖台面上时，放行正常放置！
        if (player.getItemInHand(hand).getItem() instanceof BlockItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (level.getBlockEntity(pos) instanceof LargeFumeHoodBlockEntity be) {
            be.handleInteract(player);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            destroyMultiblockParts(level, pos, state.getValue(FACING), getMinU(), getMaxU());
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
                    if (level.getBlockState(p).getBlock() instanceof LargeFumeHoodPartBlock) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
        }
    }

    public static void breakWholeFromPart(Level level, BlockPos masterPos, Player player) {
        BlockState masterState = level.getBlockState(masterPos);
        if (!(masterState.getBlock() instanceof LargeFumeHoodBlock hood)) return;
        level.setBlock(masterPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (player == null || !player.getAbilities().instabuild) {
            Containers.dropItemStack(level, masterPos.getX() + 0.5, masterPos.getY() + 0.5, masterPos.getZ() + 0.5,
                    new ItemStack(hood.getDropItem()));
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
        return new LargeFumeHoodBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide
                ? createTickerHelper(type, ModBlockEntities.LARGE_FUME_HOOD.get(), LargeFumeHoodBlockEntity::clientTick)
                : createTickerHelper(type, ModBlockEntities.LARGE_FUME_HOOD.get(), LargeFumeHoodBlockEntity::serverTick);
    }
}
