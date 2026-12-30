package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.RotaryEvaporatorBlockEntity;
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
 * 旋转蒸发仪方块（RE-52AA 实验室旋蒸）：
 * - 需用两根胶皮管分别连接【循环水真空泵】（减压）与【实验水槽/水源】（蛇形冷凝水）
 * - 非空试剂瓶右键：倒入待浓缩的有机反应液/萃取液到旋转蒸发瓶
 * - 空试剂瓶普通右键：优先取出蒸发瓶内浓缩产物；若蒸发瓶已空则取出接收瓶溶剂
 * - 空试剂瓶潜行右键：直接收集接收瓶内冷凝回收的纯溶剂
 * - 空手右键：打开旋蒸恒温水浴与转速控制台 UI
 */
public class RotaryEvaporatorBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty RUNNING = BooleanProperty.create("running");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(0.5, 0.0, 1.0, 15.5, 16.0, 15.0);
    private static final VoxelShape SHAPE_LOW = Block.box(0.5, -8.0, 1.0, 15.5, 8.0, 15.0);

    public RotaryEvaporatorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(RUNNING, false)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, RUNNING, ON_BENCH);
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
        return new RotaryEvaporatorBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.ROTARY_EVAPORATOR.get(), RotaryEvaporatorBlockEntity::serverTick);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof RubberTubingItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof RotaryEvaporatorBlockEntity be)) {
            return InteractionResult.PASS;
        }

        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bottleMix = ReagentBottleItem.readMixture(held);
            if (!bottleMix.isEmpty()) {
                be.pourIntoEvapFlask(bottleMix);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    giveOrDrop(player, new ItemStack(held.getItem()));
                }
                level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 1.2f);
                player.displayClientMessage(Component.literal("[旋转蒸发仪] 已将溶液倒入旋转蒸发瓶").withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            } else {
                if (player.isShiftKeyDown()) {
                    Mixture solvent = be.takeReceivingMixture();
                    if (solvent.isEmpty()) {
                        player.displayClientMessage(Component.literal("[旋转蒸发仪] 接收瓶内暂无回收溶剂").withStyle(ChatFormatting.GRAY), true);
                        return InteractionResult.CONSUME;
                    }
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(solvent));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.15f);
                    player.displayClientMessage(
                            Component.literal(String.format("[旋转蒸发仪] 已收集接收瓶回收溶剂 (%.2f mol)", solvent.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                } else if (be.hasEvapContent()) {
                    Mixture conc = be.takeEvapMixture();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(conc));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.25f);
                    player.displayClientMessage(
                            Component.literal(String.format("[旋转蒸发仪] 已取出蒸发瓶浓缩产物 (%.2f mol)", conc.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                } else if (be.hasReceivingContent()) {
                    Mixture solvent = be.takeReceivingMixture();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(solvent));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.15f);
                    player.displayClientMessage(
                            Component.literal(String.format("[旋转蒸发仪] 已收集接收瓶回收溶剂 (%.2f mol)", solvent.getTotalMoles()))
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
            if (level.getBlockEntity(pos) instanceof RotaryEvaporatorBlockEntity be) {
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
