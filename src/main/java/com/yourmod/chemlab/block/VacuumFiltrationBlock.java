package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.VacuumFiltrationBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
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
 * 布氏漏斗减压抽滤装置方块（瓷质布氏漏斗 + 滤纸 + 侧支抽滤瓶）：
 * - 使用胶皮管连接循环水真空泵后，实现高速减压固液分离与滤饼抽干
 * - 非空试剂瓶右键：倒入待抽滤的反应悬浊液或洗涤溶剂
 * - 空试剂瓶普通右键：优先刮取滤纸上的固态滤饼装瓶；若无滤饼则倒出下方滤液
 * - 空试剂瓶潜行右键：直接提取下方抽滤瓶中的清澈母液（滤液）
 * - 空手右键：打开减压抽滤控制台 UI
 */
public class VacuumFiltrationBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(2.5, 0.0, 2.5, 13.5, 15.5, 13.5);
    private static final VoxelShape SHAPE_LOW = Block.box(2.5, -8.0, 2.5, 13.5, 7.5, 13.5);

    public VacuumFiltrationBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH);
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

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new VacuumFiltrationBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.VACUUM_FILTRATION.get(), VacuumFiltrationBlockEntity::serverTick);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof RubberTubingItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof VacuumFiltrationBlockEntity be)) {
            return InteractionResult.PASS;
        }

        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bottleMix = ReagentBottleItem.readMixture(held);
            if (!bottleMix.isEmpty()) {
                be.pourSlurry(bottleMix);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    giveOrDrop(player, new ItemStack(held.getItem()));
                }
                level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 1.25f);
                String tip = be.isUnderVacuum()
                        ? "[抽滤装置] 已倒入悬浊液，正在负压快速抽滤分离固液..."
                        : "[抽滤装置] 已倒入悬浊液（用胶皮管连真空泵可高速减压抽滤并抽干滤饼）";
                player.displayClientMessage(Component.literal(tip).withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            } else {
                // 空试剂瓶取滤饼或滤液
                if (player.isShiftKeyDown()) {
                    Mixture taken = be.takeFiltrate();
                    if (taken.isEmpty()) {
                        player.displayClientMessage(Component.literal("[抽滤装置] 抽滤瓶内尚无滤液").withStyle(ChatFormatting.GRAY), true);
                        return InteractionResult.CONSUME;
                    }
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(taken));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.15f);
                    player.displayClientMessage(
                            Component.literal(String.format("[抽滤装置] 已倒出下方滤液 (%.2f mol)", taken.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                } else if (be.hasFilterCake()) {
                    Mixture cake = be.takeFilterCake();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(cake));
                    level.playSound(null, pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(
                            Component.literal(String.format("[抽滤装置] 已刮取滤纸上的固态滤饼 (%.2f mol)", cake.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                } else if (be.hasFiltrate()) {
                    Mixture taken = be.takeFiltrate();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(taken));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.15f);
                    player.displayClientMessage(
                            Component.literal(String.format("[抽滤装置] 已倒出下方滤液 (%.2f mol)", taken.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                }
            }
        }

        if (player instanceof ServerPlayer sp) {
            NetworkHooks.openScreen(sp, be, pos);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof VacuumFiltrationBlockEntity be) {
                int tubes = be.disconnectAllTubing();
                if (tubes > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.RUBBER_TUBING.get(), tubes));
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    private static void giveOrDrop(Player player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }
}
