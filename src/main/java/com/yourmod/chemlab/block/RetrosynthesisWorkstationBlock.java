package com.yourmod.chemlab.block;

import com.yourmod.chemlab.client.ClientScreenOpener;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.TestTubeItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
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
 * 计算机辅助逆合成分析工作站 (CASP) 方块：
 * - 空手右键打开 2D 分子绘图板与逆合成分析界面；
 * - 手持装有样品的试剂瓶/试管/气体钢瓶右键时，仅当主组分已解锁（或真实合成已关闭）才自动导入结构，
 *   严防未鉴定样品借工作站绕过 NMR + FTIR 表征；
 * - 科研模式：在工作站内允许手动绘制或输入任意未合成/未解锁分子进行逆合成规划，且不会自动解锁图鉴。
 */
public class RetrosynthesisWorkstationBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(0.5, 0.0, 1.0, 15.5, 13.5, 15.0);
    private static final VoxelShape SHAPE_EW = Block.box(1.0, 0.0, 0.5, 15.0, 13.5, 15.5);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(0.5, -8.0, 1.0, 15.5, 5.5, 15.0);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(1.0, -8.0, 0.5, 15.0, 5.5, 15.5);

    public RetrosynthesisWorkstationBlock(Properties properties) {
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

        Mixture sample = null;
        if (held.getItem() instanceof ReagentBottleItem) {
            sample = ReagentBottleItem.readMixture(held);
        } else if (held.getItem() instanceof TestTubeItem) {
            sample = TestTubeItem.getMixture(held);
        } else if (held.getItem() instanceof GasCylinderBlockItem) {
            String gasSmi = GasCylinderBlockItem.getGasSmiles(held);
            double gasMol = GasCylinderBlockItem.getGasMoles(held);
            if (gasSmi != null && gasMol > Mixture.EPSILON_MOLES) {
                sample = new Mixture();
                sample.addSpecies(gasSmi, gasMol, Mixture.ROOM_TEMP_K);
            }
        }

        String preloadSmiles = null;
        if (sample != null && !sample.isEmpty()) {
            RealisticSynthesisManager.PurityAnalysis pa = RealisticSynthesisManager.analyzePurity(sample);
            if (!pa.empty() && pa.primarySmiles() != null && !pa.primarySmiles().isBlank()) {
                if (RealisticSynthesisManager.isHidden(level, pa.primarySmiles())) {
                    if (!level.isClientSide) {
                        player.displayClientMessage(Component.literal(
                                "[CASP 逆合成工作站] 该样品尚未完成 NMR + FTIR 表征解锁，无法直接导入；请手动绘制或输入目标分子进行科研规划")
                                .withStyle(ChatFormatting.YELLOW), true);
                    }
                } else {
                    preloadSmiles = pa.primarySmiles();
                }
            }
        }

        if (!level.isClientSide) {
            level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.45f, 1.35f);
        } else {
            final String toPreload = preloadSmiles;
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientScreenOpener.openRetrosynthesisScreen(toPreload));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
