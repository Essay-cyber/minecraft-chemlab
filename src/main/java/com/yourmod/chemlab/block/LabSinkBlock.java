package com.yourmod.chemlab.block;

import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.RubberTubingItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 实验室防腐蚀水槽（带 3D 鹅颈纯水龙头）：
 * - 空试剂瓶右键：直接接取 2.0 mol 去离子水 (O)，供分液萃取洗涤使用
 * - 非空试剂瓶潜行右键：彻底冲洗并清空为空试剂瓶
 */
public class LabSinkBlock extends Block {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final VoxelShape SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 8.0, 16.0);

    public LabSinkBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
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
        if (player.getItemInHand(hand).getItem() instanceof BlockItem
                || player.getItemInHand(hand).getItem() instanceof RubberTubingItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture mix = ReagentBottleItem.readMixture(held);
            if (mix.isEmpty()) {
                // 空瓶接取 2.0 mol 去离子水
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                }
                ItemStack waterBottle = ReagentBottleItem.createWithSpecies(Mixture.WATER_SMILES, 2.0, "水");
                if (!player.getInventory().add(waterBottle)) {
                    player.drop(waterBottle, false);
                }
                level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.8f, 1.1f);
                player.displayClientMessage(Component.literal("[实验水槽] 已接取 2.0 mol 去离子水 (H2O)").withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            } else if (player.isShiftKeyDown()) {
                // 潜行冲洗清空废液瓶
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    ItemStack empty = new ItemStack(held.getItem());
                    if (!player.getInventory().add(empty)) {
                        player.drop(empty, false);
                    }
                }
                level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal("[实验水槽] 已冲洗并清空试剂瓶").withStyle(ChatFormatting.GREEN), true);
                return InteractionResult.CONSUME;
            }
        }

        player.displayClientMessage(
                Component.literal("[实验水槽] 空试剂瓶右键接水 | 潜行+废液瓶右键清洗清空").withStyle(ChatFormatting.GRAY),
                true
        );
        return InteractionResult.CONSUME;
    }
}
