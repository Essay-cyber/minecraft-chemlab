package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ReceivingFlaskBlockEntity;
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
 * 圆底反应烧瓶方块：
 * - 放在电热套上时自动嵌合入加热碗，放在桌面上时自带软木垫圈
 * - 支持装配 3 种磨口玻璃冷凝管（直形蒸馏 / 球形回流 / 蛇形深冷）
 * - 支持放入 5 种 PTFE 磁力搅拌子，并用磁子回收棒隔空吸出
 * - 手持空试剂瓶右键：若有直形冷凝管收集的馏分则优先装瓶提取；潜行右键从主瓶取样 50%
 */
public class ReactionFlaskBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<FlaskMount> MOUNT = EnumProperty.create("mount", FlaskMount.class);
    public static final EnumProperty<CondenserType> CONDENSER = EnumProperty.create("condenser", CondenserType.class);

    private static final VoxelShape SHAPE_BENCH = Block.box(3.0, 0.0, 3.0, 13.0, 15.0, 13.0);
    private static final VoxelShape SHAPE_BENCH_CONDENSER = Block.box(3.0, 0.0, 3.0, 13.0, 16.0, 13.0);
    private static final VoxelShape SHAPE_LOW_BENCH = Block.box(3.0, -8.0, 3.0, 13.0, 7.0, 13.0);
    private static final VoxelShape SHAPE_LOW_BENCH_COND = Block.box(3.0, -8.0, 3.0, 13.0, 15.0, 13.0);
    private static final VoxelShape SHAPE_SEATED = Block.box(3.0, 0.0, 3.0, 13.0, 6.0, 13.0);
    private static final VoxelShape SHAPE_SEATED_CONDENSER = Block.box(3.0, 0.0, 3.0, 13.0, 15.0, 13.0);
    private static final VoxelShape SHAPE_LOW_SEATED = Block.box(3.0, -8.0, 3.0, 13.0, 0.5, 13.0);
    private static final VoxelShape SHAPE_LOW_SEATED_COND = Block.box(3.0, -8.0, 3.0, 13.0, 14.5, 13.0);

    public ReactionFlaskBlock(Properties properties) {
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
            case MANTLE -> hasCond ? SHAPE_SEATED_CONDENSER : SHAPE_SEATED;
            case LOW_BENCH -> hasCond ? SHAPE_LOW_BENCH_COND : SHAPE_LOW_BENCH;
            case BENCH -> hasCond ? SHAPE_BENCH_CONDENSER : SHAPE_BENCH;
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

    /** 若相邻 1~2 格放置了蒸馏接收瓶或猪头接收器，返回应设置的烧瓶 FACING 使蒸馏支臂 (+X) 正对接收器 */
    @Nullable
    public static Direction findReceiverAlignedFacing(Level level, BlockPos pos) {
        for (int dist = 1; dist <= 2; dist++) {
            for (int dy : new int[]{0, -1, 1}) {
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockEntity nb = level.getBlockEntity(pos.relative(dir, dist).above(dy));
                    if (nb instanceof PigReceiverBlockEntity || nb instanceof ReceivingFlaskBlockEntity) {
                        return dir.getClockWise();
                    }
                }
            }
        }
        return null;
    }

    public static String directionNameZh(Direction dir) {
        return switch (dir) {
            case NORTH -> "北";
            case SOUTH -> "南";
            case EAST -> "东";
            case WEST -> "西";
            default -> dir.getName();
        };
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
        return new ReactionFlaskBlockEntity(ModBlockEntities.REACTION_FLASK.get(), pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.REACTION_FLASK.get(), ReactionFlaskBlockEntity::serverTick);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        super.onPlace(state, level, pos, oldState, isMoving);
        if (!level.isClientSide) {
            syncBelowHeater(level, pos);
            if (level.getBlockEntity(pos) instanceof ReactionFlaskBlockEntity flask && flask.getCondenserType().isDistillationType()) {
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

    protected void syncBelowHeater(Level level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof ReactionFlaskBlockEntity flask)) return;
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
                && level.getBlockEntity(pos) instanceof ReactionFlaskBlockEntity flask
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
        // 手持管路、实验室手持工具（玻璃棒/移液枪/温度计/洗瓶/药匙/注射器等）、试管或 TLC 薄层板时放行给物品处理
        net.minecraft.world.item.Item heldItem = player.getItemInHand(hand).getItem();
        if (heldItem instanceof RubberTubingItem
                || heldItem instanceof ThickRubberTubingItem
                || heldItem instanceof com.yourmod.chemlab.item.LabToolItem
                || heldItem instanceof com.yourmod.chemlab.item.TestTubeItem
                || heldItem instanceof com.yourmod.chemlab.item.TlcPlateItem) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!(level.getBlockEntity(pos) instanceof ReactionFlaskBlockEntity flask)) {
            return InteractionResult.PASS;
        }

        ItemStack held = player.getItemInHand(hand);

        // 1. 手持磁子回收棒：隔空磁吸取出瓶底搅拌子
        if (held.getItem() instanceof StirBarRetrieverItem) {
            StirBarShape retrieved = flask.removeStirBar();
            if (!retrieved.isPresent()) {
                player.displayClientMessage(Component.literal("[回收棒] 烧瓶内没有磁力搅拌子").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            ItemStack barStack = retrieved.toItemStack();
            if (!barStack.isEmpty() && !player.getInventory().add(barStack)) {
                player.drop(barStack, false);
            }
            level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.8f, 1.3f);
            player.displayClientMessage(
                    Component.literal("[回收棒] 已从烧瓶吸出 " + retrieved.getNameZh()).withStyle(ChatFormatting.AQUA),
                    true
            );
            return InteractionResult.CONSUME;
        }

        // 2. 手持玻璃冷凝管 / 蒸馏头 / 恒压滴液漏斗 / 玻璃塞：装配、串接组合、替换或再次右键旋转朝向
        if (held.getItem() instanceof CondenserItem
                || held.getItem() instanceof GlassStopperItem
                || held.getItem() instanceof DroppingFunnelItem) {
            CondenserType incoming = (held.getItem() instanceof CondenserItem ci)
                    ? ci.getCondenserType()
                    : (held.getItem() instanceof DroppingFunnelItem ? CondenserType.DROPPING_FUNNEL : CondenserType.STOPPER);
            if (flask.getCondenserType() == incoming || flask.getSecondaryCondenser() == incoming) {
                Direction nextFacing = state.getValue(FACING).getClockWise();
                level.setBlock(pos, state.setValue(FACING, nextFacing), Block.UPDATE_ALL);
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.5f, 1.35f);
                Direction outletDir = nextFacing.getCounterClockWise();
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已旋转 " + flask.getCombinedCondenserName() + " 朝向（支臂/出液口朝向：" + directionNameZh(outletDir) + "）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                return InteractionResult.CONSUME;
            }
            ReactionFlaskBlockEntity.CondenserInstallResult res = flask.installOrCombineCondenser(incoming);
            // 装配蒸馏头/冷凝管时若邻接 1~2 格有接收瓶或猪头接收器，自动将支臂精准转向对准接收器
            if (incoming.isDistillationType() || flask.getCondenserType().isDistillationType()) {
                Direction aligned = findReceiverAlignedFacing(level, pos);
                if (aligned != null) {
                    BlockState cur = level.getBlockState(pos);
                    if (cur.hasProperty(FACING) && cur.getValue(FACING) != aligned) {
                        level.setBlock(pos, cur.setValue(FACING, aligned), Block.UPDATE_ALL);
                    }
                }
            }
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
            if (res.replacedPrimary().isPresent()) {
                ItemStack prevStack = res.replacedPrimary().toItemStack();
                if (!prevStack.isEmpty() && !player.getInventory().add(prevStack)) {
                    player.drop(prevStack, false);
                }
            }
            if (res.replacedSecondary().isPresent()) {
                ItemStack prevSecStack = res.replacedSecondary().toItemStack();
                if (!prevSecStack.isEmpty() && !player.getInventory().add(prevSecStack)) {
                    player.drop(prevSecStack, false);
                }
            }
            if (res.attachedSecondary() || res.upgradedCombination()) {
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已串联组合：" + flask.getCombinedCondenserName() + "（完整水冷套组）")
                                .withStyle(ChatFormatting.GREEN),
                        true
                );
            } else if (res.replacedPrimary().isPresent()) {
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已更换为 " + incoming.getNameZh() + "（" + incoming.getRoleBadge() + "）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
            } else {
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已装配 " + incoming.getNameZh() + "（" + incoming.getRoleBadge() + "）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
            }
            level.playSound(null, pos, SoundEvents.GLASS_PLACE, SoundSource.BLOCKS, 0.7f, 1.2f);
            return InteractionResult.CONSUME;
        }

        // 3. 手持磁力搅拌子：放入或替换烧瓶内的搅拌子
        if (held.getItem() instanceof StirBarItem stirBarItem) {
            StirBarShape incoming = stirBarItem.getShape();
            if (flask.getStirBarShape() == incoming) {
                player.displayClientMessage(
                        Component.literal("[烧瓶] 瓶内已装有 " + incoming.getNameZh()).withStyle(ChatFormatting.GRAY),
                        true
                );
                return InteractionResult.CONSUME;
            }
            StirBarShape previous = flask.insertStirBar(incoming);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
            if (previous.isPresent()) {
                ItemStack prevStack = previous.toItemStack();
                if (!prevStack.isEmpty() && !player.getInventory().add(prevStack)) {
                    player.drop(prevStack, false);
                }
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已更换为 " + incoming.getNameZh() + "（取出 " + previous.getNameZh() + "）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
            } else {
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已放入 " + incoming.getNameZh()).withStyle(ChatFormatting.AQUA),
                        true
                );
            }
            return InteractionResult.CONSUME;
        }

        // 4. 手持催化剂包：加入催化剂
        if (held.getItem() instanceof CatalystPacketItem) {
            String catId = CatalystPacketItem.getCatalystId(held);
            if (catId != null && !catId.isBlank()) {
                flask.addCatalyst(catId);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                }
                player.displayClientMessage(Component.literal("已加入催化剂: " + catId).withStyle(ChatFormatting.AQUA), true);
                return InteractionResult.CONSUME;
            }
        }

        // 5. 手持试剂瓶：倒入、提取蒸馏馏分或潜行取样
        if (held.getItem() instanceof ReagentBottleItem) {
            Mixture bottleMix = ReagentBottleItem.readMixture(held);
            if (bottleMix.isEmpty()) {
                // 空瓶普通右键且直形冷凝管已有收集馏分 -> 优先收取纯化馏分
                if (!player.isShiftKeyDown() && flask.hasDistillate()) {
                    Mixture dist = flask.takeDistillate();
                    double totalMol = dist.getTotalMoles();
                    ItemStack filled = ReagentBottleItem.createFromMixture(dist);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                    }
                    if (!player.getInventory().add(filled)) {
                        player.drop(filled, false);
                    }
                    player.displayClientMessage(
                            Component.literal(String.format("[直形冷凝管] 已收取蒸馏馏分 (%.2f mol)", totalMol))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                    return InteractionResult.CONSUME;
                }
                // 潜行 + 空瓶：从主烧瓶抽取 50% 样品（自动过滤常温纯气体）
                if (player.isShiftKeyDown()) {
                    if (flask.getMixture().isEmpty()) {
                        player.displayClientMessage(Component.literal("烧瓶是空的，无法取样").withStyle(ChatFormatting.GRAY), true);
                        return InteractionResult.CONSUME;
                    }
                    Mixture sample = flask.extractFraction(0.5);
                    var unstableRep = ReagentBottleItem.sanitizeForBottle(sample);
                    boolean hadGas = ReagentBottleItem.stripStrictPureGases(sample);
                    if (sample.isEmpty()) {
                        String emptyMsg = unstableRep.decomposedAny()
                                ? "⚠ " + unstableRep.shortMessageZh() + "（生成气体已逸散，未能装瓶）"
                                : "瓶内仅含常温纯气体，无法用普通玻璃试剂瓶盛装（请使用气体钢瓶）";
                        player.displayClientMessage(Component.literal(emptyMsg).withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.CONSUME;
                    }
                    ItemStack filled = ReagentBottleItem.createFromMixture(sample);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                    }
                    if (!player.getInventory().add(filled)) {
                        player.drop(filled, false);
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.15f);
                    String extraNote = unstableRep.decomposedAny()
                            ? " | ⚠ " + unstableRep.shortMessageZh()
                            : (hadGas ? "（纯气体已逸散，未装入试剂瓶）" : "");
                    player.displayClientMessage(Component.literal(
                            String.format("已抽取 50%% 样品到试剂瓶 (%.2f mol)%s", sample.getTotalMoles(), extraNote)
                    ).withStyle(unstableRep.decomposedAny() ? ChatFormatting.GOLD : ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
                // 普通右键空瓶（无内置馏分时）：100% 整瓶转移全部非气态混合产物，可直接倒入烧瓶/旋蒸/分液漏斗/抽滤
                if (!flask.getMixture().isEmpty()) {
                    Mixture all = flask.extractAllMixture();
                    var unstableRep = ReagentBottleItem.sanitizeForBottle(all);
                    boolean hadGas = ReagentBottleItem.stripStrictPureGases(all);
                    if (all.isEmpty()) {
                        String emptyMsg = unstableRep.decomposedAny()
                                ? "⚠ " + unstableRep.shortMessageZh() + "（分解产物为气体已逸散）"
                                : "瓶内仅含常温纯气体，无法用普通玻璃试剂瓶收集（请使用气体钢瓶）";
                        player.displayClientMessage(Component.literal(emptyMsg).withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.CONSUME;
                    }
                    double totalMol = all.getTotalMoles();
                    ItemStack filled = ReagentBottleItem.createFromMixture(all);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                    }
                    if (!player.getInventory().add(filled)) {
                        player.drop(filled, false);
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.8f, 1.1f);
                    String extraNote = unstableRep.decomposedAny()
                            ? " | ⚠ " + unstableRep.shortMessageZh()
                            : (hadGas ? "；纯气体组分已自动逸散" : "");
                    player.displayClientMessage(Component.literal(
                            String.format("已将烧瓶内全部混合产物装瓶 (%.2f mol%s)", totalMol, extraNote)
                    ).withStyle(unstableRep.decomposedAny() ? ChatFormatting.GOLD : ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
                player.displayClientMessage(Component.literal("烧瓶是空的，暂无可装瓶产物").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            } else {
                // 非空试剂瓶：潜行右键且已装恒压滴液漏斗 -> 倒入滴液漏斗储液腔；否则直接倒入烧瓶
                if (player.isShiftKeyDown() && flask.hasDroppingFunnel()) {
                    flask.pourIntoDropper(bottleMix);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack emptyBottle = new ItemStack(held.getItem());
                        if (!player.getInventory().add(emptyBottle)) {
                            player.drop(emptyBottle, false);
                        }
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.65f, 1.25f);
                    player.displayClientMessage(Component.literal("[恒压滴液漏斗] 已加入待滴加试剂（打开烧瓶界面调节滴速）").withStyle(ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
                flask.pourIn(bottleMix);
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    ItemStack emptyBottle = new ItemStack(held.getItem());
                    if (!player.getInventory().add(emptyBottle)) {
                        player.drop(emptyBottle, false);
                    }
                }
                player.displayClientMessage(Component.literal("已将试剂倒入圆底烧瓶").withStyle(ChatFormatting.GREEN), true);
                return InteractionResult.CONSUME;
            }
        }

        // 6. 空手潜行右键：拆下已装配的冷凝管
        if (held.isEmpty() && player.isShiftKeyDown()) {
            CondenserType removed = flask.removeCondenser();
            if (removed.isPresent()) {
                ItemStack stack = removed.toItemStack();
                if (!stack.isEmpty() && !player.getInventory().add(stack)) {
                    player.drop(stack, false);
                }
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.6f, 1.3f);
                player.displayClientMessage(
                        Component.literal("[烧瓶] 已拆下 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW),
                        true
                );
            } else {
                player.displayClientMessage(
                        Component.literal("[烧瓶] 当前未装配冷凝管（手持直形/球形/蛇形冷凝管右键装配）").withStyle(ChatFormatting.GRAY),
                        true
                );
            }
            return InteractionResult.CONSUME;
        }

        // 7. 其他情况右键：打开圆底烧瓶实时分析与调试 UI 界面
        if (player instanceof ServerPlayer serverPlayer) {
            NetworkHooks.openScreen(serverPlayer, flask, pos);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (level.getBlockEntity(pos) instanceof ReactionFlaskBlockEntity flask) {
                if (flask.hasStirBar()) {
                    ItemStack drop = flask.getStirBarShape().toItemStack();
                    if (!drop.isEmpty()) {
                        Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, drop);
                    }
                }
                if (flask.hasCondenser()) {
                    ItemStack drop = flask.getCondenserType().toItemStack();
                    if (!drop.isEmpty()) {
                        Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, drop);
                    }
                }
                if (flask.hasSecondaryCondenser()) {
                    ItemStack dropSec = flask.getSecondaryCondenser().toItemStack();
                    if (!dropSec.isEmpty()) {
                        Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, dropSec);
                    }
                }
                int tubes = flask.disconnectAllTubing();
                if (tubes > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.RUBBER_TUBING.get(), tubes));
                }
                int gasTubes = flask.disconnectGasTubing();
                if (gasTubes > 0) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            new ItemStack(ModItems.THICK_RUBBER_TUBING.get(), gasTubes));
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
