package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 物理有机化学动力学与统一四相可逆化学平衡引擎：
 * 1. 基于真实范特霍夫温度关系与规范化正向热力学描述符（EquilibriumThermo），
 *    确保任意正逆反应对（含数据库显式逆对与 synthetic_reverse 合成逆通道）在任意温度与压力下
 *    严格满足 K_fwd(T) * K_rev(T) == 1 与 logQ(fwd) + logQ(rev) == 0，杜绝平衡死区与正逆乒乓。
 * 2. 严格区分敞口与密闭容器中的气相活度：
 *    - 敞口容器：逸出气体分压极低，推动脱水/产气反应趋近完全；
 *    - 密闭容器/高压反应釜：顶空气体按真实分压活度 a_g = P_i / P° 计入 Q_p，
 *      自动抑制产气反应、并按精确 Δν_g 驱动耗气反应（极端不可逆脱氮 N2/碱金属放氢除外）。
 * 3. 四相统一活度商 Q：
 *    - 双液相分液拉动：按反应物种所属主反应相（油/水）计算活度，体现相分离驱动；
 *    - 固相区隔：难溶离子盐沉淀按低饱和活度对称驱动（如 Finkelstein 析出 NaCl↓）；
 *      悬浮有机/非离子固相反应物不再被压低到 1e-4，杜绝 1%~2% 假平衡。
 * 4. 废除与真实含水试剂冲突的水比硬门槛（如浓盐酸 Lucas 氯代），统一由真实 Q/K_eq 连续裁决。
 */
public final class ReactionEquilibrium {

    public enum Status {
        /** 可以向前推进 */
        CAN_PROCEED,
        /** 已达到热力学化学平衡，保持稳定待机（不再触发逆反应或 L2 推演） */
        AT_EQUILIBRIUM,
        /** 当前介质/气压条件不满足该通道 */
        BLOCKED_BY_CONDITION
    }

    public record Evaluation(
            Status status,
            boolean reversible,
            double equilibriumK,
            double quotientQ,
            double driveFactor,
            double maxSafeStep,
            @Nullable String hintZh
    ) {
        public static Evaluation irreversible() {
            return new Evaluation(Status.CAN_PROCEED, false, Double.POSITIVE_INFINITY, 0.0, 1.0, Double.POSITIVE_INFINITY, null);
        }

        public static Evaluation blocked(String hint) {
            return new Evaluation(Status.BLOCKED_BY_CONDITION, true, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, hint);
        }

        public static Evaluation atEquilibrium(double k, double q, String hint) {
            return new Evaluation(Status.AT_EQUILIBRIUM, true, k, q, 0.0, 0.0, hint);
        }
    }

    /** 规范化热力学描述符（含参考温度锚点 refTempK，用于保证 K_fwd(T) * K_rev(T) == 1 且高放热合成在工作温度下不失真） */
    private record EquilibriumThermo(
            boolean reversible,
            double baseK,
            double deltaHKj,
            double refTempK,
            @Nullable String hintZh
    ) {
        static final EquilibriumThermo IRREVERSIBLE = new EquilibriumThermo(false, Double.POSITIVE_INFINITY, 0.0, REF_TEMP_K, null);

        EquilibriumThermo(boolean reversible, double baseK, double deltaHKj, @Nullable String hintZh) {
            this(reversible, baseK, deltaHKj, REF_TEMP_K, hintZh);
        }

        EquilibriumThermo invert(@Nullable String overrideHint) {
            if (!reversible) return IRREVERSIBLE;
            double invK = baseK > 0.0 ? (1.0 / baseK) : 1.0;
            return new EquilibriumThermo(true, invK, -deltaHKj, refTempK, overrideHint != null ? overrideHint : hintZh);
        }
    }

    private static final double GAS_CONSTANT_R = 8.314462618;
    private static final double REF_TEMP_K = 298.15;
    private static final double MAX_K_CLAMP = 1.0e5;
    private static final double MIN_K_CLAMP = 1.0e-5;
    private static final double MAX_VANT_HOFF_DH_KJ = 65.0;

    private static final java.util.regex.Pattern CARBON = java.util.regex.Pattern.compile("c|C(?!l|a|u|r|o|s|d|e)");
    private static final String WATER = "O";
    private static final String HCL = "Cl";

    private ReactionEquilibrium() {}

    /**
     * 评估某候选反应在当前烧瓶组分与装置配置下的热力学平衡状态（兼容旧 4 参调用，默认敞口、无四相快照）。
     */
    public static Evaluation evaluate(
            ReactionRecord rxn,
            Mixture mixture,
            CondenserType condenserType,
            boolean hasCoolingWater
    ) {
        return evaluate(rxn, mixture, condenserType, hasCoolingWater, null, false);
    }

    /** 支持四相活度快照的化学平衡评估（兼容旧 5 参调用，默认敞口）。 */
    public static Evaluation evaluate(
            ReactionRecord rxn,
            Mixture mixture,
            CondenserType condenserType,
            boolean hasCoolingWater,
            @Nullable ReactorPhaseModel.PhaseSnapshot snap
    ) {
        return evaluate(rxn, mixture, condenserType, hasCoolingWater, snap, false);
    }

    /** 完整四相 + 敞口/密闭气相平衡评估主入口。 */
    public static Evaluation evaluate(
            ReactionRecord rxn,
            Mixture mixture,
            CondenserType condenserType,
            boolean hasCoolingWater,
            @Nullable ReactorPhaseModel.PhaseSnapshot snap,
            boolean sealed
    ) {
        String name = rxn.name() == null ? "" : rxn.name();

        // 0. 高压反应前置气压校验（如芳环催化加氢、高压还原胺化、高压氨解/甲胺化、高压羰基化）
        double reqPressurePa = requiredMinPressurePa(rxn);
        if (reqPressurePa > Mixture.ATM_PRESSURE_PA * 1.1 && mixture.getPressurePa() < reqPressurePa * 0.95) {
            double reqMpa = reqPressurePa / 1_000_000.0;
            double curMpa = mixture.getPressurePa() / 1_000_000.0;
            return Evaluation.blocked(String.format("需加压反应 (≥%.2f MPa, 当前 %.2f MPa)，请用高压反应釜或密闭通气加压", reqMpa, curMpa));
        }

        // 0b. 卡宾自毁/失活通道守卫：存在烯烃/炔烃捕获剂时优先原位捕获；无大宗中性水相或强碱体系下禁止水解生成游离 HCl
        if ((name.contains("失活") || name.contains("二聚失活"))
                && (rxn.reactants().containsKey("Cl[C]Cl") || rxn.reactants().containsKey("Br[C]Br")
                    || rxn.reactants().containsKey("[CH2]") || rxn.reactants().containsKey("[CH]C(=O)OCC"))) {
            if (UnstableSpeciesHelper.hasCarbeneTrapInMixture(mixture)) {
                return Evaluation.blocked("体系含烯烃/炔烃等卡宾捕获剂，优先原位捕获");
            }
            if (rxn.reactants().containsKey(WATER) && rxn.products().containsKey("Cl")) {
                double waterMol = mixture.getMoles(WATER);
                boolean strongAlkali = mixture.getMoles("[Na+].[OH-]") > 0.01
                        || mixture.getMoles("[K+].[OH-]") > 0.01
                        || mixture.getMoles("[Li+].[OH-]") > 0.01;
                if (waterMol <= 0.05 || strongAlkali) {
                    return Evaluation.blocked("无大宗中性水相（强碱或无水体系不水解生成游离 HCl）");
                }
            }
        }

        // 统一热力学族解析（保证正逆反应对称且严格满足 K_fwd * K_rev == 1）
        EquilibriumThermo thermo = resolveEquilibriumThermo(rxn, sealed);
        if (!thermo.reversible()) {
            return Evaluation.irreversible();
        }
        return evaluateQuotientEquilibrium(
                rxn, mixture, thermo.baseK(), thermo.deltaHKj(), thermo.refTempK(),
                thermo.hintZh() != null ? thermo.hintZh() : "已达化学平衡(可过量投料/移出产物/调节温压右移)",
                snap, sealed
        );
    }

