package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * 物理有机化学动力学与全类别可逆化学平衡判定引擎：
 * 1. 基于真实反应商 Q 与平衡常数 K_eq（勒夏特列原理）控制绝大多数有机反应，反应物不会凭空清零：
 *    - 费歇尔酯化 ↔ 酯酸催化水解（K_eq = 4.0 / 0.25）
 *    - 缩醛/缩酮保护 ↔ 酸催化脱保护（K_eq = 3.2，分水器除水右移至 65.0）
 *    - 肟化 / 亚胺 / 腙 / 羟醛加成与缩合 / Claisen / Dieckmann / Knoevenagel / Perkin / 安息香缩合
 *    - Diels-Alder [4+2] 环加成（低温高 K，高温受逆 D-A 制约降低）
 *    - 醇脱水 ↔ 烯烃水合、醚化/醚裂解、SN1 水解 ↔ Lucas 氯代、Finkelstein/Williamson
 *    - 通用有机可逆兜底：除放气逸出、强放热 (ΔH <= -110 kJ/mol)、酸碱中和/皂化、沉淀/干燥吸水及无机反应外，
 *      其余有机反应均按热力学 ΔH 与产物水/挥发特性计算真实 K_eq，平衡后自然留有未完全转化原料，
 *      可通过过量投料、分水器除水、边反应边蒸馏或后处理分离纯化（分液/旋蒸/重结晶/抽滤）获得高纯产物。
 * 2. 分级动力学速率校准：避免瞬时反应完毕，还原真实有机回流/边反应边蒸馏的节奏感。
 */
public final class ReactionEquilibrium {

    public enum Status {
        /** 可以向前推进 */
        CAN_PROCEED,
        /** 已达到热力学化学平衡，保持稳定待机（不再触发逆反应或 L2 推演） */
        AT_EQUILIBRIUM,
        /** 当前介质/水比条件不满足该逆向通道（例如酯化刚结束时的低水量体系禁止酸催化水解） */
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

    private static final java.util.regex.Pattern CARBON = java.util.regex.Pattern.compile("c|C(?!l|a|u|r|o|s|d|e)");
    private static final String WATER = "O";
    private static final String HCL = "Cl";

    private ReactionEquilibrium() {}

