package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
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

import javax.annotation.Nullable;

/**
 * 精密台式电极 pH 计方块：
 * - 手持试剂瓶/试管右键：测定水相/反应液表观 pH (0.00 ~ 14.00) 与淬灭酸碱状态
 * - 空手右键：自动读取紧邻烧杯/烧瓶内实时溶液 pH；潜行右键执行 4.01/7.00 两点校准
 */
public class PhMeterBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(2.0, 0.0, 2.5, 14.0, 12.0, 13.5);
    private static final VoxelShape SHAPE_EW = Block.box(2.5, 0.0, 2.0, 13.5, 12.0, 14.0);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(2.0, -8.0, 2.5, 14.0, 4.0, 13.5);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(2.5, -8.0, 2.0, 13.5, 4.0, 14.0);

    public PhMeterBlock(Properties properties) {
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

        Mixture mix = null;
        String srcLabel = "样品";
        if (held.getItem() instanceof ReagentBottleItem) {
            mix = ReagentBottleItem.readMixture(held);
            srcLabel = "试剂瓶溶液";
        } else if (held.getItem() instanceof TestTubeItem) {
            mix = TestTubeItem.getMixture(held);
            srcLabel = "试管溶液";
        } else if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.5f);
                    player.displayClientMessage(Component.literal("[精密 pH 计] 已完成 pH 4.01 & pH 7.00 标准缓冲液两点校准 (斜率 99.4%)")
                            .withStyle(ChatFormatting.GREEN), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (mix != null) {
            if (!level.isClientSide) {
                level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.4f);
                if (mix.isEmpty()) {
                    player.displayClientMessage(Component.literal("[精密 pH 计] 容器为空，无法浸入玻璃电极").withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.SUCCESS;
                }
                double ph = ChemAnalyticsHelper.estimateMixturePh(mix);
                String desc;
                ChatFormatting color;
                if (ph < 2.5) { desc = "强酸性"; color = ChatFormatting.RED; }
                else if (ph < 6.5) { desc = "弱酸性"; color = ChatFormatting.GOLD; }
                else if (ph <= 7.5) { desc = "中性（已淬灭平衡）"; color = ChatFormatting.GREEN; }
                else if (ph <= 11.5) { desc = "弱碱性"; color = ChatFormatting.AQUA; }
                else { desc = "强碱性"; color = ChatFormatting.BLUE; }
                String nonAq = !mix.hasWater() ? " [提示: 无水有机相，仅作表观参考]" : "";
                player.displayClientMessage(Component.literal(String.format(
                        "[精密 pH 计] %s -> pH = %.2f (%s)%s", srcLabel, ph, desc, nonAq)).withStyle(color), false);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
