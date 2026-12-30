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
import net.minecraft.util.RandomSource;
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
 * 实验室 40 kHz 超声波清洗仪方块：
 * - 空手右键：开关超声发生器（水面高频空化微气泡）
 * - 手持试剂瓶/试管右键：执行超声助溶 + 溶剂脱气（去除溶解氧 O=O）与器皿洁净
 */
public class UltrasonicBathBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE_NS = Block.box(1.0, 0.0, 2.0, 15.0, 9.0, 14.0);
    private static final VoxelShape SHAPE_EW = Block.box(2.0, 0.0, 1.0, 14.0, 9.0, 15.0);
    private static final VoxelShape SHAPE_NS_LOW = Block.box(1.0, -8.0, 2.0, 15.0, 1.0, 14.0);
    private static final VoxelShape SHAPE_EW_LOW = Block.box(2.0, -8.0, 1.0, 14.0, 1.0, 15.0);

    public UltrasonicBathBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ACTIVE, false)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ACTIVE, ON_BENCH);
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
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(ACTIVE)) return;
        double y = pos.getY() + (state.getValue(ON_BENCH) ? 0.05 : 0.55);
        for (int i = 0; i < 2; i++) {
            double rx = pos.getX() + 0.25 + random.nextDouble() * 0.5;
            double rz = pos.getZ() + 0.30 + random.nextDouble() * 0.4;
            level.addParticle(ParticleTypes.BUBBLE_POP, rx, y, rz, 0.0, 0.02, 0.0);
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    boolean next = !state.getValue(ACTIVE);
                    level.setBlock(pos, state.setValue(ACTIVE, next), Block.UPDATE_ALL);
                    level.playSound(null, pos, SoundEvents.BUBBLE_COLUMN_WHIRLPOOL_AMBIENT, SoundSource.BLOCKS, 0.45f, next ? 1.6f : 0.8f);
                    player.displayClientMessage(Component.literal(next
                            ? "[超声波清洗仪] 40 kHz 超声空化已启动，手持试剂瓶/试管右键脱气助溶或清洗"
                            : "[超声波清洗仪] 已关闭超声").withStyle(next ? ChatFormatting.AQUA : ChatFormatting.GRAY), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.getItem() instanceof ReagentBottleItem || held.getItem() instanceof TestTubeItem) {
            if (!level.isClientSide) {
                if (!state.getValue(ACTIVE)) {
                    level.setBlock(pos, state.setValue(ACTIVE, true), Block.UPDATE_ALL);
                }
                if (held.getItem() instanceof ReagentBottleItem) {
                    Mixture mix = ReagentBottleItem.readMixture(held);
                    if (!mix.isEmpty()) {
                        // 超声脱气：脱除溶解氧 O=O 并标记超声分散助溶
                        double o2 = mix.getMoles("O=O");
                        if (o2 > 0) mix.consumeSpecies("O=O", o2);
                        ItemStack degassed = ReagentBottleItem.createFromMixture(mix);
                        degassed.getOrCreateTag().putBoolean("Degassed", true);
                        degassed.setCount(held.getCount());
                        player.setItemInHand(hand, degassed);
                        player.displayClientMessage(Component.literal("[超声波清洗仪] 已完成超声助溶与溶剂脱气（已清除溶解氧）！").withStyle(ChatFormatting.GREEN), true);
                    } else {
                        player.displayClientMessage(Component.literal("[超声波清洗仪] 玻璃器皿已深度超声清洗洁净！").withStyle(ChatFormatting.AQUA), true);
                    }
                } else {
                    TestTubeItem.markMixed(held, true);
                    player.displayClientMessage(Component.literal("[超声波清洗仪] 试管内难溶物已超声分散并脱气！").withStyle(ChatFormatting.GREEN), true);
                }
                level.playSound(null, pos, SoundEvents.BUBBLE_COLUMN_BUBBLE_POP, SoundSource.BLOCKS, 0.7f, 1.5f);
                if (level instanceof ServerLevel sl) {
                    sl.sendParticles(ParticleTypes.SPLASH, pos.getX() + 0.5, pos.getY() + (state.getValue(ON_BENCH) ? 0.08 : 0.58),
                            pos.getZ() + 0.5, 10, 0.15, 0.05, 0.15, 0.02);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