    /**
     * 评估某候选反应在当前烧瓶组分与装置配置下的热力学平衡状态。
     */
    public static Evaluation evaluate(
            ReactionRecord rxn,
            Mixture mixture,
            CondenserType condenserType,
            boolean hasCoolingWater
    ) {
        String name = rxn.name() == null ? "" : rxn.name();
        String cat = rxn.catalyst() == null ? "" : rxn.catalyst();
        // Water removal changes Q through the next inventory snapshot. Do not
        // also change K when a trap is attached, especially below boiling.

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

        // 1. 费歇尔酯化（RCOOH + R'OH ⇌ RCOOR' + H2O）
        if (isFischerEsterification(rxn, name, cat)) {
            double kEq = 4.0;
            return evaluateQuotientEquilibrium(
                    rxn, mixture, kEq,
                    "已达酯化平衡(可蒸出酯/用分水器除水/加过量醇右移)"
            );
        }

        // 2. 酯酸催化水解（RCOOR' + H2O ⇌ RCOOH + R'OH）
        if (isAcidEsterHydrolysis(rxn, name, cat)) {
            double waterMol = mixture.getMoles(WATER);
            double esterMol = findPrimaryOrganicReactantMoles(rxn, mixture);
            if (esterMol <= Mixture.EPSILON_MOLES || waterMol < esterMol * 3.0) {
                return Evaluation.blocked("酯酸水解需大量过量稀酸水溶液(水/酯>=3:1)");
            }
            return evaluateQuotientEquilibrium(
                    rxn, mixture, 0.25,
                    "已达酯水解平衡(需更多水或改用NaOH不可逆皂化)"
            );
        }

        // 3. 缩醛 / 缩酮与缩硫醛 / 缩硫酮保护 ↔ 脱保护
        if (isAcetalFormation(rxn, name)) {
            double kEq = 3.2;
            return evaluateQuotientEquilibrium(
                    rxn, mixture, kEq,
                    "已达缩醛/缩酮平衡(装分水器除水或加过量乙二醇右移)"
            );
        }
        if (isAcetalDeprotection(rxn, name)) {
            double waterMol = mixture.getMoles(WATER);
            double acetalMol = findPrimaryOrganicReactantMoles(rxn, mixture);
            if (acetalMol <= Mixture.EPSILON_MOLES || waterMol < acetalMol * 2.0) {
                return Evaluation.blocked("缩醛/缩酮脱保护需足量稀酸水溶液(水/缩醛>=2:1)");
            }
            return evaluateQuotientEquilibrium(
                    rxn, mixture, 1.0 / 3.2,
                    "已达缩醛脱保护平衡(加水可进一步脱保护)"
            );
        }
        if (isThioacetalFormation(rxn, name)) {
            return evaluateQuotientEquilibrium(
                    rxn, mixture, 3.5,
                    "已达缩硫醛/缩硫酮平衡(除水或加过量二硫醇右移)"
            );
        }
        if (isThioacetalDeprotection(rxn, name)) {
            double waterMol = mixture.getMoles(WATER);
            double thioMol = findPrimaryOrganicReactantMoles(rxn, mixture);
            if (thioMol <= Mixture.EPSILON_MOLES || waterMol < thioMol * 2.0) {
                return Evaluation.blocked("缩硫醛/缩硫酮脱保护需足量水(水/底物>=2:1)");
            }
            return evaluateQuotientEquilibrium(
                    rxn, mixture, 1.0 / 3.5,
                    "已达缩硫醛/缩硫酮脱保护平衡(加水可推进脱保护)"
            );
        }

        // 4. 烯烃酸催化水合成醇（烯烃 + H2O ⇌ 醇）
        if (isAlkeneAcidHydration(rxn, name, cat)) {
            double waterMol = mixture.getMoles(WATER);
            double alkeneMol = findPrimaryOrganicReactantMoles(rxn, mixture);
            if (alkeneMol <= Mixture.EPSILON_MOLES || waterMol < alkeneMol * 2.2) {
                return Evaluation.blocked("烯烃水合需足量稀酸水溶液");
            }
            return evaluateQuotientEquilibrium(rxn, mixture, 3.5, "已达烯烃水合平衡");
        }

        // 5. 醇酸催化分子内脱水成烯（醇 ⇌ 烯烃 + H2O）
        if (isAlcoholAcidDehydration(rxn, name, cat)) {
            double waterMol = mixture.getMoles(WATER);
            double alcoholMol = findPrimaryOrganicReactantMoles(rxn, mixture);
            if (alcoholMol > Mixture.EPSILON_MOLES && waterMol >= alcoholMol * 2.2) {
                return Evaluation.blocked("水分过多抑制脱水(需浓酸或分水器除水)");
            }
            double kEq = 1.0 / 3.5;
            return evaluateQuotientEquilibrium(
                    rxn, mixture, kEq,
                    "已达醇脱水平衡(蒸出烯烃或除水可继续推进)"
            );
        }

        // 6. 叔丁基氯 SN1 水解 ↔ 叔丁醇 Lucas 氯代
        if (isSn1HalideHydrolysis(rxn, name)) {
            double waterMol = mixture.getMoles(WATER);
            double halideMol = findPrimaryOrganicReactantMoles(rxn, mixture);
            if (halideMol <= Mixture.EPSILON_MOLES || waterMol < halideMol * 2.5) {
                return Evaluation.blocked("SN1 水解需过量水介质");
            }
            return evaluateQuotientEquilibrium(rxn, mixture, 3.0, "已达 SN1 水解平衡");
        }
        if (isLucasChlorination(rxn, name)) {
            double hclMol = mixture.getMoles(HCL);
            double waterMol = mixture.getMoles(WATER);
            if (waterMol > Math.max(0.15, hclMol * 1.4)) {
                return Evaluation.blocked("Lucas 氯代需浓盐酸介质(水分过高)");
            }
            return evaluateQuotientEquilibrium(rxn, mixture, 1.0 / 3.0, "已达 Lucas 氯代平衡");
        }

        // 6b. Oppenauer 氧化 ↔ MPV 还原（互为精确逆反应，K_eq = 1.0 / 1.0，靠过量丙酮或异丙醇勒夏特列驱动）
        if (isOppenauerOrMpv(name)) {
            boolean isMpv = name.contains("MPV") || name.contains("Meerwein-Ponndorf-Verley");
            return evaluateQuotientEquilibrium(
                    rxn, mixture, 1.0,
                    isMpv ? "已达 MPV 还原平衡(加过量异丙醇或蒸出丙酮右移)"
                          : "已达 Oppenauer 氧化平衡(加过量丙酮可推动氧化)"
            );
        }

        // 6c. 环戊二烯 (pKa≈16) 与氢氧根 (H2O pKa≈15.7) 的接近等酸可逆质子转移（杜绝正逆永动循环）
        if (isCpHydroxideAcidBase(rxn)) {
            boolean forward = rxn.reactants().containsKey("C1=CCC=C1");
            double kEq = forward ? 0.65 : (1.0 / 0.65);
            return evaluateQuotientEquilibrium(
                    rxn, mixture, kEq,
                    forward ? "已达环戊二烯/氢氧根酸碱平衡(需过量强碱或改用 Na/NaH 不可逆制 CpNa)"
                            : "已达 Cp⁻/水平衡(加更多水可完全淬灭回环戊二烯)"
            );
        }

        // 7. 明显热力学不可逆机理（气体逸出 / 强放热 / 无机干燥沉淀 / 酸碱中和皂化 / 强氧化还原 / 不可逆重排）
        if (isStronglyIrreversible(rxn, name)) {
            return Evaluation.irreversible();
        }

        // 8. 典型有名可逆有机反应分级 K_eq
        if (name.contains("低温羟醛加成")) {
            return evaluateQuotientEquilibrium(rxn, mixture, 2.8, "已达羟醛加成平衡(升温脱水或加过量醛推进)");
        }
        if (name.contains("安息香缩合") || name.contains("Benzoin")) {
            return evaluateQuotientEquilibrium(rxn, mixture, 9.0, "已达安息香缩合平衡(原料部分残留)");
        }
        if (name.contains("Claisen 酯缩合") || name.contains("Dieckmann")) {
            return evaluateQuotientEquilibrium(rxn, mixture, 6.0, "已达酯缩合平衡(蒸出醇或加过量醇钠右移)");
        }
        if (name.contains("Diels-Alder")) {
            double tempK = mixture.getTemperatureK();
            // 高温接近上限时逆 Diels-Alder 增强，平衡常数回落
            double highTempRatio = Math.max(0.0, (tempK - rxn.minTempK()) / Math.max(20.0, rxn.maxTempK() - rxn.minTempK()));
            double kEq = highTempRatio > 0.72 ? 5.0 : 18.0;
            return evaluateQuotientEquilibrium(rxn, mixture, kEq, "已达 Diels-Alder 环加成平衡(低温或过量双烯右移)");
        }
        if (name.contains("肟化") || name.contains("成肟") || name.contains("亚胺") || name.contains("Schiff") || name.contains("苯腙")) {
            double kEq = 14.0;
            return evaluateQuotientEquilibrium(rxn, mixture, kEq, "已达羰基缩合平衡(除水或加过量试剂右移)");
        }
        if (name.contains("羟醛") || name.contains("Claisen-Schmidt") || name.contains("Knoevenagel")
                || name.contains("Perkin") || name.contains("Robinson") || name.contains("Mannich") || name.contains("缩合")) {
            double kEq = 16.0;
            return evaluateQuotientEquilibrium(rxn, mixture, kEq, "已达缩合平衡(可除水或加过量底物提高转化率)");
        }
        if (name.contains("分子间脱水") || name.contains("Finkelstein") || name.contains("醚键酸性裂解")) {
            double kEq = 10.0;
            return evaluateQuotientEquilibrium(rxn, mixture, kEq, "已达反应平衡(可移出产物或加过量原料右移)");
        }

        // 9. 其余所有常规有机合成反应统一纳入真实可逆热力学平衡（合成逆反应按对应正反应的热力学/水/压力对称计算，确保 K_fwd * K_rev == 1.0）
        boolean isSynthRev = "synthetic_reverse".equals(rxn.source());
        double fwdDh = isSynthRev ? -rxn.enthalpyKjMol() : rxn.enthalpyKjMol();
        boolean fwdMakesWater = isSynthRev ? rxn.reactants().containsKey(WATER) : rxn.products().containsKey(WATER);
        boolean fwdConsumesGas = isSynthRev ? producesGasProduct(rxn) : consumesGasReactant(rxn);
        double kEq;
        if (fwdMakesWater) {
            kEq = (fwdDh <= -50.0) ? 20.0 : 10.0;
        } else if (fwdDh <= -65.0) {
            kEq = 42.0; // 中强放热有机反应：平衡转化率 ~86-88%，仍自然保留少量原料需后续纯化
        } else if (fwdDh <= -30.0) {
            kEq = 22.0; // 中等放热有机反应：平衡转化率 ~81-83%
        } else {
            kEq = 10.0; // 弱放热/微吸热有机反应：平衡转化率 ~75%
        }
        // 高压勒夏特列效应：消耗气体的正反应在加压下右移，其对应逆反应按同一倍率对称取倒数
        double pAtm = mixture.getPressurePa() / Mixture.ATM_PRESSURE_PA;
        if (pAtm > 1.3 && fwdConsumesGas) {
            kEq *= Math.min(8.0, Math.pow(pAtm, 0.55));
        }
        String hint = fwdMakesWater
                ? "已达有机可逆平衡(可分水器除水/加过量原料/分离纯化)"
                : "已达有机可逆平衡(可加过量原料或分离产物以推动平衡)";
        return evaluateQuotientEquilibrium(rxn, mixture, kEq, hint);
    }

