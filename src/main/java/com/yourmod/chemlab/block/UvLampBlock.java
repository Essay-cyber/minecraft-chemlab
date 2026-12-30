package com.yourmod.chemlab.block;

import com.yourmod.chemlab.client.screen.ChemSpectraScreen;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.TlcPlateItem;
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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import javax.annotation.Nullable;

/**
 * 暗箱式双波长紫外分析灯方块（254 nm / 365 nm）：
 * - 空手右键切换波长：关闭 -> 254 nm (GF254 荧光暗斑) -> 365 nm (长波荧光激发)
 * - 手持已展开的 TLC 薄层板右键：直接打开高清 TLC 紫外荧光显色图谱面板！
 */
public class UvLampBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    /** 0=关, 1=254nm, 2=365nm */
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, 2);

    private static final VoxelShape SHAPE_NS = Block.box(2.0, 0.0, 3.0, 14.0, 10.5, 13.0);
    private static final VoxelShape SHAPE_EW = Block.box(3.0, 0.0, 2.0, 13.0, 10.5, 14.0);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(2.0, -8.0, 3.0, 14.0, 2.5, 13.0);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(3.0, -8.0, 2.0, 13.0, 2.5, 14.0);

    public UvLampBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ON_BENCH, false)
                .setValue(MODE, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH, MODE);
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
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())))
                .setValue(MODE, 1);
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

        if (held.getItem() instanceof TlcPlateItem) {
            Mixture sample = TlcPlateItem.getSample(held);
            if (sample.isEmpty() || !TlcPlateItem.isDeveloped(held)) {
                if (!level.isClientSide) {
                    player.displayClientMessage(Component.literal("[紫外分析灯] 请先将点样后的 TLC 板放入 TLC 展开缸展开，再放灯下显色！").withStyle(ChatFormatting.YELLOW), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            int mode = state.getValue(MODE);
            int waveNm = (mode == 2) ? 365 : 254;
            if (!level.isClientSide && mode == 0) {
                level.setBlock(pos, state.setValue(MODE, 1), Block.UPDATE_ALL);
            }
            if (level.isClientSide) {
                int eluent = TlcPlateItem.getEluentLevel(held);
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                        ChemSpectraScreen.openTlc(sample, eluent, waveNm));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    int next = (state.getValue(MODE) + 1) % 3;
                    level.setBlock(pos, state.setValue(MODE, next), Block.UPDATE_ALL);
                    level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.55f, 1.25f);
                    String[] names = {"已关闭", "254 nm 短波紫外（GF254 荧光暗斑显色）", "365 nm 长波紫外（共轭荧光激发）"};
                    player.displayClientMessage(Component.literal("[紫外分析灯] " + names[next])
                            .withStyle(next == 0 ? ChatFormatting.GRAY : ChatFormatting.LIGHT_PURPLE), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
