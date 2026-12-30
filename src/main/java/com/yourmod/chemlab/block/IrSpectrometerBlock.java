package com.yourmod.chemlab.block;

import com.yourmod.chemlab.client.screen.ChemSpectraScreen;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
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
 * 傅里叶变换红外光谱仪 (FTIR-ATR) 方块：
 * 手持任意试剂瓶或试管右键 ATR 金刚石晶体检测台，立即采集 4000~400 cm^-1 红外吸收光谱，
 * 自动标注 O-H / N-H / C-H / C≡N / C=O / 芳环 / NO2 / C-O / C-X 全部特征官能团吸收峰！
 */
public class IrSpectrometerBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(1.0, 0.0, 1.5, 15.0, 11.5, 14.5);
    private static final VoxelShape SHAPE_EW = Block.box(1.5, 0.0, 1.0, 14.5, 11.5, 15.0);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(1.0, -8.0, 1.5, 15.0, 3.5, 14.5);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(1.5, -8.0, 1.0, 14.5, 3.5, 15.0);

    public IrSpectrometerBlock(Properties properties) {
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
            } else {
                sample = new Mixture();
            }
        }

        if (sample != null) {
            if (sample.isEmpty()) {
                if (!level.isClientSide) {
                    player.displayClientMessage(Component.literal("[FTIR 红外光谱仪] 样品为空，请手持装有待测物的试剂瓶/试管/气体钢瓶右键 ATR 探头").withStyle(ChatFormatting.YELLOW), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            if (!level.isClientSide) {
                level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.55f, 1.45f);
                if (level instanceof ServerLevel sl) {
                    RealisticSynthesisManager.handleSpectralScan(
                            sl, player instanceof ServerPlayer sp ? sp : null, sample, RealisticSynthesisManager.ScanType.IR);
                }
            } else {
                Mixture finalSample = sample;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ChemSpectraScreen.openIr(finalSample));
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