    /**
     * 规范化解析任意反应的热力学描述符。
     * 对 synthetic_reverse 合成逆反应，强制翻转回正向规范形态计算后再严格取倒数与相反 ΔH。
     */
    private static EquilibriumThermo resolveEquilibriumThermo(ReactionRecord rxn, boolean sealed) {
        if ("synthetic_reverse".equals(rxn.source())) {
            String fwdName = stripReversePrefix(rxn.name());
            ReactionRecord canonicalFwd = new ReactionRecord(
                    Math.abs(rxn.id()),
                    fwdName,
                    rxn.products(),
                    rxn.reactants(),
                    rxn.catalyst(),
                    rxn.waterSensitive(),
                    rxn.minTempK(),
                    rxn.maxTempK(),
                    rxn.baseRateMolPerSec(),
                    rxn.yieldRatio(),
                    -rxn.enthalpyKjMol(),
                    sealed && consumesGasReactant(rxn),
                    "builtin"
            );
            EquilibriumThermo fwdThermo = resolveForwardThermo(canonicalFwd, sealed);
            if (!fwdThermo.reversible()) {
                return EquilibriumThermo.IRREVERSIBLE;
            }
            return fwdThermo.invert(buildReverseHint(canonicalFwd, fwdThermo.hintZh()));
        }
        return resolveForwardThermo(rxn, sealed);
    }

    private static String stripReversePrefix(@Nullable String name) {
        if (name == null) return "";
        String s = name.trim();
        if (s.startsWith("[逆] ")) return s.substring(4).trim();
        if (s.startsWith("[逆]")) return s.substring(3).trim();
        return s;
    }

    private static String buildReverseHint(ReactionRecord canonicalFwd, @Nullable String fwdHint) {
        String n = canonicalFwd.name() == null ? "" : canonicalFwd.name();
        if (isFischerEsterification(canonicalFwd, n, canonicalFwd.catalyst() == null ? "" : canonicalFwd.catalyst())) {
            return "已达酯水解平衡(加过量水或改用 NaOH 不可逆皂化)";
        }
        if (isAcetalFormation(canonicalFwd, n)) {
            return "已达缩醛脱保护平衡(加更多水可推进脱保护)";
        }
        if (isThioacetalFormation(canonicalFwd, n)) {
            return "已达缩硫醛/缩硫酮脱保护平衡(加水可推进脱保护)";
        }
        if (n.contains("Diels-Alder")) {
            return "已达逆 Diels-Alder 平衡(升温或边反应边蒸出双烯推动裂解)";
        }
        if (n.contains("酯交换")) {
            return "已达逆酯交换平衡(加过量醇或蒸出低沸产物右移)";
        }
        if (n.contains("酸酐交换")) {
            return "已达逆酸酐交换平衡(加过量高级酸酐或蒸出挥发酸右移)";
        }
        if (n.contains("脱水") && canonicalFwd.products().containsKey(WATER)) {
            return "已达水合平衡(降温或加过量水推动水合)";
        }
        return "已达逆向化学平衡(可过量投料/移出产物/调节温压推动)";
    }

