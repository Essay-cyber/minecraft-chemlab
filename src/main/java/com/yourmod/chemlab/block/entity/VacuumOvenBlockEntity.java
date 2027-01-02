package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 真空干燥箱 / 鼓风烘箱双模式 BlockEntity：
 * - 真空干燥模式 (vacuumMode=true)：低温 (50~120°C) 接真空泵脱除固体中残留的低沸点溶剂 (bp < 120°C) 与水分
 * - 鼓风烘箱模式 (vacuumMode=false)：烘干玻璃器皿与无有机溶剂样品（严格遵循安全规则：含有机溶剂禁进鼓风烘箱！）
 */
public class VacuumOvenBlockEntity extends BlockEntity implements ITubingTarget {
    private boolean vacuumMode = true;
    private boolean powerOn = false;
    private double targetTempC = 65.0;
    @Nullable private BlockPos vacuumPumpPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;

    public VacuumOvenBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.VACUUM_OVEN.get(), pos, state);
    }

    public boolean isVacuumMode() { return vacuumMode; }
    public boolean isPowerOn() { return powerOn; }
    public double getTargetTempC() { return targetTempC; }
    public double getVacuumPressurePa() { return vacuumPressurePa; }
    public boolean isUnderVacuum() { return vacuumPressurePa < Mixture.ATM_PRESSURE_PA * 0.85; }

    public void togglePower() {
        powerOn = !powerOn;
        sync();
    }

    public void toggleMode() {
        vacuumMode = !vacuumMode;
        targetTempC = vacuumMode ? 65.0 : 120.0;
        sync();
    }

    public void setTargetTempC(double tempC) {
        double max = vacuumMode ? 200.0 : 250.0;
        targetTempC = Math.max(30.0, Math.min(max, Math.round(tempC)));
        powerOn = true;
        sync();
    }

    public void adjustTargetTempC(double deltaC) {
        setTargetTempC(targetTempC + deltaC);
    }

    /** 检查混合物是否含易燃挥发有机溶剂（跳过水、离子盐与室温固态样品） */
    public static boolean containsVolatileOrganicSolvent(Mixture mix) {
        for (String smi : mix.getPresentSpecies()) {
            if ("O".equals(smi)) continue;
            var info = ChemDatabase.getInstance().getCompound(smi);
            if (info.isEmpty() || info.get().isIonicSalt()) continue;
            if (SolubilityHelper.isIntrinsicallySolid(smi, Mixture.ROOM_TEMP_K)) continue;
            double bpC = info.get().boilingPointK() - 273.15;
            if (bpC <= 130.0) return true;
        }
        return false;
    }

    /** 在真空干燥箱内低温脱除水分与残留低沸点溶剂（保护离子盐与固态样品本体），返回脱除的总摩尔数 */
    public double vacuumDrySample(Mixture mix) {
        if (mix == null || mix.isEmpty()) return 0.0;
        double removed = 0.0;
        double cutoffBpC = isUnderVacuum() ? 135.0 : 102.0;
        double dryTempK = Math.max(Mixture.ROOM_TEMP_K, targetTempC + 273.15);
        for (String smi : List.copyOf(mix.getPresentSpecies())) {
            if ("O".equals(smi)) {
                double m = mix.getMoles(smi);
                mix.consumeSpecies(smi, m);
                removed += m;
                continue;
            }
            var info = ChemDatabase.getInstance().getCompound(smi);
            if (info.isEmpty() || info.get().isIonicSalt()) continue;
            if (SolubilityHelper.isIntrinsicallySolid(smi, dryTempK)) continue;
            double bpC = info.get().boilingPointK() - 273.15;
            if (bpC <= cutoffBpC && mix.getPresentSpecies().size() > 1) {
                double m = mix.getMoles(smi);
                mix.consumeSpecies(smi, m);
                removed += m;
            }
        }
        return removed;
    }

    @Override public boolean acceptsVacuumTubing() { return true; }
    @Override public boolean acceptsCoolingWaterTubing() { return false; }
    @Nullable @Override public BlockPos getVacuumPumpPos() { return vacuumPumpPos; }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        this.vacuumPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.vacuumPumpPos == null) this.vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
        else if (level != null) this.vacuumPressurePa = ITubingTarget.getVacuumSourcePressurePa(level, this.vacuumPumpPos);
        sync();
    }

    @Nullable @Override public BlockPos getCoolingWaterPos() { return null; }
    @Override public void setCoolingWaterPos(@Nullable BlockPos waterPos) {}

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        this.vacuumPressurePa = pressurePa;
        sync();
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide || vacuumPumpPos == null) return;
        if (!ITubingTarget.isWithinRange(worldPosition, vacuumPumpPos)) {
            vacuumPumpPos = null;
            vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
            sync();
        } else if (level.isLoaded(vacuumPumpPos) && !ITubingTarget.isVacuumSource(level, vacuumPumpPos)) {
            vacuumPumpPos = null;
            vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
            sync();
        }
    }

    @Override
    public int disconnectAllTubing() {
        if (vacuumPumpPos == null) return 0;
        ITubingTarget.unlinkFromVacuumSource(level, vacuumPumpPos, worldPosition);
        vacuumPumpPos = null;
        vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
        sync();
        return 1;
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
        if (vacuumPumpPos != null) box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        return box;
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("VacMode", vacuumMode);
        tag.putBoolean("Power", powerOn);
        tag.putDouble("TempC", targetTempC);
        tag.putDouble("VacPa", vacuumPressurePa);
        if (vacuumPumpPos != null) tag.putLong("VacPos", vacuumPumpPos.asLong());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        vacuumMode = !tag.contains("VacMode") || tag.getBoolean("VacMode");
        powerOn = tag.getBoolean("Power");
        targetTempC = tag.contains("TempC") ? tag.getDouble("TempC") : 65.0;
        vacuumPressurePa = tag.contains("VacPa") ? tag.getDouble("VacPa") : Mixture.ATM_PRESSURE_PA;
        vacuumPumpPos = tag.contains("VacPos") ? BlockPos.of(tag.getLong("VacPos")) : null;
    }

    @Override public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
