package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.GasCylinderBlock;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.menu.GasCylinderMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 高压气体钢瓶核心实体：
 * - 存储气体种类 (SMILES)、剩余摩尔数、减压阀主阀状态与输出流量档位
 * - 通过厚壁导气橡胶管向最多 4 台下游设备（圆底烧瓶、三颈烧瓶、无水无氧手套箱）供气
 */
public class GasCylinderBlockEntity extends BlockEntity implements MenuProvider {
    public static final int MAX_LINKED_TARGETS = 4;
    public static final double MAX_CAPACITY_MOL = 200.0;
    public static final double DEFAULT_REFILL_MOL = 50.0;
    public static final double MAX_FLASK_GAS_MOL = 3.5;

    /** 减压阀 4 档输出流量（mol/s）与设定出口表压（支持高压反应釜充压至 5.0 MPa） */
    public static final double[] FLOW_RATES = {0.05, 0.15, 0.35, 0.80};
    public static final String[] FLOW_LABELS = {"微流 0.15MPa", "标准 0.5MPa", "中压 2.0MPa", "高压 5.0MPa"};
    public static final double[] OUTLET_KPA = {150.0, 500.0, 2000.0, 5000.0};

    private String gasSmiles = "";
    private double gasMoles = 0.0;
    private boolean valveOpen = false;
    private boolean collectMode = false; // false=供气输出模式, true=收气充装模式（接收反应釜/烧瓶产生的气体）
    private int flowLevel = 1; // 默认标准档 0.15 mol/s
    private final List<BlockPos> linkedTargets = new ArrayList<>();
    private int tickCounter = 0;
    private boolean dropHandled = false;