    /**
     * 核心反应族热力学表（优先于 isStronglyIrreversible 检查，杜绝焓变硬崖截断 Diels-Alder / 脱水 / 逆 D-A 等经典平衡）。
     */
    private static EquilibriumThermo resolveForwardThermo(ReactionRecord rxn, boolean sealed) {
        String name = rxn.name() == null ? "" : rxn.name();
        String cat = rxn.catalyst() == null ? "" : rxn.catalyst();

        // 1. 费歇尔酯化 ↔ 酯酸催化水解（K = 4.0 / 0.25，|ΔH|<8 确保 300 K 精确 K=4.0）
        if (isFischerEsterification(rxn, name, cat)) {
            return new EquilibriumThermo(true, 4.0, -4.0,
                    "已达酯化平衡(装分水器除水/蒸出酯/加过量醇右移)");
        }
        if (isAcidEsterHydrolysis(rxn, name, cat)) {
            return new EquilibriumThermo(true, 0.25, 4.0,
                    "已达酯水解平衡(加过量水或改用 NaOH 不可逆皂化)");
        }

        // 2. 缩醛/缩酮保护 ↔ 酸催化脱保护（K = 3.2 / 0.3125）
        if (isAcetalFormation(rxn, name)) {
            return new EquilibriumThermo(true, 3.2, -8.0,
                    "已达缩醛/缩酮平衡(装分水器除水或加过量乙二醇右移)");
        }
        if (isAcetalDeprotection(rxn, name)) {
            return new EquilibriumThermo(true, 1.0 / 3.2, 8.0,
                    "已达缩醛脱保护平衡(加更多水可推进脱保护)");
        }

        // 3. 缩硫醛/缩硫酮保护 ↔ 脱保护（K = 5.0 / 0.2）
        if (isThioacetalFormation(rxn, name)) {
            return new EquilibriumThermo(true, 5.0, -28.0,
                    "已达缩硫醛/缩硫酮平衡(除水或加过量二硫醇右移)");
        }
        if (isThioacetalDeprotection(rxn, name)) {
            return new EquilibriumThermo(true, 1.0 / 5.0, 28.0,
                    "已达缩硫醛/缩硫酮脱保护平衡(加水可推进脱保护)");
        }

        // 4. 烯烃酸催化水合 ↔ 醇酸催化分子内脱水（真实 ΔH = ±42 kJ/mol，实现低温水合/高温脱水自然反转）
        if (isAlkeneAcidHydration(rxn, name, cat)) {
            return new EquilibriumThermo(true, 18.0, -42.0,
                    "已达烯烃水合平衡(低温/加压/过量水右移，高温倾向脱水)");
        }
        if (isAlcoholAcidDehydration(rxn, name, cat)) {
            return new EquilibriumThermo(true, 1.0 / 18.0, 42.0,
                    sealed
                            ? "已达醇脱水平衡(密闭产气升压抑制反应，升温或泄压/除水推进)"
                            : "已达醇脱水平衡(升温至脱水区间、蒸出烯烃或除水右移)");
        }

        // 5. 叔卤代烃 SN1 水解 ↔ Lucas 氯代 / HBr 溴代（废除硬水比拦截，靠分相与 Q/K 平滑切换）
        if (isSn1HalideHydrolysis(rxn, name)) {
            return new EquilibriumThermo(true, 2.5, -6.0,
                    "已达 SN1 水解平衡(加过量水右移，浓酸条件下倾向卤代)");
        }
        if (isLucasHalogenation(rxn, name)) {
            return new EquilibriumThermo(true, 1.0 / 2.5, 6.0,
                    "已达 Lucas 卤代平衡(分相析出卤代烃或加过量浓酸右移)");
        }

        // 6. Oppenauer 氧化 ↔ MPV 还原（K_298 = 1.0 / 1.0）
        if (isOppenauerOrMpv(name)) {
            boolean isMpv = name.contains("MPV") || name.contains("Meerwein-Ponndorf-Verley");
            return new EquilibriumThermo(true, 1.0, isMpv ? -3.0 : 3.0,
                    isMpv ? "已达 MPV 还原平衡(加过量异丙醇或蒸出丙酮右移)"
                          : "已达 Oppenauer 氧化平衡(加过量丙酮可推动氧化)");
        }

        // 7. Diels-Alder [4+2] ↔ 逆 Diels-Alder 热裂解（置于不可逆筛查前，避免 ΔH <= -110 截断！）
        if (name.contains("逆 Diels-Alder")) {
            return new EquilibriumThermo(true, 1.0 / 380.0, 48.0,
                    "已达逆 Diels-Alder 平衡(高温或边反应边蒸出双烯推动裂解)");
        }
        if (name.contains("Diels-Alder")) {
            return new EquilibriumThermo(true, 380.0, -48.0,
                    "已达 Diels-Alder 环加成平衡(低温或过量双烯右移，高温可逆解离)");
        }

        // 8. 环状酸酐热脱水 ↔ 酸酐水解（严格保证 K_fwd * K_rev == 1）
        if (name.contains("热脱水成酐")) {
            return new EquilibriumThermo(true, 1.0 / 35.0, 42.0,
                    "已达二元酸热脱水成酐平衡(高温除水或蒸馏右移)");
        }
        if (name.contains("酸酐水解")) {
            if (rxn.products().size() == 1) {
                return new EquilibriumThermo(true, 35.0, -42.0,
                        "已达环状酸酐水解平衡(加水右移，高温除水可回脱水成酐)");
            }
            return new EquilibriumThermo(true, 120.0, -55.0,
                    "已达酸酐水解平衡(加足量水可彻底水解)");
        }

        // 9. 酯交换与碳酸酯交换
        if (name.contains("酯交换")) {
            if (name.contains("环化")) {
                return new EquilibriumThermo(true, 3.0, -10.0,
                        "已达环化酯交换平衡(蒸出低沸醇或加过量碳酸酯右移)");
            }
            return new EquilibriumThermo(true, 1.0, -4.0,
                    "已达酯交换平衡(边反应边蒸出低沸醇或加过量底物右移)");
        }

        // 10. 酸酐交换
        if (name.contains("酸酐交换")) {
            return new EquilibriumThermo(true, 1.2, -2.0,
                    "已达酸酐交换平衡(蒸出低级酸或加过量低级酸酐右移)");
        }

        // 11. 环戊二烯 (pKa≈16) ↔ OH⁻ (H2O pKa≈15.7) 等酸可逆质子转移
        if (isCpHydroxideAcidBase(rxn)) {
            boolean forward = rxn.reactants().containsKey("C1=CCC=C1");
            return new EquilibriumThermo(true, forward ? 0.65 : (1.0 / 0.65), forward ? 2.0 : -2.0,
                    forward ? "已达环戊二烯/氢氧根酸碱平衡(需过量强碱或改用 Na/NaH 不可逆制 CpNa)"
                            : "已达 Cp⁻/水平衡(加更多水可完全淬灭回环戊二烯)");
        }

        // 12. 催化加氢 ↔ 脱氢芳构化显式对（敞口与密闭保持严格对称）
        if (name.contains("脱氢芳构化")) {
            boolean isArene = name.contains("环己烷制苯");
            return new EquilibriumThermo(true, isArene ? 1.0e-4 : 2.0e-4, isArene ? 75.0 : 60.0,
                    "已达脱氢芳构化平衡(高温低压或及时排出 H2 推动脱氢)");
        }
        if (name.contains("芳环催化加氢：苯 + 3 H2") || name.contains("烯烃催化加氢：苯乙烯制乙苯")) {
            boolean isArene = name.contains("芳环催化加氢");
            return new EquilibriumThermo(true, isArene ? 1.0e4 : 5.0e3, isArene ? -75.0 : -60.0,
                    "已达催化加氢平衡(提高 H2 压力或适当降温推动加氢)");
        }

        // 13. 真实热力学阱不可逆判定（酸碱中和/皂化/敞口逸气/强脱氮/强氧化还原/沉淀驱动/不可逆重排）
        if (isStronglyIrreversible(rxn, name, sealed)) {
            return EquilibriumThermo.IRREVERSIBLE;
        }

        // 14. 其余经典有名可逆有机反应分级 K（低温羟醛加成保留 298K 锚点以呈现温度反转；其余锚定于反应工作温度中点）
        if (name.contains("低温羟醛加成") || name.contains("Henry 硝基羟醛缩合")) {
            return new EquilibriumThermo(true, 4.5, -30.0, REF_TEMP_K,
                    "已达羟醛加成平衡(低温或过量醛右移，升温倾向脱水/逆羟醛)");
        }
        double opRefT = clamp(0.5 * (rxn.minTempK() + rxn.maxTempK()), REF_TEMP_K, 500.0);
        if (name.contains("安息香缩合") || name.contains("Benzoin")) {
            return new EquilibriumThermo(true, 8.0, -10.0, opRefT,
                    "已达安息香缩合平衡(原料部分残留，可通过重结晶/萃取纯化)");
        }
        if (name.contains("Claisen 酯缩合") || name.contains("Dieckmann")) {
            return new EquilibriumThermo(true, 6.0, -10.0, opRefT,
                    "已达酯缩合平衡(蒸出副产醇或加过量醇钠右移)");
        }
        if (name.contains("Michael")) {
            return new EquilibriumThermo(true, 12.0, -16.0, opRefT,
                    "已达 Michael 加成平衡(低温或过量受体右移，高温倾向逆加成)");
        }
        if (name.contains("肟化") || name.contains("成肟") || name.contains("苯腙") || name.contains("腙")) {
            return new EquilibriumThermo(true, 18.0, -10.0, opRefT,
                    "已达肟/腙缩合平衡(除水或加过量试剂右移)");
        }
        if (name.contains("亚胺") || name.contains("Schiff")) {
            return new EquilibriumThermo(true, 6.0, -10.0, opRefT,
                    "已达亚胺平衡(装分水器除水或加干燥剂/过量胺右移)");
        }
        if (name.contains("烯胺")) {
            return new EquilibriumThermo(true, 4.0, -8.0, opRefT,
                    "已达烯胺平衡(装分水器除水或加过量仲胺右移)");
        }
        if (name.contains("羟醛") || name.contains("Claisen-Schmidt") || name.contains("Knoevenagel")
                || name.contains("Perkin") || name.contains("Robinson") || name.contains("Mannich")
                || name.contains("Henry 缩合") || name.contains("缩合")) {
            return new EquilibriumThermo(true, 15.0, -14.0, opRefT,
                    "已达缩合平衡(除水/蒸出轻组分或加过量底物右移)");
        }
        if (name.contains("芳环磺化")) {
            return new EquilibriumThermo(true, 10.0, -14.0, opRefT,
                    "已达芳环磺化平衡(浓酸除水右移，过热稀酸可逆脱磺化)");
        }
        if (name.contains("分子间脱水") || name.contains("醚键酸性裂解") || name.contains("Zeisel")) {
            return new EquilibriumThermo(true, 6.0, -12.0, opRefT,
                    "已达反应平衡(除水/蒸出挥发产物或加过量原料右移)");
        }
        if (name.contains("Finkelstein")) {
            return new EquilibriumThermo(true, 1.2, -4.0, opRefT,
                    "已达 Finkelstein 卤素交换平衡(丙酮中析出 NaCl/NaBr 沉淀可驱动右移)");
        }
        if (name.contains("pKa 匹配去质子化") || name.contains("去质子化") || name.contains("烯醇化")) {
            return new EquilibriumThermo(true, 3.0, -4.0, opRefT,
                    "已达温和酸碱/烯醇化平衡(加过量碱或移出共轭产物右移)");
        }
        if (name.contains("Friedel-Crafts 烷基化")) {
            return new EquilibriumThermo(true, 35.0, -16.0, opRefT,
                    sealed
                            ? "已达 Friedel-Crafts 烷基化平衡(密闭高压 HCl 抑制，泄压或加过量芳烃右移)"
                            : "已达 Friedel-Crafts 烷基化平衡(加过量芳烃或移出 HCl 推动)");
        }
        if (name.contains("酯氨解") || name.contains("酰胺水解")) {
            return new EquilibriumThermo(true, 25.0, -14.0, opRefT,
                    "已达酰基转换平衡(加过量亲核试剂或移出产物推动)");
        }

        // 15. 通用有机合成平滑可逆兜底（基准 K 锚定于反应工作温度中点，温和 ΔH 防止高温把放热合成压崩至 K < 1）
        double dh = rxn.enthalpyKjMol();
        boolean makesWater = rxn.products().containsKey(WATER);
        double baseKOp = makesWater
                ? clamp(8.0 * Math.exp(-dh / 35.0), 3.0, 60.0)
                : clamp(12.0 * Math.exp(-dh / 42.0), 4.0, 160.0);
        double gentleDh = clamp(dh * 0.25, -18.0, 18.0);
        String hint;
        if (sealed && (consumesGasReactant(rxn) || producesGasProduct(rxn))) {
            hint = "已达气-液/气相平衡(加压推动耗气方向，泄压或升温推动产气方向)";
        } else if (makesWater) {
            hint = "已达有机可逆平衡(可分水器除水/加过量原料/分离纯化)";
        } else {
            hint = "已达有机可逆平衡(可加过量原料、移出产物或分离纯化以推动平衡)";
        }
        return new EquilibriumThermo(true, baseKOp, gentleDh, opRefT, hint);
    }

