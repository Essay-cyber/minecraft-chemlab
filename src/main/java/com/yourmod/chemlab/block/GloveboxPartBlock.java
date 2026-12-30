package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import com.yourmod.chemlab.item.ThickRubberTubingItem;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 5×2×4 无水无氧手套箱从属碰撞与交互方块：
 * - STAND: 左侧底部滚轮支架 (h=0)
 * - WORK_BENCH: 左侧半砖高度不锈钢主操作台面 (h=1, Y=0..8px)，允许放置烧瓶/电热套进入工作腔
 * - CHAMBER_TOP: 左侧顶部箱盖与防爆 LED 照明 (h=3)
 * - PURIFIER / PURIFIER_TOP: 右侧独立式气体净化机柜 (h=0..1)
 * - ANTECHAMBER: 右侧大/小圆柱真空过渡舱 (h=2)
 * - PLC_PANEL / ANTECHAMBER_ARM: 右侧顶层 PLC 触摸屏与过渡舱门气弹簧臂 (h=3)
 */
public class GloveboxPartBlock extends Block {
    public enum PartRole implements StringRepresentable {
        STAND("stand"),
        WORK_BENCH("work_bench"),
        CHAMBER_TOP("chamber_top"),
        PURIFIER("purifier"),
        PURIFIER_TOP("purifier_top"),
        ANTECHAMBER("antechamber"),
        PLC_PANEL("plc_panel"),
        ANTECHAMBER_ARM("antechamber_arm");

        private final String id;
        PartRole(String id) { this.id = id; }
        @Override public String getSerializedName() { return id; }
    }

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<PartRole> ROLE = EnumProperty.create("role", PartRole.class);
    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    private static final VoxelShape FULL_SHAPE = Shapes.block();
    private static final VoxelShape BENCH_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 8.0, 16.0);
    private static final VoxelShape PURIFIER_TOP_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 14.0, 16.0);
    private static final VoxelShape TOP_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 6.5, 16.0);
    private static final VoxelShape ANTE_SHAPE = Block.box(0.0, 0.0, 1.0, 16.0, 16.0, 15.0);
    private static final VoxelShape PLC_SHAPE = Block.box(1.0, 0.0, 2.0, 15.0, 13.0, 14.0);
    private static final VoxelShape ARM_SHAPE = Block.box(3.0, 0.0, 5.0, 13.0, 12.0, 11.0);

    public GloveboxPartBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ROLE, PartRole.STAND)
                .setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ROLE, LIT);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return switch (state.getValue(ROLE)) {
            case STAND, PURIFIER -> FULL_SHAPE;
            case WORK_BENCH -> BENCH_SHAPE;
            case PURIFIER_TOP -> PURIFIER_TOP_SHAPE;
            case CHAMBER_TOP -> TOP_SHAPE;
            case ANTECHAMBER -> ANTE_SHAPE;
            case PLC_PANEL -> PLC_SHAPE;
            case ANTECHAMBER_ARM -> ARM_SHAPE;
        };
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        // 放行任意方块物品（往手套箱内放置烧瓶、电热套、搅拌器等）以及厚壁导气橡胶管
        if (held.getItem() instanceof BlockItem || held.getItem() instanceof ThickRubberTubingItem) {
            return InteractionResult.PASS;
        }
        // 仅空手右键才打开手套箱 PLC 面板，避免手持试剂瓶/玻璃棒/胶皮管操作腔内仪器时点歪误触弹窗
        if (!held.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        GloveboxBlockEntity master = findMaster(level, pos);
        if (master != null && player instanceof ServerPlayer sp) {
            NetworkHooks.openScreen(sp, master, master.getBlockPos());
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            GloveboxBlockEntity master = findMaster(level, pos);
            if (master != null) {
                GloveboxBlock.breakWholeFromPart(level, master.getBlockPos(), player);
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide && !GloveboxBlock.migratingLayout) {
            GloveboxBlockEntity master = findMaster(level, pos);
            if (master != null) {
                GloveboxBlock.breakWholeFromPart(level, master.getBlockPos(), null);
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
        if (level instanceof Level lvl) {
            GloveboxBlockEntity master = findMaster(lvl, pos);
            if (master != null && master.isLargeGlovebox()) {
                return new ItemStack(ModItems.LARGE_GLOVEBOX.get());
            }
        }
        return new ItemStack(ModItems.GLOVEBOX.get());
    }

    @Nullable
    public static GloveboxBlockEntity findMaster(Level level, BlockPos partPos) {
        BlockState st = level.getBlockState(partPos);
        if (!(st.getBlock() instanceof GloveboxPartBlock)) return null;
        Direction facing = st.getValue(FACING);
        PartRole role = st.getValue(ROLE);
        Direction right = facing.getCounterClockWise();
        Direction front = facing;

        int[] dyCandidates = switch (role) {
            case STAND, PURIFIER -> new int[]{0};
            case WORK_BENCH, PURIFIER_TOP -> new int[]{0, -1};
            case ANTECHAMBER -> new int[]{-1, -2};
            case PLC_PANEL, ANTECHAMBER_ARM -> new int[]{-2, -3};
            case CHAMBER_TOP -> new int[]{-3};
        };

        for (int dy : dyCandidates) {
            for (int u = -5; u <= 5; u++) {
                for (int f = 0; f <= 1; f++) {
                    BlockPos cand = partPos.relative(right, u).relative(front, f).offset(0, dy, 0);
                    if (!level.isLoaded(cand)) continue;
                    if (level.getBlockEntity(cand) instanceof GloveboxBlockEntity be) {
                        BlockState ms = level.getBlockState(cand);
                        if (ms.getBlock() instanceof GloveboxBlock gb
                                && ms.hasProperty(GloveboxBlock.FACING)
                                && ms.getValue(GloveboxBlock.FACING) == facing) {
                            // 严格校验当前从属块是否落在该主方块的自身足迹范围内（避免并排紧挨放置两台手套箱时串台）
                            int localU = -u;
                            if (localU >= gb.getMinU() && localU <= gb.getMaxU()) {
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
