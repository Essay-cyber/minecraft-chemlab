package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.block.ReactionFlaskBlock;
import com.yourmod.chemlab.block.ThreeNeckFlaskBlock;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.chemistry.ReactionEquilibrium;
import com.yourmod.chemlab.core.chemistry.FlaskProcesses;
import com.yourmod.chemlab.core.chemistry.ReactorPhaseModel;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;
import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.LiveChemistryEngine;
import com.yourmod.chemlab.block.GloveboxPartBlock;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.menu.ReactionFlaskMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 事件驱动型圆底烧瓶 BlockEntity（Forge 1.20.1）
 * - 支持 5 种现实 PTFE 磁力搅拌子独立存取与动力学加速
 * - 支持 3 种玻璃冷凝管（直形蒸馏收集 / 球形标准回流 / 蛇形深冷回流）
 * - 静止零开销：无脏标记、无反应且未处于沸腾/温差态时 Tick 直接早退
 */
public class ReactionFlaskBlockEntity extends BlockEntity implements MenuProvider, ITubingTarget {
    private static final int PROCESS_INTERVAL_TICKS = 20;
    private static final double GLASS_HEAT_CAPACITY_J_K = 120.0;
    private static final double DEFAULT_MOLAR_CP = 75.0;
    private static final double MAX_SAFE_PRESSURE_PA = 350_000.0;
    private static final double ALLIHN_SAFE_BP_K = 323.15; // 50°C：球形冷凝管完全无损回流阈值
    public static final double[] DRIP_RATES_MOL_S = {0.0, 0.02, 0.06, 0.15};
    public static final String[] DRIP_RATE_LABELS = {"停止", "慢滴 0.02/s", "中滴 0.06/s", "快滴 0.15/s"};

    protected final Mixture mixture = new Mixture();
    protected final Mixture distillate = new Mixture();
    /** 恒压滴液漏斗储液腔（单口烧瓶顶口滴液漏斗与三颈烧瓶左口滴液漏斗共用） */
    protected final Mixture dropperMixture = new Mixture();
    protected int dripRateLevel = 0;
    protected int cachedDropperColor = 0xDDEEFF;

    protected double heaterTargetTempK = Mixture.ROOM_TEMP_K;
    protected double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
    @Nullable
    protected BlockPos vacuumPumpPos = null;
    @Nullable
    protected BlockPos coolingWaterPos = null;
    protected boolean hasCoolingWater = false;
    /** 多路高压气体钢瓶连接列表（圆底烧瓶 2 路 / 三颈瓶 3 路 / 316L 高压反应釜 4 路） */
    protected final java.util.List<BlockPos> gasCylinderPositions = new java.util.ArrayList<>();
    protected final java.util.Set<String> activeGasSmilesSet = new java.util.LinkedHashSet<>();
    protected String activeGasSmiles = "";
    protected boolean gasSupplyActive = false;
    protected boolean inGloveboxInert = false;
    protected String gloveboxGasSmiles = "";
    /** 光化学照射状态（由周边光化学反应灯 / 紫外分析灯 / 露天强日光实时驱动） */
    protected boolean photochemIrradiated = false;
    protected int photochemWavelengthNm = 0;
    protected String photochemSourceLabel = "";
    protected CondenserType condenserType = CondenserType.NONE;
    /** 串接在蒸馏头/克莱森蒸馏头/刺形分馏柱支臂的直型冷凝管，或串接在 Dean-Stark 分水器顶部的回流冷凝管 */
    protected CondenserType secondaryCondenser = CondenserType.NONE;
    protected boolean sealed = false;
    protected boolean magneticDriveActive = false;
    protected int magneticDriveRpm = 0;
    protected StirBarShape stirBarShape = StirBarShape.NONE;

    protected boolean queryDirty = true;
    protected double lastQueriedTempK = -1.0;
    @Nullable
    protected ReactionRecord activeReaction = null;
    private List<ReactionRecord> activeReactions = List.of();
    private List<ReactionRecord> lastBatch = List.of();
    private List<String> processNames = List.of();
    private String vaporStatus = "";
    private String lastLiveSubset = "";
    @Nullable
    protected String syncedReactionName = null;
    protected boolean equilibriumReached = false;
    @Nullable
    protected String equilibriumHint = null;
    protected double syncedEquilibriumK = -1.0;
    protected double syncedQuotientQ = -1.0;
    protected int tickCounter = 0;
    private boolean tickStaggered = false;
    private int photochemScanCooldown = 0;
    private boolean receiversSyncedOnLoad = false;

    protected int cachedLiquidColor = 0xFFFFFF;
    protected boolean isReactingClient = false;
    protected boolean liveLookupInProgress = false;
    /** 固液溶解进度 [0.0, 1.0]：兼容汇总字段，底层按物种独立存储在 speciesDissolution */
    protected double dissolutionProgress = 1.0;
    /** 各固态物种独立溶解进度 [0.0, 1.0]，避免新倒入固体把已溶好的其他物种进度打回 0.45 */
    protected final java.util.Map<String, Double> speciesDissolution = new java.util.LinkedHashMap<>();
    /** 密闭状态下背景空气基准压强与参考温度（不含当前自由顶空气体分压） */
    protected double sealedBasePressurePa = Mixture.ATM_PRESSURE_PA;
    protected double sealedRefTempK = Mixture.ROOM_TEMP_K;
    /** 当前多相反应动力学/传质提示（供客户端界面展示） */
    protected String phaseKineticsHint = "";
    private transient ReactorPhaseModel.PhaseSnapshot cachedPhaseSnapshot = null;
    private transient int cachedPhaseKey = 0;
    private transient long cachedPhaseTime = -1L;

