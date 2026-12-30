package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabHeaterBlock;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 实验室多型控温热源 BlockEntity：
 * - 加热磁力搅拌器 (HOTPLATE_STIRRER): 25~380°C + 300/600/900/1200/1500 RPM 磁力搅拌
 * - 恒温水浴锅 (WATER_BATH): 25~100°C 精密恒温水浴（无过热冲料风险）
 * - 油浴 / 沙浴锅 (OIL_SAND_BATH): 硅油浴 (25~220°C) 与石英沙浴 (25~400°C) 双模式一键切换
 */
public class LabHeaterBlockEntity extends BlockEntity implements ILabHeatSource {
    private static final int[] RPM_PRESETS = {300, 600, 900, 1200, 1500};

    private boolean powerOn = false;
    private double targetTempC = 60.0;
    private boolean stirring = true;
    private int stirRpm = 600;
    private boolean sandMode = false; // 仅 OIL_SAND_BATH 有效：false=硅油浴, true=沙浴

    public LabHeaterBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.LAB_HEATER.get(), pos, state);
        if (state.getBlock() instanceof LabHeaterBlock b && b.getKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
            this.targetTempC = 10.0;
        }
    }

    public LabHeaterBlock.HeaterKind getHeaterKind() {
        if (getBlockState().getBlock() instanceof LabHeaterBlock b) return b.getKind();
        return LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER;
    }

    public boolean isPowerOn() { return powerOn; }
    public double getTargetTempC() { return targetTempC; }
    public boolean isStirringSetting() { return stirring; }
    public int getStirRpmSetting() { return stirRpm; }
    public boolean isSandMode() { return sandMode; }

    /** 支持的最低设定温度（低温恒温槽 -20°C，其余常/高温热源 25°C） */
    public double getMinTempC() {
        return getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH ? -20.0 : 25.0;
    }

    @Override
    public double getMaxTempC() {
        return switch (getHeaterKind()) {
            case HOTPLATE_STIRRER -> 380.0;
            case WATER_BATH -> 100.0;
            case CHILLER_BATH -> 50.0;
            case OIL_SAND_BATH -> sandMode ? 400.0 : 220.0;
        };
    }

    @Override
    public boolean isHeatingActive() {
        if (getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
            return powerOn;
        }
        return powerOn && targetTempC > 25.5;
    }

    @Override
    public double getEffectiveTargetTempK() {
        if (!powerOn) return Mixture.ROOM_TEMP_K;
        double clamped = Math.max(getMinTempC(), Math.min(targetTempC, getMaxTempC()));
        return clamped + 273.15;
    }

    @Override
    public boolean isMagneticStirringActive() {
        LabHeaterBlock.HeaterKind kind = getHeaterKind();
        return (kind == LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER || kind == LabHeaterBlock.HeaterKind.CHILLER_BATH) && stirring;
    }

    @Override
    public int getMagneticStirRpm() {
        return isMagneticStirringActive() ? stirRpm : 0;
    }

    @Override
    public String getHeaterLabel() {
        return switch (getHeaterKind()) {
            case HOTPLATE_STIRRER -> "加热磁力搅拌器";
            case WATER_BATH -> "恒温水浴锅";
            case CHILLER_BATH -> "低温恒温槽";
            case OIL_SAND_BATH -> sandMode ? "高温沙浴锅" : "硅油浴锅";
        };
    }

    public void togglePower() {
        this.powerOn = !this.powerOn;
        applyAndPush();
    }

    public void stepTemperature(double deltaC) {
        double next = Math.max(getMinTempC(), Math.min(getMaxTempC(), Math.round(targetTempC + deltaC)));
        this.targetTempC = next;
        this.powerOn = (getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) || next > 25.5;
        applyAndPush();
    }

    public void setTargetTempC(double tempC) {
        double clamped = Math.max(getMinTempC(), Math.min(getMaxTempC(), Math.round(tempC)));
        this.targetTempC = clamped;
        this.powerOn = (getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) || clamped > 25.5;
        applyAndPush();
    }

    public void toggleStirring() {
        LabHeaterBlock.HeaterKind kind = getHeaterKind();
        if (kind != LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER && kind != LabHeaterBlock.HeaterKind.CHILLER_BATH) return;
        this.stirring = !this.stirring;
        applyAndPush();
    }

    public void cycleRpm() {
        LabHeaterBlock.HeaterKind kind = getHeaterKind();
        if (kind != LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER && kind != LabHeaterBlock.HeaterKind.CHILLER_BATH) return;
        int idx = 0;
        for (int i = 0; i < RPM_PRESETS.length; i++) {
            if (RPM_PRESETS[i] == stirRpm) { idx = i; break; }
        }
        stirRpm = RPM_PRESETS[(idx + 1) % RPM_PRESETS.length];
        stirring = true;
        applyAndPush();
    }

    public void toggleBathMedium() {
        if (getHeaterKind() != LabHeaterBlock.HeaterKind.OIL_SAND_BATH) return;
        sandMode = !sandMode;
        if (!sandMode && targetTempC > 220.0) {
            targetTempC = 220.0;
        }
        applyAndPush();
    }

    public void pushToAbove() {
        if (level == null || level.isClientSide) return;
        BlockEntity above = level.getBlockEntity(worldPosition.above());
        if (above instanceof ReactionFlaskBlockEntity flask) {
            double targetK = getEffectiveTargetTempK();
            if (flask instanceof LabVesselBlockEntity v && v.getVesselKind() == com.yourmod.chemlab.block.LabVesselBlock.VesselKind.VOLUMETRIC) {
                targetK = Math.min(targetK, 333.15);
            }
            flask.setHeaterTargetTempK(targetK);
            flask.setMagneticDrive(isMagneticStirringActive(), getMagneticStirRpm());
        }
    }

    private void applyAndPush() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            BlockState updated = state;
            if (updated.hasProperty(LabHeaterBlock.ACTIVE)) {
                updated = updated.setValue(LabHeaterBlock.ACTIVE, isHeatingActive());
            }
            if (updated.hasProperty(LabHeaterBlock.ON_BENCH)) {
                updated = updated.setValue(LabHeaterBlock.ON_BENCH, FlaskMount.isLowSupport(level.getBlockState(worldPosition.below())));
            }
            if (updated != state) {
                level.setBlock(worldPosition, updated, Block.UPDATE_ALL);
                state = updated;
            }
            pushToAbove();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("PowerOn", powerOn);
        tag.putDouble("TargetTempC", targetTempC);
        tag.putBoolean("Stirring", stirring);
        tag.putInt("StirRpm", stirRpm);
        tag.putBoolean("SandMode", sandMode);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        powerOn = tag.getBoolean("PowerOn");
        targetTempC = tag.contains("TargetTempC")
                ? tag.getDouble("TargetTempC")
                : (getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH ? 10.0 : 60.0);
        stirring = !tag.contains("Stirring") || tag.getBoolean("Stirring");
        stirRpm = tag.contains("StirRpm") ? tag.getInt("StirRpm") : 600;
        sandMode = tag.getBoolean("SandMode");
    }

    @Override
    public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
