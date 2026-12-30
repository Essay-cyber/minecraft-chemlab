package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.MortarPestleBlockEntity;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModItems;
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
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 陶瓷研钵与研杵方块：研磨固体晶体至细腻粉末 */
public class MortarPestleBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    private static final VoxelShape SHAPE = Block.box(4.0, 0.0, 4.0, 12.0, 6.5, 12.0);
    private static final VoxelShape SHAPE_LOW = Block.box(4.0, -8.0, 4.0, 12.0, -1.5, 12.0);

    public MortarPestleBlock(Properties properties) {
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
        return new MortarPestleBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof com.yourmod.chemlab.item.LabToolItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof MortarPestleBlockEntity mortar)) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture bottleMix = ReagentBottleItem.readMixture(held);
                if (!bottleMix.isEmpty()) {
                    mortar.addMixture(bottleMix);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(ModItems.REAGENT_BOTTLE.get());
                        if (!player.getInventory().add(empty)) player.drop(empty, false);
                    }
                    level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.7f, 1.2f);
                    player.displayClientMessage(Component.literal("[研钵] 已倒入样品，空手连续右键即可研磨成细粉").withStyle(ChatFormatting.AQUA), true);
                } else if (!mortar.getContents().isEmpty()) {
                    boolean fine = mortar.isFinePowder();
                    Mixture out = mortar.takeAll();
                    ItemStack filled = ReagentBottleItem.createFromMixture(out);
                    if (fine) filled.getOrCreateTag().putBoolean("GroundPowder", true);
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    if (!player.getInventory().add(filled)) player.drop(filled, false);
                    level.playSound(null, pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(Component.literal(fine ? "[研钵] 已装瓶取出研磨细粉！" : "[研钵] 已取出未研细样品")
                            .withStyle(fine ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown() && !mortar.getContents().isEmpty()) {
                    EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(mortar.getContents(), false);
                    if (hazard.isHazardous() && hazard.shockSensitive() && level instanceof ServerLevel sl) {
                        mortar.takeAll();
                        EnergeticHazardHelper.triggerExplosion(sl, pos, hazard, "研钵剧烈摩擦与撞击研磨", true);
                        return InteractionResult.CONSUME;
                    }
                    if (mortar.grindStep()) {
                        level.playSound(null, pos, SoundEvents.GRINDSTONE_USE, SoundSource.BLOCKS, 0.55f, 1.35f);
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5, 4, 0.08, 0.04, 0.08, 0.01);
                        }
                        player.displayClientMessage(Component.literal(
                                mortar.isFinePowder()
                                        ? "[研钵] 研磨完成 (3/3)！样品已成均匀细粉，手持空试剂瓶或药匙取出"
                                        : String.format("[研钵] 正在轻研慢压 (%d/3)...", mortar.getGrindProgress()))
                                .withStyle(mortar.isFinePowder() ? ChatFormatting.GREEN : ChatFormatting.GOLD), true);
                    } else {
                        player.displayClientMessage(Component.literal("[研钵] 已研细，请手持空试剂瓶或刮刀取出").withStyle(ChatFormatting.GREEN), true);
                    }
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
