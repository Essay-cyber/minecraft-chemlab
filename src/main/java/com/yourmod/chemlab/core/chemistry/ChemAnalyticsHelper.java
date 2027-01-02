package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 有机化学实验室分析与表征计算核心：
 * - 精确分子量（MW，g/mol）计算（用于分析天平 0.1 mg 级称量）
 * - 极性指数与 TLC Rf 值计算（用于硅胶层析柱分离顺序与 TLC 展开缸斑点迁移）
 * - 酸碱度 pH 值估算（用于 pH 计读数与淬灭终点监测）
 * - 熔点与熔程估算（用于熔点仪，体现杂质导致熔点下降、熔程变宽）
 * - FTIR 红外吸收峰解析（4000~400 cm^-1 官能团特征峰与透过率曲线）
 * - GC-MS 保留时间与 EI 质谱碎片解析（分子离子峰 M+ 与典型有机碎片）
 * - 易升华固体判定 & 马弗炉高温煅烧转化
 */
public final class ChemAnalyticsHelper {
    private ChemAnalyticsHelper() {}

    private static final Map<String, Double> ATOMIC_WEIGHTS = Map.ofEntries(
            Map.entry("H", 1.00794), Map.entry("He", 4.0026), Map.entry("Li", 6.941),
            Map.entry("B", 10.811), Map.entry("C", 12.0107), Map.entry("N", 14.0067),
            Map.entry("O", 15.9994), Map.entry("F", 18.9984), Map.entry("Na", 22.9898),
            Map.entry("Mg", 24.305), Map.entry("Al", 26.9815), Map.entry("Si", 28.0855),
            Map.entry("P", 30.9738), Map.entry("S", 32.065), Map.entry("Cl", 35.453),
            Map.entry("Ar", 39.948), Map.entry("K", 39.0983), Map.entry("Ca", 40.078),
            Map.entry("Ti", 47.867), Map.entry("Cr", 51.9961), Map.entry("Mn", 54.938),
            Map.entry("Fe", 55.845), Map.entry("Co", 58.9332), Map.entry("Ni", 58.6934),
            Map.entry("Cu", 63.546), Map.entry("Zn", 65.38), Map.entry("Br", 79.904),
            Map.entry("Pd", 106.42), Map.entry("Ag", 107.8682), Map.entry("Sn", 118.71),
            Map.entry("I", 126.9045), Map.entry("Pt", 195.084), Map.entry("Hg", 200.59)
    );

    private static final Pattern FORMULA_TOKEN = Pattern.compile("([A-Z][a-z]?)(\\d*)");

    /** 依据分子式或 SMILES 精确估算摩尔质量 (g/mol) */
    public static double estimateMolarMass(String smiles) {
        if (smiles == null || smiles.isBlank()) return 18.015;
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
        if (infoOpt.isPresent()) {
            double fromFormula = parseFormulaMass(infoOpt.get().formula());
            if (fromFormula > 0.5) return fromFormula;
        }
        // 兜底：从 SMILES 粗算重原子质量 + 隐式氢
        double mass = 0.0;
        int heavy = 0;
        for (int i = 0; i < smiles.length(); i++) {
            char c = smiles.charAt(i);
            if (c == 'C' && i + 1 < smiles.length() && smiles.charAt(i + 1) == 'l') {
                mass += 35.453; heavy++; i++;
            } else if (c == 'B' && i + 1 < smiles.length() && smiles.charAt(i + 1) == 'r') {
                mass += 79.904; heavy++; i++;
            } else if (c == 'N' && i + 1 < smiles.length() && smiles.charAt(i + 1) == 'a') {
                mass += 22.99; heavy++; i++;
            } else if (c == 'C' || c == 'c') {
                mass += 13.5; heavy++;
            } else if (c == 'N' || c == 'n') {
                mass += 15.0; heavy++;
            } else if (c == 'O' || c == 'o') {
                mass += 16.5; heavy++;
            } else if (c == 'S' || c == 's') {
                mass += 32.1; heavy++;
            } else if (c == 'F') {
                mass += 19.0; heavy++;
            } else if (c == 'I') {
                mass += 126.9; heavy++;
            } else if (c == 'P') {
                mass += 31.0; heavy++;
            }
        }
        return heavy == 0 ? 40.0 : Math.max(2.0, mass);
    }