    public GasCylinderBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.GAS_CYLINDER.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, GasCylinderBlockEntity be) {
        if (level.isClientSide) return;
        // 自动修正旧存档中已放在手套箱/实验台上的钢瓶半砖高度贴合状态（含上半格同步）
        if (state.hasProperty(GasCylinderBlock.ON_BENCH)) {
            boolean shouldLow = FlaskMount.isLowSupport(level.getBlockState(pos.below()));
            if (state.getValue(GasCylinderBlock.ON_BENCH) != shouldLow) {
                BlockState fixedLower = state.setValue(GasCylinderBlock.ON_BENCH, shouldLow);
                level.setBlock(pos, fixedLower, Block.UPDATE_ALL);
                BlockPos upperPos = pos.above();
                BlockState upperState = level.getBlockState(upperPos);
                if (upperState.is(state.getBlock()) && upperState.hasProperty(GasCylinderBlock.ON_BENCH)) {
                    level.setBlock(upperPos, upperState.setValue(GasCylinderBlock.ON_BENCH, shouldLow), Block.UPDATE_ALL);
                }
            }
        }
        if (++be.tickCounter < 20) return;
        be.tickCounter = 0;

        boolean changed = be.pruneInvalidTargets();

        // 收气充装模式：通过厚壁导气橡胶管从反应釜/烧瓶收集生成的气体并充入钢瓶
        if (be.collectMode) {
            if (!be.valveOpen || be.gasMoles >= MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES) {
                if (be.gasMoles >= MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES && be.valveOpen) {
                    be.valveOpen = false;
                    changed = true;
                }
                if (changed) be.syncToClient();
                return;
            }
            double rate = be.getFlowRateMolPerSec();
            boolean collectedAny = false;
            for (BlockPos targetPos : new ArrayList<>(be.linkedTargets)) {
                if (!level.isLoaded(targetPos)) continue;
                if (be.gasMoles >= MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES) break;
                BlockEntity te = level.getBlockEntity(targetPos);
                if (te instanceof ReactionFlaskBlockEntity flask) {
                    double remain = MAX_CAPACITY_MOL - be.gasMoles;
                    String preferred = be.hasGas() ? be.gasSmiles : null;
                    ReactionFlaskBlockEntity.GasExtraction ext = flask.extractGasForCylinder(preferred, Math.min(rate, remain));
                    if (ext != null && ext.moles() > Mixture.EPSILON_MOLES) {
                        if (!be.hasGas()) {
                            be.gasSmiles = ext.smiles();
                        }
                        be.gasMoles = Math.min(MAX_CAPACITY_MOL, be.gasMoles + ext.moles());
                        collectedAny = true;
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.CLOUD,
                                    targetPos.getX() + 0.5, targetPos.getY() + 0.90, targetPos.getZ() + 0.5,
                                    2, 0.06, 0.04, 0.06, 0.01);
                            sl.sendParticles(ParticleTypes.BUBBLE_POP,
                                    pos.getX() + 0.5, pos.getY() + 1.55, pos.getZ() + 0.5,
                                    2, 0.05, 0.03, 0.05, 0.01);
                        }
                    }
                }
            }
            if (be.gasMoles >= MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES) {
                be.valveOpen = false;
                changed = true;
            }
            if (collectedAny || changed) {
                be.syncToClient();
            }
            return;
        }

        if (!be.isActivelySupplying()) {
            if (changed) be.syncToClient();
            return;
        }

        boolean isInert = GasChemistryHelper.isInertGas(be.gasSmiles);
        double rate = be.getFlowRateMolPerSec();
        boolean suppliedAny = false;

        for (BlockPos targetPos : new ArrayList<>(be.linkedTargets)) {
            if (!level.isLoaded(targetPos)) continue;
            BlockEntity te = level.getBlockEntity(targetPos);

            if (te instanceof ReactionFlaskBlockEntity flask) {
                double targetOutletPa = be.getOutletPressureKpa() * 1000.0;
                if (flask.isEffectivelySealed()) {
                    // 密闭容器（含高压釜）：无论惰性气(N2/Ar)还是反应性气体，一律按压差真实充入气体摩尔数增压
                    double actual = flask.feedGasWithPressureLimit(be.gasSmiles, Math.min(rate, be.gasMoles), targetOutletPa);
                    if (actual > Mixture.EPSILON_MOLES) {
                        be.gasMoles = Math.max(0.0, be.gasMoles - actual);
                        if (isInert) {
                            flask.notifyInertGasBlanket(be.gasSmiles);
                        }
                        suppliedAny = true;
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.BUBBLE_POP,
                                    targetPos.getX() + 0.5, targetPos.getY() + 0.58, targetPos.getZ() + 0.5,
                                    2, 0.08, 0.04, 0.08, 0.015);
                        }
                    } else if (isInert) {
                        flask.notifyInertGasBlanket(be.gasSmiles);
                    }
                } else if (isInert) {
                    // 敞口容器惰性保护气（Ar / N2）：提供 Schlenk 线微正压保护罩
                    if (be.consumeGasInternal(0.008)) {
                        suppliedAny = true;
                        flask.notifyInertGasBlanket(be.gasSmiles);
                        if (level instanceof ServerLevel sl && sl.random.nextInt(3) == 0) {
                            sl.sendParticles(ParticleTypes.CLOUD,
                                    targetPos.getX() + 0.5, targetPos.getY() + 0.72, targetPos.getZ() + 0.5,
                                    1, 0.05, 0.02, 0.05, 0.004);
                        }
                    }
                } else {
                    // 敞口容器反应性气体：受液相溶解度与气膜缓冲上限约束
                    double actual = flask.feedGasWithPressureLimit(be.gasSmiles, Math.min(rate, be.gasMoles), Mixture.ATM_PRESSURE_PA);
                    if (actual > Mixture.EPSILON_MOLES) {
                        be.gasMoles = Math.max(0.0, be.gasMoles - actual);
                        suppliedAny = true;
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.BUBBLE_POP,
                                    targetPos.getX() + 0.5, targetPos.getY() + 0.58, targetPos.getZ() + 0.5,
                                    2, 0.08, 0.04, 0.08, 0.015);
                        }
                    }
                }
            } else if (te instanceof GloveboxBlockEntity glovebox) {
                // 手套箱专用高纯惰性保护气源维持微正压（消耗在 GloveboxBlockEntity 内部净化/洗气逻辑按需扣除）
                if (isInert) {
                    glovebox.notifyGasSupplyTick(be.gasSmiles, true);
                }
            }
        }

        if (be.gasMoles <= Mixture.EPSILON_MOLES) {
            be.gasMoles = 0.0;
            be.valveOpen = false;
            be.notifyAllTargetsUpdated();
            changed = true;
        } else if (suppliedAny) {
            changed = true;
        }

        if (changed) {
            be.syncToClient();
        }
    }

    private boolean consumeGasInternal(double amount) {
        if (gasMoles <= Mixture.EPSILON_MOLES || amount <= 0.0) return false;
        gasMoles = Math.max(0.0, gasMoles - amount);
        return true;
    }

    /** 供手套箱洗气置换/微正压维持扣除高纯惰性气体 */
    public boolean consumeGas(double amount) {
        if (!isActivelySupplying() || gasMoles < amount) return false;
        gasMoles = Math.max(0.0, gasMoles - amount);
        if (gasMoles <= Mixture.EPSILON_MOLES) {
            gasMoles = 0.0;
            valveOpen = false;
            notifyAllTargetsUpdated();
        }
        syncToClient();
        return true;
    }

    private boolean pruneInvalidTargets() {
        if (level == null || level.isClientSide) return false;
        boolean changed = false;
        Iterator<BlockPos> it = linkedTargets.iterator();
        while (it.hasNext()) {
            BlockPos tp = it.next();
            if (!ITubingTarget.isWithinGasRange(worldPosition, tp)) {
                it.remove();
                changed = true;
                continue;
            }
            if (!level.isLoaded(tp)) continue;
            BlockEntity te = level.getBlockEntity(tp);
            if (!(te instanceof ITubingTarget target) || !target.acceptsGasTubing()
                    || !target.getGasCylinderPositions().contains(worldPosition)) {
                it.remove();
                changed = true;
            }
        }
        return changed;
    }

    public boolean hasLinkedTarget(@Nullable BlockPos targetPos) {
        return targetPos != null && linkedTargets.contains(targetPos);
    }

    public boolean linkTarget(BlockPos targetPos) {
        if (targetPos == null || !ITubingTarget.isWithinGasRange(worldPosition, targetPos)) return false;
        BlockPos imm = targetPos.immutable();
        if (!linkedTargets.contains(imm)) {
            if (linkedTargets.size() >= MAX_LINKED_TARGETS) return false;
            linkedTargets.add(imm);
        }
        syncToClient();
        return true;
    }

    public void unlinkTarget(BlockPos targetPos) {
        if (targetPos != null && linkedTargets.remove(targetPos)) {
            syncToClient();
        }
    }

    public int disconnectAllTargets() {
        if (level == null || linkedTargets.isEmpty()) return 0;
        int count = 0;
        for (BlockPos tp : new ArrayList<>(linkedTargets)) {
            if (level.isLoaded(tp) && level.getBlockEntity(tp) instanceof ITubingTarget target) {
                if (target.removeGasCylinderPos(worldPosition)) {
                    count++;
                }
            }
        }
        linkedTargets.clear();
        syncToClient();
        return count;
    }

    private void notifyAllTargetsUpdated() {
        if (level == null || level.isClientSide) return;
        for (BlockPos tp : new ArrayList<>(linkedTargets)) {
            if (level.isLoaded(tp) && level.getBlockEntity(tp) instanceof ITubingTarget target) {
                target.onGasSupplyUpdated(isActivelySupplying() ? gasSmiles : null, isActivelySupplying());
            }
        }
    }

    public void loadFromItemStack(ItemStack stack) {
        String s = GasCylinderBlockItem.getGasSmiles(stack);
        double m = GasCylinderBlockItem.getGasMoles(stack);
        if (s != null && !s.isBlank() && m > Mixture.EPSILON_MOLES) {
            this.gasSmiles = s;
            this.gasMoles = Math.min(MAX_CAPACITY_MOL, m);
        } else {
            this.gasSmiles = "";
            this.gasMoles = 0.0;
        }
        this.valveOpen = false;
        syncToClient();
    }

    public ItemStack toItemStack() {
        if (gasSmiles.isBlank() || gasMoles <= Mixture.EPSILON_MOLES) {
            return GasCylinderBlockItem.createEmpty();
        }
        String label = RealisticSynthesisManager.isHidden(level, gasSmiles)
                ? null : GasChemistryHelper.getGasDisplayName(gasSmiles);
        return GasCylinderBlockItem.createWithGas(gasSmiles, gasMoles, label);
    }

    public void toggleValve() {
        if (collectMode) {
            valveOpen = !valveOpen && gasMoles < MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES;
        } else if (!hasGas()) {
            valveOpen = false;
        } else {
            valveOpen = !valveOpen;
        }
        notifyAllTargetsUpdated();
        syncToClient();
    }

    public void setValveOpen(boolean open) {
        if (collectMode) {
            this.valveOpen = open && gasMoles < MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES;
        } else {
            this.valveOpen = open && hasGas();
        }
        notifyAllTargetsUpdated();
        syncToClient();
    }

    public boolean isCollectMode() {
        return collectMode;
    }

    public void setCollectMode(boolean collect) {
        if (this.collectMode == collect) return;
        this.collectMode = collect;
        if (!collect && !hasGas()) {
            this.valveOpen = false;
        }
        notifyAllTargetsUpdated();
        syncToClient();
    }

    public void toggleCollectMode() {
        setCollectMode(!collectMode);
    }

    public boolean isActivelyCollecting() {
        return collectMode && valveOpen && gasMoles < MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES;
    }

    public void cycleFlowLevel() {
        this.flowLevel = (this.flowLevel + 1) % FLOW_RATES.length;
        syncToClient();
    }

    public void setFlowLevel(int lv) {
        this.flowLevel = Math.max(0, Math.min(FLOW_RATES.length - 1, lv));
        syncToClient();
    }

    /** 充装或更换气体种类（常用于实验室配气与创造模式调试） */
    public void fillGas(String smiles, double moles) {
        if (smiles == null || smiles.isBlank() || moles <= 0.0) {
            clearGas();
            return;
        }
        this.gasSmiles = smiles;
        this.gasMoles = Math.min(MAX_CAPACITY_MOL, moles);
        notifyAllTargetsUpdated();
        syncToClient();
    }

    public void refillCurrentGas() {
        if (gasSmiles.isBlank()) {
            fillGas("[Ar]", DEFAULT_REFILL_MOL);
            return;
        }
        this.gasMoles = Math.max(this.gasMoles, DEFAULT_REFILL_MOL);
        if (this.gasMoles < MAX_CAPACITY_MOL) {
            this.gasMoles = Math.min(MAX_CAPACITY_MOL, this.gasMoles + DEFAULT_REFILL_MOL);
        }
        notifyAllTargetsUpdated();
        syncToClient();
    }

    public void clearGas() {
        this.gasSmiles = "";
        this.gasMoles = 0.0;
        this.valveOpen = false;
        notifyAllTargetsUpdated();
        syncToClient();
    }

    public Component getValveStatusMessage() {
        if (collectMode) {
            String gasName = hasGas()
                    ? RealisticSynthesisManager.displayGasName(level, gasSmiles, GasChemistryHelper.getGasDisplayName(gasSmiles))
                    : "待充装(任意产气)";
            if (isActivelyCollecting()) {
                return Component.literal(String.format("[气体钢瓶·收气] %s 进气阀已开启 (当前 %.1f/%.0f mol | 已连 %d 路)",
                        gasName, gasMoles, MAX_CAPACITY_MOL, linkedTargets.size())).withStyle(ChatFormatting.AQUA);
            }
            if (gasMoles >= MAX_CAPACITY_MOL - Mixture.EPSILON_MOLES) {
                return Component.literal("[气体钢瓶·收气] 钢瓶已满，进气阀自动关闭").withStyle(ChatFormatting.YELLOW);
            }
            return Component.literal("[气体钢瓶·收气] " + gasName + " 进气阀已关闭").withStyle(ChatFormatting.GRAY);
        }
        if (!hasGas()) {
            return Component.literal("[气体钢瓶] 钢瓶为空，请右键打开控制台充装气体（或连至反应釜收气）").withStyle(ChatFormatting.GRAY);
        }
        String gasName = RealisticSynthesisManager.displayGasName(level, gasSmiles, GasChemistryHelper.getGasDisplayName(gasSmiles));
        if (valveOpen) {
            return Component.literal(String.format("[气体钢瓶] %s 主阀已开启 (%.2f mol/s | 已连 %d 路)",
                    gasName, getFlowRateMolPerSec(), linkedTargets.size())).withStyle(ChatFormatting.GREEN);
        }
        return Component.literal("[气体钢瓶] " + gasName + " 主阀已关闭").withStyle(ChatFormatting.YELLOW);
    }

    public boolean hasGas() {
        return !gasSmiles.isBlank() && gasMoles > Mixture.EPSILON_MOLES;
    }

    public boolean isValveOpen() {
        return valveOpen;
    }

    public boolean isActivelySupplying() {
        return !collectMode && valveOpen && hasGas();
    }

    public String getGasSmiles() {
        return gasSmiles;
    }

    public double getGasMoles() {
        return gasMoles;
    }

    public double getCylinderPressureMpa() {
        return GasCylinderBlockItem.estimatePressureMpa(gasMoles);
    }

    public double getOutletPressureKpa() {
        return isActivelySupplying() ? OUTLET_KPA[flowLevel] : 0.0;
    }

    public int getFlowLevel() {
        return flowLevel;
    }

    public double getFlowRateMolPerSec() {
        return FLOW_RATES[Math.max(0, Math.min(FLOW_RATES.length - 1, flowLevel))];
    }

    public String getFlowLabel() {
        return FLOW_LABELS[Math.max(0, Math.min(FLOW_LABELS.length - 1, flowLevel))];
    }

    public List<BlockPos> getLinkedTargets() {
        return List.copyOf(linkedTargets);
    }

    public int getLinkedTargetCount() {
        return linkedTargets.size();
    }

    public void markDropHandled() {
        this.dropHandled = true;
    }

    public boolean isDropHandled() {
        return dropHandled;
    }

    public void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 3, 2));
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.gas_cylinder");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new GasCylinderMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("GasSmiles", gasSmiles);
        tag.putDouble("GasMoles", gasMoles);
        tag.putBoolean("ValveOpen", valveOpen);
        tag.putBoolean("CollectMode", collectMode);
        tag.putInt("FlowLevel", flowLevel);
        ListTag list = new ListTag();
        for (BlockPos p : linkedTargets) {
            list.add(LongTag.valueOf(p.asLong()));
        }
        tag.put("LinkedTargets", list);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        gasSmiles = tag.getString("GasSmiles");
        gasMoles = tag.getDouble("GasMoles");
        valveOpen = tag.getBoolean("ValveOpen");
        collectMode = tag.getBoolean("CollectMode");
        flowLevel = Math.max(0, Math.min(FLOW_RATES.length - 1, tag.contains("FlowLevel") ? tag.getInt("FlowLevel") : 1));
        linkedTargets.clear();
        if (tag.contains("LinkedTargets", Tag.TAG_LIST)) {
            ListTag list = tag.getList("LinkedTargets", Tag.TAG_LONG);
            for (int i = 0; i < list.size(); i++) {
                linkedTargets.add(BlockPos.of(((LongTag) list.get(i)).getAsLong()));
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
