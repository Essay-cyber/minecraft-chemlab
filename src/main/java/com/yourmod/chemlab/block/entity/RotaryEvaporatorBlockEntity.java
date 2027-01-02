package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.RotaryEvaporatorBlock;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.menu.RotaryEvaporatorMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * 旋转蒸发仪 BlockEntity（双胶皮管联动：真空管路 + 冷凝水管路）：
 * - 恒温水浴加热 (25°C ~ 95°C) + 倾斜圆底瓶旋转成膜 (0 / 40 / 80 / 120 / 180 RPM)
 * - 通过克劳修斯-克拉佩龙减压沸点快速蒸干低沸点溶剂，高沸点产物浓缩保留在蒸发瓶内
 * - 通入冷凝水时溶剂 100% 冷凝滴入接收瓶回收；未通冷凝水时溶剂蒸汽逸散损失
 */
public class RotaryEvaporatorBlockEntity extends BlockEntity implements MenuProvider, ITubingTarget {
    private static final int STEP_INTERVAL = 20;
    public static final int[] RPM_PRESETS = {0, 40, 80, 120, 180};
    public static final double MIN_BATH_C = 25.0;
    public static final double MAX_BATH_C = 95.0;

    private final Mixture evapMixture = new Mixture();
    private final Mixture receivingMixture = new Mixture();

    private boolean powerOn = false;
    private double bathTargetTempC = 45.0;
    private double currentBathTempC = 25.0;
    private int rpmIndex = 2; // 默认 80 RPM

    @Nullable
    private BlockPos vacuumPumpPos = null;
    @Nullable
    private BlockPos coolingWaterPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
    private boolean hasCoolingWater = false;

    private int tickCounter = 0;
    private int evapColor = 0xDDEEFF;
    private int receivingColor = 0xDDEEFF;

