package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 减压冷阱 / 安全缓冲瓶 BlockEntity（杜瓦深冷浴 + 玻璃冷阱捕集管）：
 * - 串联在【循环水真空泵】与【猪头接收器 / 蒸馏烧瓶 / 接收瓶 / 旋蒸】之间
 * - 冷凝残留蒸汽防倒吸并提升极限真空度（输出绝压进一步降低约 28%，最低可达 1.5 kPa）
 * - 自动捕集蒸馏过程中逃逸的未冷凝蒸汽，可用空试剂瓶回收
 */
public class VacuumTrapBlockEntity extends BlockEntity implements ITubingTarget {
    /** 冷阱深冷媒档位：0=冰水(0°C), 1=干冰-丙酮(-78°C, 默认), 2=液氮(-196°C) */
    private static final String[] COOLANT_NAMES = {"冰水浴 (0°C)", "干冰-丙酮 (-78°C)", "液氮 (-196°C)"};
    private static final double[] COOLANT_TEMP_K = {273.15, 195.15, 77.15};
    private static final double[] COOLANT_BOOST = {0.82, 0.68, 0.45};
    private static final double[] COOLANT_MIN_PA = {1_800.0, 200.0, 50.0};

    private int coolantStage = 1; // 默认干冰-丙酮冷阱
    @Nullable
    private BlockPos upstreamPumpPos = null;
    private double upstreamPressurePa = Mixture.ATM_PRESSURE_PA;
    private final Set<BlockPos> downstreamTargets = new LinkedHashSet<>();
    private final Mixture trappedVapor = new Mixture();
    private int cachedLiquidColor = 0x9AD9F5;

