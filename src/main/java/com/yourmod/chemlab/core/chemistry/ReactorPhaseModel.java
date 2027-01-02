package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 反应器统一四相（顶空气相 Gas / 有机液相 Organic / 水液相 Aqueous / 瓶底固相 Solid）实时物理模型：
 * 1. 基于当前温度、压强、组成、各物种独立溶解度进度及亨利定律，将扁平 Mixture 账本实时划分为四相；
 * 2. 提供密闭容器真实总气压（背景气热胀 + 顶空理想气体 + 液相饱和蒸气压）与泄压/充气摩尔数换算；
 * 3. 支持不互溶液-液双相真实叠加蒸气压（水蒸气蒸馏/非均相低共沸泡点）；
 * 4. 评估多相反应接触/传质速率倍率（保留干燥固相表面慢反应，体现固-液搅拌、液-液两相/PTC、气-液加压传质规律）。
 */
public final class ReactorPhaseModel {
    private static final double GAS_CONSTANT_R = 8.314462618;
    private static final double ATM_PA = Mixture.ATM_PRESSURE_PA;
    private static final double EPS = Mixture.EPSILON_MOLES;

    /** 与水常温完全互溶的极性有机溶剂 */
    public static final Set<String> WATER_MISCIBLE_SOLVENTS = Set.of(
            "CO", "CCO", "CCCO", "CC(C)O", "OCCO", "OCC(O)CO",
            "CC(C)=O", "C1CCOC1", "CC#N", "CN(C)C=O", "CS(C)=O",
            "c1ccncc1", "O=CO", "CC(=O)O"
    );

    /** 盐析时可与浓盐水分层的弱极性溶剂 */
    public static final Set<String> SALTING_OUT_SOLVENTS = Set.of(
            "C1CCOC1", "CC(C)=O"
    );

    /** 常温下与水不互溶的经典有机萃取溶剂 */
    public static final Set<String> WATER_IMMISCIBLE_ORGANIC_SOLVENTS = Set.of(
            "CCOC(C)=O", "CCCCO", "CCCCOC(C)=O", "CCOCC", "ClCCl", "ClC(Cl)Cl",
            "c1ccccc1", "Cc1ccccc1", "Cc1ccc(C)cc1", "CCCCCC", "CCCCC",
            "C1CCCCC1", "COc1ccccc1", "CCN(CC)CC", "Brc1ccccc1", "Ic1ccccc1", "CCc1ccccc1"
    );

    /** 中等溶解度气体（CO2、Cl2、SO2、H2S、环氧乙烷、NO2 等） */
    private static final Set<String> MODERATELY_SOLUBLE_GASES = Set.of(
            "O=C=O", "ClCl", "O=S=O", "S", "C1CO1", "O=[N+][O-]"
    );

    private ReactorPhaseModel() {}

    public enum PrimaryPhase {
        GAS("气", 0xFF8BE2FA),
        ORGANIC("油", 0xFFFFCA6B),
        AQUEOUS("水", 0xFF5CE1E6),
        LIQUID("液", 0xFF89C4F4),
        SOLID("固", 0xFFD5DCE4),
        DISSOLVED("溶", 0xFF7CE8A8);

        private final String badgeZh;
        private final int colorArgb;

        PrimaryPhase(String badgeZh, int colorArgb) {
            this.badgeZh = badgeZh;
            this.colorArgb = colorArgb;
        }

        public String getBadgeZh() {
            return badgeZh;
        }

        public int getColorArgb() {
            return colorArgb;
        }
    }

    public enum ReactionMedium {
        HOMOGENEOUS_LIQUID,
        SOLID_LIQUID,
        LIQUID_LIQUID,
        GAS_LIQUID,
        PURE_GAS,
        GAS_SOLID,
        SURFACE_SOLID
    }

    public record SpeciesPhaseDistribution(
            String smiles,
            double totalMoles,
            double gasMoles,
            double aqueousMoles,
            double organicMoles,
            double solidMoles,
            PrimaryPhase primaryPhase,
            boolean wasSolidIntrinsic,
            boolean twoLiquidPhases
    ) {
        public double liquidMoles() {
            return aqueousMoles + organicMoles;
        }

        public double dissolvedSolidFraction() {
            if (!wasSolidIntrinsic || totalMoles <= EPS) return 0.0;
            return Math.max(0.0, Math.min(1.0, liquidMoles() / totalMoles));
        }

        public String formatDistributionZh() {
            List<String> parts = new ArrayList<>(4);
            if (gasMoles > 0.002) parts.add(String.format("气 %.2f", gasMoles));
            if (twoLiquidPhases) {
                if (organicMoles > 0.002) parts.add(String.format("油 %.2f", organicMoles));
                if (aqueousMoles > 0.002) parts.add(String.format("水 %.2f", aqueousMoles));
            } else if (liquidMoles() > 0.002) {
                parts.add(String.format(wasSolidIntrinsic ? "已溶 %.2f" : "液 %.2f", liquidMoles()));
            }
            if (solidMoles > 0.002) parts.add(String.format("固 %.2f", solidMoles));
            if (parts.isEmpty()) {
                return switch (primaryPhase) {
                    case GAS -> "气相";
                    case SOLID -> "固相";
                    case ORGANIC -> "有机相";
                    case AQUEOUS -> "水相";
                    case DISSOLVED -> "已溶解";
                    case LIQUID -> "液相";
                };
            }
            return String.join(" · ", parts);
        }
    }

