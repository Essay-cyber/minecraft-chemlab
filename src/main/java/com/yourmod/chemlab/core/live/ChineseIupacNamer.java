package com.yourmod.chemlab.core.live;

import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Atom;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 纯 Java 系统中文有机命名器：
 * - 精准识别旧版占位符名称（如 "酮类衍生物 (C10H7Br2ClO2)"、"合成烯烃产物 (...)"、"有机化合物 (...)" 等）
 * - 在无 RDKit / 离线兜底 / 旧存档迁移时，直接从分子图生成可读的系统中文名
 *   （覆盖常见芳烃/杂环精确名、单取代/多取代苯环、多环/桥环/笼状骨架、开链多官能团与离子盐）
 */
public final class ChineseIupacNamer {
    private ChineseIupacNamer() {}

    private static final String[] CARBON_CN = {
            "", "甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸",
            "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十"
    };

    private static final Map<String, String> EXACT_EXACT_FALLBACK = Map.ofEntries(
            Map.entry("Oc1ccccc1O", "邻苯二酚"),
            Map.entry("Oc1cccc(O)c1", "间苯二酚"),
            Map.entry("Oc1ccc(O)cc1", "对苯二酚"),
            Map.entry("COc1ccccc1O", "愈创木酚"),
            Map.entry("COc1ccc(O)cc1", "4-甲氧基苯酚"),
            Map.entry("COc1cc(C=O)ccc1O", "香兰素"),
            Map.entry("Oc1ccc2ccccc2c1", "2-萘酚"),
            Map.entry("Oc1cccc2ccccc12", "1-萘酚"),
            Map.entry("O=C1C=CC(=O)C=C1", "对苯醌"),
            Map.entry("Oc1ccccc1Cl", "邻氯苯酚"),
            Map.entry("Nc1ccccc1O", "邻氨基苯酚"),
            Map.entry("OC(c1ccccc1)(c1ccccc1)c1ccccc1", "三苯甲醇"),
            Map.entry("c1ccc(/N=N/c2ccccc2)cc1", "偶氮苯"),
            Map.entry("c1ccc(N=Nc2ccccc2)cc1", "偶氮苯"),
            Map.entry("c1ccc2cnccc2c1", "异喹啉"),
            Map.entry("O=C(O)c1ccccn1", "吡啶-2-甲酸"),
            Map.entry("O=C1NC(=O)c2ccccc21", "邻苯二甲酰亚胺"),
            Map.entry("O=C1NC(=O)c2ccccc12", "邻苯二甲酰亚胺"),
            Map.entry("NNc1ccccc1", "苯肼")
    );

    private static final Set<String> PLACEHOLDER_PREFIXES = Set.of(
            "有机化合物 (", "有机钠盐 (", "硝基有机物 (", "有机格氏试剂 (",
            "有机硼烷中间体 (", "碳负离子金属盐 (", "烯醇负离子盐 (", "合成"
    );

    /** 判断化合物名称是否为需要修复的旧版占位符/泛称 */
    public static boolean isPlaceholderName(@Nullable String name) {
        if (name == null) return true;
        String t = name.trim();
        if (t.isEmpty()) return true;
        if (t.contains("衍生物 (") || t.endsWith("衍生物")) return true;
        if (t.startsWith("未知化合物") || t.startsWith("未知物 #")) return true;
        if (t.equals("芳基重氮盐") || t.startsWith("芳基重氮盐 (")) return true;
        if (t.contains("芳基环") || t.contains("芳基双环") || t.contains("芳基多环")) return true;
        if (t.contains("环甲烷") || t.contains("环甲胺") || t.contains("环甲醇") || t.contains("环乙烷") || t.contains("环乙胺")) return true;
        for (String p : PLACEHOLDER_PREFIXES) {
            if (t.startsWith(p)) return true;
        }
        return false;
    }

    /** 根据分子图与分子式生成系统中文有机名（不输出 "xxx衍生物 (分子式)"） */
    public static String name(@Nullable MolGraph g, @Nullable String formula) {
        if (g == null || g.atoms.isEmpty()) {
            return (formula != null && !formula.isBlank()) ? ("未知结构 " + formula) : "未命名物质";
        }
        String f = (formula == null || formula.isBlank()) ? "" : formula;

        // 1. 拆分连通分量处理离子盐
        List<List<Integer>> comps = connectedComponents(g);
        if (comps.size() >= 2) {
            String saltName = tryNameSalt(g, comps);
            if (saltName != null && !isPlaceholderName(saltName)) return saltName;
        }

        // 2. 统计全局结构特征
        int nC = 0, nN = 0, nO = 0, nS = 0, nP = 0, nB = 0, nSi = 0, nArom = 0;
        Map<String, Integer> metals = new LinkedHashMap<>();
        int maxCharge = 0;
        boolean hasCharge = false;
        for (Atom a : g.atoms) {
            if (a.charge != 0) {
                hasCharge = true;
                maxCharge = Math.max(maxCharge, Math.abs(a.charge));
            }
            if (a.aromatic) nArom++;
            switch (a.symbol) {
                case "C" -> nC++;
                case "N" -> nN++;
                case "O" -> nO++;
                case "S" -> nS++;
                case "P" -> nP++;
                case "B" -> nB++;
                case "Si" -> nSi++;
                case "Na", "K", "Li", "Mg", "Zn", "Fe", "Cu", "Pd", "Al", "Ca" ->
                        metals.merge(a.symbol, 1, Integer::sum);
                default -> {}
            }
        }

        // 常见特殊有机金属/无机片段
        if (nC == 0) {
            return nameInorganicSimple(g, f);
        }

        // 3. 精确常见骨架判定（单苯环 / 稠环 / 杂芳环）
        String special = tryNameCommonAromaticAndHetero(g, nC, nN, nO, nS, nArom);
        if (special != null) return special;

        // 4. 单苯环系统取代命名
        String benz = tryNameSubstitutedBenzene(g);
        if (benz != null) return benz;

        // 4.5. 尝试常见稠芳环/苯并杂环/单杂环/苯环 + 环外侧链拆分命名（杜绝 "芳基环十一胺" 等伪命名）
        if (comps.size() == 1) {
            String ringSc = tryNameRingPlusSidechain(g);
            if (ringSc != null && !isPlaceholderName(ringSc)) return ringSc;
        }

        // 5. 通用系统命名：环数 + 取代基 + 骨架碳数 + 烯/炔 + 主官能团后缀
        return buildSystematicName(g, f, nC, nN, nO, nS, nP, nB, nSi, nArom, metals, hasCharge);
    }

    private static String tryNameSalt(MolGraph g, List<List<Integer>> comps) {
        List<List<Integer>> organic = new ArrayList<>();
        List<String> cations = new ArrayList<>();
        List<String> anions = new ArrayList<>();
        for (List<Integer> comp : comps) {
            int q = 0;
            boolean hasC = false;
            for (int id : comp) {
                Atom a = g.atoms.get(id);
                q += a.charge;
                if ("C".equals(a.symbol)) hasC = true;
            }
            if (hasC) {
                organic.add(comp);
            } else if (comp.size() == 1) {
                String sym = g.atoms.get(comp.get(0)).symbol;
                if (q > 0) cations.add(metalCn(sym));
                else if (q < 0) anions.add(anionCn(sym));
            } else {
                String desc = smallIonCn(g, comp, q);
                if (desc != null) {
                    if (q > 0) cations.add(desc);
                    else if (q < 0) anions.add(desc);
                }
            }
        }
        if (organic.size() != 1) return null;
        MolGraph sub = subgraph(g, organic.get(0));
        // 检测重氮盐 Ar-[N+]#N
        boolean hasDiazonium = false;
        for (Bond b : sub.bonds) {
            Atom a1 = sub.atoms.get(b.a), a2 = sub.atoms.get(b.b);
            if (b.order == 3 && "N".equals(a1.symbol) && "N".equals(a2.symbol)
                    && (a1.charge == 1 || a2.charge == 1)) {
                hasDiazonium = true;
                break;
            }
        }
        String base = name(sub, "");
        if (base == null || base.isBlank()) return null;
            if (hasDiazonium) {
                int ohCnt = 0;
                for (Atom a : sub.atoms) if ("O".equals(a.symbol)) ohCnt++;
                String core = ohCnt == 1 ? "羟基重氮苯" : "重氮苯";
                String an = anions.isEmpty() ? "盐" : anions.get(0);
                return core + ("氯".equals(an) ? "氯化物" : ("溴".equals(an) ? "溴化物" : ("碘".equals(an) ? "碘化物" : an)));
            }
        if (!cations.isEmpty()) {
            String cat = cations.get(0);
            if (base.endsWith("酸")) return base + cat;
            if (base.endsWith("酚")) return base.substring(0, base.length() - 1) + "酚" + cat;
            if (base.endsWith("醇")) return base.substring(0, base.length() - 1) + "醇" + cat;
            return base + cat + "盐";
        }
        if (!anions.isEmpty()) {
            String an = anions.get(0);
            if (an.equals("氯") || an.equals("溴") || an.equals("碘") || an.equals("氟")) {
                return an + "化" + base;
            }
            return base + an;
        }
        return null;
    }

