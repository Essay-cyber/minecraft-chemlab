package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.DryIceAcetoneBathBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.DryIceItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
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
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 专用低温杜瓦丙酮-干冰浴锅 (-78°C)：
 * - 专用于正丁基锂 (n-BuLi)、叔丁基锂 (t-BuLi)、LDA、Swern 氧化等超低温有机合成
 * - 内置低温磁力搅拌底座（可在 -78°C 下同步驱动上方烧瓶磁子搅拌）
 * - 支持直接手持「丙酮试剂瓶」补注溶剂浴、手持「干冰 (固态 CO2)」投入颗粒深冷，或在控制台 UI 一键控温/补料
 */
public class DryIceAcetoneBathBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");

    private static final VoxelShape SHAPE = Block.box(1.2, 0.0, 1.2, 14.8, 9.2, 14.8);
    private static final VoxelShape SHAPE_LOW = Block.box(1.2, -8.0, 1.2, 14.8, 1.2, 14.8);

    public DryIceAcetoneBathBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(ACTIVE, true)
                .setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ACTIVE, ON_BENCH);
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
                .setValue(ACTIVE, true)
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN
                ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DryIceAcetoneBathBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : createTickerHelper(type, ModBlockEntities.DRY_ICE_ACETONE_BATH.get(),
                DryIceAcetoneBathBlockEntity::serverTick);
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(ACTIVE)) return;
        double y = pos.getY() + (state.getValue(ON_BENCH) ? 0.10 : 0.60);
        // 持续升华的浓密干冰-丙酮低温白色冷雾
        if (random.nextFloat() < 0.58f) {
            level.addParticle(ParticleTypes.CLOUD,
                    pos.getX() + 0.22 + random.nextDouble() * 0.56, y,
                    pos.getZ() + 0.22 + random.nextDouble() * 0.56,
                    (random.nextDouble() - 0.5) * 0.01, 0.012, (random.nextDouble() - 0.5) * 0.01);
        }
        if (random.nextFloat() < 0.35f) {
            level.addParticle(ParticleTypes.SNOWFLAKE,
                    pos.getX() + 0.25 + random.nextDouble() * 0.50, y + 0.04,
                    pos.getZ() + 0.25 + random.nextDouble() * 0.50,
                    0.0, 0.016, 0.0);
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof DryIceAcetoneBathBlockEntity bath)) return InteractionResult.PASS;

        ItemStack held = player.getItemInHand(hand);

        // 1. 手持干冰颗粒：直接投入补充干冰冷媒
        if (held.getItem() instanceof DryIceItem) {
            if (!level.isClientSide) {
                bath.addDryIceCharge(50);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                }
                level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.5f, 1.7f);
                if (level instanceof ServerLevel sl) {
                    double py = pos.getY() + (state.getValue(ON_BENCH) ? 0.12 : 0.62);
                    sl.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, py, pos.getZ() + 0.5,
                            10, 0.20, 0.06, 0.20, 0.02);
                }
                player.displayClientMessage(Component.literal(String.format(
                        "[丙酮-干冰浴锅] 已投入干冰！当前 %s | 干冰余量 %d%%",
                        bath.getEffectiveLabel(), bath.getDryIcePercent()))
                        .withStyle(ChatFormatting.AQUA), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // 2. 手持含丙酮 / 乙腈 / 乙醇的试剂瓶：补注冷浴传热溶剂并自动识别配方
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture mix = ReagentBottleItem.readMixture(held);
            DryIceAcetoneBathBlockEntity.BathRecipe detected = null;
            if (mix.getMoles("CC(C)=O") > 0.05 || mix.getMoles("CC(=O)C") > 0.05) {
                detected = DryIceAcetoneBathBlockEntity.BathRecipe.ACETONE_DRY_ICE;
            } else if (mix.getMoles("CC#N") > 0.05) {
                detected = DryIceAcetoneBathBlockEntity.BathRecipe.MECN_DRY_ICE;
            } else if (mix.getMoles("CCO") > 0.05) {
                detected = DryIceAcetoneBathBlockEntity.BathRecipe.ETHANOL_DRY_ICE;
            }
            if (detected != null) {
                if (!level.isClientSide) {
                    bath.addSolventCharge(detected, 50);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(held.getItem());
                        if (!player.getInventory().add(empty)) {
                            player.drop(empty, false);
                        }
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.65f, 1.2f);
                    player.displayClientMessage(Component.literal(String.format(
                            "[丙酮-干冰浴锅] 已补注 %s 传热溶剂（液位 %d%%，目标 %.0f°C）",
                            detected.getSolventNameZh(), bath.getSolventPercent(), detected.getTargetTempC()))
                            .withStyle(ChatFormatting.AQUA), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return InteractionResult.PASS;
        }

        // 3. 手持其他方块/物品直接放行（方便往浴锅上方放置圆底烧瓶/三颈烧瓶）
        if (!held.isEmpty()) return InteractionResult.PASS;

        // 4. 空手操作：潜行右键开关冷浴，普通右键打开低温浴控制台 UI
        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                bath.togglePower();
                level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 1.35f);
                player.displayClientMessage(Component.literal(bath.isHeatingActive()
                        ? "[丙酮-干冰浴锅] 深冷已开启：" + bath.getEffectiveLabel()
                        : "[丙酮-干冰浴锅] 已暂停深冷（恢复室温 25°C）")
                        .withStyle(bath.isHeatingActive() ? ChatFormatting.AQUA : ChatFormatting.GRAY), true);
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
                flask.setMagneticDrive(false, 0);
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