    /** 范特霍夫温度修正（对称钳位 [1/500, 500]，确保任意温度下严格满足 effK_fwd * effK_rev == 1.0） */
    private static double applyVantHoff(double baseK, ReactionRecord rxn, double tempK) {
        double dhKj = rxn.enthalpyKjMol();
        if (Math.abs(dhKj) < 15.0 || Math.abs(tempK - 298.15) < 15.0) {
            return baseK;
        }
        double dhEff = Math.max(-45.0, Math.min(45.0, dhKj)) * 1000.0 * 0.25;
        double deltaInvT = (1.0 / 298.15) - (1.0 / Math.max(190.0, Math.min(900.0, tempK)));
        double exponent = Math.max(-3.5, Math.min(3.5, (dhEff / 8.314) * deltaInvT));
        return Math.max(1.0 / 500.0, Math.min(500.0, baseK * Math.exp(exponent)));
    }

    /** 判断某数据库反应是否适合自动通过 reaction_products 合成双向可逆通道 */
    public static boolean isTrueBidirectionalEquilibrium(ReactionRecord rxn) {
        if (rxn == null || rxn.releasesGas() || rxn.id() < 0 || "synthetic_reverse".equals(rxn.source())) return false;
        if (!isEquilibriumControlled(rxn)) return false;
        String name = rxn.name() == null ? "" : rxn.name();
        return !name.contains("中和") && !name.contains("皂化") && !name.contains("淬灭")
                && !name.contains("酸化") && !name.contains("水解") && !name.contains("脱水");
    }