    public record PhaseSnapshot(
            Map<String, SpeciesPhaseDistribution> species,
            Map<String, Double> gasMap,
            Map<String, Double> aqueousMap,
            Map<String, Double> organicMap,
            Map<String, Double> solidMap,
            double gasMoles,
            double aqueousMoles,
            double organicMoles,
            double liquidMoles,
            double solidMoles,
            boolean twoLiquidPhases,
            boolean upperIsOrganic,
            double upperDensity,
            double lowerDensity,
            int gasColorRgb,
            int aqueousColorRgb,
            int organicColorRgb,
            int solidColorRgb,
            double liquidVaporPressurePa,
            double condensedVolumeL,
            double headspaceVolumeL,
            double temperatureK,
            double pressurePa
    ) {
        public static PhaseSnapshot empty(double tempK, double pressurePa, double vesselVolumeL) {
            return new PhaseSnapshot(
                    Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                    0.0, 0.0, 0.0, 0.0, 0.0,
                    false, true, 1.0, 1.0,
                    0xDDEEFF, 0xD8F2FF, 0xFFE6B0, 0xEAECEF,
                    0.0, 0.0, Math.max(0.05, vesselVolumeL), tempK, pressurePa
            );
        }

        public boolean hasGas() {
            return gasMoles > EPS;
        }

        public boolean hasLiquid() {
            return liquidMoles > 0.005;
        }

        public boolean hasSolid() {
            return solidMoles > EPS;
        }

        public double upperLiquidMoles() {
            return twoLiquidPhases ? (upperIsOrganic ? organicMoles : aqueousMoles) : liquidMoles;
        }

        public double lowerLiquidMoles() {
            return twoLiquidPhases ? (upperIsOrganic ? aqueousMoles : organicMoles) : liquidMoles;
        }

        public int upperLiquidColorRgb() {
            return upperIsOrganic ? organicColorRgb : aqueousColorRgb;
        }

        public int lowerLiquidColorRgb() {
            return upperIsOrganic ? aqueousColorRgb : organicColorRgb;
        }

        public double solidMolesOf(String smiles) {
            return solidMap.getOrDefault(smiles, 0.0);
        }

        public double gasMolesOf(String smiles) {
            return gasMap.getOrDefault(smiles, 0.0);
        }

        public double liquidMolesOf(String smiles) {
            return aqueousMap.getOrDefault(smiles, 0.0) + organicMap.getOrDefault(smiles, 0.0);
        }

        public String phaseSummaryBadgeZh() {
            boolean g = gasMoles > 0.01;
            boolean l = liquidMoles > 0.01;
            boolean s = solidMoles > 0.01;
            if (!g && !l && !s) return "空";
            if (g && !l && !s) return "纯气相";
            if (!g && !l && s) return "纯固相";
            if (!g && l && !s) return twoLiquidPhases ? "双液相" : "均相液";
            if (g && l && !s) return twoLiquidPhases ? "气+双液" : "气+液";
            if (!g && l && s) return twoLiquidPhases ? "固+双液" : "固+液";
            if (g && !l && s) return "气+固";
            return twoLiquidPhases ? "四相" : "三相";
        }
    }

    public record ReactionPhaseKinetics(
            double multiplier,
            @Nullable String statusHintZh,
            ReactionMedium medium
    ) {}

    /** 判断某组分在当前温度与水量条件下是否属于气态候选（常温液态可凝溶剂保持液相主体，由饱和蒸气压贡献压力，避免压力-沸点震荡） */
    public static boolean isGasUnderCondition(String smiles, double tempK, double pressurePa, double rawWaterMol) {
        if (smiles == null || smiles.isBlank()) return false;
        if (SolubilityHelper.PERMANENT_GASES.contains(smiles)) return true;
        // 常温本身为液态的强酸/过氧化氢/肼/羟胺不进顶空气体
        if (SolubilityHelper.LIQUID_ACID_OR_BASE_MEDIA.contains(smiles) || "NN".equals(smiles) || "NO".equals(smiles)) {
            return false;
        }
        if (SolubilityHelper.AQUEOUS_GAS_SOLUTES.contains(smiles)) {
            if (rawWaterMol > 0.02) {
                return true; // 含水时走高水合亨利分配，绝大多数稳定留在水相
            }
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
            if (infoOpt.isEmpty()) return true;
            double normalBp = infoOpt.get().boilingPointK();
            return normalBp < 288.15 && tempK > normalBp - 2.0;
        }
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
        if (infoOpt.isEmpty()) return false;
        CompoundInfo info = infoOpt.get();
        if (info.isIonicSalt()) return false;
        if (SolubilityHelper.isIntrinsicallySolid(smiles, tempK)) return false;
        // 仅常压沸点 < 15°C (288.15 K) 的气体在超过其沸点时进入顶空自由气体相；
        // 常温液态溶剂（乙醚 34.6°C、DCM、乙醇、水等）在密闭容器中保持液相主体，由 liquidVaporPressurePa 贡献平滑饱和蒸气压
        double normalBp = info.boilingPointK();
        return normalBp > 0.0 && normalBp < 288.15 && tempK > normalBp - 2.0;
    }

