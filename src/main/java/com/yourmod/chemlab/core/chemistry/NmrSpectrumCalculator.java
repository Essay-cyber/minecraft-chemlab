package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Atom;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 600 MHz 超导核磁共振波谱（¹H NMR & ¹³C NMR）真实分子图论计算引擎：
 * - 4 轮 Weisfeiler-Lehman (WL) 拓扑对称等价分组（苯 6H 单峰、丙酮 6H 单峰、对硝基氯苯 2 组 2H 芳香双峰等）
 * - Shoolery / Pretsch 取代基化学位移增量模型（含芳环 o/m/p 定位与杂芳环修正）
 * - 基于相邻 3 键碳上非等价质子数的 n+1 自旋-自旋裂分与典型 J 偶合常数
 * - 支持 CDCl3 / DMSO-d6 / D2O / CD3OD 氘代溶剂残余峰与活泼氢 (OH/NH/SH) 氘代交换
 * - 高分辨洛伦兹谱线采样器（按帕斯卡三角展开多重峰子谱线）
 */
public final class NmrSpectrumCalculator {
    public static final double DEFAULT_FIELD_MHZ = 600.0;

    private NmrSpectrumCalculator() {}

    public enum NmrSolvent {
        CDCL3("CDCl₃", 7.26, "s", 77.16, 3, false),
        DMSO_D6("DMSO-d₆", 2.50, "quint", 39.52, 7, false),
        D2O("D₂O", 4.79, "s", -1.0, 0, true),
        CD3OD("CD₃OD", 3.31, "quint", 49.00, 7, true);

        private final String label;
        private final double hPpm;
        private final String hMult;
        private final double cPpm;
        private final int cMult;
        private final boolean exchangesLabileH;

        NmrSolvent(String label, double hPpm, String hMult, double cPpm, int cMult, boolean exchangesLabileH) {
            this.label = label;
            this.hPpm = hPpm;
            this.hMult = hMult;
            this.cPpm = cPpm;
            this.cMult = cMult;
            this.exchangesLabileH = exchangesLabileH;
        }

        public String label() { return label; }
        public double hPpm() { return hPpm; }
        public String hMult() { return hMult; }
        public double cPpm() { return cPpm; }
        public int cMult() { return cMult; }
        public boolean exchangesLabileH() { return exchangesLabileH; }

