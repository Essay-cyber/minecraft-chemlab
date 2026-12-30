package com.yourmod.chemlab.block;

import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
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

/** 毛细管显微熔点仪方块：测定固体样品的初熔/终熔温度与熔程，评估晶体纯度 */
public class MeltingPointApparatusBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(2.0, 0.0, 2.5, 14.0, 10.5, 13.5);
    private static final VoxelShape SHAPE_EW = Block.box(2.5, 0.0, 2.0, 13.5, 10.5, 14.0);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(2.0, -8.0, 2.5, 14.0, 2.5, 13.5);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(2.5, -8.0, 2.0, 13.5, 2.5, 14.0);

    public MeltingPointApparatusBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        boolean ew = state.getValue(FACING).getAxis() == Direction.Axis.X;
        if (state.getValue(ON_BENCH)) return ew ? SHAPE_EW_LOW : SHAPE_NS_LOW;
        return ew ? SHAPE_EW : SHAPE_NS;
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

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture mix = ReagentBottleItem.readMixture(held);
                if (mix.isEmpty()) {
                    player.displayClientMessage(Component.literal("[熔点仪] 试剂瓶为空，请装入固体样品测试").withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.SUCCESS;
                }
                var purity = RealisticSynthesisManager.analyzePurity(mix);
                if (!purity.empty() && RealisticSynthesisManager.isHidden(level, purity.primarySmiles())) {
                    player.displayClientMessage(Component.literal(String.format(
                            "§6[显微熔点仪] §f主组分: §e%s §7| §c熔点数据已锁定（请先纯化至杂质≤5%%并完成 NMR + FTIR 解锁）",
                            RealisticSynthesisManager.unknownLabel(purity.primarySmiles()))), false);
                    return InteractionResult.SUCCESS;
                }
                var res = ChemAnalyticsHelper.estimateMeltingPoint(mix);
                level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.55f, 1.35f);
                if (res.isLiquidAtRoomTemp()) {
                    player.displayClientMessage(Component.literal(String.format(
                            "[熔点仪] 主组分 %s 在常温下呈液态 (估算熔点 %.1f°C)，无法使用毛细管熔点仪测定",
                            res.primaryName(), res.onsetC())).withStyle(ChatFormatting.YELLOW), false);
                } else {
                    boolean ground = held.hasTag() && held.getTag().getBoolean("GroundPowder");
                    player.displayClientMessage(Component.literal(String.format(
                            "§6[显微熔点仪] §f主组分: §b%s §7| §f实测熔程: §a%.1f ~ %.1f °C §7(ΔT=%.1f°C) | §e%s%s",
                            res.primaryName(), res.onsetC(), res.clearC(), res.clearC() - res.onsetC(),
                            res.purityNote(), ground ? " §a[已研磨细粉·精度极佳]" : "")), false);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                LabInstrumentMenu.open(sp, pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
