package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.ReceivingFlaskBlockEntity;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.ReceivingAdapterItem;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 蒸馏接收瓶方块：
 * - 放在装有直形冷凝管或蒸馏头的圆底/三颈烧瓶旁边（同层或低 1 格桌面均可）
 * - 手持【蒸馏接收管（牛角管）】右键插装后，蒸出的馏分自动滴入收集
 * - 手持空试剂瓶右键可直接收取全部馏分；空手右键查看当前收集馏分成分
 * - 潜行空手右键可拆下牛角管，拆下前若有真空胶皮管也会自动退还
 */
public class ReceivingFlaskBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    public static final BooleanProperty HAS_ADAPTER = BooleanProperty.create("has_adapter");

    private static final VoxelShape SHAPE = Block.box(3.5, 0.0, 3.5, 12.5, 13.0, 12.5);
    private static final VoxelShape SHAPE_ADAPTER = Block.box(3.5, 0.0, 3.5, 12.5, 16.0, 12.5);
    private static final VoxelShape SHAPE_LOW = Block.box(3.5, -8.0, 3.5, 12.5, 5.0, 12.5);
    private static final VoxelShape SHAPE_LOW_ADAPTER = Block.box(3.5, -8.0, 3.5, 12.5, 10.5, 12.5);

    public ReceivingFlaskBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.WEST)
                .setValue(ON_BENCH, false)
                .setValue(HAS_ADAPTER, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH, HAS_ADAPTER);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        boolean low = state.getValue(ON_BENCH);
        boolean adp = state.getValue(HAS_ADAPTER);
        if (low) return adp ? SHAPE_LOW_ADAPTER : SHAPE_LOW;
        return adp ? SHAPE_ADAPTER : SHAPE;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ReceivingFlaskBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        boolean low = FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below()));
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, low)
                .setValue(HAS_ADAPTER, false);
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

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        super.onPlace(state, level, pos, oldState, isMoving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ReceivingFlaskBlockEntity be) {
            be.refreshLinkedSource();
        }
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ReceivingFlaskBlockEntity be) {
            be.refreshLinkedSource();
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof RubberTubingItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof ReceivingFlaskBlockEntity be)) {
            return InteractionResult.PASS;
        }

        // 1. 手持蒸馏接收管（牛角管）右键安装
        if (held.getItem() instanceof ReceivingAdapterItem) {
            if (be.hasAdapter()) {
                BlockPos src = be.refreshLinkedSource();
                player.displayClientMessage(Component.literal(
                        src != null ? "[蒸馏接收瓶] 已安装蒸馏接收管并对接相邻蒸馏烧瓶" : "[蒸馏接收瓶] 已安装蒸馏接收管（请放在直形冷凝管/蒸馏头烧瓶旁）"
                ).withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            be.setHasAdapter(true);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
            level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.7f, 1.3f);
            BlockPos src = be.getLinkedSourcePos();
            String msg = src != null
                    ? "[蒸馏接收瓶] 已装上牛角接收管并自动对接蒸馏烧瓶！"
                    : "[蒸馏接收瓶] 已装上牛角接收管（放置于直形冷凝管/蒸馏头烧瓶相邻格即可自动接液）";
            player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }

        // 2. 手持空试剂瓶右键：收取接收瓶内全部馏分
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bottleMix = ReagentBottleItem.readMixture(held);
            if (!bottleMix.isEmpty()) {
                player.displayClientMessage(Component.literal("[蒸馏接收瓶] 请使用空试剂瓶收取馏分").withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            if (be.isEmpty()) {
                player.displayClientMessage(Component.literal("[蒸馏接收瓶] 当前暂无收集到的馏分").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            Mixture extracted = be.extractAllContents();
            ItemStack filled = ReagentBottleItem.createFromMixture(extracted);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
            if (!player.getInventory().add(filled)) {
                player.drop(filled, false);
            }
            level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.8f, 1.15f);
            player.displayClientMessage(Component.literal(
                    String.format("[蒸馏接收瓶] 已收集馏分 %.2f mol 到试剂瓶", extracted.getTotalMoles())
            ).withStyle(ChatFormatting.GREEN), true);
            return InteractionResult.CONSUME;
        }

        // 3. 潜行空手右键：拆下牛角接收管（并退还关联真空管）
        if (player.isShiftKeyDown() && held.isEmpty()) {
            if (be.hasAdapter()) {
                int tubes = be.disconnectAllTubing();
                be.setHasAdapter(false);
                if (!player.getAbilities().instabuild) {
                    ItemStack adp = new ItemStack(ModItems.RECEIVING_ADAPTER.get());
                    if (!player.getInventory().add(adp)) player.drop(adp, false);
                    if (tubes > 0) {
                        ItemStack t = new ItemStack(ModItems.RUBBER_TUBING.get(), tubes);
                        if (!player.getInventory().add(t)) player.drop(t, false);
                    }
                }
                level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.7f, 1.2f);
                player.displayClientMessage(Component.literal("[蒸馏接收瓶] 已拆下蒸馏接收管（牛角管）").withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
        }

        // 4. 空手右键：打开蒸馏接收瓶 UI 面板查看馏分明细与对接状态
        if (held.isEmpty() && player instanceof ServerPlayer sp) {
            be.refreshLinkedSource();
            LabInstrumentMenu.open(sp, pos);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        BlockPos oldSrc = null;
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof ReceivingFlaskBlockEntity be) {
                oldSrc = be.getLinkedSourcePos();
                int tubes = be.disconnectAllTubing();
                if (tubes > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.RUBBER_TUBING.get(), tubes));
                }
                if (be.hasAdapter()) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.RECEIVING_ADAPTER.get()));
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
        if (oldSrc != null && !level.isClientSide
                && level.getBlockEntity(oldSrc) instanceof com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity flask) {
            flask.notifyNearbyReceivingFlasks();
        }
    }
}