    public RotaryEvaporatorBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public RotaryEvaporatorBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.ROTARY_EVAPORATOR.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, RotaryEvaporatorBlockEntity be) {
        if (level.isClientSide) return;

        double targetC = be.powerOn ? be.bathTargetTempC : 25.0;
        boolean tempMoving = Math.abs(be.currentBathTempC - targetC) >= 0.4;
        if (!be.powerOn && !tempMoving) {
            return;
        }
        if (++be.tickCounter < STEP_INTERVAL) return;
        be.tickCounter = 0;

        be.validateTubingLinks();
        boolean changed = false;

        // 1. 恒温水浴柔和升温 / 自然散热，并将热量传递给蒸发瓶内液相（蒸馏严格以蒸发瓶内温度为准）
        if (Math.abs(be.currentBathTempC - targetC) >= 0.35) {
            double diff = targetC - be.currentBathTempC;
            double step = diff > 0
                    ? Math.min(diff, Math.max(0.35, Math.min(1.8, diff * 0.10)))
                    : -Math.min(-diff, Math.max(0.25, Math.min(0.9, -diff * 0.08)));
            be.currentBathTempC += step;
            changed = true;
        }
        double bathK = be.currentBathTempC + 273.15;
        double flaskK = be.evapMixture.getTemperatureK();
        if (Math.abs(flaskK - bathK) >= 0.3) {
            double fDiff = bathK - flaskK;
            double fStep = fDiff > 0 ? Math.min(fDiff, Math.max(0.3, fDiff * 0.25)) : -Math.min(-fDiff, Math.max(0.25, -fDiff * 0.20));
            flaskK += fStep;
            be.evapMixture.setTemperatureK(flaskK);
            changed = true;
        }

        // 1.5 高能重氮/叠氮化合物热失控检测（严禁高温旋蒸蒸干重氮盐或叠氮化物！）
        if (!be.evapMixture.isEmpty() && level instanceof ServerLevel sl) {
            EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(be.evapMixture, false);
            if (hazard.isHazardous() && flaskK >= hazard.thermalExplodeTempK()) {
                be.clearAll();
                EnergeticHazardHelper.triggerExplosion(sl, pos, hazard, "旋转蒸发高温浓缩/蒸干热失控", true);
                return;
            }
            // 不稳定/不可分离物种（卡宾、苯炔、亚硝酸、亚氯酸、次氯酸等）在旋蒸浓缩过程中迅速分解/歧化
            if (UnstableSpeciesHelper.tickContainerDecay(sl, pos, be.evapMixture, null, false).changed()) {
                changed = true;
            }
        }

        // 2. 多组分气液平衡旋转减压蒸发（含水合沸点校正、拉乌尔分压比权重与乙醇-水共沸限制）
        if (be.powerOn && !be.evapMixture.isEmpty()) {
            double totalMoles = be.evapMixture.getTotalMoles();
            java.util.List<double[]> weights = new java.util.ArrayList<>();
            java.util.List<String> keys = new java.util.ArrayList<>();
            java.util.List<Double> bps = new java.util.ArrayList<>();
            double lowestEffBp = Double.MAX_VALUE;
            double sumW = 0.0;

            for (String smiles : List.copyOf(be.evapMixture.getPresentSpecies())) {
                if (!UnstableSpeciesHelper.isDistillationOrTrapAllowed(smiles)) continue; // 不可分离物种严禁旋蒸蒸出
                Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
                if (infoOpt.isEmpty()) continue;
                CompoundInfo c = infoOpt.get();
                // 统一走 CompoundInfo.isIonicSalt()（排除真实离子盐，放行共价二聚体与中性二茂铁）
                if (c.isIonicSalt()) continue;
                // 固态晶体或高熔点固体留在蒸发瓶内结晶，不参与旋蒸蒸出
                if (c.meltingPointK() > flaskK + 2.0) continue;
                double mol = be.evapMixture.getMoles(smiles);
                if (mol <= Mixture.EPSILON_MOLES) continue;
                double effBp = ChemPhysics.effectiveSolutionBoilingPointK(smiles, c.boilingPointK(), be.evapMixture, be.vacuumPressurePa);
                double ratio = (mol / Math.max(0.05, totalMoles)) * Math.exp(10.58 * (1.0 - effBp / Math.max(150.0, flaskK)));
                if (effBp < lowestEffBp) lowestEffBp = effBp;
                if (flaskK >= effBp || ratio >= 0.03) {
                    keys.add(smiles);
                    bps.add(effBp);
                    double w = Math.max(1e-9, ratio);
                    weights.add(new double[]{mol, w});
                    sumW += w;
                }
            }

            if (!keys.isEmpty() && sumW > 0.0 && flaskK >= lowestEffBp) {
                double excessK = Math.max(0.5, flaskK - lowestEffBp);
                double rpmFactor = 1.0 + (be.getRotationRpm() / 80.0); // 0 RPM->1.0x, 180 RPM->3.25x
                double vacBoost = be.isUnderVacuum() ? 1.5 : 0.55;
                double budget = (0.015 + Math.min(0.035, excessK * 0.0018)) * rpmFactor * vacBoost;

                java.util.Map<String, Double> vaporTake = new java.util.LinkedHashMap<>();
                for (int i = 0; i < keys.size(); i++) {
                    String smi = keys.get(i);
                    double mol = weights.get(i)[0];
                    double w = weights.get(i)[1];
                    double take = Math.min(mol, budget * (w / sumW));
                    if (take > Mixture.EPSILON_MOLES) {
                        vaporTake.put(smi, take);
                    }
                }
                ChemPhysics.applyAzeotropeLimits(vaporTake, be.evapMixture);

                for (java.util.Map.Entry<String, Double> e : vaporTake.entrySet()) {
                    String smi = e.getKey();
                    double rate = Math.min(be.evapMixture.getMoles(smi), e.getValue());
                    if (rate <= Mixture.EPSILON_MOLES) continue;
                    be.evapMixture.consumeSpecies(smi, rate);
                    if (be.hasCoolingWater) {
                        // 蛇形冷凝柱已通冷却水：100% 回收至接收瓶
                        be.receivingMixture.addSpecies(smi, rate, Mixture.ROOM_TEMP_K);
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.DRIPPING_WATER,
                                    pos.getX() + 0.72, pos.getY() + 0.56, pos.getZ() + 0.5,
                                    2, 0.03, 0.03, 0.03, 0.0);
                        }
                    } else {
                        // 未通冷凝水：仅 10% 残余冷凝，其余 90% 挥发逸散
                        be.receivingMixture.addSpecies(smi, rate * 0.10, Mixture.ROOM_TEMP_K);
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.CLOUD,
                                    pos.getX() + 0.68, pos.getY() + 0.98, pos.getZ() + 0.5,
                                    2, 0.06, 0.05, 0.06, 0.01);
                        }
                    }
                    changed = true;
                }
            }
        }

        if (changed) {
            be.recomputeColors();
            be.syncToClient();
        }
    }

    public double computeLowestEffectiveBpC() {
        double flaskK = evapMixture.getTemperatureK();
        double bubbleK = ChemPhysics.computeMixtureBubblePointK(
                evapMixture,
                vacuumPressurePa,
                s -> ChemDatabase.getInstance().getCompound(s)
                        .map(c -> !c.isIonicSalt() && c.meltingPointK() <= flaskK + 2.0)
                        .orElse(!(s.contains(".") && (s.contains("+") || s.contains("-")))),
                s -> ChemDatabase.getInstance().getCompound(s).map(CompoundInfo::boilingPointK).orElse(373.15)
        );
        return bubbleK >= 1400.0 ? 999.0 : (bubbleK - 273.15);
    }

    public void setPowerOn(boolean on) {
        this.powerOn = on;
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            if (st.hasProperty(RotaryEvaporatorBlock.RUNNING) && st.getValue(RotaryEvaporatorBlock.RUNNING) != on) {
                level.setBlock(worldPosition, st.setValue(RotaryEvaporatorBlock.RUNNING, on), Block.UPDATE_ALL);
            }
        }
        syncToClient();
    }

    public void adjustBathTargetTempC(double delta) {
        if (!Double.isFinite(delta)) return;
        this.bathTargetTempC = Math.max(MIN_BATH_C, Math.min(MAX_BATH_C, this.bathTargetTempC + delta));
        syncToClient();
    }

    public void cycleRpm() {
        this.rpmIndex = (this.rpmIndex + 1) % RPM_PRESETS.length;
        syncToClient();
    }

    public void pourIntoEvapFlask(Mixture incoming) {
        evapMixture.mergeFrom(incoming);
        recomputeColors();
        syncToClient();
    }

    public Mixture takeEvapMixture() {
        Mixture out = evapMixture.copy();
        evapMixture.clear();
        recomputeColors();
        syncToClient();
        return out;
    }

    public Mixture takeReceivingMixture() {
        Mixture out = receivingMixture.copy();
        receivingMixture.clear();
        recomputeColors();
        syncToClient();
        return out;
    }

    public void clearAll() {
        evapMixture.clear();
        receivingMixture.clear();
        recomputeColors();
        syncToClient();
    }

    public boolean isPowerOn() { return powerOn; }
    public double getBathTargetTempC() { return bathTargetTempC; }
    public double getCurrentBathTempC() { return currentBathTempC; }
    public int getRotationRpm() { return RPM_PRESETS[Math.max(0, Math.min(rpmIndex, RPM_PRESETS.length - 1))]; }
    public boolean isRotating() { return powerOn && getRotationRpm() > 0; }
    public Mixture getEvapMixture() { return evapMixture; }
    public Mixture getReceivingMixture() { return receivingMixture; }
    public boolean hasEvapContent() { return !evapMixture.isEmpty(); }
    public boolean hasReceivingContent() { return !receivingMixture.isEmpty(); }
    public int getEvapColor() { return evapColor; }
    public int getReceivingColor() { return receivingColor; }
    public double getVacuumPressurePa() { return vacuumPressurePa; }
    public boolean isUnderVacuum() { return vacuumPressurePa < Mixture.ATM_PRESSURE_PA - 1000.0; }
    public boolean hasVacuumTubing() { return vacuumPumpPos != null; }
    public boolean hasCoolingWater() { return hasCoolingWater; }
    public boolean hasCoolingTubing() { return coolingWaterPos != null; }

    @Override
    public boolean acceptsVacuumTubing() { return true; }

    @Override
    public boolean acceptsCoolingWaterTubing() { return true; }

    @Nullable
    @Override
    public BlockPos getVacuumPumpPos() { return vacuumPumpPos; }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        this.vacuumPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.vacuumPumpPos == null) {
            this.vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
        }
        syncToClient();
    }

    @Nullable
    @Override
    public BlockPos getCoolingWaterPos() { return coolingWaterPos; }

    @Override
    public void setCoolingWaterPos(@Nullable BlockPos waterPos) {
        this.coolingWaterPos = waterPos != null ? waterPos.immutable() : null;
        this.hasCoolingWater = this.coolingWaterPos != null && level != null
                && ITubingTarget.isCoolingWaterFlowing(level, this.coolingWaterPos);
        syncToClient();
    }

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        double clamped = Math.max(50.0, Math.min(pressurePa, Mixture.ATM_PRESSURE_PA));
        if (Math.abs(this.vacuumPressurePa - clamped) > 5.0) {
            this.vacuumPressurePa = clamped;
            syncToClient();
        }
    }

    @Override
    public void onCoolingWaterUpdated(boolean flowing) {
        boolean next = this.coolingWaterPos != null && flowing;
        if (this.hasCoolingWater != next) {
            this.hasCoolingWater = next;
            syncToClient();
        }
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide) return;
        boolean dirty = false;
        if (vacuumPumpPos != null) {
            if (!ITubingTarget.isWithinRange(worldPosition, vacuumPumpPos)) {
                vacuumPumpPos = null;
                vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
                dirty = true;
            } else if (level.isLoaded(vacuumPumpPos)) {
                if (!ITubingTarget.isVacuumSource(level, vacuumPumpPos)) {
                    vacuumPumpPos = null;
                    vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
                    dirty = true;
                } else {
                    onVacuumPumpUpdated(ITubingTarget.getVacuumSourcePressurePa(level, vacuumPumpPos));
                }
            }
        }
        if (coolingWaterPos != null) {
            if (!ITubingTarget.isWithinRange(worldPosition, coolingWaterPos)) {
                coolingWaterPos = null;
                if (hasCoolingWater) {
                    hasCoolingWater = false;
                    dirty = true;
                }
            } else if (level.isLoaded(coolingWaterPos)) {
                boolean sourceOk = ITubingTarget.isCoolingWaterSource(level, coolingWaterPos);
                if (!sourceOk) {
                    coolingWaterPos = null;
                    if (hasCoolingWater) {
                        hasCoolingWater = false;
                        dirty = true;
                    }
                } else {
                    boolean flowing = ITubingTarget.isCoolingWaterFlowing(level, coolingWaterPos);
                    if (hasCoolingWater != flowing) {
                        hasCoolingWater = flowing;
                        dirty = true;
                    }
                }
            }
        } else if (hasCoolingWater) {
            hasCoolingWater = false;
            dirty = true;
        }
        if (dirty) syncToClient();
    }

    @Override
    public int disconnectAllTubing() {
        int count = 0;
        if (vacuumPumpPos != null) {
            ITubingTarget.unlinkFromVacuumSource(level, vacuumPumpPos, worldPosition);
            vacuumPumpPos = null;
            vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
            count++;
        }
        if (coolingWaterPos != null) {
            if (level != null && level.getBlockEntity(coolingWaterPos) instanceof VacuumPumpBlockEntity pump) {
                pump.unlinkCoolingTarget(worldPosition);
            }
            coolingWaterPos = null;
            hasCoolingWater = false;
            count++;
        }
        if (count > 0) syncToClient();
        return count;
    }

    private void recomputeColors() {
        evapColor = evapMixture.computeBlendedColor(this::lookupColor);
        receivingColor = receivingMixture.computeBlendedColor(this::lookupColor);
    }

    private int lookupColor(String smiles) {
        return ChemDatabase.getInstance().getCompound(smiles)
                .map(CompoundInfo::colorRgb)
                .orElse(0xDDEEFF);
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
        if (vacuumPumpPos != null) {
            box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        }
        if (coolingWaterPos != null) {
            box = box.minmax(new AABB(coolingWaterPos).inflate(0.5));
        }
        return box;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.rotary_evaporator");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        return new RotaryEvaporatorMenu(id, inv, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("EvapMix", evapMixture.saveToTag());
        tag.put("RecvMix", receivingMixture.saveToTag());
        tag.putBoolean("PowerOn", powerOn);
        tag.putDouble("BathTargetC", bathTargetTempC);
        tag.putDouble("BathCurrC", currentBathTempC);
        tag.putInt("RpmIdx", rpmIndex);
        tag.putDouble("VacuumPa", vacuumPressurePa);
        if (vacuumPumpPos != null) tag.putLong("VacuumPumpPos", vacuumPumpPos.asLong());
        if (coolingWaterPos != null) tag.putLong("CoolingWaterPos", coolingWaterPos.asLong());
        tag.putBoolean("HasCoolingWater", hasCoolingWater);
        tag.putInt("EvapColor", evapColor);
        tag.putInt("RecvColor", receivingColor);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("EvapMix")) evapMixture.loadFromTag(tag.getCompound("EvapMix")); else evapMixture.clear();
        if (tag.contains("RecvMix")) receivingMixture.loadFromTag(tag.getCompound("RecvMix")); else receivingMixture.clear();
        powerOn = tag.getBoolean("PowerOn");
        bathTargetTempC = tag.contains("BathTargetC") ? tag.getDouble("BathTargetC") : 45.0;
        currentBathTempC = tag.contains("BathCurrC") ? tag.getDouble("BathCurrC") : 25.0;
        rpmIndex = tag.contains("RpmIdx") ? tag.getInt("RpmIdx") : 2;
        vacuumPressurePa = tag.contains("VacuumPa") ? tag.getDouble("VacuumPa") : Mixture.ATM_PRESSURE_PA;
        vacuumPumpPos = tag.contains("VacuumPumpPos") ? BlockPos.of(tag.getLong("VacuumPumpPos")) : null;
        coolingWaterPos = tag.contains("CoolingWaterPos") ? BlockPos.of(tag.getLong("CoolingWaterPos")) : null;
        hasCoolingWater = tag.getBoolean("HasCoolingWater");
        evapColor = tag.contains("EvapColor") ? tag.getInt("EvapColor") : 0xDDEEFF;
        receivingColor = tag.contains("RecvColor") ? tag.getInt("RecvColor") : 0xDDEEFF;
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