    /** 核心四相解算器 */
    public static PhaseSnapshot resolve(
            Mixture mix,
            @Nullable Map<String, Double> speciesDissolution,
            double vesselVolumeL
    ) {
        double safeVolL = Math.max(0.05, vesselVolumeL);
        if (mix == null || mix.isEmpty()) {
            return PhaseSnapshot.empty(
                    mix != null ? mix.getTemperatureK() : Mixture.ROOM_TEMP_K,
                    mix != null ? mix.getPressurePa() : ATM_PA,
                    safeVolL
            );
        }

        double tempK = mix.getTemperatureK();
        double pressurePa = mix.getPressurePa();
        double rawWaterMol = mix.getMoles(Mixture.WATER_SMILES);

        Map<String, Double> gasMap = new LinkedHashMap<>();
        Map<String, Double> aqMap = new LinkedHashMap<>();
        Map<String, Double> orgMap = new LinkedHashMap<>();
        Map<String, Double> solidMap = new LinkedHashMap<>();
        Map<String, Double> pendingGases = new LinkedHashMap<>();

        // Step 1: 计算液态溶剂桶，判断单液相 vs 液-液双相（与分液漏斗严格一致）
        double[] buckets = SolubilityHelper.measureSolventBucketsForPhase(mix, tempK);
        double liquidSolventMoles = buckets[0] + buckets[1] + buckets[2] + buckets[3];

        boolean waterIsLiquid = rawWaterMol >= 0.02 && !SolubilityHelper.isIntrinsicallySolid(Mixture.WATER_SMILES, tempK);
        double immiscibleOrgMol = 0.0;
        double miscibleOrgMol = 0.0;
        double saltMol = 0.0;
        double saltingOutOrgMol = 0.0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String s = e.getKey();
            double m = e.getValue();
            if (m <= EPS || Mixture.WATER_SMILES.equals(s)) continue;
            if (isGasUnderCondition(s, tempK, pressurePa, rawWaterMol)) continue;
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(s);
            if (infoOpt.map(CompoundInfo::isIonicSalt).orElse(s.contains(".") && (s.contains("+") || s.contains("-")))) {
                saltMol += m;
                continue;
            }
            if (SolubilityHelper.isIntrinsicallySolid(s, tempK)) continue;
            if (WATER_MISCIBLE_SOLVENTS.contains(s)) {
                miscibleOrgMol += m;
                if (SALTING_OUT_SOLVENTS.contains(s)) saltingOutOrgMol += m;
                continue;
            }
            if (SALTING_OUT_SOLVENTS.contains(s)) {
                saltingOutOrgMol += m;
            }
            double logP = infoOpt.map(CompoundInfo::logP).orElse(0.0);
            if (logP >= 0.85 || WATER_IMMISCIBLE_ORGANIC_SOLVENTS.contains(s)) {
                immiscibleOrgMol += m;
            }
        }
        boolean saltedOut = waterIsLiquid && saltMol >= rawWaterMol * 0.35 && saltingOutOrgMol >= 0.05;
        boolean twoLiquidPhases = waterIsLiquid
                && (immiscibleOrgMol >= 0.02 || saltedOut)
                && miscibleOrgMol <= 2.5 * (rawWaterMol + immiscibleOrgMol + (saltedOut ? saltingOutOrgMol : 0.0));

