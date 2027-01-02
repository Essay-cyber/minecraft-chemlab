package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ReceivingFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity.SideAttachment;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.item.CatalystPacketItem;
import com.yourmod.chemlab.item.CondenserItem;
import com.yourmod.chemlab.item.DroppingFunnelItem;
import com.yourmod.chemlab.item.GlassStopperItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.item.StirBarItem;
import com.yourmod.chemlab.item.StirBarRetrieverItem;
import com.yourmod.chemlab.item.ThickRubberTubingItem;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 三颈圆底烧瓶方块（旗舰多口有机合成反应器）：
 * - 放在电热套上自动嵌合入加热碗，放桌面上自带软木垫圈
 * - 左口装恒压滴液漏斗/玻璃塞，中口装直形/球形/蛇形冷凝管/蒸馏头/玻璃塞，右口装玻璃塞或接真空泵
 * - 潜行 + 非空试剂瓶右键：直接加料到恒压滴液漏斗储液腔
 */
public class ThreeNeckFlaskBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<FlaskMount> MOUNT = EnumProperty.create("mount", FlaskMount.class);
    public static final EnumProperty<CondenserType> CONDENSER = EnumProperty.create("condenser", CondenserType.class);

    private static final VoxelShape SHAPE_BENCH = Block.box(2.5, 0.0, 2.5, 13.5, 15.0, 13.5);
    private static final VoxelShape SHAPE_BENCH_COND = Block.box(2.5, 0.0, 2.5, 13.5, 16.0, 13.5);
    private static final VoxelShape SHAPE_LOW_BENCH = Block.box(2.5, -8.0, 2.5, 13.5, 7.0, 13.5);
    private static final VoxelShape SHAPE_LOW_BENCH_COND = Block.box(2.5, -8.0, 2.5, 13.5, 15.0, 13.5);
    private static final VoxelShape SHAPE_SEATED = Block.box(2.5, 0.0, 2.5, 13.5, 6.5, 13.5);
    private static final VoxelShape SHAPE_SEATED_COND = Block.box(2.5, 0.0, 2.5, 13.5, 15.5, 13.5);
    private static final VoxelShape SHAPE_LOW_SEATED = Block.box(2.5, -8.0, 2.5, 13.5, 0.5, 13.5);
    private static final VoxelShape SHAPE_LOW_SEATED_COND = Block.box(2.5, -8.0, 2.5, 13.5, 15.0, 13.5);

    public ThreeNeckFlaskBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(MOUNT, FlaskMount.BENCH)
                .setValue(CONDENSER, CondenserType.NONE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, MOUNT, CONDENSER);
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
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        FlaskMount mount = state.getValue(MOUNT);
        boolean hasCond = state.getValue(CONDENSER).isPresent();
        return switch (mount) {
            case LOW_MANTLE -> hasCond ? SHAPE_LOW_SEATED_COND : SHAPE_LOW_SEATED;
            case MANTLE -> hasCond ? SHAPE_SEATED_COND : SHAPE_SEATED;
            case LOW_BENCH -> hasCond ? SHAPE_LOW_BENCH_COND : SHAPE_LOW_BENCH;
            case BENCH -> hasCond ? SHAPE_BENCH_COND : SHAPE_BENCH;
        };
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        FlaskMount mount = FlaskMount.detectForFlask(ctx.getLevel().getBlockState(ctx.getClickedPos().below()));
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(MOUNT, mount)
                .setValue(CONDENSER, CondenserType.NONE);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (dir == Direction.DOWN) {
            FlaskMount mount = FlaskMount.detectForFlask(neighborState);
            if (state.getValue(MOUNT) != mount) {
                return state.setValue(MOUNT, mount);
            }
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ThreeNeckFlaskBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.THREE_NECK_FLASK.get(), ReactionFlaskBlockEntity::serverTick);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        super.onPlace(state, level, pos, oldState, isMoving);
        if (!level.isClientSide) {
            syncBelowHeater(level, pos);
            if (level.getBlockEntity(pos) instanceof ThreeNeckFlaskBlockEntity flask && flask.getCondenserType().isDistillationType()) {
                for (int dist = 1; dist <= 2; dist++) {
                    for (int dy : new int[]{0, -1, 1}) {
                        for (Direction dir : Direction.Plane.HORIZONTAL) {
                            BlockEntity nb = level.getBlockEntity(pos.relative(dir, dist).above(dy));
                            if (nb instanceof ReceivingFlaskBlockEntity rf) rf.refreshLinkedSource();
                            else if (nb instanceof PigReceiverBlockEntity pig) pig.refreshLinkedSource();
                        }
                    }
                }
            }
        }
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (!level.isClientSide && fromPos.equals(pos.below())) {
            syncBelowHeater(level, pos);
        }
    }

    private void syncBelowHeater(Level level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof ThreeNeckFlaskBlockEntity flask)) return;
        if (level.getBlockEntity(pos.below()) instanceof ILabHeatSource heater) {
            flask.setHeaterTargetTempK(heater.getEffectiveTargetTempK());
            flask.setMagneticDrive(heater.isMagneticStirringActive(), heater.getMagneticStirRpm());
        } else if (level.getBlockState(pos.below()).getBlock() instanceof LabStandBlock
                && level.getBlockEntity(pos.below(2)) instanceof ILabHeatSource lampHeater) {
            flask.setHeaterTargetTempK(lampHeater.getEffectiveTargetTempK());
            flask.setMagneticDrive(false, 0);
        } else {
            flask.setHeaterTargetTempK(Mixture.ROOM_TEMP_K);
            flask.setMagneticDrive(false, 0);
        }
    }

    @Override
    public void attack(BlockState state, Level level, BlockPos pos, Player player) {
        super.attack(state, level, pos, player);
        if (!level.isClientSide && !player.isShiftKeyDown()
                && level.getBlockEntity(pos) instanceof ThreeNeckFlaskBlockEntity flask
                && level instanceof net.minecraft.server.level.ServerLevel sl) {
            EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(flask.getMixture(), flask.isEffectivelySealed());
            if (hazard.isHazardous() && hazard.shockSensitive() && hazard.isDryOrConcentrated()) {
                flask.clearFlask();
                EnergeticHazardHelper.triggerExplosion(sl, pos, hazard, "外力敲击撞击干燥敏感物", true);
            }
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        // 手持管路、实验室手持工具（玻璃棒/移液枪/温度计/洗瓶/药匙/注射器等）、试管或 TLC 薄层板时放行给对应物品处理
        net.minecraft.world.item.Item heldItem = player.getItemInHand(hand).getItem();
        if (heldItem instanceof RubberTubingItem
                || heldItem instanceof ThickRubberTubingItem
                || heldItem instanceof com.yourmod.chemlab.item.LabToolItem
                || heldItem instanceof com.yourmod.chemlab.item.TestTubeItem
                || heldItem instanceof com.yourmod.chemlab.item.TlcPlateItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof ThreeNeckFlaskBlockEntity flask)) {
            return InteractionResult.PASS;
        }

        ItemStack held = player.getItemInHand(hand);

        // 1. 磁子回收棒：吸出搅拌子
        if (held.getItem() instanceof StirBarRetrieverItem) {
            StirBarShape retrieved = flask.removeStirBar();
            if (!retrieved.isPresent()) {
                player.displayClientMessage(Component.literal("[回收棒] 三颈烧瓶内没有磁力搅拌子").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            giveOrDrop(player, retrieved.toItemStack());
            level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.8f, 1.3f);
            player.displayClientMessage(Component.literal("[回收棒] 已吸出 " + retrieved.getNameZh()).withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }

        // 2. 恒压滴液漏斗：装配到左口
        if (held.getItem() instanceof DroppingFunnelItem) {
            if (flask.hasDroppingFunnel()) {
                player.displayClientMessage(Component.literal("[三颈烧瓶] 左口已装配恒压滴液漏斗").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            SideAttachment prev = flask.setLeftAttachment(SideAttachment.DROPPING_FUNNEL);
            if (!player.getAbilities().instabuild) held.shrink(1);
            if (prev.isPresent()) giveOrDrop(player, prev.toItemStack());
            level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.7f, 1.2f);
            player.displayClientMessage(Component.literal("[三颈烧瓶] 左口已装配恒压滴液漏斗（潜行+试剂瓶右键加料）").withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }

        // 3. 磨口玻璃塞：依次塞住空闲侧口/中口（右口 -> 左口 -> 中口）
        if (held.getItem() instanceof GlassStopperItem) {
            if (!flask.getRightAttachment().isPresent()) {
                flask.setRightAttachment(SideAttachment.STOPPER);
                if (!player.getAbilities().instabuild) held.shrink(1);
                level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal("[三颈烧瓶] 已用玻璃塞密封右口").withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            } else if (!flask.getLeftAttachment().isPresent()) {
                flask.setLeftAttachment(SideAttachment.STOPPER);
                if (!player.getAbilities().instabuild) held.shrink(1);
                level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal("[三颈烧瓶] 已用玻璃塞密封左口").withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            } else if (!flask.hasCondenser()) {
                flask.installCondenser(CondenserType.STOPPER);
                if (!player.getAbilities().instabuild) held.shrink(1);
                level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal("[三颈烧瓶] 已用玻璃塞密封中口（全口密封）").withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            }
            player.displayClientMessage(Component.literal("[三颈烧瓶] 三个磨口均已装配，无需再塞").withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }

        // 4. 冷凝管或蒸馏头：装配到中口、与已装蒸馏头/分水器串接组合，或再次手持同款右键顺时针旋转 90° 朝向
        if (held.getItem() instanceof CondenserItem ci) {
            CondenserType incoming = ci.getCondenserType();
            if (flask.getCondenserType() == incoming || flask.getSecondaryCondenser() == incoming) {
                Direction nextFacing = state.getValue(FACING).getClockWise();
                level.setBlock(pos, state.setValue(FACING, nextFacing), Block.UPDATE_ALL);
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.5f, 1.35f);
                Direction outletDir = nextFacing.getCounterClockWise();
                player.displayClientMessage(
                        Component.literal("[三颈烧瓶] 已旋转 " + flask.getCombinedCondenserName() + " 朝向（右口/支臂朝向：" + ReactionFlaskBlock.directionNameZh(outletDir) + "）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                return InteractionResult.CONSUME;
            }
            ReactionFlaskBlockEntity.CondenserInstallResult res = flask.installOrCombineCondenser(incoming);
            if (incoming.isDistillationType() || flask.getCondenserType().isDistillationType()) {
                Direction aligned = ReactionFlaskBlock.findReceiverAlignedFacing(level, pos);
                if (aligned != null) {
                    BlockState cur = level.getBlockState(pos);
                    if (cur.hasProperty(FACING) && cur.getValue(FACING) != aligned) {
                        level.setBlock(pos, cur.setValue(FACING, aligned), Block.UPDATE_ALL);
                    }
                }
            }
            if (!player.getAbilities().instabuild) held.shrink(1);
            if (res.replacedPrimary().isPresent()) giveOrDrop(player, res.replacedPrimary().toItemStack());
            if (res.replacedSecondary().isPresent()) giveOrDrop(player, res.replacedSecondary().toItemStack());
            level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.7f, 1.2f);
            if (res.attachedSecondary() || res.upgradedCombination()) {
                player.displayClientMessage(
                        Component.literal("[三颈烧瓶] 中口已串联组合：" + flask.getCombinedCondenserName())
                                .withStyle(ChatFormatting.GREEN),
                        true
                );
            } else {
                player.displayClientMessage(
                        Component.literal("[三颈烧瓶] 中口已装配 " + incoming.getNameZh() + "（" + incoming.getRoleBadge() + "）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
            }
            return InteractionResult.CONSUME;
        }

        // 5. 磁力搅拌子
        if (held.getItem() instanceof StirBarItem stirBarItem) {
            StirBarShape incoming = stirBarItem.getShape();
            if (flask.getStirBarShape() == incoming) {
                player.displayClientMessage(Component.literal("[三颈烧瓶] 瓶内已装有 " + incoming.getNameZh()).withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            StirBarShape prev = flask.insertStirBar(incoming);
            if (!player.getAbilities().instabuild) held.shrink(1);
            if (prev.isPresent()) giveOrDrop(player, prev.toItemStack());
            player.displayClientMessage(Component.literal("[三颈烧瓶] 已放入 " + incoming.getNameZh()).withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }

        // 6. 催化剂包
        if (held.getItem() instanceof CatalystPacketItem) {
            String catId = CatalystPacketItem.getCatalystId(held);
            if (catId != null && !catId.isBlank()) {
                flask.addCatalyst(catId);
                if (!player.getAbilities().instabuild) held.shrink(1);
                player.displayClientMessage(Component.literal("已加入催化剂: " + catId).withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            }
        }

        // 7. 试剂瓶：普通倒入主瓶 / 潜行+非空倒入恒压滴液漏斗 / 空瓶收馏分或取样
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bottleMix = ReagentBottleItem.readMixture(held);
            if (!bottleMix.isEmpty()) {
                if (player.isShiftKeyDown() && flask.hasDroppingFunnel()) {
                    flask.pourIntoDropper(bottleMix);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        giveOrDrop(player, new ItemStack(held.getItem()));
                    }
                    player.displayClientMessage(Component.literal("[恒压滴液漏斗] 已加入待滴加试剂").withStyle(ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
                flask.pourIn(bottleMix);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    giveOrDrop(player, new ItemStack(held.getItem()));
                }
                player.displayClientMessage(Component.literal("已将试剂倒入三颈烧瓶").withStyle(ChatFormatting.GREEN), true);
                return InteractionResult.CONSUME;
            } else {
                if (!player.isShiftKeyDown() && flask.hasDistillate()) {
                    Mixture dist = flask.takeDistillate();
                    double totalMol = dist.getTotalMoles();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(dist));
                    player.displayClientMessage(
                            Component.literal(String.format("[蒸馏收集] 已装瓶取出馏分 (%.2f mol)", totalMol))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                }
                if (player.isShiftKeyDown() && !flask.getMixture().isEmpty()) {
                    Mixture sample = flask.extractPourableNonGas(0.5);
                    var unstableRep = ReagentBottleItem.sanitizeForBottle(sample);
                    boolean hadGas = ReagentBottleItem.stripStrictPureGases(sample);
                    if (sample.isEmpty()) {
                        String emptyMsg = unstableRep.decomposedAny()
                                ? "⚠ " + unstableRep.shortMessageZh() + "（分解气体已逸散，无法取样装瓶）"
                                : "容器内仅有气态组分，请用导气胶管连接空钢瓶收集气体";
                        player.displayClientMessage(Component.literal(emptyMsg).withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.CONSUME;
                    }
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(sample));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.15f);
                    String extraNote = unstableRep.decomposedAny()
                            ? " | ⚠ " + unstableRep.shortMessageZh()
                            : (hadGas ? "（纯气体已逸散）" : "");
                    player.displayClientMessage(Component.literal(
                            String.format("已从三颈烧瓶抽取 50%% 样品 (%.2f mol)%s", sample.getTotalMoles(), extraNote)
                    ).withStyle(unstableRep.decomposedAny() ? ChatFormatting.GOLD : ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
                if (!player.isShiftKeyDown() && !flask.getMixture().isEmpty()) {
                    Mixture all = flask.extractPourableNonGas(1.0);
                    var unstableRep = ReagentBottleItem.sanitizeForBottle(all);
                    boolean hadGas = ReagentBottleItem.stripStrictPureGases(all);
                    if (all.isEmpty()) {
                        String emptyMsg = unstableRep.decomposedAny()
                                ? "⚠ " + unstableRep.shortMessageZh() + "（分解气体已逸散）"
                                : "容器内仅有气态组分，请用导气胶管连接空钢瓶收集气体";
                        player.displayClientMessage(Component.literal(emptyMsg).withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.CONSUME;
                    }
                    double totalMol = all.getTotalMoles();
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(all));
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.8f, 1.1f);
                    String extraNote = unstableRep.decomposedAny()
                            ? " | ⚠ " + unstableRep.shortMessageZh()
                            : (hadGas ? "；纯气体已逸散" : "");
                    player.displayClientMessage(Component.literal(
                            String.format("已将三颈烧瓶内全部混合产物装瓶 (%.2f mol%s)", totalMol, extraNote)
                    ).withStyle(unstableRep.decomposedAny() ? ChatFormatting.GOLD : ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
                player.displayClientMessage(Component.literal("三颈烧瓶是空的，暂无可装瓶产物").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
        }

        // 8. 空手潜行右键：按顺序拆下一个磨口配件
        if (held.isEmpty() && player.isShiftKeyDown()) {
            if (flask.hasCondenser()) {
                CondenserType removed = flask.removeCondenser();
                giveOrDrop(player, removed.toItemStack());
                player.displayClientMessage(Component.literal("[三颈烧瓶] 已拆下中口 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            if (flask.getLeftAttachment().isPresent()) {
                SideAttachment removed = flask.setLeftAttachment(SideAttachment.NONE);
                giveOrDrop(player, removed.toItemStack());
                player.displayClientMessage(Component.literal("[三颈烧瓶] 已拆下左口 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            if (flask.getRightAttachment().isPresent()) {
                SideAttachment removed = flask.setRightAttachment(SideAttachment.NONE);
                giveOrDrop(player, removed.toItemStack());
                player.displayClientMessage(Component.literal("[三颈烧瓶] 已拆下右口 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            return InteractionResult.CONSUME;
        }

        // 9. 打开三颈烧瓶多口调试控制台
        if (player instanceof ServerPlayer serverPlayer) {
            NetworkHooks.openScreen(serverPlayer, flask, pos);
        }
        return InteractionResult.CONSUME;
    }

    private static void giveOrDrop(Player player, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof ThreeNeckFlaskBlockEntity flask) {
                dropIfPresent(level, pos, flask.getStirBarShape().toItemStack());
                dropIfPresent(level, pos, flask.getCondenserType().toItemStack());
                dropIfPresent(level, pos, flask.getSecondaryCondenser().toItemStack());
                dropIfPresent(level, pos, flask.getLeftAttachment().toItemStack());
                dropIfPresent(level, pos, flask.getRightAttachment().toItemStack());
                int tubes = flask.disconnectAllTubing();
                if (tubes > 0) {
                    dropIfPresent(level, pos, new ItemStack(ModItems.RUBBER_TUBING.get(), tubes));
                }
                int gasTubes = flask.disconnectGasTubing();
                if (gasTubes > 0) {
                    dropIfPresent(level, pos, new ItemStack(ModItems.THICK_RUBBER_TUBING.get(), gasTubes));
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    private static void dropIfPresent(Level level, BlockPos pos, ItemStack stack) {
        if (!stack.isEmpty()) {
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
        }
    }
}
