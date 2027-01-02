package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 316L 不锈钢高压反应釜核心实体（继承完整反应/平衡/溶解度/RDKit 推演引擎）：
 * - 最大安全工作压力 15.0 MPa (15,000,000 Pa)，常规玻璃烧瓶仅 0.35 MPa
 * - 默认密闭保压，内置电加热控温 (25~350°C) 与磁力耦合搅拌 (600 RPM)
 * - 支持厚壁导气橡胶管连高压气体钢瓶直充增压，或在 UI 中一键加压 (+1.0 MPa) / 放空泄压
 */
public class AutoclaveBlockEntity extends ReactionFlaskBlockEntity {
    public static final double AUTOCLAVE_MAX_SAFE_PRESSURE_PA = 15_000_000.0; // 15.0 MPa
    public static final double AUTOCLAVE_MAX_TEMP_C = 350.0;

    private boolean builtinStirring = true;

    public AutoclaveBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.AUTOCLAVE.get(), pos, state);
        this.sealed = true;
        this.magneticDriveActive = true;
        this.magneticDriveRpm = 600;
        this.stirBarShape = StirBarShape.OCTAGONAL;
    }

    @Override
    public boolean isHighPressureVessel() {
        return true;
    }

    /** 316L 高压反应釜顶部多通进气歧管：最多可同时连接 4 个高压气体钢瓶（如 Ar/N2 + H2 + CO + NH3/甲胺） */
    @Override
    public int getMaxGasCylinders() {
        return 4;
    }

    @Override
    public double getVesselVolumeLiters() {
        return 1.00;
    }

    @Override
    public double getMaxSafePressurePa() {
        return AUTOCLAVE_MAX_SAFE_PRESSURE_PA;
    }

    @Override
    public boolean isEffectivelyStirring() {
        return builtinStirring && !mixture.isEmpty();
    }

    public boolean isBuiltinStirring() {
        return builtinStirring;
    }

    public void toggleBuiltinStirring() {
        this.builtinStirring = !this.builtinStirring;
        this.magneticDriveActive = this.builtinStirring;
        this.magneticDriveRpm = this.builtinStirring ? 600 : 0;
        syncToClient();
    }

    /** UI 调温直接控制高压釜内置电加热目标温度（25~350°C），热响应平稳贴近真实 */
    @Override
    public void adjustDebugTemperatureC(double deltaC) {
        if (!Double.isFinite(deltaC)) return;
        double nextC = Math.max(25.0, Math.min(AUTOCLAVE_MAX_TEMP_C, (heaterTargetTempK - 273.15) + deltaC));
        this.heaterTargetTempK = nextC + 273.15;
        this.queryDirty = true;
        syncToClient();
    }

    @Override
    public void resetTemperatureToRoom() {
        this.heaterTargetTempK = Mixture.ROOM_TEMP_K;
        this.mixture.setTemperatureK(Mixture.ROOM_TEMP_K);
        if (isEffectivelySealed()) {
            recalculateSealedPressure();
        }
        this.queryDirty = true;
        invalidatePhaseCache();
        syncToClient();
    }

    /** 高压反应釜严禁虚空加压，必须通过厚壁导气胶管连接高压气体钢瓶真实通气增压 */
    public void adjustManualPressurePa(double deltaPa) {
        // intentionally disabled: pressure must come from real gas moles via GasCylinderBlockEntity
    }

    /** 放空阀一键泄压至常压 1.00 atm（真实排放顶空过压气体） */
    public void ventPressure() {
        ventPressureWithAmount();
    }

    /** 放空阀一键泄压至常压并返回真实排出的气体摩尔数 */
    public double ventPressureWithAmount() {
        return ventExcessHeadspaceGas(Mixture.ATM_PRESSURE_PA);
    }

    @Override
    protected void refreshBelowHeatSource(Level level, BlockPos pos) {
        // 高压反应釜自带内置电加热控温与磁力耦合搅拌，不被下方方块覆盖
        this.magneticDriveActive = this.builtinStirring;
        this.magneticDriveRpm = this.builtinStirring ? 600 : 0;
    }

    @Override
    public Component getDisplayName() {
        return Component.literal("高压反应釜 · 316L 加压合成控制台");
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("BuiltinStir", builtinStirring);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        builtinStirring = !tag.contains("BuiltinStir") || tag.getBoolean("BuiltinStir");
        this.magneticDriveActive = builtinStirring;
        this.magneticDriveRpm = builtinStirring ? 600 : 0;
        if (!this.stirBarShape.isPresent()) {
            this.stirBarShape = StirBarShape.OCTAGONAL;
        }
    }
}