    public VacuumTrapBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public VacuumTrapBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.VACUUM_TRAP.get(), pos, state);
    }

    public Mixture getTrappedVapor() {
        return trappedVapor;
    }

    public int getCachedLiquidColor() {
        return cachedLiquidColor;
    }

    public boolean isRunning() {
        return upstreamPumpPos != null && upstreamPressurePa < Mixture.ATM_PRESSURE_PA - 1000.0;
    }

    public int getCoolantStage() { return coolantStage; }
    public String getCoolantName() { return COOLANT_NAMES[Math.max(0, Math.min(2, coolantStage))]; }
    public double getCoolantTempK() { return COOLANT_TEMP_K[Math.max(0, Math.min(2, coolantStage))]; }

    /** 判断当前杜瓦深冷媒温度是否足以将指定沸点的气体/蒸汽液化捕集（冷媒温度需低于沸点至少 3 K） */
    public boolean canCondenseAtBp(double effBpK) {
        return getCoolantTempK() <= effBpK - 3.0;
    }

    public void cycleCoolantStage() {
        coolantStage = (coolantStage + 1) % COOLANT_NAMES.length;
        pushToDownstream();
        syncToClient();
    }

    public void setCoolantStage(int stage) {
        coolantStage = Math.max(0, Math.min(COOLANT_NAMES.length - 1, stage));
        pushToDownstream();
        syncToClient();
    }

    public void clearTrapped() {
        trappedVapor.clear();
        recomputeLiquidColor();
        syncToClient();
    }

    /** 经过冷阱深冷增效后的输出真空绝压（Pa）：支持循环水泵与旋片油泵，液氮冷阱配合油泵可达 50 Pa */
    public double getEffectiveOutputPressurePa() {
        if (!isRunning()) return Mixture.ATM_PRESSURE_PA;
        int idx = Math.max(0, Math.min(2, coolantStage));
        return Math.max(COOLANT_MIN_PA[idx], upstreamPressurePa * COOLANT_BOOST[idx]);
    }

    public int getDownstreamCount() {
        return downstreamTargets.size();
    }

    public void linkDownstream(BlockPos targetPos) {
        if (targetPos != null && !targetPos.equals(worldPosition) && downstreamTargets.add(targetPos.immutable())) {
            setChanged();
            syncToClient();
        }
    }

    public void unlinkDownstream(BlockPos targetPos) {
        if (targetPos != null && downstreamTargets.remove(targetPos)) {
            setChanged();
            syncToClient();
        }
    }

    /** 捕集下游逃逸的有机蒸汽或深冷液化常温气体（拦截不可分离瞬态中间体/不稳定酸与纯重氮甲烷） */
    public void trapEscapedVapor(String smiles, double moles) {
        if (smiles == null || smiles.isBlank() || moles <= Mixture.EPSILON_MOLES) return;
        if (!UnstableSpeciesHelper.isDistillationOrTrapAllowed(smiles)) return;
        trappedVapor.addSpecies(smiles, moles, getCoolantTempK());
        recomputeLiquidColor();
        syncToClient();
    }

    /** 取出冷阱内某种已捕集的常温气体（用于充装进空高压气体钢瓶） */
    public double extractGasSpecies(String gasSmiles) {
        if (gasSmiles == null || gasSmiles.isBlank()) return 0.0;
        double mol = trappedVapor.getMoles(gasSmiles);
        if (mol <= Mixture.EPSILON_MOLES) return 0.0;
        trappedVapor.consumeSpecies(gasSmiles, mol);
        recomputeLiquidColor();
        syncToClient();
        return mol;
    }

    public Mixture extractAllTrapped() {
        Mixture copy = new Mixture();
        for (var e : trappedVapor.getMolesView().entrySet()) {
            copy.addSpecies(e.getKey(), e.getValue(), Mixture.ROOM_TEMP_K);
        }
        trappedVapor.clear();
        recomputeLiquidColor();
        syncToClient();
        return copy;
    }

    public void pushToDownstream() {
        if (level == null || level.isClientSide) return;
        double outPa = getEffectiveOutputPressurePa();
        boolean pruned = false;
        var it = downstreamTargets.iterator();
        while (it.hasNext()) {
            BlockPos targetPos = it.next();
            if (!ITubingTarget.isWithinRange(worldPosition, targetPos)) {
                it.remove();
                pruned = true;
                continue;
            }
            if (!level.isLoaded(targetPos)) continue;
            if (!(level.getBlockEntity(targetPos) instanceof ITubingTarget target)
                    || !worldPosition.equals(target.getVacuumPumpPos())) {
                it.remove();
                pruned = true;
                continue;
            }
            target.onVacuumPumpUpdated(outPa);
        }
        if (pruned) {
            setChanged();
            syncToClient();
        }
    }

    public int releaseAllLinksOnRemove() {
        if (level == null || level.isClientSide) return 0;
        int removed = disconnectAllTubing();
        for (BlockPos targetPos : new ArrayList<>(downstreamTargets)) {
            if (level.getBlockEntity(targetPos) instanceof ITubingTarget target
                    && worldPosition.equals(target.getVacuumPumpPos())) {
                target.setVacuumPumpPos(null);
                target.onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
                removed++;
            }
        }
        downstreamTargets.clear();
        return removed;
    }

    private void recomputeLiquidColor() {
        this.cachedLiquidColor = trappedVapor.computeBlendedColor(smiles ->
                ChemDatabase.getInstance().getCompound(smiles)
                        .map(CompoundInfo::colorRgb)
                        .orElse(0x9AD9F5)
        );
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    // ==================== ITubingTarget（接上游真空泵） ====================

    @Override
    public boolean acceptsVacuumTubing() {
        return true;
    }

    @Override
    public boolean acceptsCoolingWaterTubing() {
        return false;
    }

    @Nullable
    @Override
    public BlockPos getVacuumPumpPos() {
        return upstreamPumpPos;
    }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        if (pumpPos != null && pumpPos.equals(worldPosition)) return;
        this.upstreamPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.upstreamPumpPos == null) {
            this.upstreamPressurePa = Mixture.ATM_PRESSURE_PA;
        }
        pushToDownstream();
        syncToClient();
    }

    @Nullable
    @Override
    public BlockPos getCoolingWaterPos() {
        return null;
    }

    @Override
    public void setCoolingWaterPos(@Nullable BlockPos waterPos) {
    }

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        double clamped = Math.max(50.0, Math.min(pressurePa, Mixture.ATM_PRESSURE_PA));
        this.upstreamPressurePa = clamped;
        pushToDownstream();
        syncToClient();
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide) return;
        if (upstreamPumpPos != null) {
            if (!ITubingTarget.isWithinRange(worldPosition, upstreamPumpPos)) {
                upstreamPumpPos = null;
                upstreamPressurePa = Mixture.ATM_PRESSURE_PA;
                pushToDownstream();
                syncToClient();
            } else if (level.isLoaded(upstreamPumpPos)) {
                BlockEntity up = level.getBlockEntity(upstreamPumpPos);
                boolean validPump = (up instanceof VacuumPumpBlockEntity) || (up instanceof OilVacuumPumpBlockEntity);
                if (!validPump) {
                    upstreamPumpPos = null;
                    upstreamPressurePa = Mixture.ATM_PRESSURE_PA;
                    pushToDownstream();
                    syncToClient();
                } else {
                    onVacuumPumpUpdated(ITubingTarget.getVacuumSourcePressurePa(level, upstreamPumpPos));
                }
            }
        }
    }

    @Override
    public int disconnectAllTubing() {
        int count = 0;
        if (upstreamPumpPos != null) {
            ITubingTarget.unlinkFromVacuumSource(level, upstreamPumpPos, worldPosition);
            upstreamPumpPos = null;
            upstreamPressurePa = Mixture.ATM_PRESSURE_PA;
            pushToDownstream();
            count++;
        }
        if (count > 0) syncToClient();
        return count;
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
        if (upstreamPumpPos != null) {
            box = box.minmax(new AABB(upstreamPumpPos).inflate(0.5));
        }
        return box;
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (upstreamPumpPos != null) tag.putLong("UpstreamPumpPos", upstreamPumpPos.asLong());
        tag.putInt("Coolant", coolantStage);
        tag.putDouble("UpstreamPa", upstreamPressurePa);
        tag.put("TrappedVapor", trappedVapor.saveToTag());
        tag.putInt("LiquidColor", cachedLiquidColor);
        ListTag list = new ListTag();
        for (BlockPos p : downstreamTargets) list.add(LongTag.valueOf(p.asLong()));
        tag.put("DownstreamTargets", list);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        upstreamPumpPos = tag.contains("UpstreamPumpPos") ? BlockPos.of(tag.getLong("UpstreamPumpPos")) : null;
        coolantStage = tag.contains("Coolant") ? tag.getInt("Coolant") : 1;
        upstreamPressurePa = tag.contains("UpstreamPa") ? tag.getDouble("UpstreamPa") : Mixture.ATM_PRESSURE_PA;
        if (tag.contains("TrappedVapor")) trappedVapor.loadFromTag(tag.getCompound("TrappedVapor"));
        else trappedVapor.clear();
        cachedLiquidColor = tag.contains("LiquidColor") ? tag.getInt("LiquidColor") : 0x9AD9F5;
        downstreamTargets.clear();
        if (tag.contains("DownstreamTargets", Tag.TAG_LIST)) {
            ListTag list = tag.getList("DownstreamTargets", Tag.TAG_LONG);
            for (int i = 0; i < list.size(); i++) {
                downstreamTargets.add(BlockPos.of(((LongTag) list.get(i)).getAsLong()));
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
