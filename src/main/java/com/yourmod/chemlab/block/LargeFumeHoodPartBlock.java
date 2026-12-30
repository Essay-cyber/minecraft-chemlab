package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.LargeFumeHoodBlockEntity;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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

import javax.annotation.Nullable;

/**
 * 2×5×4 大型通风橱从属结构方块（零额外 BlockEntity，提供全包围精准碰撞箱与交互命中）：
 * - BASE: 半砖高度操作台面 (Y=0..8px)，中央 3×2（6 个完整工位）自由放置实验仪器自动贴合
 * - WALL_LEFT / WALL_RIGHT: 前排左右实体薄侧壁 + 防爆玻璃滑轨立柱碰撞箱
 * - WALL_LEFT_BACK / WALL_RIGHT_BACK: 后排左右 L 形实体侧壁 + 背板转角碰撞箱
 * - HOOD_TOP: 第 4 层集风顶罩 + 防爆 LED 照明（支持亮度 15）
 * - EXHAUST_PORT: 第 4 层后中排风法兰接口，可自动吸附对接实验室排气管
 */
public class LargeFumeHoodPartBlock extends Block {
    public enum PartRole implements StringRepresentable {
        BASE("base"),
        WALL_LEFT("wall_left"),
        WALL_RIGHT("wall_right"),
        WALL_LEFT_BACK("wall_left_back"),
        WALL_RIGHT_BACK("wall_right_back"),
        HOOD_TOP("hood_top"),
        EXHAUST_PORT("exhaust_port");

        private final String id;
        PartRole(String id) { this.id = id; }
        @Override public String getSerializedName() { return id; }

        public boolean isWall() {
            return this == WALL_LEFT || this == WALL_RIGHT
                    || this == WALL_LEFT_BACK || this == WALL_RIGHT_BACK;
        }
    }

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<PartRole> ROLE = EnumProperty.create("role", PartRole.class);
    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    private static final VoxelShape BASE_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 8.0, 16.0);
    private static final VoxelShape TOP_SHAPE = Block.box(0.0, 4.0, 0.0, 16.0, 16.0, 16.0);

    private static final VoxelShape EDGE_NORTH = Block.box(0.0, 0.0, 0.0, 16.0, 16.0, 3.2);
    private static final VoxelShape EDGE_SOUTH = Block.box(0.0, 0.0, 12.8, 16.0, 16.0, 16.0);
    private static final VoxelShape EDGE_WEST = Block.box(0.0, 0.0, 0.0, 3.2, 16.0, 16.0);
    private static final VoxelShape EDGE_EAST = Block.box(12.8, 0.0, 0.0, 16.0, 16.0, 16.0);

    public LargeFumeHoodPartBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ROLE, PartRole.BASE)
                .setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ROLE, LIT);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        // 侧壁外观由主控 LargeFumeHoodRenderer 无缝绘制，此处提供精确实体碰撞箱与交互选框
        return state.getValue(ROLE).isWall() ? RenderShape.INVISIBLE : RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        PartRole role = state.getValue(ROLE);
        Direction facing = state.getValue(FACING);
        return switch (role) {
            case BASE -> BASE_SHAPE;
            case HOOD_TOP, EXHAUST_PORT -> TOP_SHAPE;
            case WALL_LEFT -> edgeShape(facing.getClockWise());
            case WALL_RIGHT -> edgeShape(facing.getCounterClockWise());
            case WALL_LEFT_BACK -> Shapes.or(edgeShape(facing.getClockWise()), edgeShape(facing.getOpposite()));
            case WALL_RIGHT_BACK -> Shapes.or(edgeShape(facing.getCounterClockWise()), edgeShape(facing.getOpposite()));
        };
    }

    private static VoxelShape edgeShape(Direction dir) {
        return switch (dir) {
            case NORTH -> EDGE_NORTH;
            case SOUTH -> EDGE_SOUTH;
            case WEST -> EDGE_WEST;
            default -> EDGE_EAST;
        };
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        // 放行在半砖台面上放置烧瓶、电热套等实验仪器，以及在顶部排风口上接排气管
        if (player.getItemInHand(hand).getItem() instanceof BlockItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        LargeFumeHoodBlockEntity master = findMaster(level, pos);
        if (master != null) {
            master.handleInteract(player);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            LargeFumeHoodBlockEntity master = findMaster(level, pos);
            if (master != null) {
                LargeFumeHoodBlock.breakWholeFromPart(level, master.getBlockPos(), player);
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            // 防止爆炸或指令移除单个从属方块后留下残缺通风橱（playerWillDestroy 先拆主块时 findMaster 返回 null，不会重复触发）
            LargeFumeHoodBlockEntity master = findMaster(level, pos);
            if (master != null) {
                LargeFumeHoodBlock.breakWholeFromPart(level, master.getBlockPos(), null);
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
        if (level instanceof Level lvl) {
            LargeFumeHoodBlockEntity master = findMaster(lvl, pos);
            if (master != null && master.isExtraLarge()) {
                return new ItemStack(ModItems.EXTRA_LARGE_FUME_HOOD.get());
            }
        }
        return new ItemStack(ModItems.LARGE_FUME_HOOD.get());
    }

    @Nullable
    public static LargeFumeHoodBlockEntity findMaster(Level level, BlockPos partPos) {
        BlockState st = level.getBlockState(partPos);
        if (!(st.getBlock() instanceof LargeFumeHoodPartBlock)) return null;
        Direction facing = st.getValue(FACING);
        PartRole role = st.getValue(ROLE);
        Direction right = facing.getCounterClockWise();
        Direction front = facing;

        int[] dyCandidates = switch (role) {
            case BASE -> new int[]{0};
            case HOOD_TOP, EXHAUST_PORT -> new int[]{-3};
            default -> new int[]{-1, -2};
        };

        for (int dy : dyCandidates) {
            for (int u = -5; u <= 5; u++) {
                for (int f = 0; f <= 1; f++) {
                    BlockPos cand = partPos.relative(right, u).relative(front, f).offset(0, dy, 0);
                    if (!level.isLoaded(cand)) continue;
                    if (level.getBlockEntity(cand) instanceof LargeFumeHoodBlockEntity be) {
                        BlockState ms = level.getBlockState(cand);
                        if (ms.getBlock() instanceof LargeFumeHoodBlock hood
                                && ms.hasProperty(LargeFumeHoodBlock.FACING)
                                && ms.getValue(LargeFumeHoodBlock.FACING) == facing) {
                            // 严格校验当前从属块是否落在该主方块的自身足迹范围内，避免并排放置两台通风橱时串台
                            int localU = -u;
                            if (localU >= hood.getMinU() && localU <= hood.getMaxU()) {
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
