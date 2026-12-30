package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.ChromatographyColumnBlockEntity;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.TlcPlateItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 玻璃 TLC 薄层色谱展开缸方块：
 * - 空手右键切换展开剂极性（PE -> PE:EA 10:1 -> 4:1 -> 1:1 -> EA -> DCM:MeOH）
 * - 手持已点样的 TLC 板右键缸体立即完成展开并按真实极性计算所有斑点的 Rf 值！
 * - 也可手持试剂瓶直接用缸内备用板快速点样+展开出展开后的 TLC 板！
 */
public class TlcChamberBlock extends Block {
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    public static final IntegerProperty ELUENT = IntegerProperty.create("eluent", 0, 5);

    private static final VoxelShape SHAPE = Block.box(3.5, 0.0, 4.0, 12.5, 11.5, 12.0);
    private static final VoxelShape SHAPE_LOW = Block.box(3.5, -8.0, 4.0, 12.5, 3.5, 12.0);

    public TlcChamberBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(ON_BENCH, false).setValue(ELUENT, 2));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ON_BENCH, ELUENT);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())))
                .setValue(ELUENT, 2);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        int eluent = state.getValue(ELUENT);
        String elName = ChromatographyColumnBlockEntity.ELUENT_NAMES[eluent];

        if (held.getItem() instanceof TlcPlateItem) {
            if (!level.isClientSide) {
                Mixture sample = TlcPlateItem.getSample(held);
                if (sample.isEmpty()) {
                    player.displayClientMessage(Component.literal("[TLC 展开缸] 这是一张空白 TLC 板，请先右键反应容器毛细管点样！").withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.SUCCESS;
                }
                TlcPlateItem.setSample(held, sample, true, eluent);
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.7f, 1.4f);
                reportTlcSpots(level, player, sample, eluent, elName);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture sample = ReagentBottleItem.readMixture(held);
                if (sample.isEmpty()) return InteractionResult.SUCCESS;
                ItemStack plate = new ItemStack(ModItems.TLC_PLATE.get());
                TlcPlateItem.setSample(plate, sample, true, eluent);
                if (!player.getInventory().add(plate)) player.drop(plate, false);
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.7f, 1.4f);
                reportTlcSpots(level, player, sample, eluent, elName);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    int next = (eluent + 1) % ChromatographyColumnBlockEntity.ELUENT_NAMES.length;
                    level.setBlock(pos, state.setValue(ELUENT, next), Block.UPDATE_ALL);
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.55f, 1.35f);
                    player.displayClientMessage(Component.literal("[TLC 展开缸] 更换展开剂 -> "
                            + ChromatographyColumnBlockEntity.ELUENT_NAMES[next]).withStyle(ChatFormatting.GOLD), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    private void reportTlcSpots(Level level, Player player, Mixture sample, int eluent, String elName) {
        player.displayClientMessage(Component.literal(
                "§b[TLC 展开完成] §7展开剂: §e" + elName + " §7(请拿到紫外分析灯下右键查看高清荧光图谱)"), false);
        for (String smi : sample.getPresentSpecies()) {
            double rf = ChemAnalyticsHelper.computeTlcRf(smi, eluent);
            String rawName = ChemDatabase.getInstance().getCompound(smi)
                    .map(CompoundInfo::nameZh).orElse(smi);
            String name = RealisticSynthesisManager.displayName(level, smi, rawName);
            player.displayClientMessage(Component.literal(
                    String.format("  §7• §f%s §7-> §aRf = %.2f", name, rf)), false);
        }
    }
}