    public static double parseFormulaMass(String formula) {
        if (formula == null || formula.isBlank()) return 0.0;
        Matcher m = FORMULA_TOKEN.matcher(formula);
        double total = 0.0;
        while (m.find()) {
            String elem = m.group(1);
            String numStr = m.group(2);
            int count = numStr.isEmpty() ? 1 : Integer.parseInt(numStr);
            total += ATOMIC_WEIGHTS.getOrDefault(elem, 12.0) * count;
        }
        return total;
    }

    /** 计算混合物总质量 (g) */
    public static double computeMixtureMassGrams(Mixture mix) {
        if (mix == null || mix.isEmpty()) return 0.0;
        double sum = 0.0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            sum += e.getValue() * estimateMolarMass(e.getKey());
        }
        return sum;
    }

    /**
     * 计算化合物在正相硅胶上的相对极性指数（0.0 极非极性烷烃 ~ 10.0 强极性无机盐/羧酸/水）。
     * 用于层析柱洗脱顺序与 TLC 薄层色谱 Rf 计算。
     */
    public static double estimatePolarity(String smiles) {
        if (smiles == null || smiles.isBlank()) return 5.0;
        if ("O".equals(smiles)) return 9.2;
        if (smiles.contains("[Na+]") || smiles.contains("[K+]") || smiles.contains("[O-]")
                || smiles.contains("[NH4+]") || smiles.contains("[Cl-]")) {
            return 9.5;
        }
        double score = 0.4;
        String s = smiles;
        int carbons = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 'C' || c == 'c') carbons++;
        }
        // 强极性氢键官能团
        if (s.contains("C(=O)O") || s.contains("OC=O") || s.contains("(=O)O")) score += 4.2;
        else if (s.contains("C(=O)N") || s.contains("NC(=O)")) score += 3.6;
        else if (s.contains("C=O") || s.contains("(=O)")) score += 2.0;

        // 羟基 / 酚羟基
        int oxygens = countChar(s, 'O') + countChar(s, 'o');
        int nitrogens = countChar(s, 'N') + countChar(s, 'n');
        int halogens = countSubstr(s, "Cl") + countSubstr(s, "Br") + countChar(s, 'F') + countChar(s, 'I');

        if (!s.contains("C(=O)O") && s.contains("O") && !s.contains("C=O") && !s.contains("(=O)")) {
            // 醇/酚/醚区分
            if (s.endsWith("O") || s.contains("(O)") || s.startsWith("O")) {
                score += 2.9; // 醇/酚
            } else {
                score += 1.2; // 醚
            }
        }
        if (s.contains("N(=O)=O") || s.contains("[N+](=O)[O-]")) score += 2.2;
        if (s.contains("C#N")) score += 2.3;
        score += Math.min(2.4, oxygens * 0.65);
        score += Math.min(2.6, nitrogens * 0.85);
        score += Math.min(1.0, halogens * 0.25);
        if (s.contains("c")) score += 0.45; // 芳环略增极性
        // 碳链越长极性略降
        score -= Math.min(1.6, Math.max(0, carbons - 3) * 0.14);
        return Math.max(0.15, Math.min(9.8, score));
    }

    /**
     * 计算某化合物在指定展开剂极性（0=纯石油醚, 1=PE:EA 10:1, 2=PE:EA 4:1, 3=PE:EA 1:1, 4=纯EA, 5=DCM:MeOH 10:1）下的 TLC Rf 值。
     */
    public static double computeTlcRf(String smiles, int eluentLevel) {
        double polarity = estimatePolarity(smiles);
        double[] eluentStrength = {1.2, 2.4, 3.6, 5.2, 6.8, 8.6};
        double es = eluentStrength[Math.max(0, Math.min(eluentStrength.length - 1, eluentLevel))];
        // S型映射：极性越低、展开剂越强，Rf 越高
        double delta = es - polarity;
        double rf = 1.0 / (1.0 + Math.exp(-0.58 * delta));
        // 极高极性盐类几乎留在原点
        if (polarity >= 9.0 && eluentLevel < 5) {
            rf = Math.min(rf, 0.05);
        }
        return Math.max(0.03, Math.min(0.95, rf));
    }

    /**
     * 估算混合物的表观 pH 值（0.0 ~ 14.0）。
     * 若完全不含水与可解离酸碱，标记为有机中性（约 7.0）。
     */
    public static double estimateMixturePh(Mixture mix) {
        if (mix == null || mix.isEmpty()) return 7.00;
        double acidPower = 0.0;
        double basePower = 0.0;
        double totalVol = Math.max(0.1, mix.getTotalMoles());

        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            // 强酸（同时兼容 reactions.db 规范主键与常见替代写法）
            if (smi.equals("Cl") || smi.equals("Br") || smi.equals("I")
                    || smi.equals("O=S(=O)(O)O") || smi.equals("OS(=O)(=O)O") || smi.equals("O=[N+]([O-])O")
                    || smi.equals("[O-][Cl+3]([O-])([O-])O") || smi.equals("O=Cl(=O)(=O)O")
                    || smi.equals("O=S(=O)(O)C(F)(F)F")) {
                acidPower += mol * 1.2;
            } else if (smi.contains("C(=O)O") || smi.equals("O=CO") || smi.equals("OC=O") || smi.contains("S(=O)(=O)O")
                    || smi.equals("O=P(O)(O)O") || smi.equals("OP(=O)(O)O")) {
                // 弱酸 / 羧酸 / 磷酸
                acidPower += mol * 0.015;
            } else if (smi.equals("Oc1ccccc1") || smi.contains("c1ccc(O)cc1")) {
                // 酚类极弱酸
                acidPower += mol * 0.0005;
            } else if (smi.equals("[OH-].[Na+]") || smi.equals("[Na+].[OH-]") || smi.equals("[OH-].[K+]")
                    || smi.equals("[K+].[OH-]") || smi.equals("[Li+].[OH-]") || smi.equals("[OH-].[Li+]")
                    || smi.equals("[OH-]") || smi.contains("[Na+].[O-]")) {
                // 强碱
                basePower += mol * 1.2;
            } else if (smi.equals("N") || smi.contains("CCN") || smi.contains("CN(")
                    || smi.equals("c1ccncc1") || smi.equals("c1c[nH]cn1")
                    || smi.equals("O=C([O-])[O-].[Na+].[Na+]") || smi.equals("O=C([O-])[O-].[K+].[K+]")
                    || smi.equals("O=C([O-])O.[Na+]") || smi.equals("O=C(O)[O-].[Na+]")
                    || smi.contains("[O-]C(=O)")) {
                // 弱碱 / 胺 / 吡啶 / 咪唑 / 碳酸盐
                basePower += mol * 0.012;
            }
        }

        double net = (acidPower - basePower) / totalVol;
        if (Math.abs(net) < 1e-6) return 7.00;
        if (net > 0) {
            double hConc = Math.max(1e-7, Math.min(3.0, net));
            return Math.max(0.20, Math.min(6.95, -Math.log10(hConc)));
        } else {
            double ohConc = Math.max(1e-7, Math.min(3.0, -net));
            return Math.max(7.05, Math.min(13.80, 14.0 + Math.log10(ohConc)));
        }
    }

    /** 熔点测定结果（初熔、终熔、纯度评价） */
    public record MeltingPointResult(double onsetC, double clearC, boolean isLiquidAtRoomTemp, String primaryName, String purityNote) {}

    public static MeltingPointResult estimateMeltingPoint(Mixture mix) {
        if (mix == null || mix.isEmpty()) {
            return new MeltingPointResult(25.0, 25.0, true, "空样品", "无样品");
        }
        String primary = null;
        double maxMol = -1.0;
        double total = mix.getTotalMoles();
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            if (e.getValue() > maxMol) {
                maxMol = e.getValue();
                primary = e.getKey();
            }
        }
        if (primary == null) {
            return new MeltingPointResult(25.0, 25.0, true, "空样品", "无样品");
        }
        double purity = total > 0 ? (maxMol / total) : 1.0;
        String name = ChemDatabase.getInstance().getCompound(primary)
                .map(CompoundInfo::nameZh).orElse(primary);
        double pureMpC = estimatePureMeltingPointC(primary);
        if (pureMpC < 26.0) {
            return new MeltingPointResult(pureMpC, pureMpC + 0.5, true, name, "常温液态/低熔点");
        }
        // 拉乌尔定律模拟：杂质降低熔点并拉宽熔程
        double impurity = 1.0 - purity;
        double depression = impurity * 38.0;
        double range = 0.8 + impurity * 22.0;
        double onset = Math.max(26.0, pureMpC - depression - range * 0.65);
        double clear = onset + range;
        String note;
        if (impurity < 0.02) note = "熔程锐利 (<1.5°C)，高纯品";
        else if (impurity < 0.10) note = "熔程略宽，含少量杂质";
        else note = "熔点明显降低且熔程宽，粗品混合物";
        return new MeltingPointResult(onset, clear, false, name, note);
    }

    public static double estimatePureMeltingPointC(String smiles) {
        if (smiles == null) return 20.0;
        // 优先采用数据库中的权威/校准熔点，保持熔点仪与全局物性显示完全一致
        Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(smiles);
        if (info.isPresent()) {
            double mpK = info.get().meltingPointK();
            if (Double.isFinite(mpK) && mpK > 1.0) {
                return mpK - 273.15;
            }
        }
        // 库外分子回退到常见经典有机固体参考熔点（°C）
        Map<String, Double> known = Map.ofEntries(
                Map.entry("O=C(O)c1ccccc1", 122.4),      // 苯甲酸
                Map.entry("CC(=O)Oc1ccccc1C(=O)O", 136.0), // 阿司匹林
                Map.entry("O=C(O)c1ccccc1O", 158.6),     // 水杨酸
                Map.entry("c1ccc2ccccc2c1", 80.2),       // 萘
                Map.entry("CC1(C)C2CCC1(C)C(=O)C2", 175.0), // 樟脑
                Map.entry("Oc1ccccc1", 40.9),            // 苯酚
                Map.entry("CC(=O)Nc1ccc(O)cc1", 169.0),  // 对乙酰氨基酚
                Map.entry("CC(=O)Nc1ccccc1", 114.3),     // 乙酰苯胺
                Map.entry("O=C(c1ccccc1)c1ccccc1", 48.5),// 二苯甲酮
                Map.entry("Cn1cnc2c1c(=O)n(C)c(=O)n2C", 235.0), // 咖啡因
                Map.entry("O=C(O)C=Cc1ccccc1", 133.0),   // 肉桂酸
                Map.entry("Nc1ccc(C(=O)O)cc1", 187.0),   // 对氨基苯甲酸
                Map.entry("O=[N+]([O-])c1ccc(O)cc1", 114.0),
                Map.entry("II", 113.7),                  // 碘单质
                Map.entry("c1ccc2cc3ccccc3cc2c1", 216.0),// 蒽
                Map.entry("NC(N)=O", 133.0),             // 尿素（DB 主键）
                Map.entry("O=C(N)N", 133.0),             // 尿素（兼容旧写法）
                Map.entry("O=C(O)CCC(=O)O", 185.0),      // 丁二酸
                Map.entry("O=C(O)C(=O)O", 189.5),        // 草酸
                Map.entry("OCC1OC(O)C(O)C(O)C1O", 146.0) // 葡萄糖
        );
        if (known.containsKey(smiles)) return known.get(smiles);
        if (info.isPresent()) {
            double bpC = info.get().boilingPointK() - 273.15;
            if (bpC < 155.0) return Math.min(20.0, bpC - 110.0);
            // 高沸点芳香/氢键化合物估算为固体
            double mp = (bpC - 135.0) * 0.72;
            if (smiles.contains("C(=O)O") || smiles.contains("C(=O)N")) mp += 45.0;
            if (smiles.contains("c1")) mp += 18.0;
            return Math.max(-20.0, Math.min(340.0, mp));
        }
        double mw = estimateMolarMass(smiles);
        return mw > 140 ? Math.min(260.0, (mw - 100.0) * 0.85) : 10.0;
    }

    /** 判断某化合物是否为典型可升华固体 */
    public static boolean isSublimableSolid(String smiles) {
        if (smiles == null) return false;
        if (smiles.equals("c1ccc2ccccc2c1") // 萘
                || smiles.equals("CC1(C)C2CCC1(C)C(=O)C2") // 樟脑
                || smiles.equals("O=C(O)c1ccccc1") // 苯甲酸
                || smiles.equals("O=C(O)c1ccccc1O") // 水杨酸
                || smiles.equals("II") // 碘
                || smiles.equals("Cn1cnc2c1c(=O)n(C)c(=O)n2C") // 咖啡因
                || smiles.equals("c1ccc2cc3ccccc3cc2c1") // 蒽
                || smiles.equals("Clc1ccc(Cl)cc1") // 对二氯苯
                || smiles.equals("O=C(O)C=Cc1ccccc1") // 肉桂酸
                || smiles.equals("CC(=O)Nc1ccccc1")) {
            return true;
        }
        double mp = estimatePureMeltingPointC(smiles);
        double mw = estimateMolarMass(smiles);
        // 中小分子刚性芳环固体也可真空/缓热升华
        return mp >= 55.0 && mp <= 240.0 && mw >= 90.0 && mw <= 260.0 && smiles.contains("c");
    }

    /** 红外吸收峰记录：波数 (cm^-1)、峰强 (0.1~0.95)、半高宽、官能团归属 */
    public record IrPeak(double wavenumber, double intensity, double width, String label) {}

    /**
     * 解析混合物的 FTIR 特征吸收峰（4000 ~ 400 cm^-1）
     */
    public static List<IrPeak> computeIrSpectrum(Mixture mix) {
        List<IrPeak> peaks = new ArrayList<>();
        if (mix == null || mix.isEmpty()) return peaks;
        double total = Math.max(1e-6, mix.getTotalMoles());

        Map<String, IrPeak> merged = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String s = e.getKey();
            double weight = Math.max(0.28, Math.min(1.0, e.getValue() / total * 1.4));

            boolean hasCOOH = s.contains("C(=O)O") || s.contains("OC=O");
            boolean hasAmide = s.contains("C(=O)N") || s.contains("NC(=O)");
            boolean hasCarbonyl = s.contains("C=O") || s.contains("(=O)");
            boolean hasOH = s.equals("O") || hasCOOH || (!hasCarbonyl && (s.endsWith("O") || s.contains("(O)") || s.startsWith("O")));
            boolean hasNH = s.equals("N") || s.contains("N") && !s.contains("N(=O)") && !s.contains("C#N") && !s.contains("[N+]");
            boolean hasNitrile = s.contains("C#N");
            boolean hasAlkyne = s.contains("C#C");
            boolean hasAromatic = s.contains("c");
            boolean hasAlkene = s.contains("C=C");
            boolean hasNitro = s.contains("N(=O)=O") || s.contains("[N+](=O)[O-]");
            boolean hasCO = s.contains("O") && !s.equals("O");
            boolean hasCl = s.contains("Cl");
            boolean hasBr = s.contains("Br");
            boolean hasSp3CH = s.contains("C");

            if (hasOH) {
                addIrPeak(merged, "OH", new IrPeak(hasCOOH ? 3050 : 3340, 0.78 * weight, hasCOOH ? 220 : 140,
                        hasCOOH ? "O-H (羧酸宽峰)" : "O-H 伸缩"));
            }
            if (hasNH) {
                addIrPeak(merged, "NH", new IrPeak(3380, 0.58 * weight, 75, "N-H 伸缩"));
            }
            if (hasAromatic || hasAlkene) {
                addIrPeak(merged, "sp2CH", new IrPeak(3060, 0.38 * weight, 42, "=C-H / Ar-H"));
            }
            if (hasSp3CH) {
                addIrPeak(merged, "sp3CH", new IrPeak(2935, 0.62 * weight, 65, "C-H (sp3)"));
            }
            if (hasNitrile) {
                addIrPeak(merged, "CN", new IrPeak(2245, 0.68 * weight, 28, "C≡N 伸缩"));
            }
            if (hasAlkyne) {
                addIrPeak(merged, "CC3", new IrPeak(2140, 0.48 * weight, 30, "C≡C 伸缩"));
            }
            if (hasCarbonyl) {
                double wn = hasAmide ? 1665 : (hasCOOH ? 1712 : (s.contains("C(=O)OC") ? 1740 : 1718));
                String lbl = hasAmide ? "C=O (酰胺)" : (hasCOOH ? "C=O (羧酸)" : (s.contains("C(=O)OC") ? "C=O (酯)" : "C=O (醛/酮)"));
                addIrPeak(merged, "CO2", new IrPeak(wn, 0.90 * weight, 34, lbl));
            }
            if (hasAlkene) {
                addIrPeak(merged, "CC2", new IrPeak(1642, 0.50 * weight, 32, "C=C 伸缩"));
            }
            if (hasAromatic) {
                addIrPeak(merged, "Ar1", new IrPeak(1600, 0.54 * weight, 28, "芳环骨架"));
                addIrPeak(merged, "Ar2", new IrPeak(1495, 0.62 * weight, 28, "芳环 C=C"));
                addIrPeak(merged, "ArOut", new IrPeak(750, 0.68 * weight, 34, "Ar-H 面外弯曲"));
            }
            if (hasNitro) {
                addIrPeak(merged, "NO2a", new IrPeak(1525, 0.84 * weight, 32, "NO2 反对称"));
                addIrPeak(merged, "NO2s", new IrPeak(1350, 0.80 * weight, 32, "NO2 对称"));
            }
            if (hasSp3CH) {
                addIrPeak(merged, "CHb", new IrPeak(1455, 0.45 * weight, 36, "C-H 弯曲"));
            }
            if (hasCO) {
                addIrPeak(merged, "CO1", new IrPeak(1160, 0.66 * weight, 55, "C-O 伸缩"));
            }
            if (hasCl) {
                addIrPeak(merged, "CCl", new IrPeak(730, 0.64 * weight, 36, "C-Cl 伸缩"));
            }
            if (hasBr) {
                addIrPeak(merged, "CBr", new IrPeak(610, 0.60 * weight, 36, "C-Br 伸缩"));
            }
        }
        peaks.addAll(merged.values());
        peaks.sort(Comparator.comparingDouble(IrPeak::wavenumber).reversed());
        return peaks;
    }

    private static void addIrPeak(Map<String, IrPeak> map, String key, IrPeak p) {
        IrPeak old = map.get(key);
        if (old == null || p.intensity() > old.intensity()) {
            map.put(key, p);
        }
    }

    /** 给定波数 (4000~400)，计算叠加后的透过率 (0.05 ~ 0.98) */
    public static double sampleIrTransmittance(List<IrPeak> peaks, double wavenumber) {
        double absorbance = 0.025;
        for (IrPeak p : peaks) {
            double dx = (wavenumber - p.wavenumber()) / Math.max(15.0, p.width());
            // Lorentzian 洛伦兹线型，真实红外峰形
            absorbance += p.intensity() / (1.0 + dx * dx);
        }
        return Math.max(0.05, Math.min(0.98, 1.0 - Math.min(0.94, absorbance * 0.92)));
    }

    /** GC-MS 单个色谱峰及其 EI 质谱碎片 */
    public record MsFragment(int mz, double relIntensity, String note) {}
    public record GcPeak(String smiles, String nameZh, double retentionMin, double areaPct, int molecularIon, List<MsFragment> fragments) {}

    /**
     * 解析混合物的 GC-MS 总离子流色谱峰与各组分的 EI 质谱图
     */
    public static List<GcPeak> computeGcMs(Mixture mix) {
        List<GcPeak> result = new ArrayList<>();
        if (mix == null || mix.isEmpty()) return result;
        double totalMol = Math.max(1e-6, mix.getTotalMoles());

        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            // 无机盐不气化，跳过
            if (smi.contains("[Na+]") || smi.contains("[K+]") || smi.contains("[Ca2+]")) continue;

            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smi);
            String name = infoOpt.map(CompoundInfo::nameZh).orElse(smi);
            double bpC = infoOpt.map(i -> i.boilingPointK() - 273.15).orElse(120.0);
            int mw = Math.max(2, (int) Math.round(estimateMolarMass(smi)));
            // 保留时间 (1.2 ~ 24.0 min) 与沸点正相关
            double rt = Math.max(1.2, Math.min(24.0, 1.5 + Math.max(0.0, bpC - 20.0) * 0.068 + estimatePolarity(smi) * 0.25));
            double pct = (mol / totalMol) * 100.0;

            List<MsFragment> frags = buildMsFragments(smi, mw);
            result.add(new GcPeak(smi, name, rt, pct, mw, frags));
        }
        result.sort(Comparator.comparingDouble(GcPeak::retentionMin));
        return result;
    }

    private static List<MsFragment> buildMsFragments(String smi, int mw) {
        Map<Integer, MsFragment> map = new TreeMap<>();
        // 分子离子峰 M+
        map.put(mw, new MsFragment(mw, smi.contains("c") ? 0.85 : 0.42, "M+"));
        if (smi.contains("Cl") && mw > 36) {
            map.put(mw + 2, new MsFragment(mw + 2, 0.28, "M+2 (37Cl)"));
            if (mw > 36) map.put(mw - 35, new MsFragment(mw - 35, 0.88, "M-Cl"));
        }
        if (smi.contains("Br") && mw > 80) {
            map.put(mw + 2, new MsFragment(mw + 2, 0.40, "M+2 (81Br)"));
            map.put(mw - 79, new MsFragment(mw - 79, 0.92, "M-Br"));
        }
        if (mw > 20 && smi.contains("C")) {
            map.put(mw - 15, new MsFragment(mw - 15, 0.55, "M-CH3"));
        }
        if (mw > 25 && (smi.contains("O") && !smi.equals("O"))) {
            map.put(mw - 17, new MsFragment(mw - 17, 0.48, "M-OH"));
            map.put(mw - 18, new MsFragment(mw - 18, 0.65, "M-H2O"));
        }
        if (smi.contains("CC(=O)")) {
            map.put(43, new MsFragment(43, 1.00, "CH3CO+"));
        }
        if (smi.contains("c1ccccc1")) {
            map.put(77, new MsFragment(77, 0.78, "C6H5+"));
            if (smi.contains("Cc1ccccc1") || smi.contains("c1ccccc1C")) {
                map.put(91, new MsFragment(91, 1.00, "C7H7+ 䓬离子"));
            }
            if (smi.contains("C(=O)c1ccccc1") || smi.contains("c1ccccc1C=O")) {
                map.put(105, new MsFragment(105, 1.00, "PhCO+"));
            }
        }
        if (mw > 45 && !map.values().stream().anyMatch(f -> f.relIntensity() >= 0.99)) {
            int baseMz = Math.max(15, mw > 60 ? (smi.contains("O") ? 45 : 43) : mw);
            map.put(baseMz, new MsFragment(baseMz, 1.00, baseMz == mw ? "M+ (基峰)" : "特征基峰"));
        }
        return new ArrayList<>(map.values());
    }

    private static int countChar(String s, char ch) {
        int c = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == ch) c++;
        return c;
    }

    private static int countSubstr(String s, String sub) {
        int idx = 0, c = 0;
        while ((idx = s.indexOf(sub, idx)) >= 0) { c++; idx += sub.length(); }
        return c;
    }
}