    /** 真实范特霍夫温度修正（对称钳位 [1e-5, 1e5]，任意温度下严格满足 K_fwd(T) * K_rev(T) == 1.0） */
    private static double applyVantHoff(double baseK, double deltaHKj, double refTempK, double tempK) {
        if (Math.abs(deltaHKj) < 8.0 || Math.abs(tempK - refTempK) < 5.0) {
            return baseK;
        }
        double dhEff = clamp(deltaHKj, -MAX_VANT_HOFF_DH_KJ, MAX_VANT_HOFF_DH_KJ) * 1000.0;
        double deltaInvT = (1.0 / refTempK) - (1.0 / clamp(tempK, 190.0, 900.0));
        double exponent = clamp((dhEff / GAS_CONSTANT_R) * deltaInvT, -9.0, 9.0);
        return clamp(baseK * Math.exp(exponent), MIN_K_CLAMP, MAX_K_CLAMP);
    }

    /** 判断某数据库反应是否适合自动通过 reaction_products 合成双向可逆通道（兼容旧 1 参调用）。 */
    public static boolean isTrueBidirectionalEquilibrium(ReactionRecord rxn) {
        return isTrueBidirectionalEquilibrium(rxn, false);
    }

    /** 判断某数据库反应在指定敞口/密闭状态下是否适合自动合成双向可逆通道。 */
    public static boolean isTrueBidirectionalEquilibrium(ReactionRecord rxn, boolean sealed) {
        if (rxn == null || rxn.id() < 0 || "synthetic_reverse".equals(rxn.source())) return false;
        if (!sealed && rxn.releasesGas()) return false;
        if (sealed && isExtremeIrreversibleGasRelease(rxn)) return false;
        if (!isEquilibriumControlled(rxn, sealed)) return false;
        String name = rxn.name() == null ? "" : rxn.name();
        return !name.contains("中和") && !name.contains("皂化") && !name.contains("淬灭")
                && !name.contains("酸化") && !name.contains("成盐");
    }

    private static boolean isExtremeIrreversibleGasRelease(ReactionRecord rxn) {
        String name = rxn.name() == null ? "" : rxn.name();
        if (rxn.products().containsKey("N#N")) return true;
        if (name.contains("活泼金属") || name.contains("碱金属安全销毁")) return true;
        return rxn.releasesGas() && rxn.enthalpyKjMol() <= -135.0;
    }

    /** 判定某反应是否需要加压条件（返回最低所需绝压 Pa，常压反应返回 0） */
    public static double requiredMinPressurePa(ReactionRecord rxn) {
        if (rxn == null) return 0.0;
        String name = rxn.name() == null ? "" : rxn.name();
        if (name.contains("高压") || name.contains("加压")) {
            return 500_000.0; // 0.50 MPa (~5 atm)
        }
        if (name.contains("芳环催化加氢") || name.contains("芳环加氢") || name.contains("杂环加氢")) {
            return 500_000.0; // 0.50 MPa (~5 atm)
        }
        return 0.0;
    }

    /** 判定反应物中是否包含常温气态组分（H2 / CO / NH3 / 甲胺 / 二甲胺 / 烯炔 / CO2 / 环氧乙烷 / HCl / Cl2 / O2 等） */
    public static boolean consumesGasReactant(ReactionRecord rxn) {
        return rxn != null && containsGasSpecies(rxn.reactants().keySet());
    }

    /** 判定产物中是否包含常温气态组分（供 synthetic_reverse 热力学对称性判断） */
    public static boolean producesGasProduct(ReactionRecord rxn) {
        return rxn != null && containsGasSpecies(rxn.products().keySet());
    }

    private static boolean containsGasSpecies(Set<String> species) {
        for (String s : species) {
            if ("[H][H]".equals(s) || "[C-]#[O+]".equals(s) || "N".equals(s) || "CN".equals(s)
                    || "CNC".equals(s) || "C=C".equals(s) || "C=CC".equals(s) || "C#C".equals(s)
                    || "O=C=O".equals(s) || "C1CO1".equals(s) || "O=O".equals(s)
                    || "ClCl".equals(s) || "Cl".equals(s) || "Br".equals(s)
                    || "O=S=O".equals(s) || "O=C(Cl)Cl".equals(s) || "C=C(C)C".equals(s)) {
                return true;
            }
        }
        return false;
    }

