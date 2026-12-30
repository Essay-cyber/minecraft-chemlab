package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.VacuumOvenBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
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
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 真空干燥箱 / 鼓风烘箱方块 */
public class VacuumOvenBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(1.0, 0.0, 1.0, 15.0, 13.5, 15.0);
    private static final VoxelShape SHAPE_LOW = Block.box(1.0, -8.0, 1.0, 15.0, 5.5, 15.0);

    public VacuumOvenBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new VacuumOvenBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof RubberTubingItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof VacuumOvenBlockEntity oven)) return InteractionResult.PASS;

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture mix = ReagentBottleItem.readMixture(held);
                if (mix.isEmpty()) {
                    level.playSound(null, pos, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(Component.literal("[真空干燥箱/烘箱] 玻璃试剂瓶已 120°C 烘干除湿，可用于无水反应！").withStyle(ChatFormatting.GREEN), true);
                    return InteractionResult.SUCCESS;
                }
                if (!oven.isVacuumMode() && VacuumOvenBlockEntity.containsVolatileOrganicSolvent(mix)) {
                    player.displayClientMessage(Component.literal("[安全禁止] 含有机溶剂的样品严禁放进鼓风烘箱（爆燃风险）！请潜行右键切回真空干燥模式").withStyle(ChatFormatting.RED), true);
                    return InteractionResult.SUCCESS;
                }
                if (!oven.isPowerOn()) oven.togglePower();
                double removed = oven.vacuumDrySample(mix);
                if (removed > 0) {
                    ItemStack out = ReagentBottleItem.createFromMixture(mix);
                    out.getOrCreateTag().putBoolean("VacuumDried", true);
                    out.setCount(held.getCount());
                    player.setItemInHand(hand, out);
                    level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.5f, 1.4f);
                    player.displayClientMessage(Component.literal(String.format(
                            "[%s] 低温脱除残留溶剂/水分 %.2f mol！产物已彻底干燥",
                            oven.isVacuumMode() ? "真空干燥箱" : "鼓风烘箱", removed))
                            .withStyle(ChatFormatting.GREEN), true);
                } else {
                    player.displayClientMessage(Component.literal("[真空干燥箱] 样品中无待脱除的低沸点残留溶剂或水分").withStyle(ChatFormatting.AQUA), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    oven.toggleMode();
                    level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.6f, 1.2f);
                    player.displayClientMessage(Component.literal(oven.isVacuumMode()
                            ? "[真空干燥箱] 已切换为：真空干燥模式 (65°C，支持接真空泵脱有机溶剂)"
                            : "[鼓风烘箱] 已切换为：鼓风烘干模式 (120°C，烘干玻璃器皿，禁放有机溶剂)")
                            .withStyle(ChatFormatting.GOLD), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide && level.getBlockEntity(pos) instanceof VacuumOvenBlockEntity oven) {
            int n = oven.disconnectAllTubing();
            if (n > 0) Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, new ItemStack(ModItems.RUBBER_TUBING.get(), n));
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
