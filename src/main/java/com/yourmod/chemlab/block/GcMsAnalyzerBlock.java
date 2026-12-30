package com.yourmod.chemlab.block;

import com.yourmod.chemlab.client.screen.ChemSpectraScreen;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import javax.annotation.Nullable;

/**
 * 气相色谱-质谱联用仪 (GC-MS) 方块：
 * 手持装有挥发性有机样品的试剂瓶或试管右键自动进样口，
 * 立即绘制总离子流色谱图 (TIC) 与可交互点击切换的 EI 电子轰击质谱棒图 (m/z, M+, 特征碎片)！
 */
public class GcMsAnalyzerBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(0.5, 0.0, 1.0, 15.5, 14.0, 15.0);
    private static final VoxelShape SHAPE_EW = Block.box(1.0, 0.0, 0.5, 15.0, 14.0, 15.5);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(0.5, -8.0, 1.0, 15.5, 6.0, 15.0);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(1.0, -8.0, 0.5, 15.0, 6.0, 15.5);

    public GcMsAnalyzerBlock(Properties properties) {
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

        Mixture sample = null;
        if (held.getItem() instanceof ReagentBottleItem) sample = ReagentBottleItem.readMixture(held);
        else if (held.getItem() instanceof TestTubeItem) sample = TestTubeItem.getMixture(held);

        if (sample != null) {
            if (sample.isEmpty()) {
                if (!level.isClientSide) {
                    player.displayClientMessage(Component.literal("[GC-MS 气质联用仪] 样品为空，请手持挥发性有机样品瓶进样").withStyle(ChatFormatting.YELLOW), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            if (!level.isClientSide) {
                level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.55f, 1.35f);
            } else {
                Mixture finalSample = sample;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ChemSpectraScreen.openGcMs(finalSample));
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