    /** 判定某反应是否需要加压条件（返回最低所需绝压 Pa，常压反应返回 0） */
    public static double requiredMinPressurePa(ReactionRecord rxn) {
        if (rxn == null) return 0.0;
        String name = rxn.name() == null ? "" : rxn.name();
        // 明确标注高压 / 加压 / 芳环完全加氢 / 杂芳环加氢
        if (name.contains("高压") || name.contains("加压")) {
            return 500_000.0; // 0.50 MPa (~5 atm)
        }
        if (name.contains("芳环催化加氢") || name.contains("芳环加氢") || name.contains("杂环加氢")) {
            return 500_000.0; // 0.50 MPa (~5 atm)
        }
        return 0.0;
    }

    /** 判定反应物中是否包含常温气态组分（H2 / CO / NH3 / 甲胺 / 二甲胺 / 烯炔 / CO2 / 环氧乙烷等） */
    public static boolean consumesGasReactant(ReactionRecord rxn) {
        return rxn != null && containsGasSpecies(rxn.reactants().keySet());
    }

    /** 判定产物中是否包含常温气态组分（供 synthetic_reverse 热力学对称性判断） */
    public static boolean producesGasProduct(ReactionRecord rxn) {
        return rxn != null && containsGasSpecies(rxn.products().keySet());
    }

