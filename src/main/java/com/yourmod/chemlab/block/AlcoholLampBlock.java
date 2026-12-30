package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.AlcoholLampBlockEntity;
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

/** 实验室玻璃酒精灯方块：外焰 185°C 温和加热，灯帽盖灭，支持乙醇补加 */
public class AlcoholLampBlock extends BaseEntityBlock {
    public static final BooleanProperty LIT = BooleanProperty.create("lit");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(4.5, 0.0, 4.5, 11.5, 8.5, 11.5);
    private static final VoxelShape SHAPE_LOW = Block.box(4.5, -8.0, 4.5, 11.5, 0.5, 11.5);

    public AlcoholLampBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LIT, false).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT, ON_BENCH);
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
        return new AlcoholLampBlockEntity(pos, state);
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(LIT)) return;
        double yOff = state.getValue(ON_BENCH) ? -0.5 : 0.0;
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.54 + yOff;
        double z = pos.getZ() + 0.5;
        level.addParticle(ParticleTypes.FLAME, x, y, z, 0.0, 0.006, 0.0);
        if (random.nextFloat() < 0.25f) {
            level.addParticle(ParticleTypes.SMOKE, x, y + 0.08, z, 0.0, 0.01, 0.0);
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player.getItemInHand(hand).getItem() instanceof com.yourmod.chemlab.item.LabToolItem) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof AlcoholLampBlockEntity lamp)) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture mix = ReagentBottleItem.readMixture(held);
                double etoh = mix.getMoles("CCO");
                if (etoh > 0.05) {
                    if (lamp.isLit()) {
                        player.displayClientMessage(Component.literal("[安全规范] 严禁向燃着的酒精灯添加乙醇！请先盖灯帽熄灭").withStyle(ChatFormatting.RED), true);
                        return InteractionResult.SUCCESS;
                    }
                    lamp.addEthanol(etoh);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(ModItems.REAGENT_BOTTLE.get());
                        if (!player.getInventory().add(empty)) player.drop(empty, false);
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.7f, 1.2f);
                    player.displayClientMessage(Component.literal(String.format("[酒精灯] 已加注乙醇，当前燃料 %.2f mol", lamp.getEthanolMoles()))
                            .withStyle(ChatFormatting.AQUA), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    boolean ok = lamp.toggleLit();
                    if (!ok) {
                        player.displayClientMessage(Component.literal("[酒精灯] 乙醇耗尽，请熄灭后手持乙醇试剂瓶补液").withStyle(ChatFormatting.YELLOW), true);
                    } else {
                        level.playSound(null, pos, lamp.isLit() ? SoundEvents.FLINTANDSTEEL_USE : SoundEvents.CANDLE_EXTINGUISH,
                                SoundSource.BLOCKS, 0.7f, 1.2f);
                        player.displayClientMessage(Component.literal(lamp.isLit()
                                ? "[酒精灯] 已点燃外焰 (185°C)，可配合铁架台温和加热"
                                : "[酒精灯] 已盖上灯帽熄灭").withStyle(lamp.isLit() ? ChatFormatting.GOLD : ChatFormatting.GRAY), true);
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