        public NmrSolvent next() {
            NmrSolvent[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public record ProtonPeak(
            double ppm,
            String multiplicity,
            double jHz,
            double integration,
            int rawHCount,
            String groupLabel,
            String compoundName,
            String smiles,
            boolean exchangeable,
            boolean isSolvent
    ) {}

    public record CarbonPeak(
            double ppm,
            int carbonCount,
            String groupLabel,
            String compoundName,
            String smiles,
            boolean isSolvent
    ) {}

    public record NmrResult(
            List<ProtonPeak> hPeaks,
            List<CarbonPeak> cPeaks,
            NmrSolvent solvent,
            double totalOrganicMoles
    ) {}

    /** 计算任意混合物在指定氘代溶剂下的 ¹H 与 ¹³C NMR 波谱 */
    public static NmrResult computeMixtureNmr(Mixture mixture, NmrSolvent solvent) {
        if (solvent == null) solvent = NmrSolvent.CDCL3;
        List<ProtonPeak> hPeaks = new ArrayList<>();
        List<CarbonPeak> cPeaks = new ArrayList<>();

        // 添加氘代溶剂残余峰
        hPeaks.add(new ProtonPeak(
                solvent.hPpm(), solvent.hMult(), solvent == NmrSolvent.CDCL3 || solvent == NmrSolvent.D2O ? 0.0 : 1.8,
                0.0, 0, solvent.label() + " 溶剂残余峰", solvent.label(), "", false, true
        ));
        if (solvent.cPpm() > 0.0) {
            cPeaks.add(new CarbonPeak(
                    solvent.cPpm(), solvent.cMult(), solvent.label() + " 溶剂峰", solvent.label(), "", true
            ));
        }

        if (mixture == null || mixture.isEmpty()) {
            return new NmrResult(hPeaks, cPeaks, solvent, 0.0);
        }

        // 先筛选含有机碳原子或可用质子的分子组分并累计摩尔数
        Map<String, Double> validSpecies = new LinkedHashMap<>();
        double totalMoles = 0.0;
        for (String smi : mixture.getPresentSpecies()) {
            double mol = mixture.getMoles(smi);
            if (mol <= 1e-6) continue;
            if (smi.equals("O") || smi.equals("[H]O[H]") || smi.equals("H2O")) continue;
            MolGraph g = safeParse(smi);
            if (g == null || !hasCarbon(g)) continue;
            validSpecies.put(smi, mol);
            totalMoles += mol;
        }

        if (totalMoles <= 1e-9) {
            return new NmrResult(hPeaks, cPeaks, solvent, 0.0);
        }

        // 如果只有单一有机组分，积分直接等于实际氢数（如乙醇 CH3=3, CH2=2, OH=1）
        // 若为混合物，按摩尔分数放大到以最大摩尔组分 1.0 为基准，方便直接读出转化率
        double refMoles = (validSpecies.size() == 1)
                ? validSpecies.values().iterator().next()
                : validSpecies.values().stream().mapToDouble(Double::doubleValue).max().orElse(1.0);

        for (Map.Entry<String, Double> entry : validSpecies.entrySet()) {
            String smi = entry.getKey();
            double mol = entry.getValue();
            double scale = mol / refMoles;
            String name = resolveCompoundName(smi);
            MolGraph g = safeParse(smi);
            if (g == null) continue;

            computeSingleMolecule(g, smi, name, scale, solvent, hPeaks, cPeaks);
        }

        hPeaks.sort(Comparator.comparingDouble(ProtonPeak::ppm).reversed());
        cPeaks.sort(Comparator.comparingDouble(CarbonPeak::ppm).reversed());
        return new NmrResult(hPeaks, cPeaks, solvent, totalMoles);
    }

    /** 便捷单分子计算方法 */
    public static NmrResult computeSingleNmr(String smiles, NmrSolvent solvent) {
        Mixture m = new Mixture();
        m.addSpecies(smiles, 1.0, 298.15);
        return computeMixtureNmr(m, solvent);
    }

    /** 采样 ¹H NMR 高分辨洛伦兹谱线强度（ppm 单位，按帕斯卡三角展开多重峰子峰） */
    public static double sampleProtonIntensity(List<ProtonPeak> peaks, double ppm, double fieldMHz) {
        if (peaks == null || peaks.isEmpty()) return 0.0;
        double fMhz = Math.max(60.0, fieldMHz);
        double total = 0.0;
        for (ProtonPeak p : peaks) {
            double jPpm = (p.jHz() > 0.0) ? (p.jHz() / fMhz) : 0.0;
            double amp = p.isSolvent() ? 0.35 : Math.max(0.25, p.integration());
            double gamma = p.isSolvent() ? 0.012 : (p.multiplicity().startsWith("br") ? 0.055 : 0.010);

            String mult = p.multiplicity();
            int nLines = switch (mult) {
                case "d" -> 2;
                case "t" -> 3;
                case "q" -> 4;
                case "quint" -> 5;
                case "sext" -> 6;
                case "sept" -> 7;
                case "dd" -> -2;
                case "m" -> -3;
                default -> 1;
            };

            if (nLines == 1 || jPpm < 1e-5) {
                double d = (ppm - p.ppm()) / gamma;
                total += amp / (1.0 + d * d);
            } else if (nLines == -2) {
                // 双重双重峰 (dd): 两组不同 J
                double j1 = jPpm;
                double j2 = jPpm * 0.28;
                double[] offsets = {-0.5 * j1 - 0.5 * j2, -0.5 * j1 + 0.5 * j2, 0.5 * j1 - 0.5 * j2, 0.5 * j1 + 0.5 * j2};
                for (double off : offsets) {
                    double d = (ppm - (p.ppm() + off)) / gamma;
                    total += (amp * 0.25) / (1.0 + d * d);
                }
            } else if (nLines == -3) {
                // 复杂多重峰 (m): 5 条柔和子峰
                double[] w = {0.10, 0.22, 0.36, 0.22, 0.10};
                double step = Math.max(jPpm, 0.012);
                for (int i = 0; i < 5; i++) {
                    double off = (i - 2) * step;
                    double d = (ppm - (p.ppm() + off)) / (gamma * 1.35);
                    total += (amp * w[i]) / (1.0 + d * d);
                }
            } else {
                // 标准帕斯卡三角二项展开
                int[] binom = binomialRow(nLines - 1);
                double sumW = 1 << (nLines - 1);
                double startOff = -0.5 * (nLines - 1) * jPpm;
                for (int i = 0; i < nLines; i++) {
                    double off = startOff + i * jPpm;
                    double d = (ppm - (p.ppm() + off)) / gamma;
                    total += (amp * (binom[i] / sumW)) / (1.0 + d * d);
                }
            }
        }
        return total;
    }

    /** 采样 ¹³C NMR 质子去偶谱线强度 */
    public static double sampleCarbonIntensity(List<CarbonPeak> peaks, double ppm) {
        if (peaks == null || peaks.isEmpty()) return 0.0;
        double total = 0.0;
        for (CarbonPeak p : peaks) {
            if (p.isSolvent()) {
                int mult = Math.max(1, p.carbonCount());
                double jPpm = (mult == 3) ? 0.21 : 0.14; // CDCl3 三重峰 ~32 Hz / 151 MHz
                double start = -0.5 * (mult - 1) * jPpm;
                for (int i = 0; i < mult; i++) {
                    double d = (ppm - (p.ppm() + start + i * jPpm)) / 0.16;
                    total += 0.42 / (1.0 + d * d);
                }
            } else {
                double amp = Math.min(2.2, 0.65 + 0.35 * p.carbonCount());
                double d = (ppm - p.ppm()) / 0.22;
                total += amp / (1.0 + d * d);
            }
        }
        return total;
    }

    // ==================== 核心单分子图论解析 ====================

    private static void computeSingleMolecule(MolGraph g, String smiles, String compoundName,
                                              double scale, NmrSolvent solvent,
                                              List<ProtonPeak> hOut, List<CarbonPeak> cOut) {
        int n = g.atoms.size();
        if (n == 0) return;

        // 对非离子主有机碎片进行计算（剔除孤立无机抗衡离子如 Na+, Cl-, Br- 等）
        int[] hCount = new int[n];
        for (int i = 0; i < n; i++) {
            Atom a = g.atoms.get(i);
            if ("H".equals(a.symbol)) {
                hCount[i] = 0;
            } else {
                hCount[i] = Math.max(0, g.implicitHydrogens(i));
                // 累加显式连接的 H 原子数
                for (int nb : g.neighborsOf(i)) {
                    if ("H".equals(g.atoms.get(nb).symbol)) {
                        hCount[i]++;
                    }
                }
            }
        }

        // 4 轮 Weisfeiler-Lehman 拓扑对称等价类哈希
        String[] eqClass = computeWeisfeilerLehmanClasses(g, hCount, 4);

        // 查找小环（3~7 元环），重点识别 6 元苯环与杂芳环
        List<List<Integer>> rings = findSmallRings(g);
        List<List<Integer>> aromSixRings = new ArrayList<>();
        Set<Integer> aromRingAtoms = new HashSet<>();
        for (List<Integer> ring : rings) {
            if (isAromaticRing(g, ring)) {
                aromRingAtoms.addAll(ring);
                if (ring.size() == 6) aromSixRings.add(ring);
            }
        }

        // 按对称等价类汇总碳与杂原子
        Map<String, List<Integer>> carbonGroups = new LinkedHashMap<>();
        Map<String, List<Integer>> heteroHGroups = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            Atom a = g.atoms.get(i);
            if ("C".equals(a.symbol)) {
                carbonGroups.computeIfAbsent(eqClass[i], k -> new ArrayList<>()).add(i);
            } else if (("O".equals(a.symbol) || "N".equals(a.symbol) || "S".equals(a.symbol)) && hCount[i] > 0) {
                heteroHGroups.computeIfAbsent(eqClass[i], k -> new ArrayList<>()).add(i);
            }
        }

        // 1. 生成 ¹³C NMR 信号（质子去偶）
        for (List<Integer> group : carbonGroups.values()) {
            int rep = group.get(0);
            int cCount = group.size();
            double cPpm = predictCarbonShift(g, rep, hCount, aromSixRings, aromRingAtoms);
            String label = describeCarbonGroup(g, rep, hCount, aromRingAtoms);
            cOut.add(new CarbonPeak(clamp(cPpm, 0.0, 222.0), cCount, label, compoundName, smiles, false));
        }

        // 2. 生成碳上 ¹H NMR 信号
        for (List<Integer> group : carbonGroups.values()) {
            int rep = group.get(0);
            int hPerAtom = hCount[rep];
            if (hPerAtom <= 0) continue;
            int totalH = hPerAtom * group.size();
            double hPpm = predictProtonShiftOnCarbon(g, rep, hCount, aromSixRings, aromRingAtoms);
            Splitting split = predictSplitting(g, rep, hCount, eqClass, aromRingAtoms);
            String label = describeProtonGroupOnCarbon(g, rep, hCount, aromRingAtoms);
            hOut.add(new ProtonPeak(
                    clamp(hPpm, 0.0, 13.0),
                    split.mult(), split.jHz(),
                    totalH * scale, totalH,
                    label, compoundName, smiles, false, false
            ));
        }

        // 3. 生成杂原子活泼氢信号（D2O / CD3OD 中发生氘代交换消失）
        if (!solvent.exchangesLabileH()) {
            for (List<Integer> group : heteroHGroups.values()) {
                int rep = group.get(0);
                int totalH = hCount[rep] * group.size();
                double ppm = predictLabileProtonShift(g, rep, aromSixRings, aromRingAtoms);
                String label = describeLabileGroup(g, rep, aromRingAtoms);
                hOut.add(new ProtonPeak(
                        clamp(ppm, 0.5, 13.0),
                        "br s", 0.0,
                        totalH * scale, totalH,
                        label, compoundName, smiles, true, false
                ));
            }
        }
    }

    private static String[] computeWeisfeilerLehmanClasses(MolGraph g, int[] hCount, int rounds) {
        int n = g.atoms.size();
        String[] labels = new String[n];
        for (int i = 0; i < n; i++) {
            Atom a = g.atoms.get(i);
            labels[i] = a.symbol + (a.aromatic ? "a" : "") + ":" + hCount[i] + ":" + a.charge + ":" + g.neighborsOf(i).size();
        }
        for (int r = 0; r < rounds; r++) {
            String[] next = new String[n];
            for (int i = 0; i < n; i++) {
                List<String> nbTags = new ArrayList<>();
                for (Bond b : g.bondsOf(i)) {
                    int other = b.other(i);
                    if ("H".equals(g.atoms.get(other).symbol)) continue;
                    nbTags.add(b.order + "(" + labels[other] + ")");
                }
                Collections.sort(nbTags);
                next[i] = labels[i] + "|" + String.join(",", nbTags);
            }
            // 压缩为短整数 ID，防止多轮后字符串指数膨胀
            Map<String, Integer> map = new HashMap<>();
            int id = 0;
            for (int i = 0; i < n; i++) {
                int assigned = map.computeIfAbsent(next[i], k -> map.size());
                labels[i] = String.valueOf(assigned);
                id = Math.max(id, assigned);
            }
        }
        return labels;
    }

    // ==================== 化学位移预测规则 ====================

    private static double predictProtonShiftOnCarbon(MolGraph g, int c, int[] hCount,
                                                     List<List<Integer>> aromSixRings, Set<Integer> aromRingAtoms) {
        Atom a = g.atoms.get(c);
        int hc = hCount[c];

        // 1. 芳香碳上的 H (Ar-H)
        if (a.aromatic || aromRingAtoms.contains(c)) {
            double shift = 7.26;
            List<Integer> ring = findContainingSixRing(aromSixRings, c);
            if (ring != null) {
                for (int pos = 0; pos < 6; pos++) {
                    int rc = ring.get(pos);
                    if (rc == c) continue;
                    // 杂芳环修正（如吡啶 α/β/γ 位）
                    String sym = g.atoms.get(rc).symbol;
                    int dist = ringDist(ring.indexOf(c), pos, 6);
                    if ("N".equals(sym)) {
                        shift += (dist == 1) ? 1.32 : (dist == 2 ? -0.02 : 0.34);
                        continue;
                    }
                    // 取代基邻/间/对位 Pretsch 增量
                    for (Bond b : g.bondsOf(rc)) {
                        int sub = b.other(rc);
                        if (ring.contains(sub) || "H".equals(g.atoms.get(sub).symbol)) continue;
                        double[] omp = getAromaticHIncrement(g, sub, rc);
                        shift += (dist == 1) ? omp[0] : (dist == 2 ? omp[1] : omp[2]);
                    }
                }
            } else {
                // 5 元杂芳环（呋喃/吡咯/噻吩）
                shift = 6.65;
                for (int nb : g.neighborsOf(c)) {
                    String s = g.atoms.get(nb).symbol;
                    if ("O".equals(s)) shift += 0.72;
                    else if ("S".equals(s)) shift += 0.58;
                    else if ("N".equals(s)) shift += 0.15;
                }
            }
            return shift;
        }

        // 2. 羰基醛基 -CHO
        if (hasDoubleBondTo(g, c, "O") && hc >= 1) {
            for (int nb : g.neighborsOf(c)) {
                if ("C".equals(g.atoms.get(nb).symbol) && (g.atoms.get(nb).aromatic || aromRingAtoms.contains(nb))) {
                    return 10.02; // 芳醛
                }
            }
            return 9.75; // 脂肪醛
        }

        // 3. 炔烃 ≡CH
        if (hasTripleBondTo(g, c, "C")) {
            return 2.55;
        }

        // 4. 烯烃 =CH / =CH2
        if (hasDoubleBondTo(g, c, "C")) {
            double shift = (hc == 2) ? 5.05 : 5.45;
            for (Bond b : g.bondsOf(c)) {
                if (b.order != 1) continue;
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("H".equals(na.symbol)) continue;
                if (na.aromatic || aromRingAtoms.contains(nb)) shift += 1.25;
                else if ("O".equals(na.symbol)) shift += 1.20;
                else if ("N".equals(na.symbol)) shift += 0.90;
                else if ("Cl".equals(na.symbol)) shift += 0.98;
                else if ("Br".equals(na.symbol)) shift += 0.95;
                else if ("C".equals(na.symbol) && hasDoubleBondTo(g, nb, "O")) shift += 0.92;
                else if ("C".equals(na.symbol)) shift += 0.25;
            }
            // 对侧烯碳上的吸电子/共轭基团微调
            for (Bond b : g.bondsOf(c)) {
                if (b.order == 2 && "C".equals(g.atoms.get(b.other(c)).symbol)) {
                    int otherC = b.other(c);
                    for (Bond b2 : g.bondsOf(otherC)) {
                        if (b2.order != 1) continue;
                        int sub = b2.other(otherC);
                        Atom sa = g.atoms.get(sub);
                        if (sa.aromatic || aromRingAtoms.contains(sub)) shift += 0.18;
                        else if ("C".equals(sa.symbol) && hasDoubleBondTo(g, sub, "O")) shift += 0.45;
                        else if ("O".equals(sa.symbol) || "N".equals(sa.symbol)) shift -= 0.35;
                    }
                }
            }
            return shift;
        }

        // 5. 脂肪 sp³ C-H（Shoolery 经验规则）
        double shift = switch (hc) {
            case 3 -> 0.88;
            case 2 -> 1.25;
            default -> 1.55;
        };

        for (Bond b : g.bondsOf(c)) {
            int nb = b.other(c);
            Atom na = g.atoms.get(nb);
            if ("H".equals(na.symbol)) continue;
            shift += alphaHIncrement(g, nb, c, aromRingAtoms);
            // β 位诱导效应（每有一枚电负性 β 原子叠加少量低场位移；羰基碳自身已由 α 增量涵盖，避免重复叠加）
            if ("C".equals(na.symbol) && !na.aromatic && !aromRingAtoms.contains(nb)
                    && !hasDoubleBondTo(g, nb, "O") && !hasTripleBondTo(g, nb, "N")) {
                for (Bond b2 : g.bondsOf(nb)) {
                    int beta = b2.other(nb);
                    if (beta == c) continue;
                    String bs = g.atoms.get(beta).symbol;
                    if ("O".equals(bs)) shift += 0.28;
                    else if ("F".equals(bs) || "Cl".equals(bs) || "Br".equals(bs)) shift += 0.24;
                    else if ("N".equals(bs)) shift += 0.18;
                    else if ("S".equals(bs)) shift += 0.14;
                }
            }
        }
        return shift;
    }

    private static double alphaHIncrement(MolGraph g, int nb, int selfC, Set<Integer> aromRingAtoms) {
        Atom na = g.atoms.get(nb);
        String s = na.symbol;
        if ("O".equals(s)) {
            // 区分醇/醚氧 vs 酯氧 -O-C(=O)-
            for (int x : g.neighborsOf(nb)) {
                if (x != selfC && "C".equals(g.atoms.get(x).symbol) && hasDoubleBondTo(g, x, "O")) {
                    return 2.95; // 酯氧相连 α-C-H (如乙酸乙酯 CH2 ~4.1 ppm)
                }
                if (x != selfC && (g.atoms.get(x).aromatic || aromRingAtoms.contains(x))) {
                    return 2.85; // 芳醚 Ph-O-CH3 (~3.8 ppm)
                }
            }
            return 2.48; // 醇/醚 α-C-H (如乙醇 CH2 ~3.68 ppm)
        }
        if ("N".equals(s)) {
            if (isNitroN(g, nb)) return 3.35; // 硝基烷烃 α-CH2 ~4.4 ppm
            for (int x : g.neighborsOf(nb)) {
                if (x != selfC && "C".equals(g.atoms.get(x).symbol) && hasDoubleBondTo(g, x, "O")) {
                    return 2.20; // 酰胺 N-CH3
                }
            }
            return 1.55; // 胺 α-C-H
        }
        if ("S".equals(s)) return 1.65;
        if ("F".equals(s)) return 3.45;
        if ("Cl".equals(s)) return 2.55;
        if ("Br".equals(s)) return 2.38;
        if ("I".equals(s)) return 2.15;
        if ("C".equals(s)) {
            if (na.aromatic || aromRingAtoms.contains(nb)) return 1.42; // 苄位 Ph-CH3 (~2.32 ppm)
            if (hasDoubleBondTo(g, nb, "O")) {
                // 酯/酸 α-CH3 (~2.04) vs 酮/醛 α-CH3 (~2.12)
                for (int x : g.neighborsOf(nb)) {
                    if (x != selfC && "O".equals(g.atoms.get(x).symbol) && g.findBond(nb, x).order == 1) {
                        return 1.16;
                    }
                }
                return 1.24;
            }
            if (hasTripleBondTo(g, nb, "N")) return 1.38;
            if (hasDoubleBondTo(g, nb, "C")) return 0.90;
            if (hasTripleBondTo(g, nb, "C")) return 1.05;
        }
        return 0.0;
    }

    private static double[] getAromaticHIncrement(MolGraph g, int sub, int ringC) {
        // 返回 [ortho, meta, para] 增量
        Atom sa = g.atoms.get(sub);
        String s = sa.symbol;
        if ("N".equals(s)) {
            if (isNitroN(g, sub)) return new double[]{0.95, 0.26, 0.38};
            for (int x : g.neighborsOf(sub)) {
                if (x != ringC && "C".equals(g.atoms.get(x).symbol) && hasDoubleBondTo(g, x, "O")) {
                    return new double[]{0.12, -0.06, -0.22}; // 乙酰氨基
                }
            }
            return new double[]{-0.75, -0.25, -0.65}; // -NH2/-NR2 强推电子
        }
        if ("O".equals(s)) {
            for (int x : g.neighborsOf(sub)) {
                if (x != ringC && "C".equals(g.atoms.get(x).symbol) && hasDoubleBondTo(g, x, "O")) {
                    return new double[]{-0.20, 0.06, -0.10}; // 乙酰氧基
                }
            }
            return new double[]{-0.48, -0.09, -0.44}; // -OH / -OR
        }
        if ("F".equals(s)) return new double[]{-0.29, -0.02, -0.23};
        if ("Cl".equals(s)) return new double[]{0.03, -0.02, -0.09};
        if ("Br".equals(s)) return new double[]{0.18, -0.08, -0.04};
        if ("I".equals(s)) return new double[]{0.39, -0.21, 0.00};
        if ("C".equals(s)) {
            if (hasDoubleBondTo(g, sub, "O")) {
                boolean hasOHorOR = false;
                for (int x : g.neighborsOf(sub)) {
                    if ("O".equals(g.atoms.get(x).symbol) && g.findBond(sub, x).order == 1) hasOHorOR = true;
                }
                if (hasOHorOR) return new double[]{0.71, 0.11, 0.21}; // -COOH / -COOR
                return new double[]{0.56, 0.12, 0.22}; // -CHO / -COR
            }
            if (hasTripleBondTo(g, sub, "N")) return new double[]{0.36, 0.18, 0.28}; // -CN
            if (hasDoubleBondTo(g, sub, "C")) return new double[]{0.06, -0.03, -0.08};
            if (sa.aromatic) return new double[]{0.22, 0.08, 0.02};
            return new double[]{-0.20, -0.12, -0.22}; // 烷基
        }
        return new double[]{0.0, 0.0, 0.0};
    }

    private static double predictLabileProtonShift(MolGraph g, int atomIdx,
                                                   List<List<Integer>> aromSixRings, Set<Integer> aromRingAtoms) {
        Atom a = g.atoms.get(atomIdx);
        String s = a.symbol;
        if ("O".equals(s)) {
            for (int nb : g.neighborsOf(atomIdx)) {
                if ("C".equals(g.atoms.get(nb).symbol)) {
                    if (hasDoubleBondTo(g, nb, "O")) return 11.4; // 羧酸 -COOH
                    if (g.atoms.get(nb).aromatic || aromRingAtoms.contains(nb)) {
                        // 检查邻位是否有羰基/硝基形成分子内氢键
                        List<Integer> ring = findContainingSixRing(aromSixRings, nb);
                        if (ring != null) {
                            int idx = ring.indexOf(nb);
                            for (int orthoPos : new int[]{(idx + 1) % 6, (idx + 5) % 6}) {
                                int oc = ring.get(orthoPos);
                                for (int sub : g.neighborsOf(oc)) {
                                    if (!ring.contains(sub) && (isNitroN(g, sub) || hasDoubleBondTo(g, sub, "O"))) {
                                        return 10.6; // 邻位螯合酚羟基（如水杨醛）
                                    }
                                }
                            }
                        }
                        return 5.4; // 普通酚羟基 Ar-OH
                    }
                    return 2.65; // 脂肪醇羟基 R-OH
                }
            }
            return 2.6;
        }
        if ("N".equals(s)) {
            for (int nb : g.neighborsOf(atomIdx)) {
                if ("C".equals(g.atoms.get(nb).symbol)) {
                    if (hasDoubleBondTo(g, nb, "O")) return 7.15; // 酰胺 -CONH-
                    if (g.atoms.get(nb).aromatic || aromRingAtoms.contains(nb)) return 3.75; // 苯胺 Ar-NH2
                }
            }
            return 1.80; // 脂肪胺
        }
        if ("S".equals(s)) return 1.65; // 硫醇
        return 2.5;
    }

    private static double predictCarbonShift(MolGraph g, int c, int[] hCount,
                                             List<List<Integer>> aromSixRings, Set<Integer> aromRingAtoms) {
        Atom a = g.atoms.get(c);
        int hc = hCount[c];

        // 1. 羰基碳 C=O
        if (hasDoubleBondTo(g, c, "O")) {
            int singleO = 0, singleN = 0, singleCl = 0, aromC = 0;
            for (Bond b : g.bondsOf(c)) {
                if (b.order != 1) continue;
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("O".equals(na.symbol)) singleO++;
                else if ("N".equals(na.symbol)) singleN++;
                else if ("Cl".equals(na.symbol) || "Br".equals(na.symbol)) singleCl++;
                else if ("C".equals(na.symbol) && (na.aromatic || aromRingAtoms.contains(nb))) aromC++;
            }
            if (singleO >= 2) return 155.0; // 碳酸酯
            if (singleO == 1) return (aromC > 0) ? 166.5 : 171.2; // 羧酸/酯 (如乙酸乙酯 171 ppm)
            if (singleN >= 1) return 169.5; // 酰胺
            if (singleCl >= 1) return 170.0; // 酰卤
            if (hc >= 1) return (aromC > 0) ? 192.4 : 200.5; // 芳醛 vs 脂醛
            return (aromC > 0) ? 197.8 : 207.2; // 芳酮 vs 脂酮 (丙酮 ~207 ppm)
        }

        // 2. 芳香碳
        if (a.aromatic || aromRingAtoms.contains(c)) {
            double shift = 128.5;
            List<Integer> ring = findContainingSixRing(aromSixRings, c);
            if (ring != null) {
                int selfPos = ring.indexOf(c);
                for (int pos = 0; pos < 6; pos++) {
                    int rc = ring.get(pos);
                    int dist = ringDist(selfPos, pos, 6);
                    if ("N".equals(g.atoms.get(rc).symbol)) {
                        shift += (dist == 1) ? 21.0 : (dist == 2 ? -4.5 : 7.0);
                        continue;
                    }
                    for (Bond b : g.bondsOf(rc)) {
                        int sub = b.other(rc);
                        if (ring.contains(sub) || "H".equals(g.atoms.get(sub).symbol)) continue;
                        double[] inc = getAromaticCIncrement(g, sub, rc);
                        shift += inc[dist]; // 0=ipso, 1=ortho, 2=meta, 3=para
                    }
                }
            }
            return shift;
        }

        // 3. 腈基 C≡N
        if (hasTripleBondTo(g, c, "N")) return 117.8;

        // 4. 炔碳
        if (hasTripleBondTo(g, c, "C")) return (hc >= 1) ? 68.5 : 80.2;

        // 5. 烯碳
        if (hasDoubleBondTo(g, c, "C")) {
            double shift = (hc == 2) ? 114.0 : (hc == 1 ? 132.0 : 140.0);
            for (Bond b : g.bondsOf(c)) {
                if (b.order != 1) continue;
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if (na.aromatic || aromRingAtoms.contains(nb)) shift += 5.0;
                else if ("O".equals(na.symbol)) shift += 16.0;
                else if ("Cl".equals(na.symbol)) shift += 6.0;
            }
            return shift;
        }

        // 6. 脂肪 sp³ 碳
        double shift = switch (hc) {
            case 3 -> 14.5;
            case 2 -> 24.0;
            case 1 -> 33.5;
            default -> 38.0;
        };
        for (Bond b : g.bondsOf(c)) {
            int nb = b.other(c);
            Atom na = g.atoms.get(nb);
            String s = na.symbol;
            if ("O".equals(s)) shift += 42.0; // 醇/醚 α-C (~58~60 ppm)
            else if ("N".equals(s)) shift += isNitroN(g, nb) ? 55.0 : 28.0;
            else if ("F".equals(s)) shift += 68.0;
            else if ("Cl".equals(s)) shift += 31.0;
            else if ("Br".equals(s)) shift += 20.0;
            else if ("S".equals(s)) shift += 12.0;
            else if ("C".equals(s)) {
                if (na.aromatic || aromRingAtoms.contains(nb)) shift += 8.0;
                else if (hasDoubleBondTo(g, nb, "O")) shift += 12.0;
                else if (hasDoubleBondTo(g, nb, "C")) shift += 5.5;
                else shift += 3.5;
                // β-氧/卤素位移
                for (Bond b2 : g.bondsOf(nb)) {
                    int beta = b2.other(nb);
                    if (beta == c) continue;
                    String bs = g.atoms.get(beta).symbol;
                    if ("O".equals(bs)) shift += 2.2;
                    else if ("Cl".equals(bs) || "Br".equals(bs)) shift += 2.5;
                }
            }
        }
        return shift;
    }

    private static double[] getAromaticCIncrement(MolGraph g, int sub, int ringC) {
        // [ipso, ortho, meta, para]
        Atom sa = g.atoms.get(sub);
        String s = sa.symbol;
        if ("N".equals(s)) {
            if (isNitroN(g, sub)) return new double[]{20.0, -4.8, 0.9, 5.8};
            return new double[]{18.0, -13.3, 0.9, -9.8};
        }
        if ("O".equals(s)) return new double[]{28.8, -12.7, 1.6, -7.3};
        if ("F".equals(s)) return new double[]{34.8, -12.9, 1.4, -4.5};
        if ("Cl".equals(s)) return new double[]{6.2, 0.4, 1.3, -1.9};
        if ("Br".equals(s)) return new double[]{-5.5, 3.4, 1.7, -1.6};
        if ("I".equals(s)) return new double[]{-32.2, 9.9, 2.6, -1.4};
        if ("C".equals(s)) {
            if (hasDoubleBondTo(g, sub, "O")) return new double[]{8.2, 1.2, 0.6, 5.8};
            if (hasTripleBondTo(g, sub, "N")) return new double[]{-15.4, 3.6, 0.6, 3.9};
            return new double[]{9.3, 0.8, -0.1, -2.9};
        }
        return new double[]{0, 0, 0, 0};
    }

    // ==================== 自旋-自旋裂分与命名辅助 ====================

    private record Splitting(String mult, double jHz) {}

    private static Splitting predictSplitting(MolGraph g, int c, int[] hCount,
                                              String[] eqClass, Set<Integer> aromRingAtoms) {
        boolean isArom = g.atoms.get(c).aromatic || aromRingAtoms.contains(c);
        boolean isAlkene = !isArom && hasDoubleBondTo(g, c, "C");
        String myClass = eqClass[c];

        List<Integer> vicinalCounts = new ArrayList<>();
        boolean hasAromNeighbor = false;
        boolean hasAlkeneNeighbor = false;
        for (Bond b : g.bondsOf(c)) {
            int nb = b.other(c);
            Atom na = g.atoms.get(nb);
            if (!"C".equals(na.symbol)) continue; // 杂原子活泼氢不裂分 C-H
            if (eqClass[nb].equals(myClass)) continue; // 化学等价邻碳不相互裂分
            int nh = hCount[nb];
            if (nh <= 0) continue;

            if (isArom && (na.aromatic || aromRingAtoms.contains(nb))) {
                vicinalCounts.add(nh);
                hasAromNeighbor = true;
            } else if (!isArom && hasDoubleBondTo(g, nb, "C") && b.order == 2) {
                vicinalCounts.add(nh);
                hasAlkeneNeighbor = true;
            } else if (!isArom && !na.aromatic && !aromRingAtoms.contains(nb)) {
                vicinalCounts.add(nh);
            }
        }

        int totalNeighborsH = 0;
        for (int v : vicinalCounts) totalNeighborsH += v;
        if (totalNeighborsH <= 0) {
            return new Splitting("s", 0.0);
        }

        double j = hasAromNeighbor ? 8.2 : (hasAlkeneNeighbor ? 12.0 : 7.1);
        if (isAlkene && vicinalCounts.size() >= 2) {
            return new Splitting("dd", 14.5);
        }
        String mult = switch (totalNeighborsH) {
            case 1 -> "d";
            case 2 -> "t";
            case 3 -> "q";
            case 4 -> "quint";
            case 5 -> "sext";
            case 6 -> "sept";
            default -> "m";
        };
        return new Splitting(mult, j);
    }

    private static String describeProtonGroupOnCarbon(MolGraph g, int c, int[] hCount, Set<Integer> aromRingAtoms) {
        if (g.atoms.get(c).aromatic || aromRingAtoms.contains(c)) return "Ar-H";
        if (hasDoubleBondTo(g, c, "O") && hCount[c] >= 1) return "-CHO";
        if (hasTripleBondTo(g, c, "C")) return "≡CH";
        if (hasDoubleBondTo(g, c, "C")) return hCount[c] == 2 ? "=CH₂" : "=CH-";
        return switch (hCount[c]) {
            case 3 -> "-CH₃";
            case 2 -> "-CH₂-";
            default -> "-CH-";
        };
    }

    private static String describeCarbonGroup(MolGraph g, int c, int[] hCount, Set<Integer> aromRingAtoms) {
        if (hasDoubleBondTo(g, c, "O")) {
            for (Bond b : g.bondsOf(c)) {
                if (b.order == 1 && "O".equals(g.atoms.get(b.other(c)).symbol)) return "C=O (酸/酯)";
                if (b.order == 1 && "N".equals(g.atoms.get(b.other(c)).symbol)) return "C=O (酰胺)";
            }
            return hCount[c] >= 1 ? "C=O (醛基)" : "C=O (酮基)";
        }
        if (g.atoms.get(c).aromatic || aromRingAtoms.contains(c)) return hCount[c] > 0 ? "Ar-CH" : "Ar-C (季)";
        if (hasTripleBondTo(g, c, "N")) return "C≡N";
        if (hasTripleBondTo(g, c, "C")) return "C≡C";
        if (hasDoubleBondTo(g, c, "C")) return "C=C";
        return switch (hCount[c]) {
            case 3 -> "CH₃";
            case 2 -> "CH₂";
            case 1 -> "CH";
            default -> "C (季)";
        };
    }

    private static String describeLabileGroup(MolGraph g, int atomIdx, Set<Integer> aromRingAtoms) {
        String s = g.atoms.get(atomIdx).symbol;
        if ("O".equals(s)) {
            for (int nb : g.neighborsOf(atomIdx)) {
                if ("C".equals(g.atoms.get(nb).symbol)) {
                    if (hasDoubleBondTo(g, nb, "O")) return "-COOH";
                    if (g.atoms.get(nb).aromatic || aromRingAtoms.contains(nb)) return "Ar-OH";
                }
            }
            return "-OH";
        }
        if ("N".equals(s)) {
            for (int nb : g.neighborsOf(atomIdx)) {
                if ("C".equals(g.atoms.get(nb).symbol) && hasDoubleBondTo(g, nb, "O")) return "-CONH-";
            }
            return "-NH";
        }
        return "-SH";
    }

    // ==================== 环与化学键工具函数 ====================

    private static List<List<Integer>> findSmallRings(MolGraph g) {
        List<List<Integer>> rings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int n = g.atoms.size();
        for (Bond b : g.bonds) {
            if ("H".equals(g.atoms.get(b.a).symbol) || "H".equals(g.atoms.get(b.b).symbol)) continue;
            // BFS 找绕过该键的最短路径（长度 2..6 => 环大小 3..7）
            Deque<List<Integer>> q = new ArrayDeque<>();
            List<Integer> init = new ArrayList<>();
            init.add(b.a);
            q.add(init);
            while (!q.isEmpty()) {
                List<Integer> path = q.poll();
                if (path.size() > 7) continue;
                int last = path.get(path.size() - 1);
                for (int nb : g.neighborsOf(last)) {
                    if (path.size() == 1 && nb == b.b) continue;
                    if (nb == b.b && path.size() >= 2) {
                        List<Integer> ring = new ArrayList<>(path);
                        ring.add(b.b);
                        List<Integer> sorted = new ArrayList<>(ring);
                        Collections.sort(sorted);
                        String key = sorted.toString();
                        if (seen.add(key)) rings.add(ring);
                    } else if (!path.contains(nb) && path.size() < 6) {
                        List<Integer> next = new ArrayList<>(path);
                        next.add(nb);
                        q.add(next);
                    }
                }
            }
        }
        return rings;
    }

    private static boolean isAromaticRing(MolGraph g, List<Integer> ring) {
        int aromAtoms = 0;
        for (int idx : ring) {
            if (g.atoms.get(idx).aromatic) aromAtoms++;
        }
        if (aromAtoms >= ring.size() - 1 && aromAtoms >= 4) return true;
        // 兼容凯库勒式 6 元共轭苯环
        if (ring.size() == 6) {
            int dbl = 0;
            for (int i = 0; i < 6; i++) {
                Bond b = g.findBond(ring.get(i), ring.get((i + 1) % 6));
                if (b != null && (b.order == 2 || b.order == 4)) dbl++;
            }
            return dbl >= 3;
        }
        return false;
    }

    private static List<Integer> findContainingSixRing(List<List<Integer>> rings, int atomIdx) {
        for (List<Integer> r : rings) {
            if (r.contains(atomIdx)) return r;
        }
        return null;
    }

    private static int ringDist(int i, int j, int size) {
        int d = Math.abs(i - j);
        return Math.min(d, size - d);
    }

    private static boolean hasCarbon(MolGraph g) {
        for (Atom a : g.atoms) {
            if ("C".equals(a.symbol)) return true;
        }
        return false;
    }

    private static boolean hasDoubleBondTo(MolGraph g, int atomIdx, String targetSym) {
        for (Bond b : g.bondsOf(atomIdx)) {
            if (b.order == 2 && targetSym.equals(g.atoms.get(b.other(atomIdx)).symbol)) return true;
        }
        return false;
    }

    private static boolean hasTripleBondTo(MolGraph g, int atomIdx, String targetSym) {
        for (Bond b : g.bondsOf(atomIdx)) {
            if (b.order == 3 && targetSym.equals(g.atoms.get(b.other(atomIdx)).symbol)) return true;
        }
        return false;
    }

    private static boolean isNitroN(MolGraph g, int atomIdx) {
        if (!"N".equals(g.atoms.get(atomIdx).symbol)) return false;
        int oxCount = 0;
        for (int nb : g.neighborsOf(atomIdx)) {
            if ("O".equals(g.atoms.get(nb).symbol)) oxCount++;
        }
        return oxCount >= 2;
    }

    private static MolGraph safeParse(String smiles) {
        if (smiles == null || smiles.isBlank()) return null;
        try {
            return PureJavaSmilesLayout.parseSmiles(smiles);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String resolveCompoundName(String smiles) {
        try {
            return ChemDatabase.getInstance().getCompound(smiles)
                    .map(CompoundInfo::nameZh)
                    .filter(s -> s != null && !s.isBlank())
                    .orElse(smiles);
        } catch (Throwable ignored) {
            return smiles;
        }
    }

    private static int[] binomialRow(int n) {
        int[] row = new int[n + 1];
        row[0] = 1;
        for (int i = 1; i <= n; i++) {
            row[i] = row[i - 1] * (n - i + 1) / i;
        }
        return row;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