    private static boolean containsGasSpecies(java.util.Set<String> species) {
        for (String s : species) {
            if ("[H][H]".equals(s) || "[C-]#[O+]".equals(s) || "N".equals(s) || "CN".equals(s)
                    || "CNC".equals(s) || "C=C".equals(s) || "C=CC".equals(s) || "C#C".equals(s)
                    || "O=C=O".equals(s) || "C1CO1".equals(s) || "O=O".equals(s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断该反应在现实化学中是否属于几乎进行到底的强不可逆过程。
     */
    private static boolean isStronglyIrreversible(ReactionRecord rxn, String name) {
        // 1. 放出逸出气体（CO2 / N2 / H2 / SO2 / CO / Cl2 / O2 / NO2 / C2H2 等）
        if (rxn.releasesGas()) return true;
        // 2. 极强放热反应（ΔH <= -110 kJ/mol：碱金属遇水、强氧化、混酸强硝化、点击化学、强还原等）
        if (rxn.enthalpyKjMol() <= -110.0) return true;
        // 3. 纯无机反应（干燥剂吸水、酸碱中和、沉淀检验、配位等）
        boolean hasOrganic = false;
        for (String sm : rxn.reactants().keySet()) {
            if (CARBON.matcher(sm).find()) {
                hasOrganic = true;
                break;
            }
        }
        if (!hasOrganic) return true;
        // 4. 明确单向的有机强驱动过程：酸碱中和成盐、碱皂化、酸化析出、格氏淬灭/加成、催化加氢、强氧化、不可逆重排、酰氯剧烈反应
        return name.contains("N-烷基化") || name.contains("沉淀") || name.contains("中和") || name.contains("皂化") || name.contains("酸化")
                || name.contains("淬灭") || name.contains("通用醛酮还原") || name.contains("硼氢化钠还原")
                || name.contains("通用酸性氧化") || name.contains("通用仲醇氧化") || name.contains("加氢") || name.contains("强氧化")
                || name.contains("Jones") || name.contains("KMnO4") || name.contains("重铬酸钾")
                || name.contains("臭氧") || name.contains("LiAlH4") || name.contains("NaBH4")
                || name.contains("Beckmann") || name.contains("Baeyer-Villiger")
                || name.contains("Hofmann") || name.contains("Curtius") || name.contains("Pinacol")
                || name.contains("碘仿") || name.contains("重氮化") || name.contains("Sandmeyer")
                || name.contains("点击化学") || name.contains("CuAAC")
                || name.contains("硝化") || name.contains("酰氯")
                || name.contains("锂-卤交换") || name.contains("锂化") || name.contains("烯醇化")
                || name.contains("有机锂") || name.contains("LDA") || name.contains("LiHMDS")
                || name.contains("干冰羧化") || name.contains("THF 裂解") || name.contains("E2 消除")
                || name.contains("硅烯醇醚") || name.contains("α-甲基化") || name.contains("α-烷基化")
                || name.contains("光催化") || name.contains("光氯代") || name.contains("光溴代")
                || name.contains("自由基") || name.contains("NBS") || name.contains("光偶联")
                || name.contains("光环加成") || name.contains("反马氏")
                || name.contains("P4O10") || name.contains("十氧化四磷") || name.contains("P2O5") || name.contains("五氧化二磷")
                || name.contains("有机膦") || name.contains("叔膦") || name.contains("氧化膦") || name.contains("季鏻盐")
                || name.contains("Suzuki") || name.contains("Heck") || name.contains("Sonogashira")
                || name.contains("Buchwald") || name.contains("Kumada") || name.contains("Negishi")
                || name.contains("Stille") || name.contains("Ullmann") || name.contains("Glaser")
                || name.contains("Tsuji-Trost") || name.contains("Grubbs") || name.contains("复分解")
                || name.contains("Wacker") || name.contains("Wittig") || name.contains("HWE")
                || name.contains("Appel") || name.contains("Mitsunobu") || name.contains("Swern")
                || name.contains("Pinnick") || name.contains("TEMPO") || name.contains("Staudinger")
                || name.contains("DIBAL-H") || name.contains("Rosenmund") || name.contains("Corey-Chaykovsky")
                || name.contains("McMurry") || name.contains("Simmons-Smith") || name.contains("Upjohn")
                || name.contains("双羟化") || name.contains("Vilsmeier") || name.contains("Arbuzov")
                || (name.contains("脱保护") && !name.contains("缩硫") && !name.contains("Corey-Seebach"))
                || name.contains("脱甲基") || name.contains("脱 Bn")
                || name.contains("硼氢化") || name.contains("Mozingo") || name.contains("脱硫")
                || name.contains("Birch") || name.contains("SNAr") || name.contains("Stevens")
                || name.contains("Sommelet") || name.contains("Brook") || name.contains("Favorskii")
                || name.contains("Benzilic") || name.contains("二苯羟乙酸") || name.contains("Fries")
                || name.contains("Wolff 重排") || name.contains("Claisen 重排") || name.contains("Cope")
                || name.contains("Nazarov") || name.contains("电环化") || name.contains("氢甲酰化")
                || name.contains("Reimer-Tiemann") || name.contains("Kolbe-Schmitt") || name.contains("Gattermann")
                || name.contains("臭氧") || name.contains("羟汞化") || name.contains("环氧化")
                || name.contains("卡宾") || name.contains("环丙烷") || name.contains("环丙烯")
                || name.contains("异腈") || name.contains("Carbylamine") || name.contains("Doering")
                || name.contains("Buchner") || name.contains("O-H 插入") || name.contains("C-H 插入")
                || name.contains("碳负离子") || name.contains("去质子化") || name.contains("脱质子")
                || name.contains("非亲核") || name.contains("NaHMDS") || name.contains("KHMDS")
                || name.contains("氢化钾") || name.contains("氢化钙") || name.contains("氢化锂")
                || name.contains("薁") || name.contains("Ziegler-Hafner") || name.contains("二茂铁")
                || name.contains("Ferrocene") || name.contains("逆 Diels-Alder") || name.contains("热裂解")
                || name.contains("Paal-Knorr") || name.contains("Fischer 吲哚") || name.contains("Ciamician")
                || name.contains("苯炔") || name.contains("热脱羧") || name.contains("开环")
                || name.contains("歧化") || name.contains("二聚失活") || name.contains("联苯撑")
                || name.contains("二氧化氯") || name.contains("不可分离") || name.contains("无法分离");
    }

    /**
     * 判断两个反应是否互为精确正逆反应对（用于防止任何未知实时推演反应产生正逆死循环）。
     */
    public static boolean isReversePair(@Nullable ReactionRecord a, @Nullable ReactionRecord b) {
        if (a == null || b == null) return false;
        return a.reactants().keySet().equals(b.products().keySet())
                && a.products().keySet().equals(b.reactants().keySet());
    }

    /**
     * 判断是否为可逆反应（用于在 stepReaction 中采用高原子经济性平衡转化，不凭空销毁质量）。
     */
    public static boolean isEquilibriumControlled(ReactionRecord rxn) {
        String name = rxn.name() == null ? "" : rxn.name();
        String cat = rxn.catalyst() == null ? "" : rxn.catalyst();
        if (isFischerEsterification(rxn, name, cat)
                || isAcidEsterHydrolysis(rxn, name, cat)
                || isAcetalFormation(rxn, name)
                || isAcetalDeprotection(rxn, name)
                || isThioacetalFormation(rxn, name)
                || isThioacetalDeprotection(rxn, name)
                || isAlkeneAcidHydration(rxn, name, cat)
                || isAlcoholAcidDehydration(rxn, name, cat)
                || isSn1HalideHydrolysis(rxn, name)
                || isLucasChlorination(rxn, name)
                || isOppenauerOrMpv(name)
                || isCpHydroxideAcidBase(rxn)) {
            return true;
        }
        return !isStronglyIrreversible(rxn, name);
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

    /**
     * 计算校准后的每秒实际反应进度（mol/s）：
     * - 区分瞬时危险/酸碱反应与中慢速有机合成反应
     * - 温和有界的阿伦尼乌斯温度倍率（1.0~2.0x）
     * - 搅拌倍率（1.0~1.55x）
     * - 可逆反应按 (1 - Q/K_eq) 平滑减速，且单步绝不冲过平衡点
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

        // 温和有界温度响应：每高出门槛 70K 提速 1 倍，封顶 2.0x（防止高温瞬间清零）
        double tempBoost = 1.0 + Math.min(1.0, Math.max(0.0, (tempK - rxn.minTempK()) / 70.0));

        // 高压气液传质加速（亨利定律）：对消耗气体的反应，加压可提升 1.0 ~ 2.8x 动力学速率
        double pressureBoost = 1.0;
        double pAtm = pressurePa / Mixture.ATM_PRESSURE_PA;
        if (pAtm > 1.25 && consumesGasReactant(rxn)) {
            pressureBoost = Math.min(2.8, 1.0 + 0.38 * Math.log(pAtm));
        }

        // 搅拌动力学加成：仍保留不同搅拌子构型的差异，但收敛上限避免过快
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

    /**
     * 根据反应机理与基础速率分层设定时间尺度系数：
     * - 格氏遇水淬灭等剧烈反应：~0.45（数秒剧烈反应）
     * - 酸碱中和/酸化/酰氯水解：~0.35（10~18 秒）
     * - 酰氯醇解/加成/强还原：~0.26（25~40 秒）
     * - 常规有机合成（SN2/偶联/硝化/氧化/缩合）：~0.20（45~75 秒）
     * - 可逆回流类反应（费歇尔酯化/缩醛/酸催化水解/脱水/水合）：~0.16（70~110 秒优雅推进）
     */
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
            double kEq,
            String eqHint
    ) {
        double q = Math.exp(logQ(rxn,mixture,Map.of(),Map.of(),0));

        // 范特霍夫温和温度修正（仅对合成逆反应 synthetic_reverse 取 1/K，避免将 id=-1 的实时推演正向反应误取倒数！）
        boolean isSyntheticReverse = "synthetic_reverse".equals(rxn.source());
        double baseK = (isSyntheticReverse && kEq > 0.0) ? (1.0 / kEq) : kEq;
        double effK = applyVantHoff(baseK, rxn, mixture.getTemperatureK());

        // 达到平衡阈值（Q >= 0.96 * K_eq）即认为平稳停在平衡态
        if (q >= effK * 0.96) {
            return Evaluation.atEquilibrium(effK, q, eqHint);
        }

        // 真实可逆动力学驱动因子 (1 - Q/K_eq)，并保留最低爬行下限确保顺利贴近平衡点
        double drive = Math.max(0.10, Math.min(1.0, 1.0 - (q / effK)));

        // 用二分法求不越过 Q = 0.985 * K_eq 的最大安全单步推进量，彻底杜绝过冲震荡
        double maxStoich = computeMaxStoichExtent(rxn, mixture);
        double maxSafe = solveMaxExtentBeforeEquilibrium(rxn, mixture, effK * 0.985, maxStoich);
        if (maxSafe <= 1e-12) {
            return Evaluation.atEquilibrium(effK, q, eqHint);
        }

        return new Evaluation(Status.CAN_PROCEED, true, effK, q, drive, maxSafe, null);
    }

    /** Trial quotient in log space, with the same net coefficients on both sides.
     *  Insoluble ionic precipitates (e.g. NaCl in acetone) have unit activity a=1. */
    static double logQ(ReactionRecord r, Mixture mixture, Map<String,Double> fixed,
                       Map<String,Double> moving, double scale) {
        double total=mixture.getTotalMoles();
        for(double v:fixed.values()) total+=v;
        for(double v:moving.values()) total+=scale*v;
        // 从均相总摩尔分母中排除已析出的不溶离子沉淀（如丙酮中的 NaCl）
        java.util.Set<String> precipitates = null;
        for (int side=0;side<2;side++) {
            var terms=side==0?r.products():r.reactants();
            for (String s : terms.keySet()) {
                if (SolubilityHelper.isInsolublePrecipitateInMixture(s, mixture)) {
                    if (precipitates == null) precipitates = new java.util.HashSet<>();
                    if (precipitates.add(s)) {
                        double pMol = Math.max(0.0, mixture.getMoles(s) + fixed.getOrDefault(s, 0.) + scale * moving.getOrDefault(s, 0.));
                        total -= pMol;
                    }
                }
            }
        }
        total=Math.max(1e-15,total);
        double log=0;
        for (int side=0;side<2;side++) {
            var terms=side==0?r.products():r.reactants();
            for(var term:terms.entrySet()) {
                String s=term.getKey();
                double mol=mixture.getMoles(s)+fixed.getOrDefault(s,0.)+scale*moving.getOrDefault(s,0.);
                if (precipitates != null && precipitates.contains(s)) {
                    // 难溶析出沉淀在均相液相中仅以极低饱和溶解度参与反应商（~1e-4 mol），保持量纲一致并推动 Finkelstein 右移
                    mol = Math.min(mol, 1e-4);
                }
                log+=(side==0?1:-1)*term.getValue()*Math.log(Math.max(1e-15,mol)/total);
            }
        }
        return log;
    }

    private static double solveMaxExtentBeforeEquilibrium(ReactionRecord r,Mixture m,double target,double max) {
        if (max<=0) return 0;
        Map<String,Double> unit=new java.util.HashMap<>(r.products());
        r.reactants().forEach((s,c)->unit.merge(s,-c,Double::sum));
        double lo=0,hi=max, goal=Math.log(target);
        for (int i=0;i<26;i++) {
            double mid=0.5*(hi+lo);
            if (logQ(r,m,Map.of(),unit,mid)<=goal) lo=mid;
            else hi=mid;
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

    private static double findPrimaryOrganicReactantMoles(ReactionRecord rxn, Mixture mixture) {
        for (String sm : rxn.reactants().keySet()) {
            if (!WATER.equals(sm) && !HCL.equals(sm)) {
                return mixture.getMoles(sm);
            }
        }
        return 0.0;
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
                && rxn.products().containsKey(HCL);
    }

    private static boolean isLucasChlorination(ReactionRecord rxn, String name) {
        return (name.contains("Lucas 氯代") || name.contains("卢卡斯"))
                && rxn.reactants().containsKey(HCL)
                && rxn.products().containsKey(WATER);
    }
}
