package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.DesiccatorBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.CrucibleBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModBlocks;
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
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 磨口玻璃干燥器方块（变色硅胶深度除水 + 灼热坩埚无水冷却 + 支持真空干燥） */
public class DesiccatorBlock extends BaseEntityBlock {
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    private static final VoxelShape SHAPE = Block.box(2.5, 0.0, 2.5, 13.5, 13.0, 13.5);
    private static final VoxelShape SHAPE_LOW = Block.box(2.5, -8.0, 2.5, 13.5, 5.0, 13.5);

    public DesiccatorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ON_BENCH);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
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
        return new DesiccatorBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof RubberTubingItem
                || held.getItem() instanceof com.yourmod.chemlab.item.LabToolItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof DesiccatorBlockEntity des)) return InteractionResult.PASS;

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture mix = ReagentBottleItem.readMixture(held);
                if (mix.isEmpty()) {
                    player.displayClientMessage(Component.literal("[玻璃干燥器] 空试剂瓶无需干燥").withStyle(ChatFormatting.GRAY), true);
                    return InteractionResult.SUCCESS;
                }
                // 手持十氧化四磷 (P4O10) 试剂瓶直接装填干燥器超强脱水床层，瞬间恢复 100% 干燥度
                if (mix.getMoles("O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3") > 0.05 && mix.getPresentSpecies().size() == 1) {
                    des.regenerateSilica();
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(held.getItem());
                        if (!player.getInventory().add(empty)) player.drop(empty, false);
                    }
                    level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.7f, 1.3f);
                    player.displayClientMessage(Component.literal("[玻璃干燥器] 已装填十氧化四磷 (P4O10) 强效干燥床，干燥度恢复 100%！")
                            .withStyle(ChatFormatting.AQUA), true);
                    return InteractionResult.CONSUME;
                }
                if (des.getSilicaDryness() <= 5) {
                    player.displayClientMessage(Component.literal("[玻璃干燥器] 变色硅胶已变粉吸湿饱和！潜行空手右键更换/再生硅胶").withStyle(ChatFormatting.LIGHT_PURPLE), true);
                    return InteractionResult.SUCCESS;
                }
                double removed = des.dryMixture(mix);
                if (removed > 0) {
                    ItemStack dried = ReagentBottleItem.createFromMixture(mix);
                    dried.getOrCreateTag().putBoolean("Anhydrous", true);
                    dried.setCount(held.getCount());
                    player.setItemInHand(hand, dried);
                    level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.7f, 1.35f);
                    player.displayClientMessage(Component.literal(String.format(
                            "[玻璃干燥器] 已吸附脱除 %.2f mol 水分！制得无水试剂（硅胶干燥度 %d%%）", removed, des.getSilicaDryness()))
                            .withStyle(ChatFormatting.GREEN), true);
                } else {
                    player.displayClientMessage(Component.literal("[玻璃干燥器] 该样品已为无水状态").withStyle(ChatFormatting.AQUA), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.getItem() instanceof CrucibleBlockItem) {
            if (!level.isClientSide) {
                Mixture m = CrucibleBlockItem.getMixture(held);
                boolean cal = CrucibleBlockItem.isCalcined(held);
                ItemStack cooled = CrucibleBlockItem.createWithData(ModBlocks.CRUCIBLE.get(), m, 25.0, cal);
                cooled.setCount(held.getCount());
                player.setItemInHand(hand, cooled);
                level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.45f, 1.5f);
                player.displayClientMessage(Component.literal("[玻璃干燥器] 陶瓷坩埚已无水隔潮冷却至室温 (25°C)，现可安全移至分析天平称量！").withStyle(ChatFormatting.GREEN), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    des.regenerateSilica();
                    level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(Component.literal("[玻璃干燥器] 已更换烘干后的深蓝色活性变色硅胶 (100%)").withStyle(ChatFormatting.AQUA), true);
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
        if (!state.is(newState.getBlock()) && !level.isClientSide && level.getBlockEntity(pos) instanceof DesiccatorBlockEntity des) {
            int n = des.disconnectAllTubing();
            if (n > 0) Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, new ItemStack(ModItems.RUBBER_TUBING.get(), n));
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
