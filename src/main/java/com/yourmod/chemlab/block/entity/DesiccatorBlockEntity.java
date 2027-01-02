package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 磨口玻璃干燥器 BlockEntity：
 * - 底部变色硅胶珠：100% 蓝色干态 -> 吸湿后渐变为粉红；可用烘箱/再生重置
 * - 放入含水样品可彻底去除残水 O 制得无水试剂；放入灼热坩埚可无水安全冷却至室温
 * - 支持接真空泵抽真空（干燥速率加倍）
 */
public class DesiccatorBlockEntity extends BlockEntity implements ITubingTarget {
    private int silicaDryness = 100; // 100=深蓝干燥, 0=粉红吸湿饱和
    @Nullable private BlockPos vacuumPumpPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;

    public DesiccatorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.DESICCATOR.get(), pos, state);
    }

    public int getSilicaDryness() { return silicaDryness; }
    public boolean isUnderVacuum() { return vacuumPressurePa < Mixture.ATM_PRESSURE_PA * 0.9; }

    /** 执行干燥除水：扣除水分 O 并消耗少量硅胶干燥度 */
    public double dryMixture(Mixture mix) {
        if (mix == null || mix.isEmpty() || silicaDryness <= 5) return 0.0;
        double water = mix.getMoles("O");
        if (water <= Mixture.EPSILON_MOLES) return 0.0;
        mix.consumeSpecies("O", water);
        int cost = isUnderVacuum() ? 6 : 12;
        silicaDryness = Math.max(0, silicaDryness - cost);
        sync();
        return water;
    }

    public void regenerateSilica() {
        silicaDryness = 100;
        sync();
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
        tag.putInt("Silica", silicaDryness);
        tag.putDouble("VacPa", vacuumPressurePa);
        if (vacuumPumpPos != null) tag.putLong("VacPos", vacuumPumpPos.asLong());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        silicaDryness = tag.contains("Silica") ? tag.getInt("Silica") : 100;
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
