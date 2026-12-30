package com.yourmod.chemlab.block;

import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.CrucibleBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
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
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * 0.1 mg 级分析天平 / 电子天平方块（带三面玻璃防风门）：
 * 手持试剂瓶、陶瓷坩埚或试管右键上秤，实时计算精确质量 (g / mg)、各组分质量分数与摩尔数；
 * 空手右键去皮归零。
 */
public class AnalyticalBalanceBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 13.5, 14.0);
    private static final VoxelShape SHAPE_LOW = Block.box(2.0, -8.0, 2.0, 14.0, 5.5, 14.0);

    public AnalyticalBalanceBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH);
    }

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

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        Mixture mix = null;
        if (held.getItem() instanceof ReagentBottleItem) {
            mix = ReagentBottleItem.readMixture(held);
        } else if (held.getItem() instanceof TestTubeItem) {
            mix = TestTubeItem.getMixture(held);
        } else if (held.getItem() instanceof CrucibleBlockItem) {
            if (!level.isClientSide && CrucibleBlockItem.getTempC(held) >= 60.0) {
                player.displayClientMessage(Component.literal(
                        "[分析天平警告] 严禁称量灼热坩埚（热对流会导致读数漂移并损坏传感器）！请先放入干燥器冷却至室温")
                        .withStyle(ChatFormatting.RED), false);
                return InteractionResult.SUCCESS;
            }
            mix = CrucibleBlockItem.getMixture(held);
        }

        if (mix != null) {
            if (!level.isClientSide) {
                level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.55f);
                if (mix.isEmpty()) {
                    player.displayClientMessage(Component.literal("[分析天平] 净重: 0.0000 g (已自动扣除器皿皮重)").withStyle(ChatFormatting.AQUA), true);
                    return InteractionResult.SUCCESS;
                }
                double totalG = ChemAnalyticsHelper.computeMixtureMassGrams(mix);
                StringBuilder sb = new StringBuilder();
                sb.append(String.format("§b[分析天平 0.1mg] §f净重: §a%.4f g §7(%.1f mg, 共 %.3f mol)",
                        totalG, totalG * 1000.0, mix.getTotalMoles()));
                player.displayClientMessage(Component.literal(sb.toString()), false);
                for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
                    if (RealisticSynthesisManager.isHidden(level, e.getKey())) {
                        player.displayClientMessage(Component.literal(String.format(
                                "  §7• §e%s§7: %.3f mol §8(物性未解锁)",
                                RealisticSynthesisManager.unknownLabel(e.getKey()), e.getValue())), false);
                        continue;
                    }
                    double mw = ChemAnalyticsHelper.estimateMolarMass(e.getKey());
                    double g = e.getValue() * mw;
                    double wt = totalG > 0 ? (g / totalG * 100.0) : 0.0;
                    String name = ChemDatabase.getInstance().getCompound(e.getKey())
                            .map(CompoundInfo::nameZh).orElse(e.getKey());
                    player.displayClientMessage(Component.literal(String.format(
                            "  §7• §f%s §7(MW %.2f): §e%.4f g §7| §b%.1f wt%% §7(%.3f mol)",
                            name, mw, g, wt, e.getValue())), false);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.45f, 1.8f);
                    player.displayClientMessage(Component.literal("[分析天平] 已关防风门并去皮归零 (0.0000 g)，手持试剂瓶/坩埚右键称量")
                            .withStyle(ChatFormatting.AQUA), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