    /** 判断某反应在强碱/强金属等不可逆条件或热力学阱下是否属于几乎进行到底的不可逆过程。 */
    private static boolean isStronglyIrreversible(ReactionRecord rxn, String name, boolean sealed) {
        // 1. 即使在密闭容器中也极端不可逆的脱氮/碱金属产氢/强放热放气反应
        if (isExtremeIrreversibleGasRelease(rxn)) return true;

        // 2. 敞口容器中的产气反应（气体逸出推动彻底反应）
        if (!sealed && rxn.releasesGas()) return true;

        // 3. 极强放热热力学阱（ΔH <= -145 kJ/mol，避免 -110 附近的人为悬崖）
        if (rxn.enthalpyKjMol() <= -145.0) return true;

        // 4. 纯无机反应（排除碳酸盐/碳酸氢盐/电石等含碳无机盐）
        boolean hasOrganic = false;
        for (String sm : rxn.reactants().keySet()) {
            if (isOrganicCarbonSpecies(sm)) {
                hasOrganic = true;
                break;
            }
        }
        if (!hasOrganic) return true;

        // 5. 无条件检查超强碱/有机锂/氢化物（覆盖 Corey-Seebach 极性反转拔氢、非亲核 E2 消除等）
        if (containsSuperbase(rxn, name)) return true;

        // 6. 明确单向的真实化学热力学阱（含密闭下也不可逆的酰氯/SOCl2/卤代/FC酰化/E2/Williamson/无机气体制备）
        return name.contains("酰氯") || name.contains("SOCl2") || name.contains("氯化亚砜")
                || name.contains("Schotten-Baumann") || name.contains("酰胺脱水制腈") || name.contains("苯甲酰化")
                || name.contains("芳环亲电溴代") || name.contains("芳环亲电氯代")
                || name.contains("芳环二溴代") || name.contains("芳环二氯代") || name.contains("亲电溴代")
                || name.contains("Friedel-Crafts 酰基化") || name.contains("Hell-Volhard-Zelinsky")
                || name.contains("重氮偶联") || name.contains("卤代烃消除 (E2)") || name.contains("E2 消除")
                || name.contains("Williamson") || name.contains("SNAr")
                || name.contains("硅醚保护") || name.contains("氨基 Boc 保护") || name.contains("脱 Boc")
                || name.contains("Nef 硝基烷水解") || name.contains("Eschweiler-Clarke")
                || name.contains("安息香氧化") || name.contains("甲酸脱水制一氧化碳") || name.contains("草酸脱水制一氧化碳")
                || name.contains("THF 室温裂解")
                || name.contains("电石遇水") || name.contains("煅烧碳酸钙") || name.contains("碳酸钙与盐酸")
                || name.contains("碳酸氢钠受热分解") || name.contains("氧化钙吸收二氧化碳")
                || name.contains("实验室制") || name.contains("还原铁粉") || name.contains("两性金属")
                || name.contains("中和") || name.contains("皂化") || name.contains("酸化")
                || name.contains("淬灭") || name.contains("成盐") || name.contains("酸捕获")
                || name.contains("水解淬灭")
                || name.contains("沉淀") || name.contains("硝酸银")
                || name.contains("DCC 酰胺缩合")
                || name.contains("Wittig") || name.contains("HWE")
                || name.contains("Appel") || name.contains("Mitsunobu") || name.contains("Staudinger")
                || name.contains("P4O10") || name.contains("十氧化四磷") || name.contains("P2O5") || name.contains("五氧化二磷")
                || name.contains("氧化膦") || name.contains("叔膦季鏻盐") || name.contains("季鏻盐脱质子")
                || name.contains("N-烷基化")
                // 强氧化还原
                || name.contains("Jones") || name.contains("KMnO4") || name.contains("重铬酸钾")
                || name.contains("PCC") || name.contains("臭氧") || name.contains("Swern")
                || name.contains("Pinnick") || name.contains("TEMPO") || name.contains("Malaprade")
                || name.contains("氧化断裂") || name.contains("银镜") || name.contains("新制氢氧化铜")
                || name.contains("氧化制醌") || name.contains("二氧化锰") || name.contains("氧化铜")
                || name.contains("二氧化硒") || name.contains("Dakin") || name.contains("强氧化")
                || name.contains("通用酸性氧化") || name.contains("通用仲醇氧化")
                || name.contains("Upjohn") || name.contains("双羟化") || name.contains("环氧化") || name.contains("Wacker")
                || name.contains("LiAlH4") || name.contains("NaBH4") || name.contains("DIBAL-H")
                || name.contains("硼氢化钠") || name.contains("通用醛酮还原")
                || name.contains("Clemmensen") || name.contains("Wolff-Kishner") || name.contains("Birch")
                || name.contains("硼氢化") || name.contains("Mozingo") || name.contains("脱硫")
                || name.contains("Rosenmund") || name.contains("McMurry")
                || name.contains("加氢")
                // 不可逆重排、偶联、自由基、光化学、金属有机、超强碱、脱羧
                || name.contains("Beckmann") || name.contains("Baeyer-Villiger")
                || name.contains("Hofmann") || name.contains("Curtius") || name.contains("Pinacol")
                || name.contains("Favorskii") || name.contains("Benzilic") || name.contains("二苯羟乙酸")
                || name.contains("Wolff 重排") || name.contains("Fries")
                || name.contains("Claisen 重排") || name.contains("Cope")
                || name.contains("Nazarov") || name.contains("电环化")
                || name.contains("Stevens") || name.contains("Sommelet") || name.contains("Brook")
                || name.contains("重氮化") || name.contains("Sandmeyer")
                || name.contains("点击化学") || name.contains("CuAAC")
                || name.contains("碘仿") || name.contains("硝化")
                || name.contains("光催化") || name.contains("光氯代") || name.contains("光溴代")
                || name.contains("自由基") || name.contains("NBS") || name.contains("光偶联")
                || name.contains("光环加成") || name.contains("反马氏")
                || name.contains("格氏") || name.contains("有机锂") || name.contains("锂-卤交换")
                || name.contains("锂化") || name.contains("LDA") || name.contains("LiHMDS")
                || name.contains("NaHMDS") || name.contains("KHMDS")
                || name.contains("氢化钠") || name.contains("氢化钾") || name.contains("氢化锂") || name.contains("氢化钙")
                || name.contains("活泼金属") || name.contains("干冰羧化") || name.contains("Reformatsky")
                || name.contains("Suzuki") || name.contains("Heck") || name.contains("Sonogashira")
                || name.contains("Buchwald") || name.contains("Kumada") || name.contains("Negishi")
                || name.contains("Stille") || name.contains("Ullmann") || name.contains("Glaser")
                || name.contains("Tsuji-Trost") || name.contains("Grubbs") || name.contains("复分解")
                || name.contains("Simmons-Smith") || name.contains("Corey-Chaykovsky")
                || name.contains("Vilsmeier") || name.contains("Arbuzov")
                || name.contains("卡宾") || name.contains("环丙烷") || name.contains("环丙烯")
                || name.contains("异腈") || name.contains("Carbylamine") || name.contains("Doering")
                || name.contains("Buchner") || name.contains("O-H 插入") || name.contains("C-H 插入")
                || name.contains("苯炔") || name.contains("热脱羧") || name.contains("碱石灰脱羧") || name.contains("脱羧")
                || name.contains("Paal-Knorr") || name.contains("Fischer 吲哚") || name.contains("Ciamician")
                || name.contains("Ziegler-Hafner") || name.contains("薁")
                || name.contains("二茂铁") || name.contains("Ferrocene")
                || name.contains("歧化") || name.contains("二聚失活") || name.contains("联苯撑")
                || name.contains("二氧化氯") || name.contains("不可分离") || name.contains("无法分离")
                || name.contains("THF 裂解") || name.contains("硅烯醇醚") || name.contains("TBAF");
    }

    private static boolean isOrganicCarbonSpecies(String sm) {
        if (sm == null || sm.isEmpty()) return false;
        if ("O=C=O".equals(sm) || "[C-]#[O+]".equals(sm) || "C#N".equals(sm) || "[C-]#N".equals(sm)) return false;
        if (sm.contains("O=C([O-])[O-]") || sm.contains("O=C(O)[O-]") || sm.contains("[C-]#[C-]")) return false;
        return CARBON.matcher(sm).find();
    }

    private static boolean containsSuperbase(ReactionRecord rxn, String name) {
        if (name.contains("NaH") || name.contains("KH") || name.contains("LiH")
                || name.contains("BuLi") || name.contains("LDA") || name.contains("HMDS")
                || name.contains("丁基锂") || name.contains("甲基锂") || name.contains("苯基锂")
                || name.contains("二异丙基氨基锂") || name.contains("氨基钠")
                || name.contains("离子型氢化物") || name.contains("非亲核强碱")
                || name.contains("极性反转拔氢") || name.contains("拔氢")) {
            return true;
        }
        for (String r : rxn.reactants().keySet()) {
            if ("[H-].[Na+]".equals(r) || "[H-].[K+]".equals(r) || "[H-].[Li+]".equals(r)
                    || "CCCC[Li]".equals(r) || "CC(C)(C)[Li]".equals(r) || "CCC(C)[Li]".equals(r)
                    || "C[Li]".equals(r) || "c1ccccc1[Li]".equals(r) || "[Li]c1ccccc1".equals(r)
                    || r.contains("N([Li])") || r.contains("[N-](C(C)C)C(C)C")) {
                return true;
            }
        }
        return false;
    }