    public ReactionFlaskBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ReactionFlaskBlockEntity be) {
        if (level.isClientSide) return;

        if (!be.tickStaggered) {
            be.tickStaggered = true;
            be.tickCounter = Math.floorMod(pos.hashCode(), PROCESS_INTERVAL_TICKS);
        }
        // Advance the clock even for idle flasks. The former early return divided
        // the 40-tick heat-source probe by another factor of 20.
        if (++be.tickCounter < PROCESS_INTERVAL_TICKS) return;
        be.tickCounter = 0;
        if (!be.receiversSyncedOnLoad) {
            be.receiversSyncedOnLoad = true;
            be.notifyNearbyReceivingFlasks();
        }
        if (be.mixture.isEmpty() && !be.queryDirty && !be.hasSubClassPendingWork()
                && !be.hasDropperPendingWork() && be.gasCylinderPositions.isEmpty()
                && be.heaterTargetTempK == Mixture.ROOM_TEMP_K
                && Math.abs(be.mixture.getTemperatureK()-Mixture.ROOM_TEMP_K)<0.35
                && (level.getGameTime()/PROCESS_INTERVAL_TICKS)%2!=0) return;

        be.refreshBelowHeatSource(level, pos);
        be.validateTubingLinks();
        boolean envChanged = be.refreshGloveboxEnvironment();
        boolean photoChanged = false;
        if (be.mixture.isEmpty()) {
            be.photochemScanCooldown = 0;
        } else if (--be.photochemScanCooldown <= 0) {
            be.photochemScanCooldown = 3;
            photoChanged = be.refreshPhotochemEnvironment();
        }
        boolean dripChanged = be.tickDropper((ServerLevel) level, pos);
        boolean dissolveChanged = be.tickDissolution();
        boolean visualChanged = be.tickSubClass((ServerLevel) level, pos) || envChanged || photoChanged || dripChanged || dissolveChanged;

        double oldTemp = be.mixture.getTemperatureK();
        // 冷凝水只作用于上方冷凝管冷却蒸汽，绝不拉低反应容器自身温度；容器温度由下方加热装置决定
        double targetTemp = be.heaterTargetTempK;

        // 真实沸腾潜热钳位：敞口/蒸馏体系若存在尚未蒸干的液态低沸点组分，容器温度会被沸腾吸热稳定在当前液相沸点附近
        double lowestLiquidBp = (!be.isEffectivelySealed() && !be.mixture.isEmpty())
                ? be.computeLowestBoilingPointK() : Double.MAX_VALUE;
        if (lowestLiquidBp < 1400.0 && targetTemp > lowestLiquidBp + 1.5) {
            targetTemp = lowestLiquidBp + 1.5;
        }

        if (Math.abs(oldTemp - targetTemp) >= 0.35) {
            double diff = targetTemp - oldTemp;
            double heatCapacity = be.computeEffectiveHeatCapacity(be.getPhaseSnapshot(), oldTemp, targetTemp);
            double stepK;
            if (diff > 0) {
                // 真实电热套功率 + 体系热容升温（装液越多升温越平稳，开磁力搅拌加快对流传热 1.4~1.7×）
                double basePowerW = be.isEffectivelyStirring()
                        ? (360.0 + (be.stirBarShape.getHeatTransferRate() - 0.15) * 2200.0)
                        : 220.0;
                double pidScale = Math.min(1.0, Math.max(0.22, diff / 28.0));
                double maxDelta = Math.min(3.8, Math.max(0.30, (basePowerW * pidScale) / heatCapacity));
                stepK = Math.min(diff, maxDelta);
            } else {
                // 下方放置冰水浴/丙酮-干冰浴(-78°C)/液氮浴时按高效液浴换热降温，否则按空气自然散热
                boolean deepCryoBath = targetTemp <= 233.15; // <= -40°C（丙酮-干冰浴 / 液氮浴）
                boolean activeCryoBath = targetTemp < Mixture.ROOM_TEMP_K - 2.0;
                double coolPowerW = deepCryoBath ? 760.0 : (activeCryoBath ? 560.0 : 180.0);
                double coolScale = Math.min(1.0, Math.max(0.22, -diff / 30.0));
                double maxDrop = Math.min(deepCryoBath ? 9.5 : (activeCryoBath ? 6.5 : 2.4),
                        Math.max(0.25, (coolPowerW * coolScale) / heatCapacity));
                stepK = -Math.min(-diff, maxDrop);
            }
            double nextTemp = oldTemp + stepK;
            // 常规加热严禁超过加热装置设定温度
            if (diff > 0 && nextTemp > targetTemp) {
                nextTemp = targetTemp;
            }
            be.mixture.setTemperatureK(nextTemp);
            visualChanged = true;
            // 温变 >= 2.0K 或抵达目标温度时才重查反应库，避免升降温期间每 tick 冗余查询
            if (Math.abs(nextTemp - be.lastQueriedTempK) >= 2.0
                    || (Math.abs(nextTemp - targetTemp) < 0.35 && nextTemp != be.lastQueriedTempK)) {
                be.queryDirty = true;
            }
        }

        // 密闭容器实时同步真实总气压（背景气热胀 + 顶空理想气体 + 液相饱和蒸气压）与过压预警/爆炸
        if (be.isEffectivelySealed() && !be.mixture.isEmpty()) {
            double prevP = be.mixture.getPressurePa();
            if (!be.recalculateSealedPressureAndCheckBurst((ServerLevel) level, pos)) {
                return; // 已发生真实过压爆釜
            }
            if (Math.abs(be.mixture.getPressurePa() - prevP) > 2500.0) {
                visualChanged = true;
            }
        }

        // 重氮盐/重氮烷/叠氮化物等高能化合物热失控与机械撞击检测（严格依据容器内真实温度！）
        if (be.processEnergeticHazards((ServerLevel) level, pos)) {
            return; // 发生爆炸容器已毁
        }

        if (be.queryDirty) {
            be.refreshActiveReaction();
            visualChanged = true;
        }

        if (!be.activeReactions.isEmpty()) {
            if (!be.stepReactions((ServerLevel) level, pos)) return;
            visualChanged = true;
        }
        // 不稳定/不可分离物种（卡宾、苯炔、亚硝酸、亚氯酸、次氯酸、Simmons-Smith 类卡宾等）原位寿命与自发二聚/歧化衰变
        if (!be.mixture.isEmpty()) {
            UnstableSpeciesHelper.DecayResult decay = UnstableSpeciesHelper.tickContainerDecay(
                    (ServerLevel) level, pos, be.mixture, be.activeReactions, be.isEffectivelySealed());
            if (decay.changed()) {
                if (decay.formedNewProducts()) {
                    be.queryDirty = true;
                }
                visualChanged = true;
            }
        }
        String previousVapor = be.vaporStatus;
        be.vaporStatus = "";

        // 按所装配冷凝管类型处理挥发 / 蒸馏收集 / 分级回流
        if (!be.isEffectivelySealed() && !be.mixture.isEmpty()) {
            if (be.processVaporWithCondenser((ServerLevel) level, pos)) {
                be.queryDirty = true;
                visualChanged = true;
            }
        }

        if (visualChanged || !previousVapor.equals(be.vaporStatus)) {
            be.recomputeClientColor();
            be.syncToClient();
        }
    }

    protected boolean hasSubClassPendingWork() {
        return false;
    }

    protected boolean tickSubClass(ServerLevel level, BlockPos pos) {
        return false;
    }

    /** 是否为高压耐压反应容器（如 316L 不锈钢高压反应釜） */
    public boolean isHighPressureVessel() {
        return false;
    }

    /** 容器最大安全耐压上限 (Pa)：普通玻璃烧瓶 0.35 MPa，高压反应釜 15.0 MPa */
    public double getMaxSafePressurePa() {
        return MAX_SAFE_PRESSURE_PA;
    }

    /** 容器标称内部容积（L）：圆底烧瓶 0.50 L，高压反应釜 1.00 L */
    public double getVesselVolumeLiters() {
        return 0.50;
    }

    /** 获取当前实时四相快照（按组分/温压/溶解进度指纹懒缓存，零每帧重复解算开销） */
    public ReactorPhaseModel.PhaseSnapshot getPhaseSnapshot() {
        int key = mixture.getMolesView().hashCode();
        key = 31 * key + Double.hashCode(Math.round(mixture.getTemperatureK() * 10.0) / 10.0);
        key = 31 * key + Double.hashCode(Math.round(mixture.getPressurePa() / 1000.0));
        key = 31 * key + speciesDissolution.hashCode();
        key = 31 * key + Double.hashCode(dissolutionProgress);
        if (cachedPhaseSnapshot == null || cachedPhaseKey != key) {
            cachedPhaseSnapshot = ReactorPhaseModel.resolve(mixture, speciesDissolution, getVesselVolumeLiters());
            cachedPhaseKey = key;
            cachedPhaseTime = System.nanoTime();
        }
        return cachedPhaseSnapshot;
    }

    protected void invalidatePhaseCache() {
        cachedPhaseSnapshot = null;
        cachedPhaseKey = 0;
    }

    public String getPhaseKineticsHint() {
        return phaseKineticsHint;
    }

    public java.util.Map<String, Double> getSpeciesDissolutionView() {
        return java.util.Collections.unmodifiableMap(speciesDissolution);
    }

    /** 计算分相热容（固/液/气差异 + 主组分熔点/凝固点相变潜热缓冲） */
    protected double computeEffectiveHeatCapacity(ReactorPhaseModel.PhaseSnapshot snap, double oldTemp, double targetTemp) {
        double baseCp = GLASS_HEAT_CAPACITY_J_K
                + snap.solidMoles() * 55.0
                + snap.liquidMoles() * 78.0
                + snap.gasMoles() * 29.0;
        double minT = Math.min(oldTemp, targetTemp) - 2.0;
        double maxT = Math.max(oldTemp, targetTemp) + 2.0;
        for (Map.Entry<String, Double> e : mixture.getMolesView().entrySet()) {
            if (e.getValue() < 0.08) continue;
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(e.getKey());
            if (infoOpt.isEmpty() || infoOpt.get().isIonicSalt()) continue;
            double mp = infoOpt.get().meltingPointK();
            if (mp >= 150.0 && mp <= 800.0 && Math.abs(oldTemp - mp) <= 2.0 && mp >= minT && mp <= maxT) {
                return baseCp * 2.6;
            }
        }
        return baseCp;
    }

    /** 根据四相快照重新计算密闭容器真实总气压（背景气热胀 + 顶空理想气体 + 液相饱和蒸气压） */
    public double recalculateSealedPressure() {
        if (!isEffectivelySealed()) {
            return mixture.getPressurePa();
        }
        invalidatePhaseCache();
        ReactorPhaseModel.PhaseSnapshot snap = ReactorPhaseModel.resolve(mixture, speciesDissolution, getVesselVolumeLiters());
        double nextP = ReactorPhaseModel.computeSealedPressurePa(
                snap, mixture.getTemperatureK(), sealedBasePressurePa, sealedRefTempK, getVesselVolumeLiters());
        mixture.setPressurePa(nextP);
        invalidatePhaseCache();
        return nextP;
    }

    /** 同步密闭气压并执行过压预警与爆釜判定（返回 false 表示容器已炸毁） */
    protected boolean recalculateSealedPressureAndCheckBurst(ServerLevel level, BlockPos pos) {
        double p = recalculateSealedPressure();
        double maxSafe = getMaxSafePressurePa();
        if (p > maxSafe) {
            level.explode(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    isHighPressureVessel() ? 3.5f : 2.0f, Level.ExplosionInteraction.BLOCK);
            return false;
        }
        if (p >= maxSafe * 0.80 && (level.getGameTime() / PROCESS_INTERVAL_TICKS) % 3 == 0) {
            net.minecraft.network.chat.Component warn = net.minecraft.network.chat.Component.literal(
                    String.format("[超压危险警告] 容器内压已达 %.2f MPa (安全上限 %.2f MPa)，请立即泄压或降温！",
                            p / 1_000_000.0, maxSafe / 1_000_000.0))
                    .withStyle(net.minecraft.ChatFormatting.RED);
            AABB alertBox = new AABB(pos).inflate(10.0);
            for (Player pl : level.getEntitiesOfClass(Player.class, alertBox)) {
                pl.displayClientMessage(warn, true);
            }
        }
        return true;
    }

    /** 放空阀按压差真实排出顶空自由气体，返回实际排出的总摩尔数 */
    public double ventExcessHeadspaceGas(double targetPressurePa) {
        double safeTarget = Math.max(100.0, targetPressurePa);
        invalidatePhaseCache();
        ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
        double curP = mixture.getPressurePa();
        double vented = 0.0;

        if (curP > safeTarget + 1000.0 && snap.gasMoles() > Mixture.EPSILON_MOLES) {
            double releaseFrac;
            if (safeTarget <= Mixture.ATM_PRESSURE_PA + 5000.0) {
                // 放空至常压：仅保留溶解在液相中的量与极少常压顶空残气（≤0.02 mol）
                double keepGas = Math.min(0.02, snap.gasMoles());
                releaseFrac = Math.max(0.0, Math.min(1.0, (snap.gasMoles() - keepGas) / snap.gasMoles()));
            } else {
                releaseFrac = Math.max(0.0, Math.min(0.98,
                        (curP - safeTarget) / Math.max(1.0, curP - Mixture.ATM_PRESSURE_PA * 0.2)));
            }
            for (Map.Entry<String, Double> e : snap.gasMap().entrySet()) {
                double take = e.getValue() * releaseFrac;
                if (take > Mixture.EPSILON_MOLES) {
                    mixture.consumeSpecies(e.getKey(), take);
                    vented += take;
                }
            }
        }

        // 2. 高温超压饱和蒸气泄压：真实闪蒸排出一部分液相蒸汽并降温至目标压强对应泡点，避免压力下一秒弹回
        snap = getPhaseSnapshot();
        if (snap.hasLiquid()) {
            double curTempK = mixture.getTemperatureK();
            double targetBpK = ReactorPhaseModel.computeHeterogeneousBubblePointK(snap, safeTarget);
            if (targetBpK < 1200.0 && targetBpK < curTempK - 1.0) {
                double excessK = curTempK - targetBpK;
                double cp = computeEffectiveHeatCapacity(snap, curTempK, targetBpK);
                double flashBudget = Math.min(snap.liquidMoles() * 0.30,
                        Math.max(0.02, (excessK * cp) / (10.6 * 8.314 * Math.max(200.0, targetBpK))));
                Map<String, Double> flashed = snap.twoLiquidPhases()
                        ? ReactorPhaseModel.computeHeterogeneousVapor(snap, curTempK, safeTarget, flashBudget, 1.0)
                        : FlaskProcesses.vapor(vaporSources(), curTempK, flashBudget, 1.0);
                for (Map.Entry<String, Double> e : flashed.entrySet()) {
                    double take = Math.min(mixture.getMoles(e.getKey()), e.getValue());
                    if (take > Mixture.EPSILON_MOLES) {
                        mixture.consumeSpecies(e.getKey(), take);
                        vented += take;
                    }
                }
                mixture.setTemperatureK(targetBpK);
                invalidatePhaseCache();
            }
        }

        sealedBasePressurePa = safeTarget;
        sealedRefTempK = mixture.getTemperatureK();
        mixture.setPressurePa(safeTarget);
        invalidatePhaseCache();
        queryDirty = true;
        recomputeClientColor();
        syncToClient();
        return vented;
    }

    /**
     * 由高压气体钢瓶向容器真实通气：
     * - 密闭容器：按目标出口表压与当前容器压力的压差计算所需顶空气体摩尔数，真实写入 mixture 并重新计算总压（含 N2/Ar 惰性气！）
     * - 敞口容器：反应性气体按液相溶解上限 + 气膜缓冲封顶，不无限堆积
     * @return 实际进入容器的气体摩尔数
     */
    public double feedGasWithPressureLimit(String smiles, double maxFlowMol, double targetOutletPa) {
        if (smiles == null || smiles.isBlank() || maxFlowMol <= Mixture.EPSILON_MOLES) return 0.0;
        if (isEffectivelySealed()) {
            double cap = isHighPressureVessel() ? (getMaxSafePressurePa() * 0.88) : 300_000.0;
            double goalPa = Math.max(Mixture.ATM_PRESSURE_PA, Math.min(cap, targetOutletPa));
            double curPa = mixture.getPressurePa();
            if (curPa >= goalPa - 2000.0) {
                return 0.0;
            }
            ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
            double neededMol = ReactorPhaseModel.molesForDeltaPressurePa(
                    goalPa - curPa, mixture.getTemperatureK(), snap.headspaceVolumeL());
            double actual = Math.min(maxFlowMol, neededMol);
            if (actual <= Mixture.EPSILON_MOLES) {
                return 0.0;
            }
            this.activeGasSmilesSet.add(smiles);
            this.activeGasSmiles = smiles;
            this.gasSupplyActive = true;
            mixture.addSpecies(smiles, actual, Mixture.ROOM_TEMP_K);
            recalculateSealedPressure();
            markChemistryDirty();
            return actual;
        } else {
            // 敞口容器：按该气体真实常压亨利溶解容量 + 极小鼓泡气膜上限控制，杜绝难溶气体堆积
            ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
            double existing = mixture.getMoles(smiles);
            double maxOpenCap = ReactorPhaseModel.estimateOpenVesselGasCap(smiles, snap);
            if (existing >= maxOpenCap) {
                return 0.0;
            }
            double actual = Math.min(maxFlowMol, maxOpenCap - existing);
            if (actual <= Mixture.EPSILON_MOLES) {
                return 0.0;
            }
            this.activeGasSmilesSet.add(smiles);
            this.activeGasSmiles = smiles;
            this.gasSupplyActive = true;
            mixture.addSpecies(smiles, actual, Mixture.ROOM_TEMP_K);
            markChemistryDirty();
            return actual;
        }
    }

    /** 兼容旧调用：不再虚空直接修改压力，仅返回当前状态 */
    @Deprecated
    public void pressurizeFromCylinder(double targetOutletPa) {
        // 已由 feedGasWithPressureLimit 接管真实充气加压，严禁无气体输入虚空改压
    }

    public boolean isEffectivelySealed() {
        return sealed || condenserType == CondenserType.STOPPER || condenserType == CondenserType.RUBBER_SEPTUM;
    }

    private void refreshActiveReaction() {
        refreshActiveReaction(true, null);
    }

    private void refreshActiveReaction(boolean allowLivePredict) {
        refreshActiveReaction(allowLivePredict, null);
    }

    private void refreshActiveReaction(boolean allowLivePredict, @Nullable net.minecraft.server.level.ServerPlayer requester) {
        this.queryDirty = false;
        this.lastQueriedTempK = mixture.getTemperatureK();

        if (mixture.isEmpty()) {
            lastLiveSubset = "";
            selectReactions(List.of());
            this.lastBatch = List.of();
            this.syncedReactionName = null;
            this.equilibriumReached = false;
            this.equilibriumHint = null;
            this.syncedEquilibriumK = -1.0;
            this.syncedQuotientQ = -1.0;
            this.phaseKineticsHint = "";
            this.liveLookupInProgress = false;
            if (requester != null) {
                requester.displayClientMessage(
                        net.minecraft.network.chat.Component.literal("[烧瓶检索] 容器为空，请先加入反应物")
                                .withStyle(net.minecraft.ChatFormatting.GRAY), true);
            }
            return;
        }

        java.util.Set<String> effCatalysts = getEffectiveCatalysts();
        List<ReactionRecord> matches = new ArrayList<>(ChemDatabase.getInstance().queryExecutableReactions(
                mixture,
                effCatalysts,
                mixture.getTemperatureK(),
                mixture.hasWater()
        ));
        ReactorPhaseModel.PhaseSnapshot phaseSnap = getPhaseSnapshot();
        boolean sealedNow = isEffectivelySealed();
        java.util.Set<Integer> fwdIds = new java.util.HashSet<>();
        for (ReactionRecord r : matches) {
            if (r.id() > 0 && ReactionEquilibrium.evaluate(r, mixture, condenserType, hasCoolingWater, phaseSnap, sealedNow).status()
                    == ReactionEquilibrium.Status.CAN_PROCEED) {
                fwdIds.add(r.id());
            }
        }
        // 补充可逆反应的合成逆通道（经 reaction_products 倒排索引），并过滤与显式库记录重复的方程式
        List<ReactionRecord> synthRevs = ChemDatabase.getInstance().querySyntheticReverseReactions(
                mixture, effCatalysts, mixture.getTemperatureK(), mixture.hasWater(), fwdIds, sealedNow
        );
        for (ReactionRecord rev : synthRevs) {
            boolean dup = false;
            for (ReactionRecord existing : matches) {
                if (existing.reactants().keySet().equals(rev.reactants().keySet())
                        && existing.products().keySet().equals(rev.products().keySet())) {
                    dup = true;
                    break;
                }
            }
            if (!dup) matches.add(rev);
        }
        // 让正常合成/捕获通道优先于“失活/二聚失活/水解失活”自毁通道（配合 FlaskProcesses.compatible 防止同锅抢料）
        matches.sort(java.util.Comparator.comparingInt(r -> {
            String n = r.name() == null ? "" : r.name();
            if (n.contains("失活")) return 2;
            if (r.products().containsKey("Cl[C]Cl") || r.products().containsKey("Br[C]Br")) return 1;
            return 0;
        }));

        List<ReactionRecord> selected = new ArrayList<>();
        String eqHintFound = null;
        String blockedHintFound = null;
        boolean anyAtEquilibrium = false;
        double activeEqK = -1.0, activeEqQ = -1.0;
        double pausedEqK = -1.0, pausedEqQ = -1.0;

        for (ReactionRecord candidate : matches) {
            // 防止未知/实时推演反应与刚刚完成或平衡的反应互为正逆反应造成死循环乒乓
            if (lastBatch.stream().anyMatch(prev -> ReactionEquilibrium.isReversePair(prev, candidate))
                    && !ReactionEquilibrium.isEquilibriumControlled(candidate, sealedNow)) {
                anyAtEquilibrium = true;
                if (eqHintFound == null) {
                    eqHintFound = "已达化学平衡(避免逆反应反复消耗)";
                }
                continue;
            }
            ReactionEquilibrium.Evaluation eval = ReactionEquilibrium.evaluate(
                    candidate, mixture, condenserType, hasCoolingWater, phaseSnap, sealedNow
            );
            if (eval.status() == ReactionEquilibrium.Status.CAN_PROCEED) {
                if (FlaskProcesses.compatible(selected, candidate)) {
                    selected.add(candidate);
                    if (activeEqK < 0.0 && eval.reversible() && Double.isFinite(eval.equilibriumK())) {
                        activeEqK = eval.equilibriumK();
                        activeEqQ = eval.quotientQ();
                    }
                }
            } else if (eval.status() == ReactionEquilibrium.Status.AT_EQUILIBRIUM) {
                anyAtEquilibrium = true;
                if (eqHintFound == null) {
                    eqHintFound = eval.hintZh();
                }
                if (pausedEqK < 0.0 && eval.reversible() && Double.isFinite(eval.equilibriumK())) {
                    pausedEqK = eval.equilibriumK();
                    pausedEqQ = eval.quotientQ();
                }
            } else if (eval.status() == ReactionEquilibrium.Status.BLOCKED_BY_CONDITION && blockedHintFound == null) {
                blockedHintFound = eval.hintZh();
            }
        }

        selectReactions(selected);
        ReactionRecord chosen = activeReaction;
        if (allowLivePredict && !matches.isEmpty() && level instanceof ServerLevel sl) {
            // 仅排除真正正在执行的反应底物；已平衡或受阻反应物仍允许与新试剂/单分子关环触发 L2 推演
            var idle = new java.util.TreeSet<>(mixture.getPresentSpecies());
            for (var r : selected) idle.removeAll(r.reactants().keySet());
            long tempBucket = Math.round(mixture.getTemperatureK() / 2.0) * 2L;
            String key = idle + "|" + effCatalysts + "|" + tempBucket + "|" + mixture.hasWater();
            if (!idle.isEmpty() && !key.equals(lastLiveSubset)) {
                lastLiveSubset = key;
                LiveChemistryEngine.requestFlaskPredictionAsync(sl,idle,effCatalysts,
                        mixture.getTemperatureK(),mixture.hasWater(),found -> {
                            if (!isRemoved() && found.isPresent()) queryDirty=true;
                        });
            }
        }
        this.equilibriumReached = (chosen == null && anyAtEquilibrium);
        this.equilibriumHint = this.equilibriumReached ? eqHintFound : (chosen == null ? blockedHintFound : null);
        if (chosen != null) {
            this.syncedEquilibriumK = activeEqK;
            this.syncedQuotientQ = activeEqQ;
        } else if (this.equilibriumReached) {
            this.syncedEquilibriumK = pausedEqK;
            this.syncedQuotientQ = pausedEqQ;
        } else {
            this.syncedEquilibriumK = -1.0;
            this.syncedQuotientQ = -1.0;
        }
        if (chosen == null) {
            this.phaseKineticsHint = "";
        }

        // 只要尚未命中可执行反应，即使存在已平衡/受阻的 L1 反应，仍允许异步触发 L2 推演（受 negativeCache/inFlight 节流）
        if (this.activeReaction != null || !allowLivePredict) {
            this.liveLookupInProgress = false;
            if (requester != null) {
                if (this.activeReaction != null) {
                    requester.displayClientMessage(
                            net.minecraft.network.chat.Component.literal("[烧瓶检索] 已匹配反应: "
                                    + RealisticSynthesisManager.displayReactionName(level, this.activeReaction))
                                    .withStyle(net.minecraft.ChatFormatting.GREEN), false);
                } else if (this.equilibriumReached) {
                    requester.displayClientMessage(
                            net.minecraft.network.chat.Component.literal("[烧瓶检索] 体系已达平衡: " + (this.equilibriumHint != null ? this.equilibriumHint : "化学平衡"))
                                    .withStyle(net.minecraft.ChatFormatting.AQUA), false);
                } else if (blockedHintFound != null) {
                    requester.displayClientMessage(
                            net.minecraft.network.chat.Component.literal("[反应条件不足] " + blockedHintFound)
                                    .withStyle(net.minecraft.ChatFormatting.GOLD), false);
                }
            }
            return;
        }

        // L2/L3：本地库未命中时，后台异步触发 RDKit SMARTS / 纯 Java 规则引擎 + PubChem 2D 坐标实时推演
        if (this.level instanceof ServerLevel sl) {
            boolean scheduled = LiveChemistryEngine.requestFlaskPredictionAsync(
                    sl,
                    mixture.getPresentSpecies(),
                    effCatalysts,
                    mixture.getTemperatureK(),
                    mixture.hasWater(),
                    discoveredOpt -> {
                        if (this.isRemoved()) return;
                        this.liveLookupInProgress = false;
                        if (discoveredOpt.isPresent()) {
                            // 仅重查 L1（禁止回调重入 L2，杜绝死循环）；若未持久化则直接使用推演结果
                            refreshActiveReaction(false, null);
                            if (this.activeReaction == null && !this.equilibriumReached) {
                                ReactionRecord liveRec = discoveredOpt.get();
                                boolean liveSealed = isEffectivelySealed();
                                ReactionEquilibrium.Evaluation liveEval = ReactionEquilibrium.evaluate(
                                        liveRec, mixture, condenserType, hasCoolingWater, getPhaseSnapshot(), liveSealed
                                );
                                if (liveEval.status() == ReactionEquilibrium.Status.CAN_PROCEED
                                        && lastBatch.stream().noneMatch(prev -> ReactionEquilibrium.isReversePair(prev,liveRec))
                                        && (!liveRec.waterSensitive() || !mixture.hasWater())
                                        && AcidCatalysisRules.isSatisfied(liveRec.catalyst(),mixture,getEffectiveCatalysts())
                                        && mixture.getTemperatureK() + 1e-4 >= liveRec.minTempK()
                                        && mixture.getTemperatureK() - 1e-4 <= liveRec.maxTempK()
                                        && mixture.getPresentSpecies().containsAll(liveRec.reactants().keySet())) {
                                    selectReactions(List.of(liveRec));
                                    this.syncedReactionName = RealisticSynthesisManager.displayReactionName(level, liveRec);
                                    if (liveEval.reversible() && Double.isFinite(liveEval.equilibriumK())) {
                                        this.syncedEquilibriumK = liveEval.equilibriumK();
                                        this.syncedQuotientQ = liveEval.quotientQ();
                                    } else {
                                        this.syncedEquilibriumK = -1.0;
                                        this.syncedQuotientQ = -1.0;
                                    }
                                } else if (liveEval.status() == ReactionEquilibrium.Status.AT_EQUILIBRIUM) {
                                    this.equilibriumReached = true;
                                    this.equilibriumHint = liveEval.hintZh();
                                    if (liveEval.reversible() && Double.isFinite(liveEval.equilibriumK())) {
                                        this.syncedEquilibriumK = liveEval.equilibriumK();
                                        this.syncedQuotientQ = liveEval.quotientQ();
                                    }
                                }
                            }
                            recomputeClientColor();
                            if (requester != null && requester.isAlive()) {
                                String msg = this.activeReaction != null
                                        ? ("[实时推演] 已发现新反应: "
                                                + RealisticSynthesisManager.displayReactionName(level, this.activeReaction))
                                        : "[烧瓶检索] 实时推演命中反应，但当前温度/平衡条件暂未满足";
                                requester.displayClientMessage(
                                        net.minecraft.network.chat.Component.literal(msg)
                                                .withStyle(this.activeReaction != null ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.YELLOW),
                                        false);
                            }
                        } else if (requester != null && requester.isAlive()) {
                            LiveChemistryEngine.diagnoseAsync(sl, mixture, effCatalysts,
                                    mixture.getTemperatureK(), mixture.hasWater(), hints -> {
                                        if (!requester.isAlive()) return;
                                        if (!hints.isEmpty()) {
                                            requester.displayClientMessage(
                                                    net.minecraft.network.chat.Component.literal("[实验诊断] 当前未直接反应，但检测到接近可行的路径：")
                                                            .withStyle(net.minecraft.ChatFormatting.AQUA), false);
                                            for (String h : hints) {
                                                requester.displayClientMessage(
                                                        net.minecraft.network.chat.Component.literal("  • " + h)
                                                                .withStyle(net.minecraft.ChatFormatting.GOLD), false);
                                            }
                                        } else {
                                            requester.displayClientMessage(
                                                    net.minecraft.network.chat.Component.literal(
                                                            String.format("[烧瓶检索] 本地库与实时引擎均未匹配到可行反应（当前 %.1f°C，请检查温度/催化剂/配比）",
                                                                    mixture.getTemperatureK() - 273.15))
                                                            .withStyle(net.minecraft.ChatFormatting.GOLD),
                                                    false);
                                        }
                                    });
                        }
                        syncToClient();
                    }
            );
            this.liveLookupInProgress = scheduled;
            if (requester != null) {
                if (scheduled) {
                    requester.displayClientMessage(
                            net.minecraft.network.chat.Component.literal("[烧瓶检索] 本地库未命中，正在实时推演未知反应...")
                                    .withStyle(net.minecraft.ChatFormatting.YELLOW), true);
                } else {
                    LiveChemistryEngine.diagnoseAsync(sl, mixture, effCatalysts,
                            mixture.getTemperatureK(), mixture.hasWater(), hints -> {
                                if (!requester.isAlive()) return;
                                if (!hints.isEmpty()) {
                                    requester.displayClientMessage(
                                            net.minecraft.network.chat.Component.literal("[实验诊断] 当前条件下差一点即可反应：")
                                                    .withStyle(net.minecraft.ChatFormatting.AQUA), false);
                                    for (String h : hints) {
                                        requester.displayClientMessage(
                                                net.minecraft.network.chat.Component.literal("  • " + h)
                                                        .withStyle(net.minecraft.ChatFormatting.GOLD), false);
                                    }
                                } else {
                                    requester.displayClientMessage(
                                            net.minecraft.network.chat.Component.literal(
                                                    String.format("[烧瓶检索] 当前条件下未匹配到可行反应（%.1f°C，请检查温度、催化剂或配比）",
                                                            mixture.getTemperatureK() - 273.15))
                                                    .withStyle(net.minecraft.ChatFormatting.GOLD), false);
                                }
                            });
                }
            }
        }
    }

    private void selectReactions(List<ReactionRecord> selected) {
        activeReactions = List.copyOf(selected);
        activeReaction = selected.isEmpty() ? null : selected.get(0);
        syncedReactionName = activeReaction == null ? null
                : RealisticSynthesisManager.displayReactionName(level, activeReaction);
        processNames = selected.stream()
                .map(r -> RealisticSynthesisManager.displayReactionName(level, r))
                .toList();
    }

    public List<String> getProcessNames() {
        if (!activeReactions.isEmpty()) {
            return activeReactions.stream()
                    .map(r -> RealisticSynthesisManager.displayReactionName(level, r))
                    .toList();
        }
        return processNames;
    }
    public String getVaporStatus() { return vaporStatus; }

    private boolean stepReactions(ServerLevel level, BlockPos pos) {
        double currentTemp = mixture.getTemperatureK();
        ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
        boolean sealedNow = isEffectivelySealed();
        var requests = new ArrayList<FlaskProcesses.Request>();
        String bestHint = "";
        double liveEqK = -1.0, liveEqQ = -1.0;
        for (var rxn : activeReactions) {
            if (currentTemp + 1e-4 < rxn.minTempK() || currentTemp - 1e-4 > rxn.maxTempK()
                    || (rxn.waterSensitive() && mixture.hasWater())) continue;
            var eval = ReactionEquilibrium.evaluate(rxn, mixture, condenserType, hasCoolingWater, snap, sealedNow);
            if (eval.status() != ReactionEquilibrium.Status.CAN_PROCEED) continue;
            if (liveEqK < 0.0 && eval.reversible() && Double.isFinite(eval.equilibriumK())) {
                liveEqK = eval.equilibriumK();
                liveEqQ = eval.quotientQ();
            }
            double maxExtent = ReactionEquilibrium.computeMaxStoichExtent(rxn, mixture);
            // Incomplete conversion slows the entire step. Never delete only the product side.
            double conversion = eval.reversible() ? 1.0 : Math.max(0, Math.min(1, rxn.yieldRatio()));
            if (GasChemistryHelper.isStrictlyAirSensitive(rxn) && !isInertProtected() && !sealedNow)
                conversion *= condenserType == CondenserType.DRYING_TUBE ? 0.86 : 0.62;
            var pk = ReactorPhaseModel.evaluateReactionPhaseKinetics(
                    rxn, snap, isEffectivelyStirring(), magneticDriveRpm, stirBarShape, mixture);
            if (bestHint.isEmpty() && pk.statusHintZh() != null && !pk.statusHintZh().isBlank()) {
                bestHint = pk.statusHintZh();
            }
            double availability = FlaskProcesses.availability(rxn, mixture, snap);
            double dx = ReactionEquilibrium.computeEffectiveStepExtent(rxn, eval, maxExtent,
                    currentTemp, mixture.getPressurePa(), condenserType, isEffectivelyStirring(),
                    stirBarShape, magneticDriveRpm, conversion * availability * pk.multiplier(), mixture);
            if (dx > 0 && Double.isFinite(dx)) requests.add(new FlaskProcesses.Request(rxn, dx, eval.equilibriumK()));
        }
        this.phaseKineticsHint = bestHint;
        if (liveEqK > 0.0) {
            this.syncedEquilibriumK = liveEqK;
            this.syncedQuotientQ = liveEqQ;
        }
        var batch = FlaskProcesses.commit(mixture, requests, GasChemistryHelper::isGasSpecies, snap, sealedNow);
        invalidatePhaseCache();
        queryDirty = true;
        if (batch.running().isEmpty()) {
            selectReactions(List.of());
            return true;
        }
        lastBatch = batch.running();
        selectReactions(batch.running());
        double capacity = computeEffectiveHeatCapacity(getPhaseSnapshot(), currentTemp, currentTemp);
        double deltaT = Math.max(-8.0, Math.min(18.0, 0.22 * batch.heatJ() / capacity));
        mixture.setTemperatureK(Math.max(77.15, currentTemp + deltaT));
        invalidatePhaseCache();
        if (deltaT >= 10.0 && (level.getGameTime() / PROCESS_INTERVAL_TICKS) % 3 == 0) {
            net.minecraft.world.phys.AABB alertBox = new net.minecraft.world.phys.AABB(pos).inflate(10.0);
            for (net.minecraft.world.entity.player.Player p : level.getEntitiesOfClass(
                    net.minecraft.world.entity.player.Player.class, alertBox)) {
                p.displayClientMessage(
                        net.minecraft.network.chat.Component.literal(
                                String.format("[放热飞温预警] 反应剧烈放热，温度骤升 +%.1f°C（当前 %.1f°C），请控温或冰浴！",
                                        deltaT, mixture.getTemperatureK() - 273.15))
                                .withStyle(net.minecraft.ChatFormatting.RED),
                        true);
            }
        }
        if (isEffectivelySealed()) {
            // 无论产气、耗气还是强放热，密闭容器均立刻按四相状态方程刷新总气压与爆釜检查
            if (!recalculateSealedPressureAndCheckBurst(level, pos)) {
                return false;
            }
        } else if (batch.gasMol() > 0) {
            level.sendParticles(ParticleTypes.BUBBLE_POP, pos.getX() + 0.5, pos.getY() + 0.65, pos.getZ() + 0.5,
                    3, 0.1, 0.05, 0.1, 0.02);
        }
        // 光催化反应进行时喷出柔和光化学微粒，并在生成强催泪剂（一氯丙酮/溴丙酮/α-卤苯乙酮）且敞口不在通风橱时预警
        if (photochemIrradiated) {
            level.sendParticles(ParticleTypes.END_ROD,
                    pos.getX() + 0.5, pos.getY() + 0.52, pos.getZ() + 0.5,
                    2, 0.10, 0.08, 0.10, 0.015);
        }
        if (!isEffectivelySealed() && (level.getGameTime() / PROCESS_INTERVAL_TICKS) % 6 == 0) {
            boolean hasLachrymator = mixture.getMoles("CC(=O)CCl") > 0.05
                    || mixture.getMoles("CC(=O)CBr") > 0.05
                    || mixture.getMoles("O=C(CCl)c1ccccc1") > 0.05
                    || mixture.getMoles("O=C(CBr)c1ccccc1") > 0.05;
            if (hasLachrymator) {
                boolean inHood = false;
                for (int dy = 1; dy <= 2; dy++) {
                    Block belowBlock = level.getBlockState(pos.below(dy)).getBlock();
                    if (belowBlock instanceof com.yourmod.chemlab.block.LargeFumeHoodPartBlock
                            || belowBlock instanceof com.yourmod.chemlab.block.LargeFumeHoodBlock) {
                        inHood = true;
                        break;
                    }
                }
                if (!inHood) {
                    net.minecraft.network.chat.Component warn = net.minecraft.network.chat.Component.literal(
                            "[催泪刺激警告] 正在生成强催泪性 α-卤代酮（如一氯丙酮/溴丙酮），强烈建议移入通风橱内操作！"
                    ).withStyle(net.minecraft.ChatFormatting.YELLOW);
                    for (net.minecraft.server.level.ServerPlayer sp : level.players()) {
                        if (sp.blockPosition().distSqr(pos) <= 49.0) {
                            sp.displayClientMessage(warn, true);
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * 按冷凝管类型处理沸腾蒸汽：
     * - NONE: 直接挥发散失
     * - LIEBIG (直形): 按混合物蒸气分压将各组分蒸馏冷凝并收集到 distillate 馏分槽
     * - ALLIHN (球形): 沸点 >= 50°C 完全无损回流；极低沸点溶剂过热时有轻微逃逸
     * - GRAHAM (蛇形): 极低沸点易挥发溶剂同样 100% 零损耗深冷回流
     */
    private boolean processVaporWithCondenser(ServerLevel level, BlockPos pos) {
        double temp = mixture.getTemperatureK();
        if (hasOpenSidePort() && condenserType != CondenserType.NONE && !condenserType.isDistillationType()) {
            if (evaporateUncooled(level,pos,temp,0.0008)) {
                vaporStatus="侧口挥发";
                if (condenserType.isStopper()) return true;
            }
        }
        boolean sideLoss=!vaporStatus.isEmpty();
        switch (condenserType) {
            case GRAHAM -> {
                if (!hasCoolingWater) {
                    boolean outgassed = outgasNonCondensableGases(level, pos, false);
                    return evaporateUncooled(level, pos, temp, 0.0035) || outgassed || sideLoss;
                }
                boolean outgassed = outgasNonCondensableGases(level, pos, true);
                // 深冷回流时仍显示相变。
                if (temp >= computeLowestBoilingPointK() - 1.0) {
                    vaporStatus=sideLoss ? "回流及侧口挥发" : "回流";
                    level.sendParticles(ParticleTypes.BUBBLE_POP,
                            pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5,
                            1, 0.05, 0.04, 0.05, 0.01);
                }
                return sideLoss || outgassed;
            }
            case ALLIHN -> {
                if (!hasCoolingWater) {
                    boolean outgassed = outgasNonCondensableGases(level, pos, false);
                    return evaporateUncooled(level, pos, temp, 0.0040) || outgassed || sideLoss;
                }
                boolean outgassed = outgasNonCondensableGases(level, pos, true);
                // 球形冷凝管（已通冷凝水）：严格按容器内温度判定回流，沸点 >= 50°C 无损回流
                if (temp >= computeLowestBoilingPointK()-1) vaporStatus=sideLoss?"回流及侧口挥发":"回流";
                boolean escaped = false;
                for (String smiles : List.copyOf(mixture.getPresentSpecies())) {
                    if (!isDistillableLiquid(smiles, temp)) continue;
                    Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
                    if (infoOpt.isEmpty()) continue;
                    CompoundInfo info = infoOpt.get();
                    double effBp = ChemPhysics.effectiveSolutionBoilingPointK(smiles, info.boilingPointK(), mixture, vacuumPressurePa);
                    if (GasChemistryHelper.isTapWaterNonCondensable(smiles, effBp, mixture)) continue;
                    if (effBp < ALLIHN_SAFE_BP_K
                            && temp >= effBp + 12.0) {
                        mixture.consumeSpecies(smiles, 0.002);
                        escaped = true;
                    }
                }
                if (escaped) {
                    level.sendParticles(ParticleTypes.CLOUD,
                            pos.getX() + 0.5, pos.getY() + 0.95, pos.getZ() + 0.5,
                            1, 0.04, 0.03, 0.04, 0.01);
                }
                if (escaped) vaporStatus="回流及逸散";
                return escaped || sideLoss || outgassed;
            }
            case DEAN_STARK -> {
                if (!hasCoolingWater) {
                    boolean outgassed = outgasNonCondensableGases(level, pos, false);
                    return evaporateUncooled(level, pos, temp, 0.0038) || outgassed || sideLoss;
                }
                boolean outgassed = outgasNonCondensableGases(level, pos, true);
                // Dean-Stark 分水器：必须有轻质共沸带水剂（甲苯/苯/环己烷/己烷等）且加热至共沸区间时才将水(O)分出
                boolean hasEntrainer = false;
                for (String s : mixture.getPresentSpecies()) {
                    if (AcidCatalysisRules.isLightAzeotropeEntrainer(s) && mixture.getMoles(s) >= 0.05) {
                        hasEntrainer = true;
                        break;
                    }
                }
                double waterMol = mixture.getMoles("O");
                if (hasEntrainer && waterMol > Mixture.EPSILON_MOLES && temp >= 342.15) {
                    vaporStatus="分水回流";
                    double refluxBoost = secondaryCondenser == CondenserType.GRAHAM ? 1.35
                            : (secondaryCondenser == CondenserType.ALLIHN ? 1.20 : 1.0);
                    double removed = Math.min(waterMol, 0.024 * refluxBoost);
                    mixture.consumeSpecies("O", removed);
                    distillate.addSpecies("O", removed, Mixture.ROOM_TEMP_K);
                    level.sendParticles(ParticleTypes.DRIPPING_WATER,
                            pos.getX() + 0.68, pos.getY() + 0.72, pos.getZ() + 0.5,
                            2, 0.02, 0.02, 0.02, 0.0);
                    return true;
                }
                return sideLoss || outgassed;
            }
            case LIEBIG, DISTILLATION_HEAD, CLAISEN_HEAD, VIGREUX -> {
                // 常压/减压蒸馏与分馏模式下均实时排放不凝永久气体（或导入深冷冷阱收集 B2H6/BF3 等）
                boolean outgassed = outgasNonCondensableGases(level, pos, true);
                ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
                var liquids = vaporSources();
                double bubble = snap.twoLiquidPhases()
                        ? ReactorPhaseModel.computeHeterogeneousBubblePointK(snap, vacuumPressurePa)
                        : FlaskProcesses.bubblePoint(liquids);
                if (liquids.isEmpty() && !snap.twoLiquidPhases()) return outgassed || sideLoss;
                // 理论塔板数：直冷 1.0 板；蒸馏头/克氏头 2.0 板（串接直冷 2.5）；刺形分馏柱 10.0 板（串接直冷 12.0 板）
                boolean hasSecLiebig = secondaryCondenser == CondenserType.LIEBIG;
                double selectivity = switch (condenserType) {
                    case VIGREUX -> hasSecLiebig ? 12.0 : 10.0;
                    case CLAISEN_HEAD, DISTILLATION_HEAD -> hasSecLiebig ? 2.5 : 2.0;
                    default -> 1.0;
                };
                // 刺形分馏柱自带回流比控制，略微平滑过热暴沸流量，防止高沸组分被液泛带出
                double excess = Math.max(0, temp - bubble);
                double baseFlow = condenserType == CondenserType.VIGREUX ? 0.011 : 0.012;
                double excessGain = condenserType == CondenserType.VIGREUX ? 0.00045 : 0.0007;
                double budget = temp >= bubble - 0.1 ? baseFlow + Math.min(0.020, excess * excessGain)
                        : 0.0015 * Math.exp(10.6 * (1 - bubble / temp));
                if (temp < bubble - 0.1 && temp <= Mixture.ROOM_TEMP_K && heaterTargetTempK <= Mixture.ROOM_TEMP_K && !isUnderVacuum()) return outgassed || sideLoss;
                var vapor = new java.util.LinkedHashMap<>(snap.twoLiquidPhases()
                        ? ReactorPhaseModel.computeHeterogeneousVapor(snap, temp, vacuumPressurePa, budget, selectivity)
                        : FlaskProcesses.vapor(liquids, temp, budget, selectivity));
                ChemPhysics.applyAzeotropeLimits(vapor, mixture);
                double removed=0;
                String topSmiles = null;
                double topMol = 0;
                double topBpK = bubble;
                for (var e : vapor.entrySet()) {
                    String s = e.getKey();
                    double amount = e.getValue();
                    if (amount <= 0) continue;
                    Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(s);
                    double bpK = infoOpt.map(i -> ChemPhysics.effectiveSolutionBoilingPointK(s, i.boilingPointK(), mixture, vacuumPressurePa))
                            .orElse(373.15);
                    if (amount > topMol) {
                        topMol = amount;
                        topSmiles = s;
                        topBpK = bpK;
                    }
                    routeDistillate(level, pos, s, bpK, amount);
                    removed += amount;
                }
                if (removed<=0) return outgassed || sideLoss;
                String modeTag = condenserType == CondenserType.VIGREUX
                        ? (hasCoolingWater ? "分馏" : "分馏逸散")
                        : (hasCoolingWater ? "蒸馏" : "蒸馏逸散");
                if (topSmiles != null) {
                    int purityPct = Math.min(99, Math.max(1, (int) Math.round(100.0 * topMol / removed)));
                    if (vapor.size() == 1) purityPct = 100;
                    if (RealisticSynthesisManager.isHidden(level, topSmiles)) {
                        vaporStatus = String.format("%s·%s(%d%%)", modeTag,
                                RealisticSynthesisManager.unknownShortLabel(topSmiles), purityPct);
                    } else {
                        String shortName = ChemDatabase.getInstance().getCompound(topSmiles)
                                .map(c -> c.nameZh().split("[（( ]")[0]).orElse(topSmiles);
                        if (shortName.length() > 7) shortName = shortName.substring(0, 7);
                        vaporStatus = String.format("%s %.0f°C·%s(%d%%)", modeTag, topBpK - 273.15, shortName, purityPct);
                    }
                } else {
                    vaporStatus = modeTag;
                }
                coolByVapor(removed,bubble);
                return true;
            }
            case STOPPER, RUBBER_SEPTUM -> { return sideLoss; }
            default -> {
                boolean outgassed = outgasNonCondensableGases(level, pos, false);
                return evaporateUncooled(level,pos,temp,0.004) || outgassed || sideLoss;
            }
        }
    }

    protected boolean hasOpenSidePort() { return false; }

    private void routeDistillate(ServerLevel level, BlockPos pos, String smiles, double bp, double rate) {
        if (!UnstableSpeciesHelper.isDistillationOrTrapAllowed(smiles)) {
            // 瞬态中间体/不稳定酸绝不能被蒸馏或冷阱捕集分离，强制留在原地衰变
            return;
        }
        mixture.consumeSpecies(smiles, rate);
        PigReceiverBlockEntity pigReceiver = findConnectedPigReceiver(level, pos);
        ReceivingFlaskBlockEntity receiver = (pigReceiver == null) ? findConnectedReceivingFlask(level, pos) : null;
        VacuumTrapBlockEntity trap = findConnectedVacuumTrap(level, pos, pigReceiver, receiver);

        // 常温气体（有效沸点 < 12°C = 285.15 K，如乙硼烷 B2H6 -92.5°C、BF3 -100°C、NH3 -33°C 等）：
        // 普通水冷冷凝管（冷水 ~20°C）无法将其液化，绝不会落入普通蒸馏接收瓶，必须由对应温度的深冷冷阱捕集！
        boolean isNonCondensableGas = GasChemistryHelper.isTapWaterNonCondensable(smiles, bp, mixture);
        if (isNonCondensableGas) {
            if (trap != null && trap.canCondenseAtBp(bp)) {
                trap.trapEscapedVapor(smiles, rate);
                BlockPos tp = trap.getBlockPos();
                level.sendParticles(ParticleTypes.SNOWFLAKE,
                        tp.getX() + 0.5, tp.getY() + 0.78, tp.getZ() + 0.5,
                        2, 0.08, 0.06, 0.08, 0.01);
            } else {
                // 无法液化，直接作为气体从系统末端逸散，并向附近玩家提示深冷冷阱要求
                BlockPos ventPos = (trap != null) ? trap.getBlockPos()
                        : (receiver != null ? receiver.getBlockPos()
                        : (pigReceiver != null ? pigReceiver.getBlockPos() : pos));
                level.sendParticles(ParticleTypes.CLOUD,
                        ventPos.getX() + 0.5, ventPos.getY() + 0.85, ventPos.getZ() + 0.5,
                        3, 0.08, 0.06, 0.08, 0.015);
                if ((level.getGameTime() / 20) % 4 == 0) {
                    boolean hiddenGas = RealisticSynthesisManager.isHidden(level, smiles);
                    String gasName = hiddenGas
                            ? RealisticSynthesisManager.unknownGasLabel(smiles)
                            : GasChemistryHelper.getGasDisplayName(smiles);
                    double bpC = bp - 273.15;
                    String needCoolant = bpC < -75.0 ? "液氮 (-196°C)" : (bpC < -3.0 ? "干冰-丙酮 (-78°C)" : "冰水浴 (0°C)");
                    net.minecraft.network.chat.Component msg = hiddenGas
                            ? ((trap != null)
                                    ? net.minecraft.network.chat.Component.literal(String.format(
                                            "[冷阱温度不足] %s 当前冷媒(%s)无法冷凝！请切至「%s」",
                                            gasName, trap.getCoolantName(), needCoolant))
                                            .withStyle(net.minecraft.ChatFormatting.GOLD)
                                    : net.minecraft.network.chat.Component.literal(String.format(
                                            "[常温气体逸散] %s 常温水冷无法液化，不会落入普通接收瓶！请接「冷阱(%s)」捕集",
                                            gasName, needCoolant))
                                            .withStyle(net.minecraft.ChatFormatting.YELLOW))
                            : ((trap != null)
                                    ? net.minecraft.network.chat.Component.literal(String.format(
                                            "[冷阱温度不足] %s 沸点 %.1f°C，当前冷媒(%s)无法冷凝！请切至「%s」",
                                            gasName, bpC, trap.getCoolantName(), needCoolant))
                                            .withStyle(net.minecraft.ChatFormatting.GOLD)
                                    : net.minecraft.network.chat.Component.literal(String.format(
                                            "[常温气体逸散] %s (bp %.1f°C) 常温水冷无法液化，不会落入普通接收瓶！请接「冷阱(%s)」捕集",
                                            gasName, bpC, needCoolant))
                                            .withStyle(net.minecraft.ChatFormatting.YELLOW));
                    for (net.minecraft.server.level.ServerPlayer sp : level.players()) {
                        if (sp.blockPosition().distSqr(pos) <= 100.0) {
                            sp.displayClientMessage(msg, true);
                        }
                    }
                }
            }
            return;
        }

        if (hasCoolingWater) {
            // 通入冷凝水：普通液态馏分 100% 冷凝收集（优先流入三口猪头接收器当前瓶，其次单接收瓶，最后内置馏分槽）
            if (pigReceiver != null) {
                pigReceiver.receiveDistillate(smiles, rate, pos);
                BlockPos rp = pigReceiver.getBlockPos();
                level.sendParticles(ParticleTypes.DRIPPING_WATER,
                        rp.getX() + 0.5, rp.getY() + 0.62, rp.getZ() + 0.5,
                        2, 0.04, 0.03, 0.04, 0.0);
            } else if (receiver != null) {
                receiver.receiveDistillate(smiles, rate, pos);
                BlockPos rp = receiver.getBlockPos();
                level.sendParticles(ParticleTypes.DRIPPING_WATER,
                        rp.getX() + 0.5, rp.getY() + 0.58, rp.getZ() + 0.5,
                        2, 0.03, 0.03, 0.03, 0.0);
            } else {
                distillate.addSpecies(smiles, rate, Mixture.ROOM_TEMP_K);
                level.sendParticles(ParticleTypes.DRIPPING_WATER,
                        pos.getX() + 0.78, pos.getY() + 0.65, pos.getZ() + 0.5,
                        2, 0.03, 0.03, 0.03, 0.0);
            }
        } else {
            // 未通冷凝水：仅 15% 空气冷凝；若系统串联/紧邻冷阱且冷媒温度达标，逃逸蒸汽的 50% 被冷阱捕集
            double collected = rate * 0.15;
            if (pigReceiver != null) {
                pigReceiver.receiveDistillate(smiles, collected, pos);
            } else if (receiver != null) {
                receiver.receiveDistillate(smiles, collected, pos);
            } else {
                distillate.addSpecies(smiles, collected, Mixture.ROOM_TEMP_K);
            }
            if (trap != null && trap.canCondenseAtBp(bp)) {
                trap.trapEscapedVapor(smiles, (rate - collected) * 0.50);
            }
            level.sendParticles(ParticleTypes.CLOUD,
                    pos.getX() + 0.55, pos.getY() + 0.95, pos.getZ() + 0.5,
                    2, 0.06, 0.04, 0.06, 0.01);
        }
    }

    /** 获取本烧瓶蒸馏支臂/出液口指向的水平方向（SOUTH 基准局部 +X -> facing.getCounterClockWise()） */
    public Direction getDistillationOutletDirection() {
        BlockState st = getBlockState();
        Direction facing = st.hasProperty(ReactionFlaskBlock.FACING)
                ? st.getValue(ReactionFlaskBlock.FACING)
                : (st.hasProperty(ThreeNeckFlaskBlock.FACING) ? st.getValue(ThreeNeckFlaskBlock.FACING) : Direction.SOUTH);
        return facing.getCounterClockWise();
    }

    /** 蒸馏出口有效对接距离（格）：仅串接副直形冷凝管时允许 2 格，单一蒸馏件仅限正前方 1 格，非蒸馏件为 0 */
    public int getMaxDistillationReach() {
        if (!condenserType.isDistillationType()) return 0;
        return hasAttachedLiebig() ? 2 : 1;
    }

    /** 严格判定接收器是否位于本烧瓶蒸馏支臂正前方有效射程内（禁止背面/侧面穿模与跨格飞管） */
    public boolean canConnectDistillationReceiverAt(BlockPos receiverPos) {
        int maxReach = getMaxDistillationReach();
        if (maxReach <= 0 || receiverPos == null) return false;
        int dx = receiverPos.getX() - worldPosition.getX();
        int dy = receiverPos.getY() - worldPosition.getY();
        int dz = receiverPos.getZ() - worldPosition.getZ();
        if (Math.abs(dy) > 1) return false;
        Direction outlet = getDistillationOutletDirection();
        int sx = outlet.getStepX();
        int sz = outlet.getStepZ();
        for (int dist = 1; dist <= maxReach; dist++) {
            if (dx == sx * dist && dz == sz * dist) {
                return true;
            }
        }
        return false;
    }

    /** 1 对 1 互斥判定：receiverPos 是否为本烧瓶当前唯一优先绑定的接收器 */
    public boolean isPrimaryDistillationReceiver(BlockPos receiverPos) {
        if (level == null || !canConnectDistillationReceiverAt(receiverPos)) return false;
        PigReceiverBlockEntity pig = findConnectedPigReceiver(level, worldPosition);
        if (pig != null) {
            return pig.getBlockPos().equals(receiverPos);
        }
        ReceivingFlaskBlockEntity rf = findConnectedReceivingFlask(level, worldPosition);
        return rf != null && rf.getBlockPos().equals(receiverPos);
    }

    @Nullable
    protected PigReceiverBlockEntity findConnectedPigReceiver(Level level, BlockPos pos) {
        int maxReach = getMaxDistillationReach();
        if (maxReach <= 0) return null;
        Direction outlet = getDistillationOutletDirection();
        // 仅沿蒸馏支臂正对方向搜索 1..maxReach 格（同层 / 低 1 格 / 高 1 格），禁止背面/侧面错连
        for (int dist = 1; dist <= maxReach; dist++) {
            for (int dy : new int[]{0, -1, 1}) {
                BlockPos p = pos.relative(outlet, dist).above(dy);
                if (level.getBlockEntity(p) instanceof PigReceiverBlockEntity pig) {
                    return pig;
                }
            }
        }
        return null;
    }

    @Nullable
    private VacuumTrapBlockEntity findConnectedVacuumTrap(Level level,
                                                          BlockPos flaskPos,
                                                          @Nullable PigReceiverBlockEntity pig,
                                                          @Nullable ReceivingFlaskBlockEntity rf) {
        // 1. 优先通过胶皮管显式串联的减压/深冷冷阱
        if (vacuumPumpPos != null && level.getBlockEntity(vacuumPumpPos) instanceof VacuumTrapBlockEntity t) return t;
        if (pig != null && pig.getVacuumPumpPos() != null
                && level.getBlockEntity(pig.getVacuumPumpPos()) instanceof VacuumTrapBlockEntity t) return t;
        if (rf != null && rf.getVacuumPumpPos() != null
                && level.getBlockEntity(rf.getVacuumPumpPos()) instanceof VacuumTrapBlockEntity t) return t;
        // 2. 支持常压深冷收集：沿蒸馏支管出口有效射程内或紧邻接收瓶/猪头接收器 1 格摆放的冷阱（无需强行开启真空泵）
        Direction outlet = getDistillationOutletDirection();
        int trapReach = Math.max(1, getMaxDistillationReach());
        for (int dist = 1; dist <= trapReach; dist++) {
            for (int dy : new int[]{0, -1, 1}) {
                BlockPos p = flaskPos.relative(outlet, dist).above(dy);
                if (level.getBlockEntity(p) instanceof VacuumTrapBlockEntity t) return t;
            }
        }
        BlockPos endPos = (rf != null) ? rf.getBlockPos() : (pig != null ? pig.getBlockPos() : flaskPos);
        for (int dy : new int[]{0, -1, 1}) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos p = endPos.relative(dir).above(dy);
                if (level.getBlockEntity(p) instanceof VacuumTrapBlockEntity t) return t;
            }
        }
        return null;
    }

    @Nullable
    protected ReceivingFlaskBlockEntity findConnectedReceivingFlask(Level level, BlockPos pos) {
        int maxReach = getMaxDistillationReach();
        if (maxReach <= 0) return null;
        Direction outlet = getDistillationOutletDirection();
        int[] dyOrder = {0, -1, 1};
        // 仅沿蒸馏支臂正对方向搜索 1..maxReach 格（禁止背面/侧面穿模相连）
        for (int dist = 1; dist <= maxReach; dist++) {
            for (int dy : dyOrder) {
                BlockPos p = pos.relative(outlet, dist).above(dy);
                if (level.getBlockEntity(p) instanceof ReceivingFlaskBlockEntity rf && rf.hasAdapter()) {
                    return rf;
                }
            }
        }
        return null;
    }

    /** 每轮 tick 刷新下方热源（支持电热套/水浴/油浴/冰浴直连，以及隔一层铁架台的酒精灯） */
    protected void refreshBelowHeatSource(Level level, BlockPos pos) {
        double desiredTempK = Mixture.ROOM_TEMP_K;
        boolean desiredStir = false;
        int desiredRpm = 0;

        BlockEntity below = level.getBlockEntity(pos.below());
        if (below instanceof ILabHeatSource heater) {
            desiredTempK = heater.getEffectiveTargetTempK();
            desiredStir = heater.isMagneticStirringActive();
            desiredRpm = heater.getMagneticStirRpm();
        } else if (level.getBlockState(pos.below()).getBlock() instanceof LabStandBlock
                && level.getBlockEntity(pos.below(2)) instanceof ILabHeatSource lampHeater) {
            desiredTempK = lampHeater.getEffectiveTargetTempK();
        }

        if (this instanceof LabVesselBlockEntity v
                && v.getVesselKind() == com.yourmod.chemlab.block.LabVesselBlock.VesselKind.VOLUMETRIC
                && desiredTempK > 333.15) {
            desiredTempK = 333.15;
        }
        setHeaterTargetTempK(desiredTempK);
        setMagneticDrive(desiredStir, desiredRpm);
    }

    private boolean evaporateUncooled(ServerLevel level, BlockPos pos, double temp, double baseRate) {
        var liquids=vaporSources();
        if (liquids.isEmpty()) return false;
        double bubble=FlaskProcesses.bubblePoint(liquids);
        double flow=temp>=bubble ? baseRate*(1+Math.min(2,(temp-bubble)*0.06))
                : baseRate*0.08*Math.exp(10.6*(1-bubble/temp));
        var vapor=new java.util.LinkedHashMap<>(FlaskProcesses.vapor(liquids,temp,flow,1));
        ChemPhysics.applyAzeotropeLimits(vapor, mixture);
        if (vapor.isEmpty()) return false;
        vapor.forEach(mixture::consumeSpecies);
        coolByVapor(vapor.values().stream().mapToDouble(Double::doubleValue).sum(),bubble);
        vaporStatus=temp>=bubble ? "沸腾逸散" : "挥发";
        if (temp>=bubble) level.sendParticles(ParticleTypes.CLOUD,
                pos.getX()+0.5,pos.getY()+0.98,pos.getZ()+0.5,2,0.07,0.05,0.07,0.01);
        return true;
    }

    private void coolByVapor(double mol, double bubble) {
        double heatCapacity = computeEffectiveHeatCapacity(getPhaseSnapshot(), mixture.getTemperatureK(), mixture.getTemperatureK());
        double latent = mol * 10.6 * 8.314 * bubble;
        mixture.setTemperatureK(mixture.getTemperatureK() - Math.min(3.0, latent / heatCapacity));
        invalidatePhaseCache();
    }

    /** 将无法被 20°C 自来水冷凝的永久气体（H2/N2/CO2/SO2/B2H6 等）主动排气或送入深冷冷阱 */
    private boolean outgasNonCondensableGases(ServerLevel level, BlockPos pos) {
        return outgasNonCondensableGases(level, pos, true);
    }

    private boolean outgasNonCondensableGases(ServerLevel level, BlockPos pos, boolean allowTrap) {
        if (isEffectivelySealed()) return false;
        boolean moved = false;
        PigReceiverBlockEntity pigReceiver = allowTrap ? findConnectedPigReceiver(level, pos) : null;
        ReceivingFlaskBlockEntity receiver = (allowTrap && pigReceiver == null) ? findConnectedReceivingFlask(level, pos) : null;
        VacuumTrapBlockEntity trap = allowTrap ? findConnectedVacuumTrap(level, pos, pigReceiver, receiver) : null;
        for (String s : List.copyOf(mixture.getPresentSpecies())) {
            if (isActivelyFedGas(s)) continue;
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(s);
            if (infoOpt.isEmpty()) continue;
            double effBp = ChemPhysics.effectiveSolutionBoilingPointK(s, infoOpt.get().boilingPointK(), mixture, vacuumPressurePa);
            if (!GasChemistryHelper.isTapWaterNonCondensable(s, effBp, mixture)) continue;
            double mol = mixture.getMoles(s);
            if (mol <= Mixture.EPSILON_MOLES) continue;
            double step = Math.min(mol, 0.045);
            mixture.consumeSpecies(s, step);
            if (trap != null && trap.canCondenseAtBp(effBp) && UnstableSpeciesHelper.isDistillationOrTrapAllowed(s)) {
                trap.trapEscapedVapor(s, step);
                BlockPos tp = trap.getBlockPos();
                level.sendParticles(ParticleTypes.SNOWFLAKE,
                        tp.getX() + 0.5, tp.getY() + 0.78, tp.getZ() + 0.5,
                        2, 0.06, 0.05, 0.06, 0.01);
                if (vaporStatus.isEmpty()) {
                    vaporStatus = "冷阱捕集气体";
                }
            } else {
                level.sendParticles(ParticleTypes.CLOUD,
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                        1, 0.05, 0.04, 0.05, 0.02);
            }
            moved = true;
        }
        return moved;
    }

    private List<FlaskProcesses.Liquid> vaporSources() {
        var result = new ArrayList<FlaskProcesses.Liquid>();
        for (String s : mixture.getPresentSpecies()) {
            if (isActivelyFedGas(s) || !isDistillableLiquid(s,mixture.getTemperatureK())) continue;
            var info=ChemDatabase.getInstance().getCompound(s);
            if (info.isEmpty()) continue;
            double bp=ChemPhysics.effectiveSolutionBoilingPointK(s, info.get().boilingPointK(), mixture, vacuumPressurePa);
            if (GasChemistryHelper.isTapWaterNonCondensable(s, bp, mixture) && !isUnderVacuum()) continue;
            if (bp>0 && Double.isFinite(bp)) result.add(new FlaskProcesses.Liquid(s,mixture.getMoles(s),bp));
        }
        return result;
    }

    /** 判定某组分在当前容器温度下是否为可沸腾蒸馏/气化溢出的非离子组分（排除离子盐、高熔点固态晶体与不可分离不稳定物种，放行干冰升华） */
    protected boolean isDistillableLiquid(String smiles, double containerTempK) {
        if (smiles == null || smiles.isBlank()) return false;
        // 卡宾、苯炔、亚硝酸、亚氯酸、次氯酸、纯态重氮甲烷等无法通过蒸馏分离
        if (!UnstableSpeciesHelper.isDistillationOrTrapAllowed(smiles)) return false;
        if ("O=C=O".equals(smiles)) return true; // 二氧化碳常温常压下直接升华
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
        if (infoOpt.isEmpty()) return false;
        CompoundInfo info = infoOpt.get();
        // 统一走 CompoundInfo.isIonicSalt()（排除真实离子盐，放行共价二聚体乙硼烷 B.B 与中性二茂铁）
        if (info.isIonicSalt()) return false;
        // 熔点高于容器温度的固态晶体不会沸腾蒸馏
        return info.meltingPointK() <= containerTempK + 2.0;
    }

    /** 处理重氮盐/重氮烷/叠氮化物等高能化合物的热分解放氮（含真实水解产物）与高温/憋压/机械撞击爆炸（返回 true 表示已炸毁容器） */
    protected boolean processEnergeticHazards(ServerLevel level, BlockPos pos) {
        if (mixture.isEmpty()) return false;
        boolean sealedNow = isEffectivelySealed();
        // 0. 活泼碱金属 (Na/K/Li) 与氢化铝锂/氢化钠遇水剧烈起火与过量爆燃检测
        if (EnergeticHazardHelper.handleWaterReactiveHazard(level, pos, mixture, sealedNow, this::clearFlask)) {
            return true;
        }
        // 0b. 极度自燃/空气水敏感有机锂强碱（t-BuLi / s-BuLi / n-BuLi / MeLi / PhLi / LDA / LiHMDS）防护与自燃检测
        boolean hadAirBase = EnergeticHazardHelper.hasAnyAirSensitiveStrongBase(mixture);
        if (hadAirBase) {
            if (EnergeticHazardHelper.handlePyrophoricAndAirSensitiveHazard(
                    level, pos, mixture, sealedNow, isInertProtected(), this::clearFlask)) {
                return true;
            }
            if (!sealedNow && !isInertProtected()) {
                this.queryDirty = true;
                recomputeClientColor();
                syncToClient();
            }
        }
        EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(mixture, sealedNow);
        if (!hazard.hasDecomposableSpecies()
                || hazard.kind() == EnergeticHazardHelper.HazardKind.PYROPHORIC
                || hazard.kind() == EnergeticHazardHelper.HazardKind.WATER_REACTIVE) {
            return false;
        }

        double tempK = mixture.getTemperatureK();
        // 1. 超过热失控爆炸阈值或密闭放氮憋压超限（严格依据容器内部真实温压！）
        if (hazard.isHazardous() && (tempK >= hazard.thermalExplodeTempK()
                || (sealedNow && mixture.getPressurePa() >= getMaxSafePressurePa()))) {
            String cause;
            if (sealedNow && mixture.getPressurePa() >= getMaxSafePressurePa()) {
                cause = String.format("密闭容器放氮憋压爆裂 (%.1f atm / %.1f°C)",
                        mixture.getPressurePa() / 101325.0, tempK - 273.15);
            } else if (hazard.isDryOrConcentrated()) {
                cause = String.format("干燥浓缩态自放热失控 (%.1f°C)", tempK - 273.15);
            } else if (sealedNow) {
                cause = String.format("密闭容器受热蓄压爆燃 (%.1f°C)", tempK - 273.15);
            } else if (hazard.isHighConcentration()) {
                cause = String.format("高浓度溶液自放热热失控 (%.1f°C)", tempK - 273.15);
            } else {
                cause = String.format("容器高温热分解失控 (%.1f°C)", tempK - 273.15);
            }
            clearFlask();
            EnergeticHazardHelper.triggerExplosion(level, pos, hazard, cause, true);
            return true;
        }

        // 2. 干燥敏感固体受超高速搅拌/顶置机械桨猛烈撞击引爆
        if (hazard.isHazardous() && hazard.shockSensitive() && hazard.isDryOrConcentrated()
                && tempK >= 283.15
                && (condenserType == CondenserType.OVERHEAD_STIRRER
                        || (isEffectivelyStirring() && magneticDriveRpm >= 1200))) {
            clearFlask();
            EnergeticHazardHelper.triggerExplosion(level, pos, hazard, "干燥敏感晶体受高速搅拌剧烈摩擦撞击", true);
            return true;
        }

        // 3. 温暖区间真实热分解放氮（若正在执行 Sandmeyer/水解/偶联等定向溶液反应则不抢料）
        boolean inControlledReaction = activeReactions.stream().anyMatch(r -> r.reactants().containsKey(hazard.smiles()))
                && !hazard.isDryOrConcentrated()
                && !sealedNow;
        if (!inControlledReaction && tempK >= hazard.slowDecompTempK()) {
            EnergeticHazardHelper.DecompStepResult res = EnergeticHazardHelper.applySlowDecomposition(
                    mixture, hazard, sealedNow);
            if (res.decomposedMoles() > 0.0) {
                int bubbleCount = (hazard.isDryOrConcentrated() || hazard.isHighConcentration() || sealedNow) ? 5 : 3;
                level.sendParticles(ParticleTypes.BUBBLE_POP,
                        pos.getX() + 0.5, pos.getY() + 0.42, pos.getZ() + 0.5,
                        bubbleCount, 0.08, 0.05, 0.08, 0.02);
                level.sendParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 0.72, pos.getZ() + 0.5,
                        2, 0.05, 0.04, 0.05, 0.01);

                // 自放热后立即复检是否冲破临界爆炸温压（例如干态室温自放热瞬间越过 26°C）
                double newTempK = mixture.getTemperatureK();
                if (hazard.isHazardous() && (newTempK >= hazard.thermalExplodeTempK()
                        || (sealedNow && mixture.getPressurePa() >= getMaxSafePressurePa()))) {
                    String cause = (sealedNow && mixture.getPressurePa() >= getMaxSafePressurePa())
                            ? String.format("密闭放氮憋压爆裂 (%.1f atm)", mixture.getPressurePa() / 101325.0)
                            : (hazard.isDryOrConcentrated()
                                    ? String.format("干态室温自放热失控 (%.1f°C)", newTempK - 273.15)
                                    : String.format("分解自放热失控 (%.1f°C)", newTempK - 273.15));
                    clearFlask();
                    EnergeticHazardHelper.triggerExplosion(level, pos, hazard, cause, true);
                    return true;
                }

                // 高危逼近预警：距离爆点 ≤6°C 或密闭气压 >1.8 atm 时每 3 秒提醒周围玩家
                boolean nearRunaway = hazard.isHazardous()
                        && ((hazard.thermalExplodeTempK() - newTempK) <= 6.0
                                || (sealedNow && mixture.getPressurePa() >= 180_000.0)
                                || hazard.isDryOrConcentrated());
                if (nearRunaway && (level.getGameTime() / PROCESS_INTERVAL_TICKS) % 3 == 0) {
                    net.minecraft.network.chat.Component warn = net.minecraft.network.chat.Component.literal(
                            String.format("[热失控预警] %s 正在剧烈放氮升温 (%.1f°C / 爆点 %.0f°C)，请立即移入冰水浴！",
                                    hazard.displayNameZh(), newTempK - 273.15, hazard.thermalExplodeTempK() - 273.15)
                    ).withStyle(net.minecraft.ChatFormatting.RED);
                    for (net.minecraft.server.level.ServerPlayer sp : level.players()) {
                        if (sp.blockPosition().distSqr(pos) <= 100.0) {
                            sp.displayClientMessage(warn, true);
                        }
                    }
                }

                if (res.formedProducts()) {
                    this.queryDirty = true;
                }
                recomputeClientColor();
                syncToClient();
            }
        }
        return false;
    }

    public double computeLowestBoilingPointK() {
        ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
        if (snap.twoLiquidPhases()) {
            return ReactorPhaseModel.computeHeterogeneousBubblePointK(snap, vacuumPressurePa);
        }
        return FlaskProcesses.bubblePoint(vaporSources());
    }

    public void setVacuumPressurePa(double pressurePa) {
        double clamped = Math.max(100.0, Math.min(pressurePa, Mixture.ATM_PRESSURE_PA));
        if (Math.abs(this.vacuumPressurePa - clamped) > 5.0) {
            this.vacuumPressurePa = clamped;
            if (!isEffectivelySealed()) {
                mixture.setPressurePa(clamped);
            }
            this.queryDirty = true;
            syncToClient();
        }
    }

    public double getVacuumPressurePa() {
        return vacuumPressurePa;
    }

    public boolean isUnderVacuum() {
        return vacuumPressurePa < Mixture.ATM_PRESSURE_PA - 1000.0;
    }

    public boolean hasCoolingWater() {
        return hasCoolingWater;
    }

    public boolean hasVacuumTubing() {
        return vacuumPumpPos != null;
    }

    public boolean hasCoolingTubing() {
        return coolingWaterPos != null;
    }

    public boolean hasGasTubing() {
        return !gasCylinderPositions.isEmpty();
    }

    public int getGasTubingCount() {
        return gasCylinderPositions.size();
    }

    public boolean isGasSupplyActive() {
        return !gasCylinderPositions.isEmpty() && gasSupplyActive && !activeGasSmilesSet.isEmpty();
    }

    public String getActiveGasSmiles() {
        return activeGasSmiles;
    }

    public java.util.Set<String> getActiveGasSmilesSet() {
        return java.util.Collections.unmodifiableSet(activeGasSmilesSet);
    }

    public boolean isActivelyFedGas(String smiles) {
        if (!isGasSupplyActive() || smiles == null || smiles.isBlank()) return false;
        return activeGasSmilesSet.contains(smiles);
    }

    public boolean isInGloveboxInert() {
        return inGloveboxInert;
    }

    /** 判断该烧瓶当前是否处于无水无氧惰性保护环境（手套箱工作腔 / Ar·N2 钢瓶气路 / 密闭顶空含足量 Ar·N2） */
    public boolean isInertProtected() {
        if (inGloveboxInert) return true;
        if (isGasSupplyActive()) {
            for (String g : activeGasSmilesSet) {
                if (GasChemistryHelper.isInertGas(g)) return true;
            }
        }
        if (isEffectivelySealed()) {
            ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
            if (snap.gasMolesOf("[Ar]") >= 0.05 || snap.gasMolesOf("N#N") >= 0.05) {
                return true;
            }
        }
        return false;
    }

    public String getInertProtectionLabel() {
        if (inGloveboxInert) {
            String g = gloveboxGasSmiles.equals("[Ar]") ? "Ar" : "N2";
            return "无水无氧(" + g + ")";
        }
        if (isGasSupplyActive()) {
            for (String g : activeGasSmilesSet) {
                if (GasChemistryHelper.isInertGas(g)) {
                    return "惰性保护(" + (g.equals("[Ar]") ? "Ar" : "N2") + ")";
                }
            }
        }
        return "";
    }

    /** 由反应釜/烧瓶经厚壁导气胶管导出到钢瓶的气态产物记录 */
    public record GasExtraction(String smiles, double moles) {}

    /**
     * 判断某组分是否属于可通过厚壁导气橡胶管导出充装到气体钢瓶的气态物种。
     */
    private boolean isExportableGasForCylinder(String smiles) {
        if (smiles == null || smiles.isBlank()) return false;
        if (UnstableSpeciesHelper.isForbiddenInGasCylinder(smiles)) return false;
        if (GasChemistryHelper.isGasSpecies(smiles)) return true;
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
        if (infoOpt.isEmpty()) return false;
        double effBp = ChemPhysics.effectiveSolutionBoilingPointK(
                smiles, infoOpt.get().boilingPointK(), mixture, Mixture.ATM_PRESSURE_PA);
        return effBp < 285.15 && GasChemistryHelper.isTapWaterNonCondensable(smiles, effBp, mixture);
    }

    /**
     * 从反应釜/烧瓶内按压差抽出气态产物，供厚壁导气橡胶管充装至目标气体钢瓶：
     * - 若 preferredSmiles 非空（钢瓶已有气体），仅允许抽出同种气体，严禁混气污染；
     * - 若 preferredSmiles 为空（空钢瓶），优先抽出非当前主动通入的气态产物（摩尔数最大者）；
     * - 同步按理想气体状态方程降低容器超压。
     */
    @Nullable
    public GasExtraction extractGasForCylinder(@Nullable String preferredSmiles, double maxTransferMol) {
        if (mixture.isEmpty() || maxTransferMol <= Mixture.EPSILON_MOLES) return null;

        String chosen = null;
        if (preferredSmiles != null && !preferredSmiles.isBlank()) {
            if (isExportableGasForCylinder(preferredSmiles)
                    && mixture.getMoles(preferredSmiles) > Mixture.EPSILON_MOLES) {
                chosen = preferredSmiles;
            } else {
                return null;
            }
        } else {
            double bestMol = 0.0;
            // 1. 优先选择非外部正在鼓泡通入的气态产物
            for (String s : mixture.getPresentSpecies()) {
                if (isActivelyFedGas(s) || !isExportableGasForCylinder(s)) continue;
                double m = mixture.getMoles(s);
                if (m > bestMol + Mixture.EPSILON_MOLES) {
                    bestMol = m;
                    chosen = s;
                }
            }
            // 2. 兜底选择任意含量最多的可导出气体
            if (chosen == null) {
                for (String s : mixture.getPresentSpecies()) {
                    if (!isExportableGasForCylinder(s)) continue;
                    double m = mixture.getMoles(s);
                    if (m > bestMol + Mixture.EPSILON_MOLES) {
                        bestMol = m;
                        chosen = s;
                    }
                }
            }
        }
        if (chosen == null) return null;

        double pressureMult = (isHighPressureVessel() && mixture.getPressurePa() > Mixture.ATM_PRESSURE_PA * 1.1)
                ? Math.min(2.5, 1.0 + (mixture.getPressurePa() - Mixture.ATM_PRESSURE_PA) / 1_500_000.0)
                : 1.0;
        double actual = Math.min(mixture.getMoles(chosen), maxTransferMol * pressureMult);
        if (actual <= Mixture.EPSILON_MOLES) return null;

        mixture.consumeSpecies(chosen, actual);
        if (mixture.getPressurePa() > Mixture.ATM_PRESSURE_PA) {
            double deltaP = actual * 8.314 * mixture.getTemperatureK() / 0.0005;
            mixture.setPressurePa(Math.max(Mixture.ATM_PRESSURE_PA, mixture.getPressurePa() - deltaP));
        }
        queryDirty = true;
        recomputeClientColor();
        syncToClient();
        return new GasExtraction(chosen, actual);
    }

    /** 由高压气体钢瓶持续鼓泡通入反应性气体（多路并发累加，不互相覆盖） */
    public void feedGasFromCylinder(String smiles, double moles) {
        if (smiles == null || smiles.isBlank() || moles <= Mixture.EPSILON_MOLES) return;
        this.activeGasSmilesSet.add(smiles);
        this.activeGasSmiles = smiles;
        this.gasSupplyActive = true;
        mixture.addSpecies(smiles, moles, Mixture.ROOM_TEMP_K);
        markChemistryDirty();
    }

    /** 由高压气体钢瓶维持惰性气体保护罩（多路并发累加，不覆盖其他反应气体） */
    public void notifyInertGasBlanket(String inertSmiles) {
        if (inertSmiles == null || inertSmiles.isBlank()) return;
        boolean added = this.activeGasSmilesSet.add(inertSmiles);
        boolean changed = added || !this.gasSupplyActive || this.activeGasSmiles.isBlank();
        if (this.activeGasSmiles.isBlank()) {
            this.activeGasSmiles = inertSmiles;
        }
        this.gasSupplyActive = true;
        if (changed) {
            queryDirty = true;
            syncToClient();
        }
    }

    /** 检测烧瓶是否放置在达标的无水无氧手套箱 3×2 工作腔内（含直接放台面或放台面上的电热套） */
    public boolean refreshGloveboxEnvironment() {
        if (level == null || level.isClientSide) return false;
        GloveboxBlockEntity gb = findEnclosingGlovebox();
        boolean nextInert = gb != null && gb.isInertReady();
        String nextGas = (gb != null && !gb.getWorkingGasSmiles().isBlank()) ? gb.getWorkingGasSmiles() : "";
        if (nextInert != inGloveboxInert || !nextGas.equals(gloveboxGasSmiles)) {
            inGloveboxInert = nextInert;
            gloveboxGasSmiles = nextGas;
            queryDirty = true;
            return true;
        }
        return false;
    }

    /** 扫描周边光化学反应灯（半径 3 格）、双波长紫外灯（半径 2 格）或露天晴天强日光，动态刷新光催化 (hν) 状态 */
    public boolean refreshPhotochemEnvironment() {
        if (level == null || level.isClientSide) return false;
        boolean nextLit = false;
        int nextNm = 0;
        String nextLabel = "";
        int bestPriority = 0;

        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        int bx = worldPosition.getX(), by = worldPosition.getY(), bz = worldPosition.getZ();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    mpos.set(bx + dx, by + dy, bz + dz);
                    if (!level.isLoaded(mpos)) continue;
                    BlockEntity neighbor = level.getBlockEntity(mpos);
                    if (neighbor instanceof PhotochemLampBlockEntity lamp && lamp.isLit()) {
                        PhotochemLampBlockEntity.LampMode m = lamp.getMode();
                        int prio = (m == PhotochemLampBlockEntity.LampMode.UVC_254) ? 5
                                : (m == PhotochemLampBlockEntity.LampMode.UVA_365 ? 4 : 3);
                        if (prio > bestPriority) {
                            bestPriority = prio;
                            nextLit = true;
                            nextNm = m.getWavelengthNm();
                            nextLabel = m.getShortTag();
                        }
                    } else if (bestPriority < 2 && mpos.distManhattan(worldPosition) <= 3) {
                        BlockState bs = level.getBlockState(mpos);
                        if (bs.getBlock() instanceof com.yourmod.chemlab.block.UvLampBlock
                                && bs.hasProperty(com.yourmod.chemlab.block.UvLampBlock.MODE)) {
                            int m = bs.getValue(com.yourmod.chemlab.block.UvLampBlock.MODE);
                            if (m > 0) {
                                bestPriority = 2;
                                nextLit = true;
                                nextNm = (m == 1) ? 254 : 365;
                                nextLabel = (m == 1) ? "紫外灯 254nm" : "紫外灯 365nm";
                            }
                        }
                    }
                }
            }
        }

        if (!nextLit && level.isDay() && !level.isRaining() && level.canSeeSky(worldPosition.above())) {
            nextLit = true;
            nextNm = 550;
            nextLabel = "日光 hν";
        }

        if (nextLit != photochemIrradiated || nextNm != photochemWavelengthNm || !nextLabel.equals(photochemSourceLabel)) {
            photochemIrradiated = nextLit;
            photochemWavelengthNm = nextNm;
            photochemSourceLabel = nextLabel;
            queryDirty = true;
            return true;
        }
        return false;
    }

    public boolean isPhotochemIrradiated() {
        return photochemIrradiated;
    }

    public int getPhotochemWavelengthNm() {
        return photochemWavelengthNm;
    }

    public String getPhotochemSourceLabel() {
        return photochemSourceLabel;
    }

    /** 构造包含真实固相催化剂与动态虚拟光照标记 (hv:uv / hv:light) 的有效催化集合（遇水失活的路易斯酸自动过滤） */
    protected java.util.Set<String> getEffectiveCatalysts() {
        java.util.Set<String> cats = new java.util.HashSet<>(mixture.getCatalystsView());
        if (mixture.hasWater() && mixture.getMoles(Mixture.WATER_SMILES) > 0.15) {
            // AlCl3、FeCl3、FeBr3、BF3 等强无水路易斯酸（含催化剂包形态）在显著水相存在下立即水合失活
            cats.remove("Cl[Al](Cl)Cl");
            cats.remove("Cl[Fe](Cl)Cl");
            cats.remove("Br[Fe](Br)Br");
            cats.remove("FB(F)F");
            cats.remove("AlCl3");
            cats.remove("FeCl3");
            cats.remove("FeBr3");
            cats.remove("BF3");
        }
        if (photochemIrradiated) {
            cats.add("hv:light");
            if (photochemWavelengthNm == 254) {
                cats.add("hv:uvc");
                cats.add("hv:uv");
                cats.add("hv:lamp");
            } else if (photochemWavelengthNm == 365) {
                cats.add("hv:uv");
                cats.add("hv:lamp");
            } else if (photochemWavelengthNm == 450) {
                cats.add("hv:blue");
                cats.add("hv:lamp");
            } else if (photochemWavelengthNm == 550) {
                cats.add("hv:sun");
            }
        }
        return cats;
    }

    @Nullable
    private GloveboxBlockEntity findEnclosingGlovebox() {
        if (level == null) return null;
        for (int dy = 1; dy <= 2; dy++) {
            BlockPos below = worldPosition.below(dy);
            BlockState bs = level.getBlockState(below);
            if (bs.getBlock() instanceof com.yourmod.chemlab.block.GloveboxBlock
                    && level.getBlockEntity(below) instanceof GloveboxBlockEntity gb) {
                return gb;
            }
            if (bs.getBlock() instanceof GloveboxPartBlock
                    && bs.hasProperty(GloveboxPartBlock.ROLE)
                    && bs.getValue(GloveboxPartBlock.ROLE) == GloveboxPartBlock.PartRole.WORK_BENCH) {
                return GloveboxPartBlock.findMaster(level, below);
            }
        }
        return null;
    }

    @Override
    public boolean acceptsVacuumTubing() {
        return true;
    }

    @Override
    public boolean acceptsCoolingWaterTubing() {
        return true;
    }

    @Override
    public boolean acceptsGasTubing() {
        return true;
    }

    @Override
    public int getMaxGasCylinders() {
        return 2;
    }

    @Override
    public java.util.List<BlockPos> getGasCylinderPositions() {
        return java.util.Collections.unmodifiableList(gasCylinderPositions);
    }

    @Nullable
    @Override
    public BlockPos getGasCylinderPos() {
        return gasCylinderPositions.isEmpty() ? null : gasCylinderPositions.get(0);
    }

    @Override
    public void setGasCylinderPos(@Nullable BlockPos cylinderPos) {
        if (cylinderPos == null) {
            this.gasCylinderPositions.clear();
            this.activeGasSmilesSet.clear();
            this.activeGasSmiles = "";
            this.gasSupplyActive = false;
            this.queryDirty = true;
            syncToClient();
        } else {
            addGasCylinderPos(cylinderPos);
        }
    }

    @Override
    public boolean addGasCylinderPos(BlockPos cylinderPos) {
        if (cylinderPos == null) return false;
        BlockPos imm = cylinderPos.immutable();
        if (gasCylinderPositions.contains(imm)) return true;
        if (gasCylinderPositions.size() >= getMaxGasCylinders()) return false;
        gasCylinderPositions.add(imm);
        refreshActiveGasesFromCylinders();
        this.queryDirty = true;
        syncToClient();
        return true;
    }

    @Override
    public boolean removeGasCylinderPos(@Nullable BlockPos cylinderPos) {
        if (cylinderPos == null) return false;
        if (gasCylinderPositions.remove(cylinderPos)) {
            refreshActiveGasesFromCylinders();
            this.queryDirty = true;
            syncToClient();
            return true;
        }
        return false;
    }

    @Override
    public void onGasSupplyUpdated(@Nullable String gasSmiles, boolean flowing) {
        if (level != null && !level.isClientSide) {
            refreshActiveGasesFromCylinders();
        } else {
            if (flowing && gasSmiles != null && !gasSmiles.isBlank()) {
                this.activeGasSmilesSet.add(gasSmiles);
                this.activeGasSmiles = gasSmiles;
                this.gasSupplyActive = true;
            }
        }
        this.queryDirty = true;
        syncToClient();
    }

    /** 汇总所有已连接钢瓶的实时供气气体集合 */
    protected boolean refreshActiveGasesFromCylinders() {
        if (level == null || level.isClientSide) return false;
        java.util.Set<String> nextGases = new java.util.LinkedHashSet<>();
        boolean removedInvalid = false;
        java.util.Iterator<BlockPos> it = gasCylinderPositions.iterator();
        while (it.hasNext()) {
            BlockPos cp = it.next();
            if (!ITubingTarget.isWithinGasRange(worldPosition, cp)) {
                it.remove();
                removedInvalid = true;
                continue;
            }
            if (!level.isLoaded(cp)) continue;
            if (!(level.getBlockEntity(cp) instanceof GasCylinderBlockEntity cyl)) {
                it.remove();
                removedInvalid = true;
                continue;
            }
            // 自愈旧存档中因多路校验 bug 被钢瓶误踢掉的反向链接
            if (!cyl.hasLinkedTarget(worldPosition)) {
                cyl.linkTarget(worldPosition);
            }
            if (cyl.isActivelySupplying() && !cyl.getGasSmiles().isBlank()) {
                nextGases.add(cyl.getGasSmiles());
            }
        }
        boolean nextActive = !nextGases.isEmpty();
        String nextPrimary = nextActive ? nextGases.iterator().next() : "";
        boolean changed = removedInvalid
                || nextActive != gasSupplyActive
                || !nextGases.equals(activeGasSmilesSet)
                || !nextPrimary.equals(activeGasSmiles);
        if (changed) {
            activeGasSmilesSet.clear();
            activeGasSmilesSet.addAll(nextGases);
            gasSupplyActive = nextActive;
            activeGasSmiles = nextPrimary;
        }
        return changed;
    }

    @Nullable
    @Override
    public BlockPos getVacuumPumpPos() {
        return vacuumPumpPos;
    }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        this.vacuumPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.vacuumPumpPos == null) {
            setVacuumPressurePa(Mixture.ATM_PRESSURE_PA);
        }
        syncToClient();
    }

    @Nullable
    @Override
    public BlockPos getCoolingWaterPos() {
        return coolingWaterPos;
    }

    @Override
    public void setCoolingWaterPos(@Nullable BlockPos waterPos) {
        this.coolingWaterPos = waterPos != null ? waterPos.immutable() : null;
        this.hasCoolingWater = this.coolingWaterPos != null && level != null
                && ITubingTarget.isCoolingWaterFlowing(level, this.coolingWaterPos);
        this.queryDirty = true;
        syncToClient();
    }

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        setVacuumPressurePa(pressurePa);
    }

    @Override
    public void onCoolingWaterUpdated(boolean flowing) {
        boolean next = this.coolingWaterPos != null && flowing;
        if (this.hasCoolingWater != next) {
            this.hasCoolingWater = next;
            this.queryDirty = true;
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
                setVacuumPressurePa(Mixture.ATM_PRESSURE_PA);
                dirty = true;
            } else if (level.isLoaded(vacuumPumpPos)) {
                if (!ITubingTarget.isVacuumSource(level, vacuumPumpPos)) {
                    vacuumPumpPos = null;
                    setVacuumPressurePa(Mixture.ATM_PRESSURE_PA);
                    dirty = true;
                } else {
                    setVacuumPressurePa(ITubingTarget.getVacuumSourcePressurePa(level, vacuumPumpPos));
                }
            }
        } else {
            // 若自身未直连真空源，检查是否通过相邻猪头接收器或牛角接收管传导了真空负压
            PigReceiverBlockEntity pig = condenserType.isDistillationType()
                    ? findConnectedPigReceiver(level, worldPosition) : null;
            ReceivingFlaskBlockEntity rf = (pig == null && condenserType.isDistillationType())
                    ? findConnectedReceivingFlask(level, worldPosition) : null;
            if (pig != null && pig.hasVacuumTubing()) {
                setVacuumPressurePa(pig.getVacuumPressurePa());
            } else if (rf != null && rf.hasVacuumTubing()) {
                setVacuumPressurePa(rf.getVacuumPressurePa());
            } else if (vacuumPressurePa < Mixture.ATM_PRESSURE_PA - 50.0) {
                setVacuumPressurePa(Mixture.ATM_PRESSURE_PA);
                dirty = true;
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
        if (!gasCylinderPositions.isEmpty()) {
            if (refreshActiveGasesFromCylinders()) {
                dirty = true;
            }
        } else if (gasSupplyActive || !activeGasSmilesSet.isEmpty()) {
            gasSupplyActive = false;
            activeGasSmiles = "";
            activeGasSmilesSet.clear();
            dirty = true;
        }
        if (dirty) {
            queryDirty = true;
            syncToClient();
        }
    }

    /** 单独断开全部厚壁导气橡胶管（返回断开根数，退还对应数量厚壁导气橡胶管） */
    public int disconnectGasTubing() {
        if (!gasCylinderPositions.isEmpty()) {
            int count = gasCylinderPositions.size();
            for (BlockPos cp : new java.util.ArrayList<>(gasCylinderPositions)) {
                if (level != null && level.getBlockEntity(cp) instanceof GasCylinderBlockEntity cyl) {
                    cyl.unlinkTarget(worldPosition);
                }
            }
            gasCylinderPositions.clear();
            activeGasSmilesSet.clear();
            activeGasSmiles = "";
            gasSupplyActive = false;
            queryDirty = true;
            syncToClient();
            return count;
        }
        return 0;
    }

    @Override
    public int disconnectAllTubing() {
        int count = 0;
        if (vacuumPumpPos != null) {
            ITubingTarget.unlinkFromVacuumSource(level, vacuumPumpPos, worldPosition);
            vacuumPumpPos = null;
            setVacuumPressurePa(Mixture.ATM_PRESSURE_PA);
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
        if (count > 0) {
            queryDirty = true;
            syncToClient();
        }
        return count;
    }

    public void addReagent(String canonicalSmiles, double moles, double tempK) {
        mixture.addSpecies(canonicalSmiles, moles, tempK);
        markChemistryDirty();
    }

    public void pourIn(Mixture incoming) {
        if (incoming == null || incoming.isEmpty()) return;
        double tempK = mixture.isEmpty() ? incoming.getTemperatureK() : mixture.getTemperatureK();
        boolean hadLiquidSolvent = !mixture.isEmpty() && SolubilityHelper.hasLiquidSolvent(mixture);
        java.util.List<String> prevDrySolids = new java.util.ArrayList<>();
        if (!mixture.isEmpty() && !hadLiquidSolvent) {
            for (String smi : mixture.getPresentSpecies()) {
                if (SolubilityHelper.isIntrinsicallySolid(smi, tempK)) {
                    prevDrySolids.add(smi);
                }
            }
        }
        mixture.mergeFrom(incoming);
        // 仅对本次新加入的固态物种重置溶解进度，绝不影响已经溶好的其他物种
        for (String smi : incoming.getPresentSpecies()) {
            if (SolubilityHelper.isIntrinsicallySolid(smi, tempK)) {
                double prev = speciesDissolution.getOrDefault(smi, 1.0);
                speciesDissolution.put(smi, Math.min(prev, 0.40));
            }
        }
        // 若原本为无溶剂干固体且本次新加入了液态溶剂，仅重置那些干固体物种的进度
        if (!hadLiquidSolvent && SolubilityHelper.hasLiquidSolvent(mixture)) {
            for (String smi : prevDrySolids) {
                speciesDissolution.put(smi, Math.min(speciesDissolution.getOrDefault(smi, 1.0), 0.40));
            }
        }
        syncAggregateDissolutionProgress();
        invalidatePhaseCache();
        markChemistryDirty();
    }

    /** 定时推进容器内各可溶固体的独立自然溶解（升温、磁力搅拌均显著加速） */
    protected boolean tickDissolution() {
        if (mixture.isEmpty()) {
            if (!speciesDissolution.isEmpty() || dissolutionProgress < 1.0) {
                speciesDissolution.clear();
                dissolutionProgress = 1.0;
                invalidatePhaseCache();
                return true;
            }
            return false;
        }
        // 清理已不存在的物种键
        speciesDissolution.keySet().removeIf(s -> mixture.getMoles(s) <= Mixture.EPSILON_MOLES);
        if (speciesDissolution.isEmpty()) {
            if (dissolutionProgress < 1.0) {
                dissolutionProgress = 1.0;
                return true;
            }
            return false;
        }
        if (!SolubilityHelper.hasLiquidSolvent(mixture)) return false;
        double tempC = Math.max(0.0, mixture.getTemperatureK() - 273.15);
        double rate = 0.14 + Math.min(0.28, tempC * 0.0035);
        if (isEffectivelyStirring()) {
            rate += 0.22 + (magneticDriveRpm / 1200.0) * 0.18;
        }
        boolean anyChanged = false;
        for (Map.Entry<String, Double> e : new ArrayList<>(speciesDissolution.entrySet())) {
            double p = e.getValue();
            if (p < 0.999) {
                double next = Math.min(1.0, p + rate);
                speciesDissolution.put(e.getKey(), next);
                anyChanged = true;
            }
        }
        if (anyChanged) {
            syncAggregateDissolutionProgress();
            invalidatePhaseCache();
        }
        return anyChanged;
    }

    private void syncAggregateDissolutionProgress() {
        if (speciesDissolution.isEmpty()) {
            this.dissolutionProgress = 1.0;
            return;
        }
        double minP = 1.0;
        for (double p : speciesDissolution.values()) {
            if (p < minP) minP = p;
        }
        this.dissolutionProgress = minP;
    }

    public double getDissolutionProgress() {
        return dissolutionProgress;
    }

    /**
     * 使用硼硅玻璃棒手动搅拌容器：
     * - 若容器内为干燥敏感高能晶体，触发真实机械摩擦警报/爆炸
     * - 立刻将溶解进度推进至 1.0（完全助溶所有可溶固体），释放搅拌水花粒子并刷新反应平衡
     * - 返回清晰的中文溶解与混匀状态报告
     */
    public String stirWithGlassRod(ServerLevel level, BlockPos pos) {
        if (mixture.isEmpty()) {
            return "容器为空，无需搅拌";
        }
        EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(mixture, isEffectivelySealed());
        if (hazard.isHazardous() && hazard.shockSensitive() && hazard.isDryOrConcentrated()) {
            clearFlask();
            EnergeticHazardHelper.triggerExplosion(level, pos, hazard, "玻璃棒摩擦搅动干燥敏感晶体", true);
            return "";
        }
        this.dissolutionProgress = 1.0;
        for (String s : new ArrayList<>(this.speciesDissolution.keySet())) {
            this.speciesDissolution.put(s, 1.0);
        }
        invalidatePhaseCache();
        this.lastBatch = List.of();
        this.queryDirty = true;
        refreshActiveReaction(true, null);
        recomputeClientColor();
        syncToClient();

        level.sendParticles(ParticleTypes.SPLASH,
                pos.getX() + 0.5, pos.getY() + 0.45, pos.getZ() + 0.5,
                6, 0.10, 0.05, 0.10, 0.04);

        SolubilityHelper.MixturePhaseSummary summary = SolubilityHelper.analyze(mixture, 1.0);
        if (summary.solventMoles() <= 0.01) {
            return "已用玻璃棒拌匀固态粉末（当前无溶剂）";
        }
        List<String> dissolvedNames = new ArrayList<>();
        List<String> insolubleNames = new ArrayList<>();
        List<String> saturatedNames = new ArrayList<>();
        for (SolubilityHelper.SpeciesPhase sp : summary.species()) {
            switch (sp.state()) {
                case DISSOLVED -> dissolvedNames.add(RealisticSynthesisManager.displayShortName(level, sp.smiles(), sp.nameZh().split(" ")[0]));
                case INSOLUBLE -> insolubleNames.add(RealisticSynthesisManager.displayShortName(level, sp.smiles(), sp.nameZh().split(" ")[0]));
                case SATURATED -> saturatedNames.add(RealisticSynthesisManager.displayShortName(level, sp.smiles(), sp.nameZh().split(" ")[0]));
                default -> {}
            }
        }
        if (!dissolvedNames.isEmpty() && insolubleNames.isEmpty() && saturatedNames.isEmpty()) {
            return "搅拌助溶完成：" + String.join("、", dissolvedNames) + " 已完全溶解（澄清溶液）";
        }
        StringBuilder sb = new StringBuilder("搅拌混匀：");
        if (!dissolvedNames.isEmpty()) {
            sb.append(String.join("、", dissolvedNames)).append(" 已溶解");
        }
        if (!saturatedNames.isEmpty()) {
            if (sb.length() > 5) sb.append("；");
            String solHint = (summary.waterMoles() >= summary.solventMoles() * 0.5) ? "可加热或补水" : "可加热或补加溶剂";
            sb.append(String.join("、", saturatedNames)).append(" 过饱和（").append(solHint).append("）");
        }
        if (!insolubleNames.isEmpty()) {
            if (sb.length() > 5) sb.append("；");
            sb.append(String.join("、", insolubleNames)).append(" 不溶于当前溶剂（瓶底沉淀）");
        }
        if (sb.length() <= 5) {
            return "已用玻璃棒充分搅拌混匀，反应平衡已刷新";
        }
        return sb.toString();
    }

    public Mixture extractFraction(double fraction) {
        Mixture out = mixture.extractFraction(fraction);
        invalidatePhaseCache();
        markChemistryDirty();
        return out;
    }

    /** 仅从液相（水相+有机相）按比例定量抽取，不动顶空气体和瓶底未溶沉淀 */
    public Mixture extractLiquidPhase(double maxMol) {
        Mixture out = new Mixture();
        out.setTemperatureK(mixture.getTemperatureK());
        out.setInertAtmosphere(mixture.isInertAtmosphere());
        if (maxMol <= Mixture.EPSILON_MOLES || mixture.isEmpty()) return out;
        ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
        double liqTotal = snap.liquidMoles();
        if (liqTotal <= Mixture.EPSILON_MOLES) return out;
        double frac = Math.max(0.0, Math.min(1.0, maxMol / liqTotal));
        Map<String, Double> liqCombined = new java.util.LinkedHashMap<>(snap.aqueousMap());
        snap.organicMap().forEach((s, m) -> liqCombined.merge(s, m, Double::sum));
        for (Map.Entry<String, Double> e : liqCombined.entrySet()) {
            double take = Math.min(mixture.getMoles(e.getKey()), e.getValue() * frac);
            if (take > Mixture.EPSILON_MOLES) {
                out.addSpecies(e.getKey(), take, mixture.getTemperatureK());
                mixture.consumeSpecies(e.getKey(), take);
            }
        }
        invalidatePhaseCache();
        markChemistryDirty();
        return out;
    }

    /** 仅从瓶底固相抽取未溶固体（若存在液相仅附带极少量 ≤5% 润湿母液），绝不带走顶空气体 */
    public Mixture extractSolidPhase(double maxMol) {
        Mixture out = new Mixture();
        out.setTemperatureK(mixture.getTemperatureK());
        out.setInertAtmosphere(mixture.isInertAtmosphere());
        if (maxMol <= Mixture.EPSILON_MOLES || mixture.isEmpty()) return out;
        ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
        double solidTotal = snap.solidMoles();
        if (solidTotal <= Mixture.EPSILON_MOLES) return out;
        double frac = Math.max(0.0, Math.min(1.0, maxMol / solidTotal));
        double takenSolid = 0.0;
        for (Map.Entry<String, Double> e : snap.solidMap().entrySet()) {
            double take = Math.min(mixture.getMoles(e.getKey()), e.getValue() * frac);
            if (take > Mixture.EPSILON_MOLES) {
                out.addSpecies(e.getKey(), take, mixture.getTemperatureK());
                mixture.consumeSpecies(e.getKey(), take);
                takenSolid += take;
            }
        }
        // 附带极少量润湿母液（≤ 5% 所取固体量），体现未抽滤潮湿晶体
        if (takenSolid > Mixture.EPSILON_MOLES && snap.liquidMoles() > 0.01) {
            double wetCap = Math.min(snap.liquidMoles(), takenSolid * 0.05);
            double wetFrac = wetCap / snap.liquidMoles();
            Map<String, Double> liqCombined = new java.util.LinkedHashMap<>(snap.aqueousMap());
            snap.organicMap().forEach((s, m) -> liqCombined.merge(s, m, Double::sum));
            for (Map.Entry<String, Double> e : liqCombined.entrySet()) {
                double take = Math.min(mixture.getMoles(e.getKey()), e.getValue() * wetFrac);
                if (take > Mixture.EPSILON_MOLES) {
                    out.addSpecies(e.getKey(), take, mixture.getTemperatureK());
                    mixture.consumeSpecies(e.getKey(), take);
                }
            }
        }
        invalidatePhaseCache();
        markChemistryDirty();
        return out;
    }

    /** 抽取可倾倒的非气态物料（液相+固相，严格排除顶空自由气体） */
    public Mixture extractPourableNonGas(double fraction) {
        Mixture out = new Mixture();
        out.setTemperatureK(mixture.getTemperatureK());
        out.setInertAtmosphere(mixture.isInertAtmosphere());
        double clamped = Math.max(0.0, Math.min(1.0, fraction));
        if (clamped <= 0.0 || mixture.isEmpty()) return out;
        ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
        Map<String, Double> nonGas = new java.util.LinkedHashMap<>();
        snap.aqueousMap().forEach((s, m) -> nonGas.merge(s, m, Double::sum));
        snap.organicMap().forEach((s, m) -> nonGas.merge(s, m, Double::sum));
        snap.solidMap().forEach((s, m) -> nonGas.merge(s, m, Double::sum));
        if (nonGas.isEmpty()) return out;
        for (Map.Entry<String, Double> e : nonGas.entrySet()) {
            double take = Math.min(mixture.getMoles(e.getKey()), e.getValue() * clamped);
            if (take > Mixture.EPSILON_MOLES) {
                out.addSpecies(e.getKey(), take, mixture.getTemperatureK());
                mixture.consumeSpecies(e.getKey(), take);
            }
        }
        if (clamped >= 0.999) {
            out.getMolesView().forEach((s, m) -> {});
            mixture.getCatalystsView().forEach(out::addCatalyst);
            mixture.clearCatalysts();
        }
        speciesDissolution.keySet().removeIf(s -> mixture.getMoles(s) <= Mixture.EPSILON_MOLES);
        syncAggregateDissolutionProgress();
        if (mixture.isEmpty()) {
            phaseKineticsHint = "";
            vaporStatus = "";
            lastLiveSubset = "";
            selectReactions(List.of());
            this.syncedReactionName = null;
            this.equilibriumReached = false;
            this.equilibriumHint = null;
            this.syncedEquilibriumK = -1.0;
            this.syncedQuotientQ = -1.0;
        }
        invalidatePhaseCache();
        if (isEffectivelySealed()) {
            recalculateSealedPressure();
        }
        markChemistryDirty();
        return out;
    }

    /** 100% 全部转移主烧瓶内的混合产物（彻底清空避免浮点残渣与残留平衡遥测） */
    public Mixture extractAllMixture() {
        Mixture out = mixture.extractFraction(1.0);
        mixture.clear();
        speciesDissolution.clear();
        dissolutionProgress = 1.0;
        sealedBasePressurePa = Mixture.ATM_PRESSURE_PA;
        sealedRefTempK = Mixture.ROOM_TEMP_K;
        phaseKineticsHint = "";
        vaporStatus = "";
        lastLiveSubset = "";
        selectReactions(List.of());
        this.syncedReactionName = null;
        this.equilibriumReached = false;
        this.equilibriumHint = null;
        this.syncedEquilibriumK = -1.0;
        this.syncedQuotientQ = -1.0;
        invalidatePhaseCache();
        markChemistryDirty();
        return out;
    }

    public void addCatalyst(String catalystId) {
        mixture.addCatalyst(catalystId);
        markChemistryDirty();
    }

    public void clearCatalysts() {
        mixture.clearCatalysts();
        markChemistryDirty();
    }

    public void clearFlask() {
        mixture.clear();
        distillate.clear();
        speciesDissolution.clear();
        dissolutionProgress = 1.0;
        sealedBasePressurePa = Mixture.ATM_PRESSURE_PA;
        sealedRefTempK = Mixture.ROOM_TEMP_K;
        phaseKineticsHint = "";
        vaporStatus = "";
        lastLiveSubset = "";
        selectReactions(List.of());
        this.syncedReactionName = null;
        this.equilibriumReached = false;
        this.equilibriumHint = null;
        this.syncedEquilibriumK = -1.0;
        this.syncedQuotientQ = -1.0;
        invalidatePhaseCache();
        markChemistryDirty();
    }

    public void resetTemperatureToRoom() {
        mixture.setTemperatureK(Mixture.ROOM_TEMP_K);
        mixture.setPressurePa(Mixture.ATM_PRESSURE_PA);
        markChemistryDirty();
    }

    public void adjustDebugTemperatureC(double deltaC) {
        mixture.setTemperatureK(mixture.getTemperatureK() + deltaC);
        markChemistryDirty();
    }

    public void forceRefreshReaction() {
        forceRefreshReaction(null);
    }

    public void forceRefreshReaction(@Nullable net.minecraft.server.level.ServerPlayer requester) {
        this.lastBatch = List.of();
        LiveChemistryEngine.clearNegativeCache();
        refreshActiveReaction(true, requester);
        recomputeClientColor();
        syncToClient();
    }

    public void setHeaterTargetTempK(double targetTempK) {
        if (Math.abs(this.heaterTargetTempK - targetTempK) > 0.1) {
            this.heaterTargetTempK = targetTempK;
            syncToClient();
        }
    }

    public void setMagneticDrive(boolean active, int rpm) {
        int effectiveRpm = active ? Math.max(0, rpm) : 0;
        if (this.magneticDriveActive != active || this.magneticDriveRpm != effectiveRpm) {
            this.magneticDriveActive = active;
            this.magneticDriveRpm = effectiveRpm;
            syncToClient();
        }
    }

    public StirBarShape insertStirBar(StirBarShape newShape) {
        StirBarShape prev = this.stirBarShape;
        this.stirBarShape = (newShape == null) ? StirBarShape.NONE : newShape;
        syncToClient();
        return prev;
    }

    public StirBarShape removeStirBar() {
        StirBarShape prev = this.stirBarShape;
        if (prev != StirBarShape.NONE) {
            this.stirBarShape = StirBarShape.NONE;
            syncToClient();
        }
        return prev;
    }

    public record CondenserInstallResult(
            boolean attachedSecondary,
            boolean upgradedCombination,
            CondenserType replacedPrimary,
            CondenserType replacedSecondary
    ) {}

    /**
     * 智能装配/组合顶部装置：
     * - 蒸馏头/克莱森蒸馏头/刺形分馏柱 + 直型冷凝管：自动串接至支臂（正反装配顺序均可！）
     * - Dean-Stark 分水器 + 球形/蛇形冷凝管：自动串接至回流口（正反装配顺序均可！）
     * - 其他情况：替换主顶口装置，并返回被替下的旧主件与旧副件以便完整退还给玩家
     */
    public CondenserInstallResult installOrCombineCondenser(CondenserType incoming) {
        if (incoming == null || incoming == CondenserType.NONE) {
            return new CondenserInstallResult(false, false, CondenserType.NONE, CondenserType.NONE);
        }
        // 情况 1：在当前主件上串接副冷凝管（例如：蒸馏头 + 直型冷凝管）
        if (CondenserType.canAttachSecondary(this.condenserType, incoming)) {
            CondenserType prevSec = this.secondaryCondenser;
            this.secondaryCondenser = incoming;
            this.lastBatch = List.of();
            this.queryDirty = true;
            notifyNearbyReceivingFlasks();
            syncToClient();
            return new CondenserInstallResult(true, false, CondenserType.NONE, prevSec);
        }
        // 情况 2：反序装配（先装了直型冷凝管/球形/蛇形，再装蒸馏头/克氏头/分馏柱/分水器 -> 自动升级组合）
        if (CondenserType.canAttachSecondary(incoming, this.condenserType) && !this.secondaryCondenser.isPresent()) {
            this.secondaryCondenser = this.condenserType;
            this.condenserType = incoming;
            this.lastBatch = List.of();
            this.queryDirty = true;
            updateCondenserBlockState();
            notifyNearbyReceivingFlasks();
            syncToClient();
            return new CondenserInstallResult(false, true, CondenserType.NONE, CondenserType.NONE);
        }
        // 情况 3：常规装配或替换主件（不兼容的副件一并拆下返回，避免吞物品）
        CondenserType prevPrimary = this.condenserType;
        CondenserType prevSec = CondenserType.canAttachSecondary(incoming, this.secondaryCondenser)
                ? CondenserType.NONE : this.secondaryCondenser;
        if (prevSec.isPresent()) {
            this.secondaryCondenser = CondenserType.NONE;
        }
        this.condenserType = incoming;
        this.lastBatch = List.of();
        this.queryDirty = true;
        updateCondenserBlockState();
        notifyNearbyReceivingFlasks();
        syncToClient();
        return new CondenserInstallResult(false, false, prevPrimary, prevSec);
    }

    public CondenserType installCondenser(CondenserType newType) {
        CondenserType prev = this.condenserType;
        this.condenserType = (newType == null) ? CondenserType.NONE : newType;
        if (!CondenserType.canAttachSecondary(this.condenserType, this.secondaryCondenser)) {
            this.secondaryCondenser = CondenserType.NONE;
        }
        this.lastBatch = List.of();
        this.queryDirty = true;
        updateCondenserBlockState();
        notifyNearbyReceivingFlasks();
        syncToClient();
        return prev;
    }

    /** 依次拆下最外层顶口配件：若串接了副冷凝管先拆副件，再拆主件 */
    public CondenserType removeCondenser() {
        if (this.secondaryCondenser.isPresent()) {
            CondenserType prevSec = this.secondaryCondenser;
            this.secondaryCondenser = CondenserType.NONE;
            this.lastBatch = List.of();
            this.queryDirty = true;
            notifyNearbyReceivingFlasks();
            syncToClient();
            return prevSec;
        }
        CondenserType prev = this.condenserType;
        if (prev != CondenserType.NONE) {
            if (prev == CondenserType.DROPPING_FUNNEL) {
                this.dripRateLevel = 0;
                this.dropperMixture.clear();
                recomputeDropperColor();
            }
            this.condenserType = CondenserType.NONE;
            this.lastBatch = List.of();
            this.queryDirty = true;
            updateCondenserBlockState();
            notifyNearbyReceivingFlasks();
            syncToClient();
        }
        return prev;
    }

    // ==================== 恒压滴液漏斗通用储液与匀速滴加引擎（单口与三颈烧瓶共享） ====================

    public boolean hasDroppingFunnel() {
        return condenserType == CondenserType.DROPPING_FUNNEL;
    }

    public Mixture getDropperMixture() {
        return dropperMixture;
    }

    public int getDripRateLevel() {
        return dripRateLevel;
    }

    public int getCachedDropperColor() {
        return cachedDropperColor;
    }

    public void cycleDripRateLevel() {
        if (!hasDroppingFunnel()) return;
        this.dripRateLevel = (this.dripRateLevel + 1) % DRIP_RATES_MOL_S.length;
        syncToClient();
    }

    public void setDripRateLevel(int level) {
        if (!hasDroppingFunnel()) return;
        this.dripRateLevel = Math.max(0, Math.min(level, DRIP_RATES_MOL_S.length - 1));
        syncToClient();
    }

    public void pourIntoDropper(Mixture incoming) {
        if (!hasDroppingFunnel() || incoming == null || incoming.isEmpty()) return;
        dropperMixture.mergeFrom(incoming);
        recomputeDropperColor();
        syncToClient();
    }

    public void clearDropper() {
        dropperMixture.clear();
        recomputeDropperColor();
        syncToClient();
    }

    protected boolean hasDropperPendingWork() {
        return hasDroppingFunnel() && dripRateLevel > 0 && !dropperMixture.isEmpty();
    }

    protected boolean tickDropper(ServerLevel level, BlockPos pos) {
        if (!hasDropperPendingWork()) return false;
        double targetMol = DRIP_RATES_MOL_S[Math.max(0, Math.min(dripRateLevel, DRIP_RATES_MOL_S.length - 1))];
        double total = dropperMixture.getTotalMoles();
        if (total <= Mixture.EPSILON_MOLES) return false;

        double frac = Math.min(1.0, targetMol / total);
        Mixture drop = dropperMixture.extractFraction(frac);
        if (drop.isEmpty()) return false;

        mixture.mergeFrom(drop);
        this.queryDirty = true;
        recomputeDropperColor();
        double px = (this instanceof ThreeNeckFlaskBlockEntity && condenserType != CondenserType.DROPPING_FUNNEL)
                ? (pos.getX() + 0.28) : (pos.getX() + 0.50);
        level.sendParticles(ParticleTypes.DRIPPING_WATER,
                px, pos.getY() + 0.52, pos.getZ() + 0.5,
                1, 0.02, 0.02, 0.02, 0.0);
        return true;
    }

    protected void recomputeDropperColor() {
        this.cachedDropperColor = dropperMixture.computeBlendedColor(smiles ->
                ChemDatabase.getInstance().getCompound(smiles)
                        .map(CompoundInfo::colorRgb)
                        .orElse(0xDDEEFF)
        );
    }

    public void notifyNearbyReceivingFlasks() {
        if (level == null || level.isClientSide) return;
        for (int dist = 1; dist <= 2; dist++) {
            for (int dy : new int[]{0, -1, 1}) {
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos p = worldPosition.relative(dir, dist).above(dy);
                    BlockEntity nb = level.getBlockEntity(p);
                    if (nb instanceof ReceivingFlaskBlockEntity rf) {
                        rf.refreshLinkedSource();
                    } else if (nb instanceof PigReceiverBlockEntity pig) {
                        pig.refreshLinkedSource();
                    }
                }
            }
        }
    }

    protected void updateCondenserBlockState() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(ReactionFlaskBlock.CONDENSER)
                    && state.getValue(ReactionFlaskBlock.CONDENSER) != condenserType) {
                level.setBlock(worldPosition, state.setValue(ReactionFlaskBlock.CONDENSER, condenserType), Block.UPDATE_ALL);
            }
        }
    }

    public Mixture takeDistillate() {
        Mixture out = distillate.extractFraction(1.0);
        distillate.clear();
        syncToClient();
        return out;
    }

    public void setSealed(boolean sealed) {
        boolean wasSealed = this.sealed;
        this.sealed = sealed;
        queryDirty = true;
        if (sealed && !wasSealed) {
            // 开启密闭：扣除当前顶空气体分压与净蒸气压，记录真正的背景空气基准压，避免刚点密闭气压翻倍
            invalidatePhaseCache();
            ReactorPhaseModel.PhaseSnapshot snap = getPhaseSnapshot();
            double headVolM3 = Math.max(1e-5, snap.headspaceVolumeL() * 0.001);
            double curTemp = Math.max(77.0, mixture.getTemperatureK());
            double pGas = snap.gasMoles() * 8.314462618 * curTemp / headVolM3;
            double pVap = snap.liquidMoles() > 0.01 ? Math.max(0.0, snap.liquidVaporPressurePa() - 5000.0) : 0.0;
            this.sealedBasePressurePa = Math.max(100.0, mixture.getPressurePa() - pGas - pVap);
            this.sealedRefTempK = curTemp;
            recalculateSealedPressure();
        } else if (!sealed && wasSealed) {
            // 解除密闭：按压差真实排出过压顶空气体
            ventExcessHeadspaceGas(vacuumPressurePa);
            return;
        }
        invalidatePhaseCache();
        syncToClient();
    }

    public Mixture getMixture() {
        return mixture;
    }

    public Mixture getDistillate() {
        return distillate;
    }

    public boolean hasDistillate() {
        return !distillate.isEmpty();
    }

    public int getCachedLiquidColor() {
        return cachedLiquidColor;
    }

    public boolean isReactingClient() {
        return isReactingClient;
    }

    public boolean isLiveLookupInProgress() {
        return liveLookupInProgress;
    }

    public double getHeaterTargetTempK() {
        return heaterTargetTempK;
    }

    public CondenserType getCondenserType() {
        return condenserType;
    }

    public CondenserType getSecondaryCondenser() {
        return secondaryCondenser;
    }

    public boolean hasSecondaryCondenser() {
        return secondaryCondenser.isPresent();
    }

    public boolean hasAttachedLiebig() {
        return secondaryCondenser == CondenserType.LIEBIG;
    }

    public String getCombinedCondenserName() {
        if (!condenserType.isPresent()) return CondenserType.NONE.getNameZh();
        if (secondaryCondenser.isPresent()) {
            return condenserType.getNameZh() + " + " + secondaryCondenser.getNameZh();
        }
        return condenserType.getNameZh();
    }

    public boolean hasCondenser() {
        return condenserType.isPresent();
    }

    public boolean isHasRefluxCondenser() {
        return condenserType.isRefluxType();
    }

    public boolean isSealed() {
        return sealed;
    }

    public boolean isMagneticDriveActive() {
        return magneticDriveActive;
    }

    public int getMagneticDriveRpm() {
        return magneticDriveRpm;
    }

    public StirBarShape getStirBarShape() {
        return stirBarShape;
    }

    public boolean hasStirBar() {
        return stirBarShape.isPresent();
    }

    /** 仅当瓶内实际放入搅拌子且下方热源开启磁力驱动，或顶部安装了顶置机械搅拌器时才真正搅拌 */
    public boolean isEffectivelyStirring() {
        return condenserType == CondenserType.OVERHEAD_STIRRER
                || (magneticDriveActive && stirBarShape.isPresent());
    }

    public boolean isStirred() {
        return isEffectivelyStirring();
    }

    @Nullable
    public String getActiveReactionName() {
        if (activeReaction != null) return RealisticSynthesisManager.displayReactionName(level, activeReaction);
        return syncedReactionName;
    }

    public boolean isEquilibriumReached() {
        return equilibriumReached;
    }

    @Nullable
    public String getEquilibriumHint() {
        return equilibriumHint;
    }

    public double getSyncedEquilibriumK() {
        return syncedEquilibriumK;
    }

    public double getSyncedQuotientQ() {
        return syncedQuotientQ;
    }

    protected void markChemistryDirty() {
        this.lastBatch = List.of();
        this.queryDirty = true;
        recomputeClientColor();
        syncToClient();
    }

    protected void recomputeClientColor() {
        this.cachedLiquidColor = mixture.computeBlendedColor(smiles ->
                ChemDatabase.getInstance().getCompound(smiles)
                        .map(CompoundInfo::colorRgb)
                        .orElse(0xDDEEFF)
        );
    }

    protected void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-2, -1, -2), worldPosition.offset(3, 3, 3));
        if (vacuumPumpPos != null) {
            box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        }
        if (coolingWaterPos != null) {
            box = box.minmax(new AABB(coolingWaterPos).inflate(0.5));
        }
        for (BlockPos cp : gasCylinderPositions) {
            box = box.minmax(new AABB(cp).inflate(1.0));
        }
        return box;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.reaction_flask");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new ReactionFlaskMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Mixture", mixture.saveToTag());
        tag.put("Distillate", distillate.saveToTag());
        if (!dropperMixture.isEmpty() || dripRateLevel > 0) {
            tag.put("DropperMix", dropperMixture.saveToTag());
            tag.putInt("DripRate", dripRateLevel);
            tag.putInt("DropperColor", cachedDropperColor);
        }
        tag.putDouble("HeaterTempK", heaterTargetTempK);
        tag.putDouble("VacuumPa", vacuumPressurePa);
        if (vacuumPumpPos != null) tag.putLong("VacuumPumpPos", vacuumPumpPos.asLong());
        if (coolingWaterPos != null) tag.putLong("CoolingWaterPos", coolingWaterPos.asLong());
        tag.putBoolean("HasCoolingWater", hasCoolingWater);
        if (!gasCylinderPositions.isEmpty()) {
            long[] arr = new long[gasCylinderPositions.size()];
            for (int i = 0; i < gasCylinderPositions.size(); i++) {
                arr[i] = gasCylinderPositions.get(i).asLong();
            }
            tag.putLongArray("GasCylinders", arr);
            tag.putLong("GasCylinderPos", arr[0]); // 兼容旧读取字段
        }
        if (!activeGasSmilesSet.isEmpty()) {
            net.minecraft.nbt.ListTag gasList = new net.minecraft.nbt.ListTag();
            for (String g : activeGasSmilesSet) {
                gasList.add(net.minecraft.nbt.StringTag.valueOf(g));
            }
            tag.put("ActiveGasList", gasList);
        }
        tag.putString("ActiveGasSmiles", activeGasSmiles);
        tag.putBoolean("GasSupplyActive", gasSupplyActive);
        tag.putBoolean("InGloveboxInert", inGloveboxInert);
        tag.putString("GloveboxGas", gloveboxGasSmiles);
        tag.putBoolean("PhotochemLit", photochemIrradiated);
        tag.putInt("PhotochemNm", photochemWavelengthNm);
        tag.putString("PhotochemLabel", photochemSourceLabel);
        tag.putString("Condenser", condenserType.getId());
        if (secondaryCondenser.isPresent()) {
            tag.putString("SecondaryCondenser", secondaryCondenser.getId());
        }
        tag.putBoolean("Sealed", sealed);
        tag.putBoolean("MagneticDrive", magneticDriveActive);
        tag.putInt("DriveRpm", magneticDriveRpm);
        tag.putString("StirBar", stirBarShape.getId());
        tag.putInt("LiquidColor", cachedLiquidColor);
        tag.putBoolean("Reacting", activeReaction != null);
        tag.putString("VaporStatus", vaporStatus);
        var entries = new net.minecraft.nbt.ListTag();
        for (String name : getProcessNames()) entries.add(net.minecraft.nbt.StringTag.valueOf(name));
        tag.put("RunningReactions", entries);
        tag.putBoolean("LiveLookup", liveLookupInProgress);
        tag.putDouble("DissolveProg", dissolutionProgress);
        if (!speciesDissolution.isEmpty()) {
            CompoundTag sd = new CompoundTag();
            for (Map.Entry<String, Double> e : speciesDissolution.entrySet()) {
                sd.putDouble(e.getKey(), e.getValue());
            }
            tag.put("SpeciesDissolve", sd);
        }
        tag.putDouble("SealedBaseP", sealedBasePressurePa);
        tag.putDouble("SealedRefT", sealedRefTempK);
        if (phaseKineticsHint != null && !phaseKineticsHint.isBlank()) {
            tag.putString("PhaseHint", phaseKineticsHint);
        }
        tag.putBoolean("EqReached", equilibriumReached);
        if (equilibriumHint != null && !equilibriumHint.isBlank()) {
            tag.putString("EqHint", equilibriumHint);
        }
        tag.putDouble("EqK", syncedEquilibriumK);
        tag.putDouble("EqQ", syncedQuotientQ);
        String rxnName = getActiveReactionName();
        if (rxnName != null && !rxnName.isBlank()) {
            tag.putString("ActiveReactionName", rxnName);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Mixture")) {
            mixture.loadFromTag(tag.getCompound("Mixture"));
        }
        if (tag.contains("Distillate")) {
            distillate.loadFromTag(tag.getCompound("Distillate"));
        } else {
            distillate.clear();
        }
        if (tag.contains("DropperMix")) {
            dropperMixture.loadFromTag(tag.getCompound("DropperMix"));
        } else {
            dropperMixture.clear();
        }
        dripRateLevel = tag.getInt("DripRate");
        cachedDropperColor = tag.contains("DropperColor") ? tag.getInt("DropperColor") : 0xDDEEFF;
        heaterTargetTempK = tag.contains("HeaterTempK") ? tag.getDouble("HeaterTempK") : Mixture.ROOM_TEMP_K;
        vacuumPressurePa = tag.contains("VacuumPa") ? tag.getDouble("VacuumPa") : Mixture.ATM_PRESSURE_PA;
        vacuumPumpPos = tag.contains("VacuumPumpPos") ? BlockPos.of(tag.getLong("VacuumPumpPos")) : null;
        coolingWaterPos = tag.contains("CoolingWaterPos") ? BlockPos.of(tag.getLong("CoolingWaterPos")) : null;
        hasCoolingWater = tag.getBoolean("HasCoolingWater");
        gasCylinderPositions.clear();
        if (tag.contains("GasCylinders")) {
            for (long packed : tag.getLongArray("GasCylinders")) {
                BlockPos cp = BlockPos.of(packed);
                if (!gasCylinderPositions.contains(cp)) {
                    gasCylinderPositions.add(cp);
                }
            }
        } else if (tag.contains("GasCylinderPos")) {
            gasCylinderPositions.add(BlockPos.of(tag.getLong("GasCylinderPos")));
        }
        activeGasSmilesSet.clear();
        if (tag.contains("ActiveGasList")) {
            net.minecraft.nbt.ListTag gasList = tag.getList("ActiveGasList", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < gasList.size(); i++) {
                String g = gasList.getString(i);
                if (!g.isBlank()) activeGasSmilesSet.add(g);
            }
        }
        activeGasSmiles = tag.getString("ActiveGasSmiles");
        if (activeGasSmilesSet.isEmpty() && !activeGasSmiles.isBlank()) {
            activeGasSmilesSet.add(activeGasSmiles);
        }
        gasSupplyActive = tag.getBoolean("GasSupplyActive");
        inGloveboxInert = tag.getBoolean("InGloveboxInert");
        gloveboxGasSmiles = tag.getString("GloveboxGas");
        photochemIrradiated = tag.getBoolean("PhotochemLit");
        photochemWavelengthNm = tag.getInt("PhotochemNm");
        photochemSourceLabel = tag.getString("PhotochemLabel");
        if (tag.contains("Condenser")) {
            condenserType = CondenserType.byId(tag.getString("Condenser"));
        } else {
            condenserType = tag.getBoolean("Reflux") ? CondenserType.ALLIHN : CondenserType.NONE;
        }
        secondaryCondenser = tag.contains("SecondaryCondenser")
                ? CondenserType.byId(tag.getString("SecondaryCondenser")) : CondenserType.NONE;
        if (!CondenserType.canAttachSecondary(condenserType, secondaryCondenser)) {
            secondaryCondenser = CondenserType.NONE;
        }
        sealed = tag.getBoolean("Sealed");
        magneticDriveActive = tag.contains("MagneticDrive") ? tag.getBoolean("MagneticDrive") : tag.getBoolean("Stirred");
        magneticDriveRpm = tag.contains("DriveRpm") ? tag.getInt("DriveRpm") : (magneticDriveActive ? 600 : 0);
        stirBarShape = StirBarShape.byId(tag.getString("StirBar"));
        cachedLiquidColor = tag.contains("LiquidColor") ? tag.getInt("LiquidColor") : 0xFFFFFF;
        isReactingClient = tag.getBoolean("Reacting");
        liveLookupInProgress = tag.getBoolean("LiveLookup");
        dissolutionProgress = tag.contains("DissolveProg") ? tag.getDouble("DissolveProg") : 1.0;
        speciesDissolution.clear();
        if (tag.contains("SpeciesDissolve", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            CompoundTag sd = tag.getCompound("SpeciesDissolve");
            for (String k : sd.getAllKeys()) {
                double v = sd.getDouble(k);
                if (Double.isFinite(v)) speciesDissolution.put(k, Math.max(0.0, Math.min(1.0, v)));
            }
        }
        sealedBasePressurePa = tag.contains("SealedBaseP") ? tag.getDouble("SealedBaseP") : Mixture.ATM_PRESSURE_PA;
        sealedRefTempK = tag.contains("SealedRefT") ? tag.getDouble("SealedRefT") : Mixture.ROOM_TEMP_K;
        phaseKineticsHint = tag.contains("PhaseHint") ? tag.getString("PhaseHint") : "";
        invalidatePhaseCache();
        equilibriumReached = tag.getBoolean("EqReached");
        equilibriumHint = tag.contains("EqHint") ? tag.getString("EqHint") : null;
        syncedEquilibriumK = tag.contains("EqK") ? tag.getDouble("EqK") : -1.0;
        syncedQuotientQ = tag.contains("EqQ") ? tag.getDouble("EqQ") : -1.0;
        vaporStatus = tag.getString("VaporStatus");
        processNames = tag.getList("RunningReactions",net.minecraft.nbt.Tag.TAG_STRING)
                .stream().map(net.minecraft.nbt.Tag::getAsString).toList();
        syncedReactionName = tag.contains("ActiveReactionName") ? tag.getString("ActiveReactionName") : null;
        queryDirty = true;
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