    @Nullable
    private static String tryNameCommonAromaticAndHetero(MolGraph g, int nC, int nN, int nO, int nS, int nArom) {
        int nHeavy = g.atoms.size();
        int rings = Math.max(0, g.bonds.size() - g.atoms.size() + connectedComponents(g).size());

        // 对苯醌 O=C1C=CC(=O)C=C1
        if (nC == 6 && nO == 2 && nN == 0 && nS == 0 && nHeavy == 8 && rings == 1 && nArom == 0) {
            int keto = 0, ccDouble = 0;
            for (Bond b : g.bonds) {
                Atom a1 = g.atoms.get(b.a), a2 = g.atoms.get(b.b);
                if (b.order == 2 && (("C".equals(a1.symbol) && "O".equals(a2.symbol)) || ("O".equals(a1.symbol) && "C".equals(a2.symbol)))) keto++;
                if (b.order == 2 && "C".equals(a1.symbol) && "C".equals(a2.symbol)) ccDouble++;
            }
            if (keto == 2 && ccDouble == 2) return "对苯醌";
        }
        // 苯酚 / 邻间对苯二酚
        if (rings == 1 && nArom == 6 && nC == 6 && nN == 0 && nS == 0 && nHeavy == 8 && nO == 2) {
            List<Integer> oRingPos = new ArrayList<>();
            for (int i = 0; i < g.atoms.size(); i++) {
                if ("O".equals(g.atoms.get(i).symbol)) {
                    for (int nb : g.neighborsOf(i)) {
                        if (g.atoms.get(nb).aromatic) oRingPos.add(nb);
                    }
                }
            }
            if (oRingPos.size() == 2) {
                int dist = shortestRingDist(g, oRingPos.get(0), oRingPos.get(1));
                if (dist == 1) return "邻苯二酚";
                if (dist == 2) return "间苯二酚";
                if (dist == 3) return "对苯二酚";
            }
        }
        // 1-萘酚 / 2-萘酚
        if (rings == 2 && nArom == 10 && nC == 10 && nO == 1 && nHeavy == 11 && nN == 0 && nS == 0) {
            for (int i = 0; i < g.atoms.size(); i++) {
                if ("O".equals(g.atoms.get(i).symbol)) {
                    List<Integer> nbs = g.neighborsOf(i);
                    if (nbs.size() == 1) {
                        int cIdx = nbs.get(0);
                        boolean adjBridge = false;
                        for (int cn : g.neighborsOf(cIdx)) {
                            if ("C".equals(g.atoms.get(cn).symbol) && g.neighborsOf(cn).size() == 3) {
                                adjBridge = true;
                                break;
                            }
                        }
                        return adjBridge ? "1-萘酚" : "2-萘酚";
                    }
                }
            }
        }
        // 异喹啉 / 喹啉
        if (rings == 2 && nArom == 10 && nC == 9 && nN == 1 && nHeavy == 10) {
            for (int i = 0; i < g.atoms.size(); i++) {
                if ("N".equals(g.atoms.get(i).symbol)) {
                    boolean adjBridge = false;
                    for (int nb : g.neighborsOf(i)) {
                        if (g.neighborsOf(nb).size() == 3) { adjBridge = true; break; }
                    }
                    return adjBridge ? "喹啉" : "异喹啉";
                }
            }
        }
        // 苯肼
        if (rings == 1 && nArom == 6 && nC == 6 && nN == 2 && nHeavy == 8 && nO == 0) {
            for (int i = 0; i < g.atoms.size(); i++) {
                if ("N".equals(g.atoms.get(i).symbol)) {
                    for (int nb : g.neighborsOf(i)) {
                        if ("N".equals(g.atoms.get(nb).symbol)) return "苯肼";
                    }
                }
            }
        }
        // 邻苯二甲酰亚胺
        if (rings == 2 && nArom == 6 && nC == 8 && nN == 1 && nO == 2 && nHeavy == 11) {
            int cDoubleO = 0;
            for (Bond b : g.bonds) {
                if (b.order == 2) {
                    String s1 = g.atoms.get(b.a).symbol, s2 = g.atoms.get(b.b).symbol;
                    if (("C".equals(s1) && "O".equals(s2)) || ("O".equals(s1) && "C".equals(s2))) cDoubleO++;
                }
            }
            if (cDoubleO == 2) return "邻苯二甲酰亚胺";
        }
        // 偶氮苯
        if (rings == 2 && nArom == 12 && nC == 12 && nN == 2 && nHeavy == 14) {
            for (Bond b : g.bonds) {
                if (b.order == 2 && "N".equals(g.atoms.get(b.a).symbol) && "N".equals(g.atoms.get(b.b).symbol)) {
                    return "偶氮苯";
                }
            }
        }
        // 三苯甲醇
        if (rings == 3 && nArom == 18 && nC == 19 && nO == 1 && nHeavy == 20) {
            return "三苯甲醇";
        }
        // 吡啶-2-甲酸
        if (rings == 1 && nArom == 6 && nC == 6 && nN == 1 && nO == 2 && nHeavy == 9) {
            for (int i = 0; i < g.atoms.size(); i++) {
                if ("C".equals(g.atoms.get(i).symbol) && !g.atoms.get(i).aromatic) {
                    int nIdx = -1;
                    for (int nb : g.neighborsOf(i)) {
                        if (g.atoms.get(nb).aromatic) {
                            for (int rnb : g.neighborsOf(nb)) {
                                if ("N".equals(g.atoms.get(rnb).symbol)) { nIdx = rnb; break; }
                            }
                        }
                    }
                    if (nIdx >= 0) return "吡啶-2-甲酸";
                }
            }
        }
        // 薁
        if (rings == 2 && nArom == 10 && nC == 10 && nHeavy == 10 && nN == 0 && nO == 0 && nS == 0) {
            if (hasRingOfSize(g, 5) && hasRingOfSize(g, 7)) return "薁";
            return "萘";
        }
        return null;
    }