        // 预计算液-液两相体积比与酸碱当量
        double phaseVolumeRatio = 1.0;
        double aqStrongBase = 0.0, aqWeakBase = 0.0, aqAcid = 0.0;
        if (twoLiquidPhases) {
            double volOrg = 0.0, volAq = 0.0;
            for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
                String s = e.getKey();
                double m = e.getValue();
                if (m <= EPS) continue;
                Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(s);
                double mw = info.map(CompoundInfo::molarMass).orElse(60.0);
                double rawD = info.map(CompoundInfo::density).orElse(1.0);
                double den = rawD >= 0.45 ? rawD : 0.85;
                double v = (m * mw) / den;
                if (Mixture.WATER_SMILES.equals(s)
                        || info.map(CompoundInfo::isIonicSalt).orElse(s.contains(".") && (s.contains("+") || s.contains("-")))) {
                    volAq += v;
                } else if (!WATER_MISCIBLE_SOLVENTS.contains(s) || (saltedOut && SALTING_OUT_SOLVENTS.contains(s))) {
                    double logP = info.map(CompoundInfo::logP).orElse(0.0);
                    if (logP >= 0.85 || WATER_IMMISCIBLE_ORGANIC_SOLVENTS.contains(s)
                            || (saltedOut && SALTING_OUT_SOLVENTS.contains(s))) {
                        volOrg += v;
                    }
                }
            }
            phaseVolumeRatio = (volAq > 1e-4) ? Math.max(0.05, Math.min(20.0, volOrg / volAq)) : 1.0;
            AcidCatalysisRules.AcidBaseBalance bal = AcidCatalysisRules.computeAcidBaseBalance(mix);
            aqStrongBase = bal.netAcidEquiv() < 0 ? Math.min(bal.strongBaseEquiv(), -bal.netAcidEquiv()) : 0.0;
            aqWeakBase = bal.netAcidEquiv() < 0 ? Math.max(0.0, -bal.netAcidEquiv() - aqStrongBase) : 0.0;
            aqAcid = bal.netAcidEquiv() > 0 ? bal.netAcidEquiv() : 0.0;
        }

        // Step 2: 分配凝聚相（固相与单/双液相），气态候选暂存等待亨利定律分配
        double aqLiquidTotal = 0.0;
        double orgLiquidTotal = 0.0;
        Set<String> intrinsicSolids = new HashSet<>();
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String s = e.getKey();
            double mol = e.getValue();
            if (mol <= EPS) continue;

            if (isGasUnderCondition(s, tempK, pressurePa, rawWaterMol)) {
                pendingGases.put(s, mol);
                continue;
            }

            if (SolubilityHelper.isIntrinsicallySolid(s, tempK)) {
                intrinsicSolids.add(s);
                if (liquidSolventMoles <= 0.01) {
                    solidMap.put(s, mol);
                    continue;
                }
                double maxCap = SolubilityHelper.maxThermodynamicDissolvedMoles(s, buckets, tempK);
                if (maxCap <= 0.002) {
                    solidMap.put(s, mol);
                    continue;
                }
                double rawProg = speciesDissolution != null ? speciesDissolution.getOrDefault(s, 1.0) : 1.0;
                double effProg = Math.max(0.15, Math.min(1.0, rawProg));
                double dissolved = Math.min(mol, maxCap) * effProg;
                double solidRem = Math.max(0.0, mol - dissolved);
                if (solidRem <= 0.002) {
                    dissolved = mol;
                    solidRem = 0.0;
                }
                if (solidRem > EPS) solidMap.put(s, solidRem);
                if (dissolved > EPS) {
                    double[] split = splitLiquidSpecies(s, dissolved, twoLiquidPhases, rawWaterMol,
                            phaseVolumeRatio, aqStrongBase, aqWeakBase, aqAcid);
                    if (split[0] > EPS) {
                        aqMap.merge(s, split[0], Double::sum);
                        aqLiquidTotal += split[0];
                    }
                    if (split[1] > EPS) {
                        orgMap.merge(s, split[1], Double::sum);
                        orgLiquidTotal += split[1];
                    }
                }
            } else {
                double[] split = splitLiquidSpecies(s, mol, twoLiquidPhases, rawWaterMol,
                        phaseVolumeRatio, aqStrongBase, aqWeakBase, aqAcid);
                if (split[0] > EPS) {
                    aqMap.merge(s, split[0], Double::sum);
                    aqLiquidTotal += split[0];
                }
                if (split[1] > EPS) {
                    orgMap.merge(s, split[1], Double::sum);
                    orgLiquidTotal += split[1];
                }
            }
        }

        // Step 3: 亨利定律气-液分配
        double totalLiquidBeforeGas = aqLiquidTotal + orgLiquidTotal;
        for (Map.Entry<String, Double> e : pendingGases.entrySet()) {
            String s = e.getKey();
            double mol = e.getValue();
            if (totalLiquidBeforeGas <= 0.01) {
                gasMap.put(s, mol);
                continue;
            }
            double pScale = Math.max(0.1, pressurePa / ATM_PA);
            double aqCap;
            double orgCap;
            if (SolubilityHelper.AQUEOUS_GAS_SOLUTES.contains(s)) {
                double aqPScale = Math.max(1.0, pScale);
                aqCap = 1.80 * aqLiquidTotal * aqPScale * tempFactor(tempK, 1200.0);
                orgCap = 0.20 * orgLiquidTotal * aqPScale * tempFactor(tempK, 800.0);
            } else if (MODERATELY_SOLUBLE_GASES.contains(s)) {
                aqCap = 0.08 * aqLiquidTotal * pScale * tempFactor(tempK, 1500.0);
                orgCap = 0.18 * orgLiquidTotal * pScale * tempFactor(tempK, 1200.0);
            } else {
                aqCap = 0.018 * aqLiquidTotal * pScale * tempFactor(tempK, 800.0);
                orgCap = 0.032 * orgLiquidTotal * pScale * tempFactor(tempK, 800.0);
            }
            double totalCap = aqCap + orgCap;
            double dissolvedGas = Math.min(mol, totalCap);
            if (dissolvedGas > EPS && totalCap > EPS) {
                double toAq = dissolvedGas * (aqCap / totalCap);
                double toOrg = dissolvedGas - toAq;
                if (toAq > EPS) {
                    aqMap.merge(s, toAq, Double::sum);
                    aqLiquidTotal += toAq;
                }
                if (toOrg > EPS) {
                    orgMap.merge(s, toOrg, Double::sum);
                    orgLiquidTotal += toOrg;
                }
            }
            double freeGas = Math.max(0.0, mol - dissolvedGas);
            if (freeGas > EPS) {
                gasMap.put(s, freeGas);
            }
        }

        // 若某一边液相在分配后为空，回退为单液相避免假分层
        if (twoLiquidPhases && (aqLiquidTotal <= 0.005 || orgLiquidTotal <= 0.005)) {
            twoLiquidPhases = false;
        }

        // Step 4: 汇总各物种分布与主相标签
        double gasMoles = sumMap(gasMap);
        double aqMoles = sumMap(aqMap);
        double orgMoles = sumMap(orgMap);
        double liquidMoles = aqMoles + orgMoles;
        double solidMoles = sumMap(solidMap);

        Map<String, SpeciesPhaseDistribution> distMap = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String s = e.getKey();
            double tot = e.getValue();
            if (tot <= EPS) continue;
            double g = gasMap.getOrDefault(s, 0.0);
            double a = aqMap.getOrDefault(s, 0.0);
            double o = orgMap.getOrDefault(s, 0.0);
            double sol = solidMap.getOrDefault(s, 0.0);
            boolean wasSolid = intrinsicSolids.contains(s);
            PrimaryPhase pp = determinePrimaryPhase(g, a, o, sol, wasSolid, twoLiquidPhases);
            distMap.put(s, new SpeciesPhaseDistribution(s, tot, g, a, o, sol, pp, wasSolid, twoLiquidPhases));
        }

        // Step 5: 液相密度、颜色与饱和蒸气压
        double aqDensity = aqMoles > EPS ? computePhaseDensity(aqMap) : 1.0;
        double orgDensity = orgMoles > EPS ? computePhaseDensity(orgMap) : 0.85;
        boolean upperIsOrganic = orgDensity <= aqDensity;
        double upperDensity = upperIsOrganic ? orgDensity : aqDensity;
        double lowerDensity = upperIsOrganic ? aqDensity : orgDensity;

        int gasColor = gasMoles > EPS ? computePhaseColor(gasMap, 0xDDEEFF) : 0xDDEEFF;
        int aqColor = aqMoles > EPS ? computePhaseColor(aqMap, 0xD8F2FF) : 0xD8F2FF;
        int orgColor = orgMoles > EPS ? computePhaseColor(orgMap, 0xFFE6B0) : 0xFFE6B0;
        int solidColor = solidMoles > EPS ? computePhaseColor(solidMap, 0xEAECEF) : 0xEAECEF;

        double liqVapP = computeTotalLiquidVaporPressurePa(aqMap, orgMap, twoLiquidPhases, tempK);
        double condVolL = computeCondensedVolumeLiters(aqMap, orgMap, solidMap, safeVolL);
        double headVolL = Math.max(safeVolL * 0.30, safeVolL - condVolL);

        return new PhaseSnapshot(
                Collections.unmodifiableMap(distMap),
                Collections.unmodifiableMap(gasMap),
                Collections.unmodifiableMap(aqMap),
                Collections.unmodifiableMap(orgMap),
                Collections.unmodifiableMap(solidMap),
                gasMoles, aqMoles, orgMoles, liquidMoles, solidMoles,
                twoLiquidPhases, upperIsOrganic, upperDensity, lowerDensity,
                gasColor, aqColor, orgColor, solidColor,
                liqVapP, condVolL, headVolL, tempK, pressurePa
        );
    }

    /** 密闭容器真实总气压：背景气热胀 + 顶空理想气体分压 + 液相超室温净饱和蒸气压 */
    public static double computeSealedPressurePa(
            PhaseSnapshot snap,
            double tempK,
            double basePressurePa,
            double refTempK,
            double vesselVolumeL
    ) {
        double safeT = Math.max(77.0, tempK);
        double safeRefT = Math.max(150.0, refTempK);
        double headVolL = snap != null ? snap.headspaceVolumeL() : Math.max(0.05, vesselVolumeL);
        double headVolM3 = Math.max(1e-5, headVolL * 0.001);

        double pBg = Math.max(100.0, basePressurePa) * (safeT / safeRefT);
        double pGas = (snap != null && snap.gasMoles() > EPS)
                ? (snap.gasMoles() * GAS_CONSTANT_R * safeT / headVolM3)
                : 0.0;
        double pVap = (snap != null && snap.liquidMoles() > 0.01)
                ? Math.max(0.0, snap.liquidVaporPressurePa() - 5000.0)
                : 0.0;
        return Math.max(100.0, pBg + pGas + pVap);
    }

    /** 估算敞口容器常压通气时的合理吸收上限（真实常压亨利溶解容量 + 少量鼓泡气膜缓冲） */
    public static double estimateOpenVesselGasCap(String smiles, @Nullable PhaseSnapshot snap) {
        if (snap == null || !snap.hasLiquid()) {
            return 0.25;
        }
        double aq = snap.aqueousMoles();
        double org = snap.organicMoles();
        if (SolubilityHelper.AQUEOUS_GAS_SOLUTES.contains(smiles)) {
            return Math.min(4.0, 1.80 * aq + 0.20 * org + 0.15);
        }
        if (MODERATELY_SOLUBLE_GASES.contains(smiles)) {
            return Math.min(1.5, 0.08 * aq + 0.18 * org + 0.15);
        }
        return Math.min(0.60, 0.018 * aq + 0.032 * org + 0.15);
    }

    /** 计算产生指定压差 ΔP 所需的顶空气体摩尔数 */
    public static double molesForDeltaPressurePa(double deltaPa, double tempK, double headspaceVolumeL) {
        if (deltaPa <= 0.0) return 0.0;
        double headVolM3 = Math.max(1e-5, headspaceVolumeL * 0.001);
        return (deltaPa * headVolM3) / (GAS_CONSTANT_R * Math.max(77.0, tempK));
    }

    /** 非互溶双液相真实泡点：二分求解 P_aq(T) + P_org(T) = P_total */
    public static double computeHeterogeneousBubblePointK(PhaseSnapshot snap, double pressurePa) {
        if (snap == null || !snap.hasLiquid()) return 1500.0;
        double pTarget = Math.max(100.0, pressurePa);
        double lo = 120.0;
        double hi = 1200.0;
        for (int i = 0; i < 24 && (hi - lo) > 0.02; i++) {
            double mid = 0.5 * (lo + hi);
            double pTot = computeTotalLiquidVaporPressurePa(snap.aqueousMap(), snap.organicMap(), snap.twoLiquidPhases(), mid);
            if (pTot < pTarget) lo = mid;
            else hi = mid;
        }
        return 0.5 * (lo + hi);
    }

    /** 非互溶双液相蒸馏蒸气分配：按 P_aq(T) : P_org(T) 划分预算，再在各相内按 Fenske 分馏 */
    public static Map<String, Double> computeHeterogeneousVapor(
            PhaseSnapshot snap,
            double tempK,
            double pressurePa,
            double budget,
            double selectivity
    ) {
        if (snap == null || budget <= 0.0) return Map.of();
        double pAq = computeSingleLiquidPhaseVaporPressurePa(snap.aqueousMap(), tempK);
        double pOrg = computeSingleLiquidPhaseVaporPressurePa(snap.organicMap(), tempK);
        double pSum = pAq + pOrg;
        if (pSum <= 1.0) return Map.of();

        Map<String, Double> out = new LinkedHashMap<>();
        double aqBudget = budget * (pAq / pSum);
        double orgBudget = budget * (pOrg / pSum);

        if (aqBudget > EPS) {
            List<FlaskProcesses.Liquid> aqLiq = buildPhaseLiquids(snap.aqueousMap(), pressurePa, tempK);
            FlaskProcesses.vapor(aqLiq, tempK, aqBudget, selectivity)
                    .forEach((s, m) -> out.merge(s, m, Double::sum));
        }
        if (orgBudget > EPS) {
            List<FlaskProcesses.Liquid> orgLiq = buildPhaseLiquids(snap.organicMap(), pressurePa, tempK);
            FlaskProcesses.vapor(orgLiq, tempK, orgBudget, selectivity)
                    .forEach((s, m) -> out.merge(s, m, Double::sum));
        }
        return out;
    }

    /** 多相反应接触与传质速率倍率评估（保留表面固相慢反应） */
    public static ReactionPhaseKinetics evaluateReactionPhaseKinetics(
            ReactionRecord rxn,
            PhaseSnapshot snap,
            boolean stirring,
            int rpm,
            StirBarShape bar,
            Mixture mix
    ) {
        if (snap == null || rxn == null || rxn.reactants().isEmpty()) {
            return new ReactionPhaseKinetics(1.0, null, ReactionMedium.HOMOGENEOUS_LIQUID);
        }
        double rpmNorm = stirring ? Math.max(0.25, Math.min(1.0, Math.max(300, rpm) / 1000.0)) : 0.0;
        double pAtm = Math.max(0.1, snap.pressurePa() / ATM_PA);

        boolean anySolidReactant = false;
        boolean anyGasReactant = false;
        boolean anyAqDominant = false;
        boolean anyOrgDominant = false;
        double minDissolvedRatio = 1.0;
        double minGasDissolvedFactor = 1.0;

        for (String s : rxn.reactants().keySet()) {
            SpeciesPhaseDistribution dist = snap.species().get(s);
            if (dist == null || dist.totalMoles() <= EPS) continue;
            double solRatio = dist.solidMoles() / dist.totalMoles();
            double gasRatio = dist.gasMoles() / dist.totalMoles();
            double aqRatio = dist.aqueousMoles() / dist.totalMoles();
            double orgRatio = dist.organicMoles() / dist.totalMoles();
            if (solRatio > 0.50) {
                anySolidReactant = true;
                minDissolvedRatio = Math.min(minDissolvedRatio, 1.0 - solRatio);
            }
            if (gasRatio > 0.35) {
                anyGasReactant = true;
                double dissolvedGas = dist.liquidMoles();
                double df = dissolvedGas / (0.04 + dissolvedGas);
                minGasDissolvedFactor = Math.min(minGasDissolvedFactor, df);
            }
            if (aqRatio > 0.75) anyAqDominant = true;
            if (orgRatio > 0.75) anyOrgDominant = true;
        }

        // 无液相体系：纯气相 / 气-固反应 / 表面固相慢反应
        if (!snap.hasLiquid()) {
            if (anyGasReactant && !anySolidReactant) {
                double mult = Math.max(0.45, Math.min(1.35, 0.45 + 0.25 * Math.log(1.0 + pAtm)));
                return new ReactionPhaseKinetics(mult, null, ReactionMedium.PURE_GAS);
            }
            if (anyGasReactant && anySolidReactant) {
                double mult = stirring ? 0.45 : 0.25;
                return new ReactionPhaseKinetics(mult, "气-固表面反应", ReactionMedium.GAS_SOLID);
            }
            // 保留干燥未熔固相表面慢反应：静止 0.03，搅拌翻动 0.06
            double mult = stirring ? 0.06 : 0.03;
            return new ReactionPhaseKinetics(mult, "固相表面慢反应(加溶剂或升温熔融加速)", ReactionMedium.SURFACE_SOLID);
        }

        // 有液相体系：按最限制传质的特征判别
        if (anySolidReactant) {
            double base = Math.max(minDissolvedRatio, stirring ? (0.45 + 0.25 * rpmNorm) : 0.20);
            base = Math.min(1.0, base);
            String hint = base < 0.5 ? "固-液非均相(搅拌/升温助溶加速)" : null;
            return new ReactionPhaseKinetics(base, hint, ReactionMedium.SOLID_LIQUID);
        }

        if (snap.twoLiquidPhases() && anyAqDominant && anyOrgDominant) {
            boolean hasPtc = hasPhaseTransferCatalyst(mix);
            double mult = hasPtc
                    ? (stirring ? 0.90 : 0.65)
                    : (stirring ? Math.min(0.90, 0.50 + 0.35 * rpmNorm) : 0.14);
            String hint = (!hasPtc && mult < 0.65)
                    ? "液-液两相界面反应(强搅拌/加相转移催化剂加速)"
                    : null;
            return new ReactionPhaseKinetics(mult, hint, ReactionMedium.LIQUID_LIQUID);
        }

        if (anyGasReactant) {
            double mult = (0.25 + 0.75 * minGasDissolvedFactor) * (stirring ? (0.95 + 0.35 * rpmNorm) : 0.55);
            mult = Math.max(0.15, Math.min(1.30, mult));
            String hint = (mult < 0.55) ? "气-液传质受限(加压/搅拌加速)" : null;
            return new ReactionPhaseKinetics(mult, hint, ReactionMedium.GAS_LIQUID);
        }

        return new ReactionPhaseKinetics(1.0, null, ReactionMedium.HOMOGENEOUS_LIQUID);
    }

    private static boolean hasPhaseTransferCatalyst(@Nullable Mixture mix) {
        if (mix == null) return false;
        for (String cat : mix.getCatalystsView()) {
            String u = cat.toUpperCase(Locale.ROOT);
            if (u.contains("PTC") || u.contains("TBAB") || u.contains("TEBA") || u.contains("TBA")
                    || u.contains("ALIQUAT") || u.contains("相转移") || u.contains("CROWN")) {
                return true;
            }
        }
        for (String s : mix.getPresentSpecies()) {
            if ((s.contains("[N+]") || s.contains("[P+]")) && s.length() >= 14) {
                return true;
            }
        }
        return false;
    }

    private static double[] splitLiquidSpecies(
            String smiles,
            double mol,
            boolean twoLiquidPhases,
            double rawWaterMol,
            double phaseVolumeRatio,
            double aqStrongBase,
            double aqWeakBase,
            double aqAcid
    ) {
        if (!twoLiquidPhases) {
            if (rawWaterMol >= 0.02) {
                return new double[]{mol, 0.0};
            }
            return new double[]{0.0, mol};
        }
        Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(smiles);
        double logP = info.map(CompoundInfo::logP).orElse(0.0);
        Double pKa = info.map(CompoundInfo::pKa).orElse(null);
        double orgFrac = ChemPhysics.organicPhaseFraction(
                smiles, logP, pKa, phaseVolumeRatio, aqStrongBase, aqWeakBase, aqAcid);
        double orgMol = mol * orgFrac;
        double aqMol = mol - orgMol;
        return new double[]{aqMol, orgMol};
    }

    private static PrimaryPhase determinePrimaryPhase(
            double gas, double aq, double org, double solid, boolean wasSolid, boolean twoLiquidPhases
    ) {
        double liq = aq + org;
        if (gas >= liq && gas >= solid && gas > EPS) return PrimaryPhase.GAS;
        if (solid >= liq && solid > EPS) return PrimaryPhase.SOLID;
        if (wasSolid && liq > solid) return PrimaryPhase.DISSOLVED;
        if (twoLiquidPhases) {
            return org >= aq ? PrimaryPhase.ORGANIC : PrimaryPhase.AQUEOUS;
        }
        return PrimaryPhase.LIQUID;
    }

    private static double tempFactor(double tempK, double coeff) {
        double val = Math.exp(coeff * (1.0 / Math.max(150.0, tempK) - 1.0 / 298.15));
        return Math.max(0.12, Math.min(3.5, val));
    }

    private static double sumMap(Map<String, Double> map) {
        double sum = 0.0;
        for (double v : map.values()) sum += v;
        return sum;
    }

    private static double computePhaseDensity(Map<String, Double> map) {
        double totalMass = 0.0;
        double totalVol = 0.0;
        for (Map.Entry<String, Double> e : map.entrySet()) {
            double mol = e.getValue();
            if (mol <= EPS) continue;
            Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(e.getKey());
            double mw = info.map(CompoundInfo::molarMass).orElse(60.0);
            double rawD = info.map(CompoundInfo::density).orElse(1.0);
            double effD = rawD >= 0.45 ? rawD : 0.85;
            double mass = mol * mw;
            totalMass += mass;
            totalVol += mass / effD;
        }
        return totalVol > 1e-9 ? (totalMass / totalVol) : 1.0;
    }

    private static int computePhaseColor(Map<String, Double> map, int fallbackRgb) {
        double total = 0.0, r = 0.0, g = 0.0, b = 0.0;
        for (Map.Entry<String, Double> e : map.entrySet()) {
            double w = e.getValue();
            if (w <= EPS) continue;
            int rgb = ChemDatabase.getInstance().getCompound(e.getKey())
                    .map(CompoundInfo::colorRgb)
                    .orElse(fallbackRgb);
            r += ((rgb >> 16) & 0xFF) * w;
            g += ((rgb >> 8) & 0xFF) * w;
            b += (rgb & 0xFF) * w;
            total += w;
        }
        if (total <= EPS) return fallbackRgb;
        int ir = Math.min(255, (int) Math.round(r / total));
        int ig = Math.min(255, (int) Math.round(g / total));
        int ib = Math.min(255, (int) Math.round(b / total));
        return (ir << 16) | (ig << 8) | ib;
    }

    private static double computeTotalLiquidVaporPressurePa(
            Map<String, Double> aqMap,
            Map<String, Double> orgMap,
            boolean twoLiquidPhases,
            double tempK
    ) {
        if (twoLiquidPhases) {
            return computeSingleLiquidPhaseVaporPressurePa(aqMap, tempK)
                    + computeSingleLiquidPhaseVaporPressurePa(orgMap, tempK);
        }
        if (!aqMap.isEmpty() && orgMap.isEmpty()) {
            return computeSingleLiquidPhaseVaporPressurePa(aqMap, tempK);
        }
        if (!orgMap.isEmpty() && aqMap.isEmpty()) {
            return computeSingleLiquidPhaseVaporPressurePa(orgMap, tempK);
        }
        Map<String, Double> merged = new LinkedHashMap<>(aqMap);
        orgMap.forEach((k, v) -> merged.merge(k, v, Double::sum));
        return computeSingleLiquidPhaseVaporPressurePa(merged, tempK);
    }

    private static double computeSingleLiquidPhaseVaporPressurePa(Map<String, Double> phaseMap, double tempK) {
        if (phaseMap == null || phaseMap.isEmpty()) return 0.0;
        double totalMol = sumMap(phaseMap);
        if (totalMol <= EPS) return 0.0;
        double safeT = Math.max(120.0, tempK);
        boolean hasWater = phaseMap.getOrDefault(Mixture.WATER_SMILES, 0.0) > 0.02;
        double pSum = 0.0;
        for (Map.Entry<String, Double> e : phaseMap.entrySet()) {
            String s = e.getKey();
            double mol = e.getValue();
            if (mol <= EPS) continue;
            if (SolubilityHelper.PERMANENT_GASES.contains(s)) continue;
            // 水合酸碱/醛溶质（HCl/HBr/HI/NH3/CH2O/甲胺等）在水中离解或强氢键水合，严禁用纯气体低温沸点算拉乌尔蒸气压
            if (hasWater && SolubilityHelper.AQUEOUS_GAS_SOLUTES.contains(s) && !"NN".equals(s) && !"NO".equals(s)) {
                continue;
            }
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(s);
            if (infoOpt.isEmpty()) continue;
            CompoundInfo info = infoOpt.get();
            if (info.isIonicSalt()) continue;
            if (info.meltingPointK() > safeT + 20.0) continue;
            double bp = info.boilingPointK();
            if (bp <= 10.0 || !Double.isFinite(bp)) continue;
            double x = mol / totalMol;
            double relP = Math.exp(Math.max(-30.0, Math.min(8.0, 10.6 * (1.0 - bp / safeT))));
            pSum += x * ATM_PA * relP;
        }
        return pSum;
    }

    private static double computeCondensedVolumeLiters(
            Map<String, Double> aqMap,
            Map<String, Double> orgMap,
            Map<String, Double> solidMap,
            double vesselVolumeL
    ) {
        double volMl = 0.0;
        volMl += phaseVolumeMl(aqMap);
        volMl += phaseVolumeMl(orgMap);
        volMl += phaseVolumeMl(solidMap);
        return Math.min(vesselVolumeL * 0.70, volMl * 0.001);
    }

    private static double phaseVolumeMl(Map<String, Double> map) {
        double ml = 0.0;
        for (Map.Entry<String, Double> e : map.entrySet()) {
            double mol = e.getValue();
            if (mol <= EPS) continue;
            Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(e.getKey());
            double mw = info.map(CompoundInfo::molarMass).orElse(60.0);
            double rawD = info.map(CompoundInfo::density).orElse(1.0);
            double effD = rawD >= 0.45 ? rawD : 0.85;
            ml += (mol * mw) / effD;
        }
        return ml;
    }

    private static List<FlaskProcesses.Liquid> buildPhaseLiquids(
            Map<String, Double> phaseMap,
            double pressurePa,
            double tempK
    ) {
        List<FlaskProcesses.Liquid> list = new ArrayList<>();
        boolean hasWater = phaseMap.getOrDefault(Mixture.WATER_SMILES, 0.0) > 0.02;
        for (Map.Entry<String, Double> e : phaseMap.entrySet()) {
            String s = e.getKey();
            double mol = e.getValue();
            if (mol <= EPS) continue;
            if (SolubilityHelper.PERMANENT_GASES.contains(s)) continue;
            if (hasWater && SolubilityHelper.AQUEOUS_GAS_SOLUTES.contains(s) && !"NN".equals(s) && !"NO".equals(s)) {
                continue;
            }
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(s);
            if (infoOpt.isEmpty()) continue;
            CompoundInfo info = infoOpt.get();
            if (info.isIonicSalt()) continue;
            if (info.meltingPointK() > tempK + 20.0) continue;
            double effBp = ChemPhysics.effectiveBoilingPointK(info.boilingPointK(), pressurePa);
            if (effBp > 0.0 && Double.isFinite(effBp)) {
                list.add(new FlaskProcesses.Liquid(s, mol, effBp));
            }
        }
        return list;
    }
}
