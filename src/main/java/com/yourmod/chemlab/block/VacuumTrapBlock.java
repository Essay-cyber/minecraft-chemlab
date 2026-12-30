package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.VacuumTrapBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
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

/**
 * 减压冷阱安全缓冲瓶方块（杜瓦冷浴 + 玻璃捕集冷阱）：
 * - 串联在循环水真空泵与猪头接收器 / 蒸馏烧瓶 / 旋蒸之间
 * - 防倒吸、捕集挥发蒸汽，并额外提升极限真空度（最低 1.5 kPa）
 */
public class VacuumTrapBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(3.0, 0.0, 3.0, 13.0, 15.0, 13.0);
    private static final VoxelShape SHAPE_LOW = Block.box(3.0, -8.0, 3.0, 13.0, 7.0, 13.0);

    public VacuumTrapBlock(Properties properties) {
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
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new VacuumTrapBlockEntity(pos, state);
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

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof RubberTubingItem
                || held.getItem() instanceof com.yourmod.chemlab.item.LabToolItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof VacuumTrapBlockEntity trap)) {
            return InteractionResult.PASS;
        }

        if (held.getItem() instanceof GasCylinderBlockItem) {
            String existingGas = GasCylinderBlockItem.getGasSmiles(held);
            double existingMol = GasCylinderBlockItem.getGasMoles(held);
            if (trap.getTrappedVapor().isEmpty()) {
                player.displayClientMessage(Component.literal("[深冷冷阱] 当前无深冷捕集的气体可充装").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            // 查找冷阱中含量最高的常温气体组分
            String bestGas = null;
            double bestMol = 0.0;
            for (var e : trap.getTrappedVapor().getMolesView().entrySet()) {
                if (e.getValue() > bestMol && GasChemistryHelper.isGasSpecies(e.getKey())) {
                    if (existingGas == null || existingMol <= Mixture.EPSILON_MOLES || existingGas.equals(e.getKey())) {
                        bestGas = e.getKey();
                        bestMol = e.getValue();
                    }
                }
            }
            if (bestGas == null) {
                player.displayClientMessage(Component.literal(
                        existingGas == null
                                ? "[深冷冷阱] 冷阱内为液态凝结物而非常温气体，请使用空试剂瓶回收"
                                : "[深冷冷阱] 该钢瓶内已装有不同气体，请换用空钢瓶或同种气体钢瓶"
                ).withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            double taken = trap.extractGasSpecies(bestGas);
            double totalMol = existingMol + taken;
            boolean hiddenGas = RealisticSynthesisManager.isHidden(level, bestGas);
            String label = hiddenGas
                    ? RealisticSynthesisManager.unknownGasLabel(bestGas)
                    : GasChemistryHelper.getGasDisplayName(bestGas);
            ItemStack filledCyl = GasCylinderBlockItem.createWithGas(bestGas, totalMol, hiddenGas ? null : label);
            if (!player.getAbilities().instabuild) held.shrink(1);
            if (!player.getInventory().add(filledCyl)) player.drop(filledCyl, false);
            level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.65f, 1.35f);
            player.displayClientMessage(Component.literal(
                    String.format("[深冷冷阱] 已将 %.2f mol %s 安全充装入高压气体钢瓶！", taken, label)
            ).withStyle(ChatFormatting.GREEN), true);
            return InteractionResult.CONSUME;
        }

        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bm = ReagentBottleItem.readMixture(held);
            if (!bm.isEmpty()) {
                player.displayClientMessage(Component.literal("[减压冷阱] 请使用空试剂瓶回收冷阱捕集液").withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            if (trap.getTrappedVapor().isEmpty()) {
                player.displayClientMessage(Component.literal("[减压冷阱] 当前无捕集凝结液").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            // 若冷阱内仅含常温纯气体（如乙硼烷 B2H6 / BF3），强制要求用空高压气体钢瓶回收，防止纯气体误装普通玻璃瓶
            boolean onlyPureGas = true;
            String sampleGas = null;
            for (var e : trap.getTrappedVapor().getMolesView().entrySet()) {
                if (e.getValue() <= Mixture.EPSILON_MOLES) continue;
                if (!GasChemistryHelper.isStrictPureGas(e.getKey())) {
                    onlyPureGas = false;
                    break;
                }
                if (sampleGas == null) sampleGas = e.getKey();
            }
            if (onlyPureGas && sampleGas != null) {
                String safeGasName = RealisticSynthesisManager.displayGasName(level, sampleGas, GasChemistryHelper.getGasDisplayName(sampleGas));
                player.displayClientMessage(Component.literal(
                        "[深冷冷阱] 捕集物「" + safeGasName
                                + "」常温下为气体，请手持「空高压气体钢瓶」右键充装收集（或在冷阱界面点「取出捕集物」）！"
                ).withStyle(ChatFormatting.GOLD), false);
                return InteractionResult.CONSUME;
            }
            Mixture ext = trap.extractAllTrapped();
            ItemStack filled = ReagentBottleItem.createFromMixture(ext);
            if (!player.getAbilities().instabuild) held.shrink(1);
            if (!player.getInventory().add(filled)) player.drop(filled, false);
            level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.2f);
            player.displayClientMessage(Component.literal(
                    String.format("[减压冷阱] 已回收捕集液 %.2f mol", ext.getTotalMoles())
            ).withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }

        if (player.isShiftKeyDown() && held.isEmpty()) {
            trap.cycleCoolantStage();
            level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 1.4f);
            player.displayClientMessage(Component.literal(
                    "[深冷冷阱] 已更换杜瓦冷媒 -> " + trap.getCoolantName()
                            + String.format("（当前输出 %.2f kPa）", trap.getEffectiveOutputPressurePa() / 1000.0)
            ).withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }

        if (held.isEmpty() && player instanceof ServerPlayer sp) {
            trap.validateTubingLinks();
            LabInstrumentMenu.open(sp, pos);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof VacuumTrapBlockEntity trap) {
                int removed = trap.releaseAllLinksOnRemove();
                if (removed > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.RUBBER_TUBING.get(), removed));
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