    /** 判断两个反应是否互为精确正逆反应对（用于防止任何未知实时推演反应产生正逆死循环）。 */
    public static boolean isReversePair(@Nullable ReactionRecord a, @Nullable ReactionRecord b) {
        if (a == null || b == null) return false;
        return a.reactants().keySet().equals(b.products().keySet())
                && a.products().keySet().equals(b.reactants().keySet());
    }

    /** 判断是否为可逆反应（兼容旧 1 参调用）。 */
    public static boolean isEquilibriumControlled(ReactionRecord rxn) {
        return isEquilibriumControlled(rxn, false);
    }

    /** 判断是否为可逆反应（与 resolveEquilibriumThermo 完全一致）。 */
    public static boolean isEquilibriumControlled(ReactionRecord rxn, boolean sealed) {
        return rxn != null && resolveEquilibriumThermo(rxn, sealed).reversible();
    }

    private static boolean isOppenauerOrMpv(String name) {
        return name.contains("Oppenauer") || name.contains("MPV") || name.contains("Meerwein-Ponndorf-Verley");
    }

    private static boolean isCpHydroxideAcidBase(ReactionRecord rxn) {
        var r = rxn.reactants().keySet();
        var p = rxn.products().keySet();
        boolean fwd = r.contains("C1=CCC=C1") && p.contains(WATER)
                && ((r.contains("[Na+].[OH-]") && p.contains("[Na+].c1cc[cH-]c1"))
                 || (r.contains("[K+].[OH-]") && p.contains("[K+].c1cc[cH-]c1")));
        boolean rev = p.contains("C1=CCC=C1") && r.contains(WATER)
                && ((p.contains("[Na+].[OH-]") && r.contains("[Na+].c1cc[cH-]c1"))
                 || (p.contains("[K+].[OH-]") && r.contains("[K+].c1cc[cH-]c1")));
        return fwd || rev;
    }

    /** 格式化平衡常数与反应商进度（供 GUI 状态栏与悬浮提示展示）。 */
    public static String formatEquilibriumSummaryZh(double kEq, double q) {
        String kStr = formatSciCompact(kEq);
        if (!Double.isFinite(kEq) || kEq <= 0.0 || !Double.isFinite(q) || q < 0.0) {
            return "K=" + kStr;
        }
        double pct = Math.min(999.0, (q / kEq) * 100.0);
        if (pct >= 96.0) {
            return String.format("K=%s · Q/K=%.0f%% (已平衡)", kStr, pct);
        }
        return String.format("K=%s · Q/K=%.0f%%", kStr, pct);
    }

    private static String formatSciCompact(double v) {
        if (!Double.isFinite(v)) return "∞";
        if (v == 0.0) return "0";
        double av = Math.abs(v);
        if (av >= 1000.0 || av < 0.01) return String.format("%.1e", v);
        if (av >= 10.0) return String.format("%.1f", v);
        return String.format("%.2f", v);
    }

    /**
     * 计算校准后的每秒实际反应进度（mol/s）。
     */
    public static double computeEffectiveStepExtent(
            ReactionRecord rxn,
            Evaluation eval,
            double maxStoichExtent,
            double tempK,
            double pressurePa,
            CondenserType condenserType,
            boolean effectivelyStirring,
            StirBarShape stirBarShape,
            int magneticDriveRpm, double rateFactor
    ) {
        double base = rxn.baseRateMolPerSec();
        double kineticScale = resolveKineticScale(rxn, eval.reversible());

        double tempBoost = 1.0 + Math.min(1.0, Math.max(0.0, (tempK - rxn.minTempK()) / 70.0));

        double pressureBoost = 1.0;
        double pAtm = pressurePa / Mixture.ATM_PRESSURE_PA;
        if (pAtm > 1.25 && consumesGasReactant(rxn)) {
            pressureBoost = Math.min(2.8, 1.0 + 0.38 * Math.log(pAtm));
        }

        double stirBoost = 1.0;
        if (condenserType == CondenserType.OVERHEAD_STIRRER) {
            stirBoost = 1.55;
        } else if (effectivelyStirring) {
            double shapeBonus = Math.max(0.0, stirBarShape.getReactionRateMultiplier() - 0.85) * 0.65;
            double rpmBonus = Math.max(0, magneticDriveRpm) / 4500.0;
            stirBoost = Math.min(1.45, 0.96 + shapeBonus + rpmBonus);
        }

        double rawStep = base * kineticScale * tempBoost * pressureBoost * stirBoost * eval.driveFactor() * rateFactor;
        double clamped = Math.min(maxStoichExtent, rawStep);
        if (eval.reversible()) {
            clamped = Math.min(clamped, eval.maxSafeStep());
        }
        return Math.max(0.0, clamped);
    }

    /** 兼容混合液相态感知的动力学步长计算（含极性非质子溶剂对 SN2 1.35x 加速） */
    public static double computeEffectiveStepExtent(
            ReactionRecord rxn,
            Evaluation eval,
            double maxStoichExtent,
            double tempK,
            double pressurePa,
            CondenserType condenserType,
            boolean effectivelyStirring,
            StirBarShape stirBarShape,
            int magneticDriveRpm,
            double rateFactor,
            Mixture mixture
    ) {
        double step = computeEffectiveStepExtent(rxn, eval, maxStoichExtent, tempK, pressurePa,
                condenserType, effectivelyStirring, stirBarShape, magneticDriveRpm, rateFactor);
        if (mixture != null && !mixture.isEmpty()) {
            String rName = rxn.name() == null ? "" : rxn.name();
            if ((rName.contains("SN2") || rName.contains("Williamson") || rName.contains("Finkelstein") || rName.contains("亲核取代"))
                    && SolubilityHelper.hasPolarAproticSolvent(mixture)) {
                step *= 1.35;
            }
            if (eval.reversible()) {
                step = Math.min(step, eval.maxSafeStep());
            }
            step = Math.min(step, maxStoichExtent);
        }
        return Math.max(0.0, step);
    }

    private static double resolveKineticScale(ReactionRecord rxn, boolean reversible) {
        double base = rxn.baseRateMolPerSec();
        if (base >= 0.40) return 0.45;
        if (reversible) return 0.18;
        if (base >= 0.12) return 0.35;
        if (base >= 0.075) return 0.26;
        if (base >= 0.045) return 0.20;
        return 0.17;
    }

    private static Evaluation evaluateQuotientEquilibrium(
            ReactionRecord rxn,
            Mixture mixture,
            double baseK,
            double deltaHKj,
            double refTempK,
            String eqHint,
            @Nullable ReactorPhaseModel.PhaseSnapshot snap,
            boolean sealed
    ) {
        double logQVal = logQ(rxn, mixture, Map.of(), Map.of(), 0, snap, sealed);
        double q = Math.exp(clamp(logQVal, -30.0, 30.0));
        double effK = applyVantHoff(baseK, deltaHKj, refTempK, mixture.getTemperatureK());

        if (q >= effK * 0.96) {
            return Evaluation.atEquilibrium(effK, q, eqHint);
        }

        double drive = Math.max(0.10, Math.min(1.0, 1.0 - (q / effK)));
        double maxStoich = computeMaxStoichExtent(rxn, mixture);
        double maxSafe = solveMaxExtentBeforeEquilibrium(rxn, mixture, effK * 0.985, maxStoich, snap, sealed);
        if (maxSafe <= 1e-12) {
            return Evaluation.atEquilibrium(effK, q, eqHint);
        }

        return new Evaluation(Status.CAN_PROCEED, true, effK, q, drive, maxSafe, eqHint);
    }

