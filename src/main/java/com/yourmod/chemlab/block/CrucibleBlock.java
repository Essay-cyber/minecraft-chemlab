package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.CrucibleBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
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
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 耐高温陶瓷坩埚方块（耐 1200°C 高温灼烧，搭配马弗炉、坩埚钳与干燥器使用） */
public class CrucibleBlock extends BaseEntityBlock {
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    private static final VoxelShape SHAPE = Block.box(4.5, 0.0, 4.5, 11.5, 6.0, 11.5);
    private static final VoxelShape SHAPE_LOW = Block.box(4.5, -8.0, 4.5, 11.5, -2.0, 11.5);

    public CrucibleBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ON_BENCH);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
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
        return new CrucibleBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof com.yourmod.chemlab.item.LabToolItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof CrucibleBlockEntity cruc)) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture bottleMix = ReagentBottleItem.readMixture(held);
                if (!bottleMix.isEmpty()) {
                    cruc.addMixture(bottleMix);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(ModItems.REAGENT_BOTTLE.get());
                        if (!player.getInventory().add(empty)) player.drop(empty, false);
                    }
                    level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(Component.literal("[陶瓷坩埚] 已装样，可用坩埚钳夹起送入马弗炉灼烧").withStyle(ChatFormatting.AQUA), true);
                } else if (!cruc.getContents().isEmpty()) {
                    if (cruc.isHot()) {
                        player.displayClientMessage(Component.literal(String.format("[陶瓷坩埚] 当前余温 %.0f°C 过烫！请先用坩埚钳移入干燥器冷却", cruc.getTemperatureC()))
                                .withStyle(ChatFormatting.RED), true);
                        return InteractionResult.SUCCESS;
                    }
                    Mixture out = cruc.takeAll();
                    ItemStack filled = ReagentBottleItem.createFromMixture(out);
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    if (!player.getInventory().add(filled)) player.drop(filled, false);
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.2f);
                    player.displayClientMessage(Component.literal("[陶瓷坩埚] 已取出灼烧/干燥后样品").withStyle(ChatFormatting.GREEN), true);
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
}
