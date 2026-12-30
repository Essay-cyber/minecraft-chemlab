package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.SublimationApparatusBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModItems;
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
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 升华提纯装置方块：提纯樟脑、萘、苯甲酸、碘、咖啡因等易升华固体 */
public class SublimationApparatusBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    private static final VoxelShape SHAPE = Block.box(3.5, 0.0, 3.5, 12.5, 13.0, 12.5);
    private static final VoxelShape SHAPE_LOW = Block.box(3.5, -8.0, 3.5, 12.5, 5.0, 12.5);

    public SublimationApparatusBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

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

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SublimationApparatusBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.SUBLIMATION_APPARATUS.get(), SublimationApparatusBlockEntity::serverTick);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof com.yourmod.chemlab.item.LabToolItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof SublimationApparatusBlockEntity sub)) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture bottleMix = ReagentBottleItem.readMixture(held);
                if (!bottleMix.isEmpty()) {
                    sub.addCrudeSample(bottleMix);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(ModItems.REAGENT_BOTTLE.get());
                        if (!player.getInventory().add(empty)) player.drop(empty, false);
                    }
                    level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(Component.literal("[升华装置] 已装入粗品，开启下方热源 (>=75°C) 在冷指析出纯品结晶").withStyle(ChatFormatting.AQUA), true);
                } else if (!sub.getSublimateCrystals().isEmpty()) {
                    Mixture crystals = sub.scrapeCrystals();
                    ItemStack filled = ReagentBottleItem.createFromMixture(crystals);
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    if (!player.getInventory().add(filled)) player.drop(filled, false);
                    level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.8f, 1.4f);
                    player.displayClientMessage(Component.literal(String.format("[升华装置] 已收取高纯升华结晶 %.2f mol！", crystals.getTotalMoles()))
                            .withStyle(ChatFormatting.GREEN), true);
                } else {
                    player.displayClientMessage(Component.literal("[升华装置] 冷指上尚无升华结晶").withStyle(ChatFormatting.YELLOW), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown() && !sub.getCrudeMix().isEmpty()) {
                    sub.clearResidue();
                    player.displayClientMessage(Component.literal("[升华装置] 已倾倒底部不挥发残渣").withStyle(ChatFormatting.GRAY), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