    /** Trial quotient in log space (compatible 5-arg overload, no phase snapshot, open vessel). */
    static double logQ(ReactionRecord r, Mixture mixture, Map<String, Double> fixed,
                       Map<String, Double> moving, double scale) {
        return logQ(r, mixture, fixed, moving, scale, null, false);
    }

    /** Multi-phase aware trial quotient (compatible 6-arg overload, open vessel). */
    static double logQ(ReactionRecord r, Mixture mixture, Map<String, Double> fixed,
                       Map<String, Double> moving, double scale,
                       @Nullable ReactorPhaseModel.PhaseSnapshot snap) {
        return logQ(r, mixture, fixed, moving, scale, snap, false);
    }

    /**
     * 四相对称活度商 log(Q)：
     * 任何物种的活度 a(s) 仅依赖物种本身、试算摩尔数、四相快照、密闭标记及反应物种并集 (reactants ∪ products)，
     * 绝不依赖 s 位于反应物还是产物侧，从而严格保证 logQ(fwd) + logQ(rev) == 0.0。
     */
    static double logQ(ReactionRecord r, Mixture mixture, Map<String, Double> fixed,
                       Map<String, Double> moving, double scale,
                       @Nullable ReactorPhaseModel.PhaseSnapshot snap,
                       boolean sealed) {
        if (snap == null) {
            return logQLegacy(r, mixture, fixed, moving, scale);
        }

        double tempK = snap.temperatureK();
        double pressurePa = snap.pressurePa();
        double rawWaterMol = Math.max(0.0, mixture.getMoles(WATER) + trialDelta(WATER, fixed, moving, scale));

        Set<String> allRxnSpecies = new HashSet<>(r.reactants().keySet());
        allRxnSpecies.addAll(r.products().keySet());

        // 对称识别各物种是否按气相活度计算
        Map<String, Boolean> gasFlag = new HashMap<>();
        for (String s : allRxnSpecies) {
            gasFlag.put(s, isGasActivitySpecies(s, snap, tempK, pressurePa, rawWaterMol));
        }

        boolean hasLiquid = snap.hasLiquid();
        boolean aqDominatedTwoPhase = hasLiquid && snap.twoLiquidPhases()
                && snap.aqueousMoles() > snap.organicMoles() * 1.2
                && snap.organicMoles() > 0.01;

        // 计算试算后的总凝聚相摩尔数（对称叠加 fixed + scale*moving，剔除自由气相与难溶离子盐）
        double trialLiquidTotal = 0.0;
        double trialSolidTotal = 0.0;
        if (hasLiquid) {
            for (var e : snap.species().entrySet()) {
                String s = e.getKey();
                var dist = e.getValue();
                if (isInsolubleIonicPrecipitate(s, snap)) continue;
                double baseCondensed = dist.liquidMoles() + dist.solidMoles();
                if (baseCondensed <= 0.0) continue;
                trialLiquidTotal += baseCondensed;
            }
            Set<String> deltaKeys = new HashSet<>(fixed.keySet());
            deltaKeys.addAll(moving.keySet());
            for (String s : deltaKeys) {
                if (isGasActivitySpecies(s, snap, tempK, pressurePa, rawWaterMol)) continue;
                if (isInsolubleIonicPrecipitate(s, snap)) continue;
                trialLiquidTotal += trialDelta(s, fixed, moving, scale);
            }
            trialLiquidTotal = Math.max(1e-12, trialLiquidTotal);
        } else {
            trialSolidTotal = snap.solidMoles();
            Set<String> deltaKeys = new HashSet<>(fixed.keySet());
            deltaKeys.addAll(moving.keySet());
            for (String s : deltaKeys) {
                if (!isGasActivitySpecies(s, snap, tempK, pressurePa, rawWaterMol)) {
                    trialSolidTotal += trialDelta(s, fixed, moving, scale);
                }
            }
            trialSolidTotal = Math.max(1e-12, trialSolidTotal);
        }

        double vHsM3 = Math.max(0.05, snap.headspaceVolumeL()) * 1e-3;
        double log = 0.0;
        for (int side = 0; side < 2; side++) {
            var terms = side == 0 ? r.products() : r.reactants();
            double sign = side == 0 ? 1.0 : -1.0;
            for (var term : terms.entrySet()) {
                String s = term.getKey();
                double mol = Math.max(0.0, mixture.getMoles(s) + trialDelta(s, fixed, moving, scale));
                double activity;
                if (Boolean.TRUE.equals(gasFlag.get(s))) {
                    double gasFrac = 1.0;
                    var dist = snap.species().get(s);
                    if (dist != null && dist.totalMoles() > Mixture.EPSILON_MOLES) {
                        gasFrac = Math.max(0.05, dist.gasMoles() / dist.totalMoles());
                    }
                    if (sealed) {
                        double trialGasMol = Math.max(1e-12, mol * gasFrac);
                        double pPartialPa = trialGasMol * GAS_CONSTANT_R * tempK / vHsM3;
                        activity = Math.max(1e-12, pPartialPa / Mixture.ATM_PRESSURE_PA);
                    } else {
                        // 敞口气相活度对称公式（<=1.0）：逸出产物由 outgas 持续清扫使 mol 趋近 0，自然右移
                        activity = Math.min(1.0, Math.max(1e-12, mol / Math.max(0.5, snap.liquidMoles() + 0.5)));
                    }
                } else if (!hasLiquid) {
                    activity = Math.min(1.0, Math.max(1e-12, mol / trialSolidTotal));
                } else if (isInsolubleIonicPrecipitate(s, snap)) {
                    // 难溶离子盐沉淀（如丙酮中的 NaCl↓ / NaBr↓）：恒定低饱和活度对称驱动沉淀反应右移
                    activity = Math.min(Math.max(1e-15, mol / trialLiquidTotal), 0.002);
                } else if (aqDominatedTwoPhase && isStronglyImmiscibleOil(s, snap)) {
                    // 水相主导的双液相体系中，极疏水油相（如叔丁基氯从浓盐酸中分相析出）在水相侧仅保留真实低饱和活度（≈0.4 mol%）
                    activity = Math.min(Math.max(1e-15, mol / trialLiquidTotal), 0.004);
                } else {
                    // 均相液相、互溶体系（如 1:1 费歇尔酯化）或悬浮有机固体：按总凝聚相摩尔分数计，杜绝假平衡与过度偏移
                    activity = Math.max(1e-15, mol / trialLiquidTotal);
                }
                log += sign * term.getValue() * Math.log(activity);
            }
        }
        return log;
    }