    @Nullable
    private static String tryNameSubstitutedBenzene(MolGraph g) {
        List<Integer> ring = findSingleIsolatedBenzeneRing(g);
        if (ring == null) return null;
        Set<Integer> ringSet = new HashSet<>(ring);
        Map<Integer, String> subs = new LinkedHashMap<>();
        for (int pos = 0; pos < 6; pos++) {
            int cId = ring.get(pos);
            List<Integer> ext = new ArrayList<>();
            for (int nb : g.neighborsOf(cId)) {
                if (!ringSet.contains(nb)) ext.add(nb);
            }
            if (ext.size() > 1) return null;
            if (ext.size() == 1) {
                String label = classifyRingSubstituent(g, ext.get(0), ringSet);
                if (label == null) return null;
                subs.put(pos, label);
            }
        }
        if (subs.isEmpty()) return "苯";

        // 常见母体优先序
        String[] parentOrder = {"羧基", "氯甲酰基", "氰基", "甲酰基", "乙酰基", "羟基", "氨基", "甲氧基", "甲基"};
        Map<String, String> parentName = Map.of(
                "羧基", "苯甲酸",
                "氯甲酰基", "苯甲酰氯",
                "氰基", "苯甲腈",
                "甲酰基", "苯甲醛",
                "乙酰基", "苯乙酮",
                "羟基", "苯酚",
                "氨基", "苯胺",
                "甲氧基", "苯甲醚",
                "甲基", "甲苯"
        );
        int parentPos = -1;
        String baseName = null;
        for (String pKey : parentOrder) {
            for (Map.Entry<Integer, String> e : subs.entrySet()) {
                if (pKey.equals(e.getValue())) {
                    parentPos = e.getKey();
                    baseName = parentName.get(pKey);
                    break;
                }
            }
            if (parentPos >= 0) break;
        }
        // 香兰素特殊命名
        if ("苯甲醛".equals(baseName) && subs.size() == 3) {
            boolean hasOh = subs.containsValue("羟基");
            boolean hasOme = subs.containsValue("甲氧基");
            if (hasOh && hasOme) {
                int pOh = -1, pOme = -1;
                for (Map.Entry<Integer, String> e : subs.entrySet()) {
                    if ("羟基".equals(e.getValue())) pOh = e.getKey();
                    if ("甲氧基".equals(e.getValue())) pOme = e.getKey();
                }
                if (shortestRingDist(g, ring.get(parentPos), ring.get(pOh)) == 3
                        && shortestRingDist(g, ring.get(parentPos), ring.get(pOme)) == 2) {
                    return "香兰素";
                }
            }
        }
        if (parentPos >= 0) {
            Map<Integer, String> rest = new LinkedHashMap<>();
            for (Map.Entry<Integer, String> e : subs.entrySet()) {
                if (e.getKey() != parentPos) rest.put(e.getKey(), e.getValue());
            }
            if (rest.isEmpty()) return baseName;
            // 双向比较取最小位次
            String prefix = formatBestBenzenePrefix(rest, parentPos);
            return prefix + baseName;
        }
        // 无优先母体 -> 全取代苯
        int bestStart = -1;
        String bestStr = null;
        int bestScore = Integer.MAX_VALUE;
        for (int s : subs.keySet()) {
            for (int step : new int[]{1, -1}) {
                int sum = 0;
                List<Map.Entry<Integer, String>> mapped = new ArrayList<>();
                for (Map.Entry<Integer, String> e : subs.entrySet()) {
                    int loc = Math.floorMod((e.getKey() - s) * step, 6) + 1;
                    sum = sum * 10 + loc;
                    mapped.add(Map.entry(loc, e.getValue()));
                }
                if (sum < bestScore) {
                    bestScore = sum;
                    bestStr = formatLocantList(mapped);
                }
            }
        }
        return (bestStr != null ? bestStr : "") + "苯";
    }

