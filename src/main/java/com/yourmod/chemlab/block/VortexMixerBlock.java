package com.yourmod.chemlab.block;

import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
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

import javax.annotation.Nullable;

/**
 * 台式涡旋振荡器方块：
 * 手持试管、离心管或试剂瓶在橡胶振荡杯上右键轻压，瞬间高速涡旋混匀并消除微相分层。
 */
public class VortexMixerBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(3.0, 0.0, 3.0, 13.0, 7.5, 13.0);
    private static final VoxelShape SHAPE_LOW = Block.box(3.0, -8.0, 3.0, 13.0, -0.5, 13.0);

    public VortexMixerBlock(Properties properties) {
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

        if (held.getItem() instanceof TestTubeItem) {
            if (!level.isClientSide) {
                Mixture mix = TestTubeItem.getMixture(held);
                if (mix.isEmpty()) {
                    player.displayClientMessage(Component.literal("[涡旋振荡器] 管内无液体，请先取样再按压振荡").withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.SUCCESS;
                }
                TestTubeItem.markMixed(held, true);
                playVortexEffect(level, pos, state.getValue(ON_BENCH));
                player.displayClientMessage(Component.literal("[涡旋振荡器] 2800 RPM 高速涡旋 5 秒，样品已彻底混匀！").withStyle(ChatFormatting.GREEN), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture mix = ReagentBottleItem.readMixture(held);
                if (!mix.isEmpty()) {
                    held.getOrCreateTag().putBoolean("VortexMixed", true);
                    playVortexEffect(level, pos, state.getValue(ON_BENCH));
                    player.displayClientMessage(Component.literal("[涡旋振荡器] 试剂瓶内混合物已快速涡旋混匀！").withStyle(ChatFormatting.AQUA), true);
                } else {
                    player.displayClientMessage(Component.literal("[涡旋振荡器] 手持装有样品的试管/离心管/试剂瓶右键按压振荡头").withStyle(ChatFormatting.GRAY), true);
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

    private void playVortexEffect(Level level, BlockPos pos, boolean low) {
        level.playSound(null, pos, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.5f, 1.85f);
        if (level instanceof ServerLevel sl) {
            double y = pos.getY() + (low ? 0.02 : 0.52);
            sl.sendParticles(ParticleTypes.BUBBLE_POP, pos.getX() + 0.5, y, pos.getZ() + 0.5, 8, 0.10, 0.06, 0.10, 0.03);
        }
    }
}