    private static double logQLegacy(ReactionRecord r, Mixture mixture, Map<String, Double> fixed,
                                     Map<String, Double> moving, double scale) {
        double total = mixture.getTotalMoles();
        for (double v : fixed.values()) total += v;
        for (double v : moving.values()) total += scale * v;

        Set<String> precipitates = null;
        for (int side = 0; side < 2; side++) {
            var terms = side == 0 ? r.products() : r.reactants();
            for (String s : terms.keySet()) {
                if (SolubilityHelper.isInsolublePrecipitateInMixture(s, mixture)) {
                    if (precipitates == null) precipitates = new HashSet<>();
                    if (precipitates.add(s)) {
                        double pMol = Math.max(0.0, mixture.getMoles(s) + trialDelta(s, fixed, moving, scale));
                        total -= pMol;
                    }
                }
            }
        }
        total = Math.max(1e-15, total);
        double log = 0.0;
        for (int side = 0; side < 2; side++) {
            var terms = side == 0 ? r.products() : r.reactants();
            for (var term : terms.entrySet()) {
                String s = term.getKey();
                double mol = Math.max(0.0, mixture.getMoles(s) + trialDelta(s, fixed, moving, scale));
                if (precipitates != null && precipitates.contains(s)) {
                    mol = Math.min(mol, 1e-4);
                }
                log += (side == 0 ? 1.0 : -1.0) * term.getValue() * Math.log(Math.max(1e-15, mol) / total);
            }
        }
        return log;
    }

    private static double trialDelta(String s, Map<String, Double> fixed, Map<String, Double> moving, double scale) {
        return fixed.getOrDefault(s, 0.0) + scale * moving.getOrDefault(s, 0.0);
    }

    private static final Set<String> AQUEOUS_SOLUBLE_GASES = Set.of(
            "Cl", "Br", "I", "N", "C=O", "CN", "CNC", "O=S=O", "O=C=O"
    );

    private static boolean isGasActivitySpecies(
            String s, ReactorPhaseModel.PhaseSnapshot snap, double tempK, double pressurePa, double rawWaterMol) {
        var dist = snap.species().get(s);
        if (dist != null && dist.totalMoles() > Mixture.EPSILON_MOLES) {
            // 优先信任四相快照的真实亨利溶解度分配结果（含水体系中的 HCl/NH3/HBr/HI 已完全溶解于水相，不作气体算）
            return (dist.gasMoles() / dist.totalMoles()) >= 0.25;
        }
        // 尚未存在于容器内的待生成物种：仅当无明显水相或不属于强水溶性气体时才作为气相候选
        return ReactorPhaseModel.isGasUnderCondition(s, tempK, pressurePa, rawWaterMol)
                && (rawWaterMol < 0.05 || !AQUEOUS_SOLUBLE_GASES.contains(s));
    }

    private static boolean isInsolubleIonicPrecipitate(String s, ReactorPhaseModel.PhaseSnapshot snap) {
        if (snap.solidMolesOf(s) <= Mixture.EPSILON_MOLES || snap.liquidMolesOf(s) > 0.005) {
            return false;
        }
        return ChemDatabase.getInstance().getCompound(s)
                .map(CompoundInfo::isIonicSalt)
                .orElse(false);
    }

    private static boolean isStronglyImmiscibleOil(String s, ReactorPhaseModel.PhaseSnapshot snap) {
        if (WATER.equals(s)) return false;
        var dist = snap.species().get(s);
        if (dist != null && dist.liquidMoles() > Mixture.EPSILON_MOLES) {
            return (dist.organicMoles() / dist.liquidMoles()) >= 0.96;
        }
        return ChemPhysics.organicPhaseFraction(s, 1.0) >= 0.96;
    }

    private static double solveMaxExtentBeforeEquilibrium(
            ReactionRecord r, Mixture m, double target, double max,
            @Nullable ReactorPhaseModel.PhaseSnapshot snap, boolean sealed) {
        if (max <= 0) return 0;
        Map<String, Double> unit = new HashMap<>(r.products());
        r.reactants().forEach((s, c) -> unit.merge(s, -c, Double::sum));
        double lo = 0, hi = max, goal = Math.log(target);
        for (int i = 0; i < 28; i++) {
            double mid = 0.5 * (hi + lo);
            if (logQ(r, m, Map.of(), unit, mid, snap, sealed) <= goal) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    public static double computeMaxStoichExtent(ReactionRecord rxn, Mixture mixture) {
        double maxExtent = Double.MAX_VALUE;
        for (Map.Entry<String, Double> req : rxn.reactants().entrySet()) {
            double stoich = req.getValue();
            if (stoich <= 0) continue;
            maxExtent = Math.min(maxExtent, mixture.getMoles(req.getKey()) / stoich);
        }
        return maxExtent == Double.MAX_VALUE ? 0.0 : Math.max(0.0, maxExtent);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static boolean isFischerEsterification(ReactionRecord rxn, String name, String cat) {
        if (name.contains("缩醛") || name.contains("缩酮")) return false;
        if ("acid:fischer_esterification".equals(cat) || "acid:esterification".equals(cat)) {
            return rxn.products().containsKey(WATER);
        }
        return (name.contains("费歇尔酯化") || name.contains("Fischer 酯化")) && rxn.products().containsKey(WATER);
    }

    private static boolean isAcidEsterHydrolysis(ReactionRecord rxn, String name, String cat) {
        if (rxn.releasesGas() || rxn.products().containsKey("O=C=O") || name.contains("脱羧")) {
            return false;
        }
        if (name.contains("酰胺") || name.contains("腈") || name.contains("缩醛") || name.contains("缩酮")) {
            return false;
        }
        if (name.contains("酯酸催化水解") || name.contains("酯酸性水解")) {
            return true;
        }
        return "acid:hydrolysis".equals(cat)
                && rxn.reactants().containsKey(WATER)
                && rxn.reactants().size() == 2
                && rxn.products().size() == 2
                && name.contains("酯");
    }

    private static boolean isAcetalFormation(ReactionRecord rxn, String name) {
        return (name.contains("缩醛保护") || name.contains("缩酮保护") || name.contains("缩醛/缩酮保护"))
                && rxn.products().containsKey(WATER);
    }

    private static boolean isAcetalDeprotection(ReactionRecord rxn, String name) {
        return (name.contains("缩醛脱保护") || name.contains("缩酮脱保护") || name.contains("缩醛/缩酮酸催化脱保护"))
                && rxn.reactants().containsKey(WATER);
    }

    private static boolean isThioacetalFormation(ReactionRecord rxn, String name) {
        return (name.contains("缩硫") || name.contains("二硫戊环") || name.contains("二噻烷"))
                && name.contains("保护") && !name.contains("脱保护")
                && rxn.products().containsKey(WATER);
    }

    private static boolean isThioacetalDeprotection(ReactionRecord rxn, String name) {
        return (name.contains("缩硫") || name.contains("Corey-Seebach") || name.contains("二硫戊环") || name.contains("二噻烷"))
                && name.contains("脱保护")
                && rxn.reactants().containsKey(WATER);
    }

    private static boolean isAlkeneAcidHydration(ReactionRecord rxn, String name, String cat) {
        return "acid:hydration".equals(cat)
                && rxn.reactants().containsKey(WATER)
                && !name.contains("炔");
    }

    private static boolean isAlcoholAcidDehydration(ReactionRecord rxn, String name, String cat) {
        if (name.contains("Pinacol") || name.contains("重排")) return false;
        return "acid:dehydration".equals(cat)
                && rxn.products().containsKey(WATER)
                && !name.contains("分子间脱水");
    }

    private static boolean isSn1HalideHydrolysis(ReactionRecord rxn, String name) {
        return name.contains("卤代烃水解 (SN1)")
                && rxn.reactants().containsKey(WATER)
                && (rxn.products().containsKey(HCL) || rxn.products().containsKey("Br"));
    }

    private static boolean isLucasHalogenation(ReactionRecord rxn, String name) {
        return (name.contains("Lucas 氯代") || name.contains("卢卡斯") || name.contains("醇溴代 (HBr)"))
                && (rxn.reactants().containsKey(HCL) || rxn.reactants().containsKey("Br"))
                && rxn.products().containsKey(WATER);
    }
}