    private static String buildSystematicName(
            MolGraph g, String formula,
            int nC, int nN, int nO, int nS, int nP, int nB, int nSi,
            int nArom, Map<String, Integer> metals, boolean hasCharge
    ) {
        int comps = connectedComponents(g).size();
        int rings = Math.max(0, g.bonds.size() - g.atoms.size() + comps);

        // 统计各官能团及卤素/杂原子取代基
        int nAcylCl = 0, nAcid = 0, nCarbonate = 0, nEster = 0, nAmide = 0, nNitrile = 0;
        int nAld = 0, nKetone = 0, nAlcohol = 0, nPhenol = 0, nEpoxide = 0;
        int nAmine = 0, nImine = 0, nNitro = 0, nSulfonic = 0, nThiol = 0, nEther = 0;
        int nCCDouble = 0, nCCTriple = 0;
        int nBr = 0, nCl = 0, nF = 0, nI = 0;
        boolean hasGrignard = metals.containsKey("Mg");
        boolean hasOrganolithium = metals.containsKey("Li");
        boolean hasBoron = nB > 0;
        boolean hasAllene = false;

        Set<Integer> carbonylC = new HashSet<>();
        Set<Integer> functionalO = new HashSet<>();
        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            switch (a.symbol) {
                case "Br" -> nBr++;
                case "Cl" -> nCl++;
                case "F" -> nF++;
                case "I" -> nI++;
                default -> {}
            }
            if ("C".equals(a.symbol)) {
                List<Bond> bs = g.bondsOf(i);
                int dblO = 0, dblC = 0, sglCl = 0, sglOH = 0, sglOR = 0, sglN = 0, trpN = 0, cNbs = 0;
                for (Bond b : bs) {
                    Atom nb = g.atoms.get(b.other(i));
                    if ("O".equals(nb.symbol) && b.order == 2) { dblO++; functionalO.add(nb.id); }
                    else if ("C".equals(nb.symbol) && b.order == 2) dblC++;
                    else if ("Cl".equals(nb.symbol) && b.order == 1) sglCl++;
                    else if ("O".equals(nb.symbol) && b.order == 1) {
                        if (g.neighborsOf(nb.id).size() == 1) { sglOH++; functionalO.add(nb.id); }
                        else { sglOR++; functionalO.add(nb.id); }
                    } else if ("N".equals(nb.symbol) && b.order == 1) sglN++;
                    else if ("N".equals(nb.symbol) && b.order == 3) trpN++;
                    if ("C".equals(nb.symbol)) cNbs++;
                }
                if (dblC == 2 && bs.size() == 2) hasAllene = true;
                if (dblO >= 1) {
                    carbonylC.add(i);
                    if (sglCl >= 1) nAcylCl++;
                    else if (sglOH >= 1) nAcid++;
                    else if (sglOR >= 2) nCarbonate++;
                    else if (sglOR >= 1) nEster++;
                    else if (sglN >= 1) nAmide++;
                    else if (cNbs == 1) nAld++;
                    else if (cNbs >= 2) nKetone++;
                }
                if (trpN >= 1) nNitrile++;
            } else if ("N".equals(a.symbol)) {
                int dblO = 0;
                boolean adjCarbonyl = false;
                boolean adjNitroO = false;
                for (Bond b : g.bondsOf(i)) {
                    Atom nb = g.atoms.get(b.other(i));
                    if ("O".equals(nb.symbol)) {
                        if (b.order == 2) dblO++;
                        else if (nb.charge < 0) adjNitroO = true;
                    }
                    if (carbonylC.contains(nb.id)) adjCarbonyl = true;
                }
                if (dblO >= 1 && adjNitroO) nNitro++;
                else if (a.aromatic) {
                    // 芳杂环氮
                } else if (!adjCarbonyl) {
                    boolean hasDoubleC = false;
                    for (Bond b : g.bondsOf(i)) {
                        if (b.order == 2 && "C".equals(g.atoms.get(b.other(i)).symbol)) hasDoubleC = true;
                    }
                    if (hasDoubleC) nImine++;
                    else nAmine++;
                }
            } else if ("S".equals(a.symbol)) {
                int dblO = 0, oh = 0;
                for (Bond b : g.bondsOf(i)) {
                    Atom nb = g.atoms.get(b.other(i));
                    if ("O".equals(nb.symbol) && b.order == 2) { dblO++; functionalO.add(nb.id); }
                    if ("O".equals(nb.symbol) && b.order == 1 && g.neighborsOf(nb.id).size() == 1) oh++;
                }
                if (dblO >= 2 && oh >= 1) nSulfonic++;
                else if (g.neighborsOf(i).size() == 1) nThiol++;
            }
        }
        // 统计醇 / 酚 / 醚 / 环氧化物（排除羰基关联氧）
        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            if (!"O".equals(a.symbol) || functionalO.contains(i)) continue;
            List<Integer> nbs = g.neighborsOf(i);
            if (nbs.size() == 1) {
                Atom nb = g.atoms.get(nbs.get(0));
                if ("C".equals(nb.symbol)) {
                    if (nb.aromatic) nPhenol++;
                    else nAlcohol++;
                }
            } else if (nbs.size() == 2) {
                Atom n1 = g.atoms.get(nbs.get(0)), n2 = g.atoms.get(nbs.get(1));
                if ("C".equals(n1.symbol) && "C".equals(n2.symbol)) {
                    if (g.findBond(n1.id, n2.id) != null) nEpoxide++;
                    else nEther++;
                }
            }
        }
        for (Bond b : g.bonds) {
            Atom a1 = g.atoms.get(b.a), a2 = g.atoms.get(b.b);
            if (!a1.aromatic && !a2.aromatic && "C".equals(a1.symbol) && "C".equals(a2.symbol)) {
                if (b.order == 2) nCCDouble++;
                else if (b.order == 3) nCCTriple++;
            }
        }

        // 决定主后缀（按 IUPAC 优先序）
        String mainSuffix;
        int subtractAcidC = 0;
        if (hasGrignard) {
            mainSuffix = nBr > 0 ? "溴化镁" : (nCl > 0 ? "氯化镁" : "碘化镁");
            if (nBr > 0) nBr--;
            else if (nCl > 0) nCl--;
            else if (nI > 0) nI--;
        } else if (hasOrganolithium) {
            mainSuffix = "锂";
        } else if (hasBoron && nO >= 2) {
            mainSuffix = "硼酸";
        } else if (nAcid > 0) {
            mainSuffix = multi(nAcid) + "羧酸";
            if (rings == 0) {
                mainSuffix = multi(nAcid) + "酸";
            }
            subtractAcidC = 0;
        } else if (nSulfonic > 0) {
            mainSuffix = multi(nSulfonic) + "磺酸";
        } else if (nAcylCl > 0) {
            mainSuffix = multi(nAcylCl) + "酰氯";
            nCl = Math.max(0, nCl - nAcylCl);
        } else if (nCarbonate > 0) {
            mainSuffix = nCarbonate == 1 ? (rings > 0 ? "环状碳酸酯" : "碳酸酯") : (multi(nCarbonate) + "碳酸酯");
        } else if (nEster > 0) {
            mainSuffix = nEster == 1 ? "酸酯" : (multi(nEster) + "羧酸酯");
        } else if (nAmide > 0) {
            mainSuffix = nAmide == 1 ? "酰胺" : (multi(nAmide) + "酰胺");
        } else if (nNitrile > 0) {
            mainSuffix = multi(nNitrile) + "腈";
        } else if (nAld > 0) {
            mainSuffix = multi(nAld) + "醛";
        } else if (nKetone > 0) {
            mainSuffix = multi(nKetone) + "酮";
        } else if (nPhenol > 0) {
            mainSuffix = multi(nPhenol) + "酚";
        } else if (nAlcohol > 0) {
            mainSuffix = multi(nAlcohol) + "醇";
        } else if (nEpoxide > 0) {
            mainSuffix = "环氧化物";
        } else if (nImine > 0) {
            mainSuffix = "亚胺";
        } else if (nAmine > 0) {
            mainSuffix = multi(nAmine) + "胺";
        } else if (nThiol > 0) {
            mainSuffix = multi(nThiol) + "硫醇";
        } else if (nEther > 0 && nCCDouble == 0 && nCCTriple == 0) {
            mainSuffix = "醚";
        } else if (hasAllene) {
            mainSuffix = "丙二烯";
        } else {
            mainSuffix = "烷";
        }

        // 决定骨架词干
        int skelC = Math.max(1, nC - subtractAcidC);
        String cStem = carbonCn(skelC);
        String ringPrefix;
        if (nArom >= 14) ringPrefix = "多环芳烃";
        else if (nArom >= 10) ringPrefix = "稠环芳";
        else if (nArom >= 6 && rings >= 2) ringPrefix = "多环芳";
        else if (nArom >= 6) ringPrefix = "苯";
        else ringPrefix = ringCountPrefix(rings);

        // 构造不饱和后缀（避免与丙二烯/芳烃重复）
        String unsat = "";
        if (!hasAllene && !(nArom >= 6 && nCCDouble == 0 && nCCTriple == 0)) {
            if (nCCDouble > 0 && nCCTriple > 0) {
                unsat = multi(nCCDouble) + "烯" + multi(nCCTriple) + "炔";
            } else if (nCCDouble > 0) {
                unsat = multi(nCCDouble) + "烯";
            } else if (nCCTriple > 0) {
                unsat = multi(nCCTriple) + "炔";
            }
        }
        // 当存在不饱和键时省略末尾纯 "烷"
        if (!unsat.isEmpty() && "烷".equals(mainSuffix)) {
            mainSuffix = "";
        }

        // 收集未被主后缀消耗的取代基前缀
        List<String> subs = new ArrayList<>();
        if (nBr > 0) subs.add(multi(nBr) + "溴");
        if (nCl > 0) subs.add(multi(nCl) + "氯");
        if (nF > 0) subs.add(multi(nF) + "氟");
        if (nI > 0) subs.add(multi(nI) + "碘");
        if (nNitro > 0) subs.add(multi(nNitro) + "硝基");
        if (nSi > 0) subs.add(multi(nSi) + "硅基");
        if (nP > 0 && !mainSuffix.contains("磷")) subs.add(multi(nP) + "膦基");
        if (nS > 0 && nSulfonic == 0 && nThiol == 0) subs.add(multi(nS) + "硫");
        // 若主后缀已更高优先级（如羧酸/酮），保留次级羟基/氨基/甲氧基作为前缀
        int prio = suffixPriority(mainSuffix);
        if (prio < 7 && (nAlcohol + nPhenol) > 0) subs.add(multi(nAlcohol + nPhenol) + "羟基");
        if (prio < 5 && nAmine > 0) subs.add(multi(nAmine) + "氨基");
        if (prio < 4 && nKetone > 0 && !mainSuffix.contains("酮")) subs.add(multi(nKetone) + "氧代");
        if (prio < 3 && nAld > 0 && !mainSuffix.contains("醛")) subs.add(multi(nAld) + "甲酰基");
        if (prio < 2 && nNitrile > 0 && !mainSuffix.contains("腈")) subs.add(multi(nNitrile) + "氰基");

        String subPrefix = subs.isEmpty() ? "" : (String.join("-", subs) + "代");
        // 清理重复的 "代"
        if (subPrefix.endsWith("羟基代") || subPrefix.endsWith("氨基代") || subPrefix.endsWith("硝基代")
                || subPrefix.endsWith("氰基代") || subPrefix.endsWith("硅基代") || subPrefix.endsWith("膦基代")
                || subPrefix.endsWith("甲酰基代") || subPrefix.endsWith("氧代代")) {
            subPrefix = subPrefix.substring(0, subPrefix.length() - 1);
        }

        // 拼接最终系统名（无括号分子式后缀）
        if (hasAllene && rings == 0) {
            return subPrefix + (skelC == 3 ? "丙二烯" : (cStem + "二烯"));
        }
        String core;
        if (nArom >= 14) {
            core = ringPrefix + "C" + skelC + unsat + mainSuffix;
        } else if (nArom >= 6 && rings >= 2) {
            int ringC = 0;
            Set<Integer> inRing = findRingAtoms(g);
            for (int ri : inRing) {
                if ("C".equals(g.atoms.get(ri).symbol)) ringC++;
            }
            int exoC = Math.max(0, nC - ringC);
            String m = "烷".equals(mainSuffix) ? "烃" : mainSuffix;
            core = (exoC > 0 ? ("取代" + carbonCn(exoC) + "基") : "") + "多环芳" + m;
        } else if (nArom >= 6 && rings == 1 && "苯".equals(ringPrefix)) {
            core = "苯" + (mainSuffix.equals("烷") ? "" : mainSuffix);
        } else {
            core = ringPrefix + cStem + unsat + mainSuffix;
        }
        String result = subPrefix + core;
        if (result.isBlank()) {
            return "环烃" + formula;
        }
        if (hasCharge && metals.containsKey("Na") && !result.endsWith("钠")) {
            result = result + "钠";
        } else if (hasCharge && metals.containsKey("K") && !result.endsWith("钾")) {
            result = result + "钾";
        } else if (hasCharge && metals.containsKey("Li") && !result.endsWith("锂")) {
            result = result + "锂";
        }
        return result;
    }

    private static int suffixPriority(String s) {
        if (s.contains("酸") && !s.contains("酯")) return 1;
        if (s.contains("腈")) return 2;
        if (s.contains("醛")) return 3;
        if (s.contains("酮")) return 4;
        if (s.contains("胺")) return 5;
        if (s.contains("醇") || s.contains("酚")) return 7;
        return 9;
    }

    private static String ringCountPrefix(int rings) {
        return switch (rings) {
            case 0 -> "";
            case 1 -> "环";
            case 2 -> "双环";
            case 3 -> "三环";
            case 4 -> "四环";
            case 5 -> "五环";
            case 6 -> "六环";
            default -> "多环";
        };
    }

    private static String carbonCn(int n) {
        if (n >= 1 && n < CARBON_CN.length) return CARBON_CN[n];
        return n + "碳";
    }

    private static String multi(int n) {
        return switch (n) {
            case 0, 1 -> "";
            case 2 -> "二";
            case 3 -> "三";
            case 4 -> "四";
            case 5 -> "五";
            case 6 -> "六";
            default -> n + "";
        };
    }

    private static String metalCn(String sym) {
        return switch (sym) {
            case "Na" -> "钠";
            case "K" -> "钾";
            case "Li" -> "锂";
            case "Mg" -> "镁";
            case "Zn" -> "锌";
            case "Fe" -> "铁";
            case "Cu" -> "铜";
            case "Ca" -> "钙";
            case "Al" -> "铝";
            case "Ag" -> "银";
            default -> sym;
        };
    }

    private static String anionCn(String sym) {
        return switch (sym) {
            case "Cl" -> "氯";
            case "Br" -> "溴";
            case "I" -> "碘";
            case "F" -> "氟";
            default -> sym;
        };
    }

    @Nullable
    private static String smallIonCn(MolGraph g, List<Integer> comp, int q) {
        int nO = 0, nH = 0, nN = 0, nS = 0, nB = 0, nF = 0;
        for (int id : comp) {
            switch (g.atoms.get(id).symbol) {
                case "O" -> nO++;
                case "H" -> nH++;
                case "N" -> nN++;
                case "S" -> nS++;
                case "B" -> nB++;
                case "F" -> nF++;
                default -> {}
            }
        }
        if (q > 0 && nN == 1 && nO == 0) return "铵";
        if (q < 0 && nO == 1 && nN == 0 && nS == 0) return "氢氧根";
        if (q < 0 && nS == 1 && nO == 4) return "硫酸根";
        if (q < 0 && nS == 1 && nO == 3) return "亚硫酸根";
        if (q < 0 && nB == 1 && nF == 4) return "四氟硼酸根";
        if (q < 0 && nN == 3 && nO == 0) return "叠氮";
        return null;
    }

    private static String nameInorganicSimple(MolGraph g, String formula) {
        return formula.isBlank() ? "无机组分" : ("无机物 " + formula);
    }

    @Nullable
    private static List<Integer> findSingleIsolatedBenzeneRing(MolGraph g) {
        List<Integer> aromC = new ArrayList<>();
        for (Atom a : g.atoms) {
            if (a.aromatic && "C".equals(a.symbol)) aromC.add(a.id);
        }
        if (aromC.size() != 6) return null;
        Set<Integer> aset = new HashSet<>(aromC);
        for (int id : aromC) {
            int inRing = 0;
            for (int nb : g.neighborsOf(id)) {
                if (aset.contains(nb)) inRing++;
            }
            if (inRing != 2) return null;
        }
        List<Integer> ordered = new ArrayList<>(6);
        int cur = aromC.get(0), prev = -1;
        for (int k = 0; k < 6; k++) {
            ordered.add(cur);
            int next = -1;
            for (int nb : g.neighborsOf(cur)) {
                if (aset.contains(nb) && nb != prev) { next = nb; break; }
            }
            prev = cur;
            cur = next;
            if (cur < 0 && k < 5) return null;
        }
        return ordered;
    }

    @Nullable
    private static String classifyRingSubstituent(MolGraph g, int root, Set<Integer> exclude) {
        List<Integer> frag = new ArrayList<>();
        Deque<Integer> q = new ArrayDeque<>();
        Set<Integer> vis = new HashSet<>(exclude);
        q.add(root);
        vis.add(root);
        while (!q.isEmpty()) {
            int u = q.poll();
            frag.add(u);
            for (int nb : g.neighborsOf(u)) {
                if (vis.add(nb)) q.add(nb);
            }
        }
        // 确认单点连接（排除并环/桥环）
        int backEdges = 0;
        for (int u : frag) {
            for (int nb : g.neighborsOf(u)) {
                if (exclude.contains(nb)) backEdges++;
            }
        }
        if (backEdges != 1) return null;
        Atom r = g.atoms.get(root);
        int n = frag.size();
        if (n == 1) {
            return switch (r.symbol) {
                case "F" -> "氟";
                case "Cl" -> "氯";
                case "Br" -> "溴";
                case "I" -> "碘";
                case "O" -> "羟基";
                case "N" -> "氨基";
                case "C" -> "甲基";
                case "S" -> "巯基";
                default -> null;
            };
        }
        if (n == 2) {
            int other = frag.get(0) == root ? frag.get(1) : frag.get(0);
            Atom o = g.atoms.get(other);
            Bond b = g.findBond(root, other);
            if ("C".equals(r.symbol) && "C".equals(o.symbol)) {
                if (b != null && b.order == 2) return "乙烯基";
                if (b != null && b.order == 3) return "乙炔基";
                return "乙基";
            }
            if ("O".equals(r.symbol) && "C".equals(o.symbol)) return "甲氧基";
            if ("C".equals(r.symbol) && "O".equals(o.symbol)) return b != null && b.order == 2 ? "甲酰基" : "羟甲基";
            if ("C".equals(r.symbol) && "N".equals(o.symbol) && b != null && b.order == 3) return "氰基";
            if ("C".equals(r.symbol) && "Br".equals(o.symbol)) return "溴甲基";
            if ("C".equals(r.symbol) && "Cl".equals(o.symbol)) return "氯甲基";
            if ("N".equals(r.symbol) && "C".equals(o.symbol)) return "甲氨基";
            if ("S".equals(r.symbol) && "C".equals(o.symbol)) return "甲硫基";
        }
        if (n == 3) {
            if ("N".equals(r.symbol)) {
                int oCnt = 0;
                for (int id : frag) if ("O".equals(g.atoms.get(id).symbol)) oCnt++;
                if (oCnt == 2) return "硝基";
            }
            if ("C".equals(r.symbol)) {
                int oCnt = 0, clCnt = 0, cCnt = 0;
                for (int id : frag) {
                    String s = g.atoms.get(id).symbol;
                    if ("O".equals(s)) oCnt++;
                    else if ("Cl".equals(s)) clCnt++;
                    else if ("C".equals(s)) cCnt++;
                }
                if (oCnt == 2 && cCnt == 1) return "羧基";
                if (oCnt == 1 && clCnt == 1 && cCnt == 1) return "氯甲酰基";
                if (oCnt == 1 && cCnt == 2) return "乙酰基";
            }
            if ("O".equals(r.symbol)) {
                int cCnt = 0;
                for (int id : frag) if ("C".equals(g.atoms.get(id).symbol)) cCnt++;
                if (cCnt == 2) return "乙氧基";
            }
        }
        return null;
    }

    private static String formatBestBenzenePrefix(Map<Integer, String> rest, int parentPos) {
        int bestScore = Integer.MAX_VALUE;
        String bestStr = "";
        for (int step : new int[]{1, -1}) {
            int score = 0;
            List<Map.Entry<Integer, String>> mapped = new ArrayList<>();
            for (Map.Entry<Integer, String> e : rest.entrySet()) {
                int loc = Math.floorMod((e.getKey() - parentPos) * step, 6) + 1;
                score = score * 10 + loc;
                mapped.add(Map.entry(loc, e.getValue()));
            }
            if (score < bestScore) {
                bestScore = score;
                bestStr = formatLocantList(mapped);
            }
        }
        return bestStr;
    }

    private static String formatLocantList(List<Map.Entry<Integer, String>> items) {
        Map<String, List<Integer>> byName = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : items) {
            byName.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }
        List<Map.Entry<String, List<Integer>>> sorted = new ArrayList<>(byName.entrySet());
        sorted.sort(Comparator.comparingInt(e -> Collections.min(e.getValue())));
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> e : sorted) {
            List<Integer> locs = e.getValue();
            Collections.sort(locs);
            StringBuilder lb = new StringBuilder();
            for (int i = 0; i < locs.size(); i++) {
                if (i > 0) lb.append(",");
                lb.append(locs.get(i));
            }
            parts.add(lb + "-" + multi(locs.size()) + e.getKey());
        }
        return String.join("-", parts);
    }

    private static int shortestRingDist(MolGraph g, int start, int target) {
        if (start == target) return 0;
        Deque<int[]> q = new ArrayDeque<>();
        Set<Integer> vis = new HashSet<>();
        q.add(new int[]{start, 0});
        vis.add(start);
        while (!q.isEmpty()) {
            int[] cur = q.poll();
            for (int nb : g.neighborsOf(cur[0])) {
                if (!g.atoms.get(nb).aromatic) continue;
                if (nb == target) return cur[1] + 1;
                if (vis.add(nb)) q.add(new int[]{nb, cur[1] + 1});
            }
        }
        return 99;
    }

    private static boolean hasRingOfSize(MolGraph g, int targetLen) {
        for (Bond b : g.bonds) {
            // 临时跳过边 b 做 BFS 求最短环
            Deque<int[]> q = new ArrayDeque<>();
            Set<Integer> vis = new HashSet<>();
            q.add(new int[]{b.a, 0});
            vis.add(b.a);
            while (!q.isEmpty()) {
                int[] cur = q.poll();
                if (cur[1] >= targetLen) continue;
                for (int nb : g.neighborsOf(cur[0])) {
                    if ((cur[0] == b.a && nb == b.b) || (cur[0] == b.b && nb == b.a)) continue;
                    if (nb == b.b) {
                        if (cur[1] + 1 == targetLen - 1) return true;
                        break;
                    }
                    if (vis.add(nb)) q.add(new int[]{nb, cur[1] + 1});
                }
            }
        }
        return false;
    }

    private static List<List<Integer>> connectedComponents(MolGraph g) {
        List<List<Integer>> comps = new ArrayList<>();
        boolean[] vis = new boolean[g.atoms.size()];
        for (int i = 0; i < g.atoms.size(); i++) {
            if (vis[i]) continue;
            List<Integer> comp = new ArrayList<>();
            Deque<Integer> q = new ArrayDeque<>();
            q.add(i);
            vis[i] = true;
            while (!q.isEmpty()) {
                int u = q.poll();
                comp.add(u);
                for (int nb : g.neighborsOf(u)) {
                    if (!vis[nb]) {
                        vis[nb] = true;
                        q.add(nb);
                    }
                }
            }
            comps.add(comp);
        }
        return comps;
    }

    /** 通用环原子与非桥边（环边）识别（基于 Tarjan 算法，O(V+E) 无死循环） */
    private static Set<Integer> findRingAtoms(MolGraph g) {
        return findRingAtomsAndEdges(g, null);
    }

    private static long edgeKey(int a, int b) {
        int lo = Math.min(a, b), hi = Math.max(a, b);
        return (((long) lo) << 32) | (hi & 0xffffffffL);
    }

    private static Set<Integer> findRingAtomsAndEdges(MolGraph g, @Nullable Set<Long> ringEdgesOut) {
        int n = g.atoms.size();
        int[] disc = new int[n];
        int[] low = new int[n];
        Arrays.fill(disc, -1);
        Set<Integer> ringAtoms = new HashSet<>();
        int[] timer = {0};
        for (int i = 0; i < n; i++) {
            if (disc[i] == -1) {
                dfsBridge(g, i, -1, disc, low, timer, ringAtoms, ringEdgesOut);
            }
        }
        return ringAtoms;
    }

    private static void dfsBridge(MolGraph g, int u, int parent, int[] disc, int[] low, int[] timer,
                                  Set<Integer> ringAtoms, @Nullable Set<Long> ringEdgesOut) {
        disc[u] = low[u] = timer[0]++;
        for (int v : g.neighborsOf(u)) {
            if (v == parent) continue;
            if (disc[v] == -1) {
                dfsBridge(g, v, u, disc, low, timer, ringAtoms, ringEdgesOut);
                low[u] = Math.min(low[u], low[v]);
                if (low[v] <= disc[u]) {
                    ringAtoms.add(u);
                    ringAtoms.add(v);
                    if (ringEdgesOut != null) ringEdgesOut.add(edgeKey(u, v));
                }
            } else {
                low[u] = Math.min(low[u], disc[v]);
                if (disc[v] < disc[u]) {
                    ringAtoms.add(u);
                    ringAtoms.add(v);
                    if (ringEdgesOut != null) ringEdgesOut.add(edgeKey(u, v));
                }
            }
        }
    }

    /** 尝试按「常见苯并杂环/稠芳环/单杂芳环 + 环外侧链」生成准确中文 IUPAC 名 */
    private static String tryNameRingPlusSidechain(MolGraph g) {
        if (g.atoms.size() < 5) return null;
        Set<Long> ringEdges = new HashSet<>();
        Set<Integer> ringAtoms = findRingAtomsAndEdges(g, ringEdges);
        if (ringAtoms.size() < 5) return null;

        // 按非桥边（共边稠合）划分连通环簇，使联苯/三联苯等单键相连的多苯环自然分为多个独立簇
        List<Set<Integer>> clusters = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (int ri : ringAtoms) {
            if (seen.contains(ri)) continue;
            Set<Integer> cl = new LinkedHashSet<>();
            Deque<Integer> q = new ArrayDeque<>();
            q.add(ri);
            seen.add(ri);
            while (!q.isEmpty()) {
                int u = q.poll();
                cl.add(u);
                for (int nb : g.neighborsOf(u)) {
                    if (ringAtoms.contains(nb) && ringEdges.contains(edgeKey(u, nb)) && seen.add(nb)) {
                        q.add(nb);
                    }
                }
            }
            clusters.add(cl);
        }
        // 选取主母体（单稠环系统，或 2/3 个直接相连的苯环：联苯/三联苯）
        Set<Integer> core;
        String coreName;
        if (clusters.size() == 1) {
            core = new LinkedHashSet<>(clusters.get(0));
            // 纳入直接与核心环相连的环外 =O / =S 原子（如 苯并[1,3]二氧杂环戊烯-2-酮）
            List<Integer> extraDbl = new ArrayList<>();
            for (int ci : core) {
                for (Bond b : g.bondsOf(ci)) {
                    int nb = b.other(ci);
                    if (!core.contains(nb) && !ringAtoms.contains(nb) && b.order == 2) {
                        String sym = g.atoms.get(nb).symbol;
                        if ("O".equals(sym) || "S".equals(sym)) extraDbl.add(nb);
                    }
                }
            }
            core.addAll(extraDbl);
            coreName = identifyKnownRingCore(g, clusters.get(0), extraDbl);
        } else if (clusters.size() == 2 && isAllBenzeneClusters(g, clusters)) {
            boolean directlyLinked = false;
            for (Bond b : g.bonds) {
                if (b.order == 1 && ((clusters.get(0).contains(b.a) && clusters.get(1).contains(b.b))
                        || (clusters.get(1).contains(b.a) && clusters.get(0).contains(b.b)))) {
                    directlyLinked = true;
                    break;
                }
            }
            if (!directlyLinked) return null;
            core = new LinkedHashSet<>(clusters.get(0));
            core.addAll(clusters.get(1));
            coreName = "联苯";
        } else if (clusters.size() == 3 && g.atoms.size() == 18 && isAllBenzeneClusters(g, clusters)) {
            List<List<Integer>> attachOnCluster = Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            for (Bond b : g.bonds) {
                if (b.order != 1) continue;
                int ca = -1, cb = -1;
                for (int ci = 0; ci < 3; ci++) {
                    if (clusters.get(ci).contains(b.a)) ca = ci;
                    if (clusters.get(ci).contains(b.b)) cb = ci;
                }
                if (ca >= 0 && cb >= 0 && ca != cb) {
                    attachOnCluster.get(ca).add(b.a);
                    attachOnCluster.get(cb).add(b.b);
                }
            }
            for (int ci = 0; ci < 3; ci++) {
                if (attachOnCluster.get(ci).size() == 2) {
                    int dist = shortestRingDist(g, attachOnCluster.get(ci).get(0), attachOnCluster.get(ci).get(1));
                    if (dist == 1) return "邻三联苯";
                    if (dist == 2) return "间三联苯";
                    if (dist == 3) return "对三联苯";
                }
            }
            return "三联苯";
        } else {
            return null;
        }
        if (coreName == null) return null;
        if (core.size() == g.atoms.size()) return coreName;

        // 提取环外侧链
        List<int[]> attachAndSizes = new ArrayList<>();
        List<Set<Integer>> sidechains = new ArrayList<>();
        Set<Integer> seenStart = new HashSet<>();
        for (int ci : core) {
            for (int nb : g.neighborsOf(ci)) {
                if (core.contains(nb) || !seenStart.add(nb)) continue;
                Set<Integer> sc = extractSidechain(g, core, nb);
                sidechains.add(sc);
                attachAndSizes.add(new int[]{nb, sc.size()});
            }
        }
        if (sidechains.isEmpty()) return coreName;

        List<String> simpleSubs = new ArrayList<>();
        String suffixFg = null;
        List<Integer> complexIdx = new ArrayList<>();
        for (int i = 0; i < sidechains.size(); i++) {
            Set<Integer> sc = sidechains.get(i);
            int att = attachAndSizes.get(i)[0];
            String sn = simpleSidechainName(g, sc, att);
            if ("甲酰基".equals(sn) && suffixFg == null) suffixFg = "甲醛";
            else if ("羧基".equals(sn) && suffixFg == null) suffixFg = "甲酸";
            else if ("氰基".equals(sn) && suffixFg == null) suffixFg = "甲腈";
            else if (sn != null) simpleSubs.add(sn);
            else complexIdx.add(i);
        }

        Map<String, Integer> cntMap = new LinkedHashMap<>();
        for (String s : simpleSubs) cntMap.put(s, cntMap.getOrDefault(s, 0) + 1);
        List<String> subTokens = new ArrayList<>();
        for (Map.Entry<String, Integer> e : cntMap.entrySet()) {
            subTokens.add(multi(e.getValue()) + e.getKey());
        }
        String otherPrefix = String.join("-", subTokens);

        if (complexIdx.size() == 1) {
            int idx = complexIdx.get(0);
            String scNamed = nameFunctionalSidechain(g, coreName, sidechains.get(idx), attachAndSizes.get(idx)[0], otherPrefix);
            if (scNamed != null) return scNamed;
        }
        if (complexIdx.isEmpty()) {
            String base = coreName;
            if (!otherPrefix.isEmpty()) {
                boolean needDash = Character.isDigit(otherPrefix.charAt(0)) || Character.isDigit(coreName.charAt(0));
                base = otherPrefix + (needDash ? "-" : "") + coreName;
            }
            return base + (suffixFg != null ? suffixFg : "");
        }
        int exoC = 0;
        for (int i = 0; i < g.atoms.size(); i++) {
            if (!core.contains(i) && "C".equals(g.atoms.get(i).symbol)) exoC++;
        }
        String pfx = otherPrefix.isEmpty() ? "" : (otherPrefix + "-");
        return pfx + (exoC > 0 ? ("取代" + carbonCn(exoC) + "基") : "") + coreName + (suffixFg != null ? suffixFg : "");
    }

    private static String identifyKnownRingCore(MolGraph g, Set<Integer> ringCore, List<Integer> extraDbl) {
        int n = ringCore.size();
        int nC = 0, nO = 0, nN = 0, nS = 0, nArom = 0, nAromO = 0, nAromN = 0, nAromS = 0;
        int nDblO = 0;
        for (int i : ringCore) {
            Atom a = g.atoms.get(i);
            if (a.aromatic) nArom++;
            switch (a.symbol) {
                case "C" -> nC++;
                case "O" -> { nO++; if (a.aromatic) nAromO++; }
                case "N" -> { nN++; if (a.aromatic) nAromN++; }
                case "S" -> { nS++; if (a.aromatic) nAromS++; }
                default -> {}
            }
        }
        for (int di : extraDbl) {
            if ("O".equals(g.atoms.get(di).symbol)) nDblO++;
        }
        int ringDbl = 0;
        for (Bond b : g.bonds) {
            if (b.order == 2 && ringCore.contains(b.a) && ringCore.contains(b.b)) ringDbl++;
        }
        boolean hasBenzRing = nArom >= 6 || ringDbl >= 3;
        if (n == 9 && nC == 7 && nO == 2 && nN == 0 && nS == 0 && hasBenzRing) {
            return nDblO == 1 ? "苯并[1,3]二氧杂环戊烯-2-酮" : "1,3-苯并二氧杂环戊烯";
        }
        if (n == 10 && nC == 8 && nO == 2 && nN == 0 && nS == 0 && hasBenzRing) {
            return "1,4-苯并二氧六环";
        }
        if (n == 10 && nC == 10 && nO == 0 && nN == 0 && nS == 0 && (nArom == 10 || ringDbl >= 5)) return "萘";
        if (n == 9 && nC == 8 && nO == 1 && nN == 0 && nS == 0 && (nArom == 9 || ringDbl >= 4)) return "苯并呋喃";
        if (n == 9 && nC == 8 && nO == 0 && nN == 1 && nS == 0 && (nArom == 9 || ringDbl >= 4)) return "吲哚";
        if (n == 9 && nC == 8 && nO == 0 && nN == 0 && nS == 1 && (nArom == 9 || ringDbl >= 4)) return "苯并噻吩";
        if (n == 10 && nC == 9 && nN == 1 && nO == 0 && nS == 0 && (nArom == 10 || ringDbl >= 5)) return "喹啉";
        if (n == 9 && nC == 9 && nO == 0 && nN == 0 && nS == 0 && (nArom == 6 || ringDbl >= 3)) return "茚满";
        if (n == 6 && nC == 5 && nN == 1 && (nArom == 6 || ringDbl >= 3)) return "吡啶";
        if (n == 5 && nC == 4 && nO == 1 && (nAromO == 1 || ringDbl >= 2)) return "呋喃";
        if (n == 5 && nC == 4 && nS == 1 && (nAromS == 1 || ringDbl >= 2)) return "噻吩";
        if (n == 5 && nC == 4 && nN == 1 && (nAromN == 1 || ringDbl >= 2)) return "吡咯";
        if (n == 5 && nC == 1 && nN == 4 && nO == 0 && nS == 0) return "四唑";
        if (n == 5 && nC == 2 && nN == 3 && nO == 0 && nS == 0) return "三唑";
        if (n == 5 && nC == 2 && nN == 2 && nO == 1 && nS == 0) return "噁二唑";
        if (n == 5 && nC == 2 && nN == 2 && nS == 1 && nO == 0) return "噻二唑";
        if (n == 6 && nC == 3 && nN == 3 && nO == 0 && nS == 0) return "三嗪";
        if (n == 6 && nC == 2 && nN == 4 && nO == 0 && nS == 0) return "四嗪";
        if (n == 6 && nC == 6 && nO == 0 && nN == 0 && nS == 0 && (nArom == 6 || ringDbl >= 3)) return "苯";
        return null;
    }

    private static boolean isAllBenzeneClusters(MolGraph g, List<Set<Integer>> clusters) {
        for (Set<Integer> cl : clusters) {
            if (cl.size() != 6) return false;
            int nC = 0, nArom = 0, ringDbl = 0;
            for (int i : cl) {
                Atom a = g.atoms.get(i);
                if ("C".equals(a.symbol)) nC++;
                if (a.aromatic) nArom++;
            }
            if (nC != 6) return false;
            for (Bond b : g.bonds) {
                if (b.order == 2 && cl.contains(b.a) && cl.contains(b.b)) ringDbl++;
            }
            if (nArom < 6 && ringDbl < 3) return false;
        }
        return true;
    }

    private static Set<Integer> extractSidechain(MolGraph g, Set<Integer> core, int start) {
        Set<Integer> vis = new LinkedHashSet<>();
        Deque<Integer> q = new ArrayDeque<>();
        q.add(start);
        vis.add(start);
        while (!q.isEmpty()) {
            int cur = q.poll();
            for (int nb : g.neighborsOf(cur)) {
                if (core.contains(nb) || !vis.add(nb)) continue;
                q.add(nb);
            }
        }
        return vis;
    }

    private static String simpleSidechainName(MolGraph g, Set<Integer> sc, int att) {
        int n = sc.size();
        String s0 = g.atoms.get(att).symbol;
        if (n == 1) {
            return switch (s0) {
                case "C" -> "甲基";
                case "F" -> "氟";
                case "Cl" -> "氯";
                case "Br" -> "溴";
                case "I" -> "碘";
                case "O" -> "羟基";
                case "N" -> "氨基";
                case "S" -> "巯基";
                default -> null;
            };
        }
        List<String> syms = new ArrayList<>();
        for (int i : sc) syms.add(g.atoms.get(i).symbol);
        Collections.sort(syms);
        String key = String.join("", syms);
        if ("CC".equals(key) && "C".equals(s0)) {
            for (Bond b : g.bondsOf(att)) {
                if (sc.contains(b.other(att))) {
                    if (b.order == 2) return "乙烯基";
                    if (b.order == 3) return "乙炔基";
                    return "乙基";
                }
            }
        }
        if ("CO".equals(key)) return "O".equals(s0) ? "甲氧基" : "甲酰基";
        if ("CN".equals(key)) {
            if ("N".equals(s0)) return "甲氨基";
            for (Bond b : g.bondsOf(att)) {
                if (sc.contains(b.other(att)) && b.order == 3) return "氰基";
            }
            return "氨甲基";
        }
        if ("COO".equals(key) && "C".equals(s0)) return "羧基";
        if ("NOO".equals(key) && "N".equals(s0)) return "硝基";
        if ("CCO".equals(key) && "O".equals(s0)) return "乙氧基";
        if ("CCl".equals(key) && "C".equals(s0)) return "氯甲基";
        if ("BrC".equals(key) && "C".equals(s0)) return "溴甲基";
        if ("CClO".equals(key) && "O".equals(s0)) return "氯甲氧基";
        if ("CCC".equals(key) && "C".equals(s0)) {
            boolean hasDbl = false;
            int deg = 0;
            for (int nb : g.neighborsOf(att)) if (sc.contains(nb)) deg++;
            for (Bond b : g.bonds) {
                if (sc.contains(b.a) && sc.contains(b.b) && b.order == 2) hasDbl = true;
            }
            if (hasDbl) return "烯丙基";
            return deg == 2 ? "异丙基" : "丙基";
        }
        return null;
    }

    private static String nameFunctionalSidechain(MolGraph g, String coreName, Set<Integer> sc, int att, String otherPrefix) {
        if (!"C".equals(g.atoms.get(att).symbol)) return null;
        List<Integer> best = new ArrayList<>();
        List<Integer> path = new ArrayList<>();
        path.add(att);
        dfsLongestCarbon(g, sc, att, path, best);
        if (best.isEmpty() || best.size() > 10) return null;
        Set<Integer> chainSet = new HashSet<>(best);

        int acidPos = -1, aldPos = -1, ketonePos = -1, aminePos = -1, alcPos = -1;
        List<String> nSubstRaw = new ArrayList<>();
        int dblCount = 0;
        for (int pos = 0; pos < best.size(); pos++) {
            int ci = best.get(pos);
            int dblO = 0, oh = 0, amineN = -1;
            int totalCNbs = 0;
            for (Bond b : g.bondsOf(ci)) {
                int ni = b.other(ci);
                if ("C".equals(g.atoms.get(ni).symbol)) totalCNbs++;
                if (!sc.contains(ni)) continue;
                String sym = g.atoms.get(ni).symbol;
                if ("O".equals(sym) && b.order == 2) dblO++;
                else if ("O".equals(sym) && b.order == 1) {
                    int deg = 0;
                    for (int n2 : g.neighborsOf(ni)) if (sc.contains(n2)) deg++;
                    if (deg == 1) oh++;
                } else if ("N".equals(sym) && b.order == 1 && !chainSet.contains(ni)) {
                    amineN = ni;
                }
            }
            if (dblO >= 1 && oh >= 1 && acidPos < 0) acidPos = pos;
            else if (dblO >= 1 && totalCNbs <= 1 && aldPos < 0) aldPos = pos;
            else if (dblO >= 1 && ketonePos < 0) ketonePos = pos;
            else if (oh >= 1 && alcPos < 0) alcPos = pos;
            if (amineN >= 0 && aminePos < 0) {
                aminePos = pos;
                for (int nb : g.neighborsOf(amineN)) {
                    if (nb != ci && sc.contains(nb) && "C".equals(g.atoms.get(nb).symbol)) {
                        Set<Integer> tmp = new HashSet<>();
                        tmp.add(amineN);
                        Set<Integer> sub = extractSidechain(g, tmp, nb);
                        String nm = simpleSidechainName(g, sub, nb);
                        if (nm != null) nSubstRaw.add(nm);
                    }
                }
            }
        }
        for (int k = 0; k < best.size() - 1; k++) {
            Bond b = g.findBond(best.get(k), best.get(k + 1));
            if (b != null && b.order == 2) dblCount++;
        }
        String fgType;
        int fgPos;
        if (acidPos >= 0) { fgType = "酸"; fgPos = acidPos; }
        else if (aldPos >= 0) { fgType = "醛"; fgPos = aldPos; }
        else if (ketonePos >= 0) { fgType = "酮"; fgPos = ketonePos; }
        else if (aminePos >= 0) { fgType = "胺"; fgPos = aminePos; }
        else if (alcPos >= 0) { fgType = "醇"; fgPos = alcPos; }
        else return null;

        int nLen = best.size();
        int ringLoc, fgLoc;
        if ((fgPos + 1) <= (nLen - fgPos)) {
            ringLoc = 1;
            fgLoc = fgPos + 1;
        } else {
            ringLoc = nLen;
            fgLoc = nLen - fgPos;
        }
        String cStem = carbonCn(nLen);
        String unsat = dblCount > 0 ? (multi(dblCount) + "烯") : "";
        List<String> pfx = new ArrayList<>();
        if (!nSubstRaw.isEmpty()) {
            Map<String, Integer> nCntMap = new LinkedHashMap<>();
            for (String snm : nSubstRaw) nCntMap.put(snm, nCntMap.getOrDefault(snm, 0) + 1);
            for (Map.Entry<String, Integer> e : nCntMap.entrySet()) {
                int cnt = e.getValue();
                String snm = e.getKey();
                if (cnt == 1) pfx.add("N-" + snm);
                else if (cnt == 2) pfx.add("N,N-二" + snm);
                else {
                    String locs = String.join(",", Collections.nCopies(cnt, "N"));
                    pfx.add(locs + "-" + multi(cnt) + snm);
                }
            }
        }
        if (otherPrefix != null && !otherPrefix.isEmpty()) pfx.add(otherPrefix);
        pfx.add("苯".equals(coreName) ? (ringLoc + "-苯基") : (ringLoc + "-(" + coreName + "基)"));
        String prefix = String.join("-", pfx);
        if ("酸".equals(fgType) || "醛".equals(fgType)) {
            return prefix + cStem + unsat + fgType;
        }
        if (nLen <= 2 && unsat.isEmpty()) {
            return prefix + cStem + fgType;
        }
        return prefix + cStem + unsat + "-" + fgLoc + "-" + fgType;
    }

    private static void dfsLongestCarbon(MolGraph g, Set<Integer> sc, int cur, List<Integer> path, List<Integer> best) {
        if (path.size() > best.size()) {
            best.clear();
            best.addAll(path);
        }
        for (int nb : g.neighborsOf(cur)) {
            if (sc.contains(nb) && !path.contains(nb) && "C".equals(g.atoms.get(nb).symbol)) {
                path.add(nb);
                dfsLongestCarbon(g, sc, nb, path, best);
                path.remove(path.size() - 1);
            }
        }
    }

    private static MolGraph subgraph(MolGraph g, List<Integer> ids) {
        MolGraph sub = new MolGraph();
        Map<Integer, Integer> remap = new HashMap<>();
        for (int oldId : ids) {
            int newId = sub.atoms.size();
            remap.put(oldId, newId);
            sub.atoms.add(g.atoms.get(oldId).copy(newId));
        }
        for (Bond b : g.bonds) {
            Integer na = remap.get(b.a), nb = remap.get(b.b);
            if (na != null && nb != null) {
                sub.bonds.add(new Bond(na, nb, b.order));
            }
        }
        return sub;
    }
}
