package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.SeparatoryFunnelBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.GlassStopperItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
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
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 铁架台梨形分液漏斗方块：
 * - 手持非空试剂瓶右键：倒入待萃取混合物
 * - 手持空试剂瓶普通右键：从底部 PTFE 旋塞放出下层液
 * - 手持空试剂瓶潜行右键：从顶部倒出上层液
 * - 手持玻璃塞右键：塞上顶部磨口塞
 * - 空手潜行右键：直接充分振荡并静置分层
 * - 空手普通右键：打开分液萃取分析界面
 */
public class SeparatoryFunnelBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty HAS_STOPPER = BooleanProperty.create("has_stopper");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 16.0, 14.0);
    private static final VoxelShape SHAPE_LOW = Block.box(2.0, -8.0, 2.0, 14.0, 8.0, 14.0);

    public SeparatoryFunnelBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(HAS_STOPPER, false)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HAS_STOPPER, ON_BENCH);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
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

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SeparatoryFunnelBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof SeparatoryFunnelBlockEntity funnel)) {
            return InteractionResult.PASS;
        }

        ItemStack held = player.getItemInHand(hand);

        // 1. 玻璃塞：塞紧顶部磨口
        if (held.getItem() instanceof GlassStopperItem) {
            if (!funnel.isHasStopper()) {
                funnel.setHasStopper(true);
                if (!player.getAbilities().instabuild) held.shrink(1);
                level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal("[分液漏斗] 已塞紧顶部玻璃塞").withStyle(ChatFormatting.AQUA), true);
            } else {
                player.displayClientMessage(Component.literal("[分液漏斗] 顶部已装有玻璃塞").withStyle(ChatFormatting.GRAY), true);
            }
            return InteractionResult.CONSUME;
        }

        // 2. 试剂瓶：倒入或接取上下两相
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bottleMix = ReagentBottleItem.readMixture(held);
            if (!bottleMix.isEmpty()) {
                funnel.pourIn(bottleMix);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    giveOrDrop(player, new ItemStack(held.getItem()));
                }
                player.displayClientMessage(Component.literal("[分液漏斗] 已倒入混合物（空手潜行右键或在界面中振荡分层）").withStyle(ChatFormatting.GREEN), true);
                return InteractionResult.CONSUME;
            } else {
                if (player.isShiftKeyDown()) {
                    if (funnel.getUpperPhase().isEmpty()) {
                        player.displayClientMessage(Component.literal("[分液漏斗] 当前没有分离出的上层液").withStyle(ChatFormatting.GRAY), true);
                        return InteractionResult.CONSUME;
                    }
                    Mixture upper = funnel.pourUpperPhase();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(upper));
                    player.displayClientMessage(
                            Component.literal(String.format("[分液漏斗] 已倒出上层液 (%.2f mol)", upper.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                } else {
                    if (funnel.getLowerPhase().isEmpty()) {
                        player.displayClientMessage(Component.literal("[分液漏斗] 漏斗是空的").withStyle(ChatFormatting.GRAY), true);
                        return InteractionResult.CONSUME;
                    }
                    Mixture lower = funnel.drainLowerPhase();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(lower));
                    player.displayClientMessage(
                            Component.literal(String.format("[分液漏斗] 已从旋塞放出下层液 (%.2f mol)", lower.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                }
            }
        }

        // 3. 空手潜行右键：振荡静置分层
        if (held.isEmpty() && player.isShiftKeyDown()) {
            funnel.shakeAndSeparate();
            level.playSound(null, pos, SoundEvents.BREWING_STAND_BREW, SoundSource.BLOCKS, 0.5f, 1.4f);
            String msg = funnel.isSeparated()
                    ? String.format("[分液漏斗] 分层完成！上层: %s (ρ=%.2f) | 下层: %s (ρ=%.2f)",
                    funnel.isUpperIsOrganic() ? "有机相" : "水相", funnel.getUpperDensity(),
                    funnel.isUpperIsOrganic() ? "水相" : "有机相", funnel.getLowerDensity())
                    : "[分液漏斗] 当前为单相体系，请加入水或有机溶剂再萃取分层";
            player.displayClientMessage(Component.literal(msg).withStyle(funnel.isSeparated() ? ChatFormatting.AQUA : ChatFormatting.YELLOW), true);
            return InteractionResult.CONSUME;
        }

        // 4. 打开分液漏斗界面
        if (player instanceof ServerPlayer serverPlayer) {
            NetworkHooks.openScreen(serverPlayer, funnel, pos);
        }
        return InteractionResult.CONSUME;
    }

    private static void giveOrDrop(Player player, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof SeparatoryFunnelBlockEntity funnel && funnel.isHasStopper()) {
                Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                        new ItemStack(ModItems.GLASS_STOPPER.get()));
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
