package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.IceBathBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 实验室冰水浴 / 低温冷却浴槽方块：
 * - 支持 4 档冷浴：0°C 冰水浴 / -15°C 冰盐浴 / -78°C 干冰-丙酮浴 / -196°C 液氮深冷浴
 * - 上方放置烧瓶、三口瓶、锥形瓶或烧杯时自动嵌合浸入冷浴液中，稳定压低反应温度
 */
public class IceBathBlock extends BaseEntityBlock {
    /** 0=空槽, 1=冰水(0°C), 2=冰盐(-15°C), 3=干冰丙酮(-78°C), 4=液氮(-196°C) */
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, 4);
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(1.5, 0.0, 1.5, 14.5, 9.0, 14.5);
    private static final VoxelShape SHAPE_LOW = Block.box(1.5, -8.0, 1.5, 14.5, 1.0, 14.5);

    public IceBathBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(MODE, 1).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MODE, ON_BENCH);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(MODE, 1)
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new IceBathBlockEntity(pos, state);
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        int m = state.getValue(MODE);
        if (m < 3) return; // 干冰-丙酮(-78°C) 和 液氮(-196°C) 散发低温冷雾
        if (random.nextFloat() < (m == 4 ? 0.55f : 0.30f)) {
            double y = pos.getY() + (state.getValue(ON_BENCH) ? 0.08 : 0.58);
            level.addParticle(m == 4 ? ParticleTypes.CLOUD : ParticleTypes.SNOWFLAKE,
                    pos.getX() + 0.25 + random.nextDouble() * 0.5, y,
                    pos.getZ() + 0.25 + random.nextDouble() * 0.5,
                    0.0, 0.012, 0.0);
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof IceBathBlockEntity bath)) return InteractionResult.PASS;

        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                bath.toggleActive();
                level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal(bath.isActive()
                        ? "[低温冷却浴] 已装填冷媒：" + bath.getMode().getLabel()
                        : "[低温冷却浴] 已清空冷媒（恢复室温 25°C）")
                        .withStyle(bath.isActive() ? ChatFormatting.AQUA : ChatFormatting.GRAY), true);
            } else if (player instanceof ServerPlayer sp) {
                LabInstrumentMenu.open(sp, pos);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos.above()) instanceof ReactionFlaskBlockEntity flask) {
                flask.setHeaterTargetTempK(Mixture.ROOM_TEMP_K);
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
