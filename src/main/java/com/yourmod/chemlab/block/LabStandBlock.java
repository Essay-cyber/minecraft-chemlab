package com.yourmod.chemlab.block;

import com.yourmod.chemlab.core.model.FlaskMount;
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

import javax.annotation.Nullable;

/**
 * 实验室铁架台 · 铁圈 · 烧瓶夹方块：
 * - 铸铁配重底座 + 不锈钢立杆 + 铁圈 + 十字夹
 * - Shift+空手右键可在 3 个高度档位间调节铁圈位置
 * - 支持在其下方放酒精灯，上方放烧杯/锥形瓶/烧瓶悬空加热
 */
public class LabStandBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    public static final IntegerProperty RING_HEIGHT = IntegerProperty.create("ring_height", 0, 2);

    private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 16.0, 14.0);
    private static final VoxelShape SHAPE_LOW = Block.box(2.0, -8.0, 2.0, 14.0, 8.0, 14.0);

    public LabStandBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ON_BENCH, false)
                .setValue(RING_HEIGHT, 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH, RING_HEIGHT);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        boolean onBench = FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below()));
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, onBench)
                .setValue(RING_HEIGHT, 1);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (dir == Direction.DOWN) {
            return state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState));
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    int next = (state.getValue(RING_HEIGHT) + 1) % 3;
                    level.setBlock(pos, state.setValue(RING_HEIGHT, next), Block.UPDATE_ALL);
                    level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.5f, 1.3f);
                    String[] labels = {"低位（水浴/烧杯）", "中位（标准烧瓶夹持）", "高位（酒精灯加热高度）"};
                    player.displayClientMessage(Component.literal("[铁架台] 铁圈与烧瓶夹调至：" + labels[next])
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
