package com.yourmod.chemlab.client.tooltip;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 2D 分子键线式拓扑结构缓存：
 * 解析 reactions.db 预计算的 graph_2d JSON，自动推导隐式氢标签、芳香环质心/内切圆半径、以及环内双键偏移方向。
 */
public final class MoleculeGraph2D {
    private static final Map<String, MoleculeGraph2D> CACHE = new ConcurrentHashMap<>();

    public record AtomNode(
            int index,
            String symbol,
            float x,
            float y,
            float z,
            @Nullable String displayLabel,
            int colorRgb,
            int charge
    ) {
        public boolean hasLabel() {
            return displayLabel != null && !displayLabel.isEmpty();
        }
    }

    public record BondEdge(
            int a,
            int b,
            int type, // 1=单键, 2=双键, 3=三键, 4=芳香键
            boolean inAromaticRing,
            boolean hasRingCenter,
            float ringCenterX,
            float ringCenterY
    ) {}

    public record AromaticRing(float cx, float cy, float radius, float ax, float ay, float bx, float by) {}

    private final List<AtomNode> atoms;
    private final List<BondEdge> bonds;
    private final List<AromaticRing> aromaticRings;
    private final float minX, maxX, minY, maxY;
    private final float avgBondLength;
    private final boolean hasDepth;

    private MoleculeGraph2D(List<AtomNode> atoms,
                            List<BondEdge> bonds,
                            List<AromaticRing> aromaticRings,
                            float minX, float maxX, float minY, float maxY,
                            float avgBondLength,
                            boolean hasDepth) {
        this.atoms = atoms;
        this.bonds = bonds;
        this.aromaticRings = aromaticRings;
        this.minX = minX;
        this.maxX = maxX;
        this.minY = minY;
        this.maxY = maxY;
        this.avgBondLength = avgBondLength;
        this.hasDepth = hasDepth;
    }

    public List<AtomNode> atoms() { return atoms; }
    public List<BondEdge> bonds() { return bonds; }
    public List<AromaticRing> aromaticRings() { return aromaticRings; }
    public float minX() { return minX; }
    public float maxX() { return maxX; }
    public float minY() { return minY; }
    public float maxY() { return maxY; }
    public float avgBondLength() { return avgBondLength; }
    public boolean hasDepth() { return hasDepth; }

    public boolean isValid() {
        return !atoms.isEmpty();
    }

    @Nullable
    public static MoleculeGraph2D parseCached(@Nullable String graph2dJson) {
        if (graph2dJson == null || graph2dJson.isBlank()) return null;
        if (CACHE.size() > 2048) {
            CACHE.clear();
        }
        return CACHE.computeIfAbsent(graph2dJson, MoleculeGraph2D::parseInternal);
    }

    public static void clearCache() {
        CACHE.clear();
    }

    private static MoleculeGraph2D parseInternal(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonArray aArr = root.getAsJsonArray("a");
            JsonArray bArr = root.getAsJsonArray("b");
            if (aArr == null || aArr.isEmpty()) {
                return new MoleculeGraph2D(List.of(), List.of(), List.of(), 0, 1, 0, 1, 0.2f, false);
            }

            int n = aArr.size();
            String[] symbols = new String[n];
            float[] xs = new float[n];
            float[] ys = new float[n];
            float[] zs = new float[n];
            Arrays.fill(zs, 0.5f);
            boolean hasDepth = false;
            JsonArray zArr = root.has("z") && root.get("z").isJsonArray() ? root.getAsJsonArray("z") : null;
            if (zArr != null && zArr.size() == n) {
                float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
                for (int i = 0; i < n; i++) {
                    zs[i] = zArr.get(i).getAsFloat();
                    if (zs[i] < minZ) minZ = zs[i];
                    if (zs[i] > maxZ) maxZ = zs[i];
                }
                hasDepth = (maxZ - minZ > 0.05f);
            }
            int[] charges = new int[n];
            int[] explicitHs = new int[n];
            boolean[] hasExplicitMeta = new boolean[n];
            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
            float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;

            for (int i = 0; i < n; i++) {
                JsonArray item = aArr.get(i).getAsJsonArray();
                symbols[i] = item.get(0).getAsString();
                xs[i] = item.get(1).getAsFloat();
                ys[i] = item.get(2).getAsFloat();
                if (item.size() >= 4) {
                    charges[i] = item.get(3).getAsInt();
                    explicitHs[i] = item.size() >= 5 ? item.get(4).getAsInt() : -1;
                    hasExplicitMeta[i] = true;
                } else {
                    charges[i] = 0;
                    explicitHs[i] = -1;
                    hasExplicitMeta[i] = false;
                }
                if (xs[i] < minX) minX = xs[i];
                if (xs[i] > maxX) maxX = xs[i];
                if (ys[i] < minY) minY = ys[i];
                if (ys[i] > maxY) maxY = ys[i];
            }

            List<int[]> rawBonds = new ArrayList<>();
            int[] degree = new int[n];
            int[] doubleBondCount = new int[n];
            double[] bondOrderSum = new double[n];
            List<List<Integer>> adj = new ArrayList<>(n);
            List<List<Integer>> aromAdj = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                adj.add(new ArrayList<>());
                aromAdj.add(new ArrayList<>());
            }

            float bondLenSum = 0f;
            if (bArr != null) {
                for (JsonElement el : bArr) {
                    JsonArray bItem = el.getAsJsonArray();
                    int u = bItem.get(0).getAsInt();
                    int v = bItem.get(1).getAsInt();
                    int t = bItem.get(2).getAsInt();
                    if (u < 0 || u >= n || v < 0 || v >= n || u == v) continue;
                    rawBonds.add(new int[]{u, v, t});
                    degree[u]++;
                    degree[v]++;
                    if (t == 2) {
                        doubleBondCount[u]++;
                        doubleBondCount[v]++;
                    }
                    double order = (t == 4) ? 1.5 : t;
                    bondOrderSum[u] += order;
                    bondOrderSum[v] += order;
                    adj.get(u).add(v);
                    adj.get(v).add(u);
                    if (t == 4) {
                        aromAdj.get(u).add(v);
                        aromAdj.get(v).add(u);
                    }
                    float dx = xs[v] - xs[u];
                    float dy = ys[v] - ys[u];
                    bondLenSum += (float) Math.hypot(dx, dy);
                }
            }
            float avgBondLen = rawBonds.isEmpty() ? 0.35f : Math.max(0.05f, bondLenSum / rawBonds.size());

            // 识别 5 元 / 6 元芳香环（绘制苯环/芳环内切圆环）
            List<int[]> aromCycles = findSmallCycles(aromAdj, n, 5, 6);
            Set<Long> aromRingEdges = new HashSet<>();
            List<AromaticRing> aromaticRings = new ArrayList<>();
            for (int[] cycle : aromCycles) {
                float cx = 0f, cy = 0f;
                for (int idx : cycle) {
                    cx += xs[idx];
                    cy += ys[idx];
                }
                cx /= cycle.length;
                cy /= cycle.length;

                float rSum = 0f;
                float ax = 0f, ay = 0f, bx = 0f, by = 0f;
                int m = cycle.length;
                for (int i = 0; i < m; i++) {
                    int u = cycle[i];
                    int v = cycle[(i + 1) % m];
                    aromRingEdges.add(edgeKey(u, v));
                    // 点到边的垂距作为内切圆半径参考
                    float mx = (xs[u] + xs[v]) * 0.5f;
                    float my = (ys[u] + ys[v]) * 0.5f;
                    rSum += (float) Math.hypot(mx - cx, my - cy);
                    // 一阶离散傅里叶谐波计算透视内切椭圆基向量（平面正多边形自动退化为精确圆）
                    double th = (2.0 * Math.PI * i) / m;
                    float cosT = (float) Math.cos(th);
                    float sinT = (float) Math.sin(th);
                    float dx = xs[u] - cx;
                    float dy = ys[u] - cy;
                    ax += dx * cosT;
                    ay += dy * cosT;
                    bx += dx * sinT;
                    by += dy * sinT;
                }
                float apothem = rSum / m;
                float inner = (float) Math.cos(Math.PI / m) * 0.64f * (2.0f / m);
                aromaticRings.add(new AromaticRing(cx, cy, apothem * 0.64f,
                        ax * inner, ay * inner, bx * inner, by * inner));
            }

            // 识别 3..8 元一般环（优先小环），用于让环内双键自动向环质心内侧偏移
            List<int[]> allCycles = findSmallCycles(adj, n, 3, 8);
            allCycles.sort((c1, c2) -> Integer.compare(c1.length, c2.length));
            Map<Long, float[]> edgeToRingCenter = new HashMap<>();
            for (int[] cycle : allCycles) {
                float cx = 0f, cy = 0f;
                for (int idx : cycle) {
                    cx += xs[idx];
                    cy += ys[idx];
                }
                cx /= cycle.length;
                cy /= cycle.length;
                for (int i = 0; i < cycle.length; i++) {
                    edgeToRingCenter.putIfAbsent(edgeKey(cycle[i], cycle[(i + 1) % cycle.length]), new float[]{cx, cy});
                }
            }

            // 兜底拓扑识别（兼容旧版不含 charge/H 的 3 元素 graph_2d）：硝基、重氮、叠氮、高氯酸、离子盐
            boolean[] isNitroN = new boolean[n];
            boolean[] isNitroO = new boolean[n];
            boolean[] isPerchlorateCl = new boolean[n];
            boolean[] isSodiumIon = new boolean[n];
            boolean[] isNegN = new boolean[n];
            boolean[] isFreeHalide = new boolean[n];
            boolean hasFreeNa = false;
            boolean hasPosCenter = false;
            for (int i = 0; i < n; i++) {
                if ("Na".equals(symbols[i]) && degree[i] == 0) {
                    isSodiumIon[i] = true;
                    hasFreeNa = true;
                    hasPosCenter = true;
                }
            }
            for (int i = 0; i < n; i++) {
                if (hasFreeNa && "C".equals(symbols[i])) {
                    int singleO = -1;
                    int doubleO = -1;
                    for (int[] rb : rawBonds) {
                        int other = (rb[0] == i) ? rb[1] : (rb[1] == i ? rb[0] : -1);
                        if (other >= 0 && "O".equals(symbols[other]) && degree[other] == 1) {
                            if (rb[2] == 1 && singleO < 0) singleO = other;
                            else if (rb[2] == 2) doubleO = other;
                        }
                    }
                    if (singleO >= 0 && doubleO >= 0) {
                        isNitroO[singleO] = true;
                    }
                }
                if ("N".equals(symbols[i]) && bondOrderSum[i] >= 3.9) {
                    int singleO = -1;
                    int doubleO = -1;
                    int tripleN = -1;
                    List<Integer> doubleNs = new ArrayList<>();
                    for (int[] rb : rawBonds) {
                        int other = (rb[0] == i) ? rb[1] : (rb[1] == i ? rb[0] : -1);
                        if (other < 0) continue;
                        if ("O".equals(symbols[other]) && degree[other] == 1) {
                            if (rb[2] == 1 && singleO < 0) singleO = other;
                            else if (rb[2] == 2) doubleO = other;
                        } else if ("N".equals(symbols[other])) {
                            if (rb[2] == 3) tripleN = other;
                            else if (rb[2] == 2) doubleNs.add(other);
                        }
                    }
                    if (singleO >= 0 && doubleO >= 0) {
                        isNitroN[i] = true;
                        isNitroO[singleO] = true;
                        hasPosCenter = true;
                    } else if (tripleN >= 0) {
                        // 重氮盐 R-[N+]#N
                        isNitroN[i] = true;
                        hasPosCenter = true;
                    } else if (!doubleNs.isEmpty()) {
                        // 叠氮基 R-N=[N+]=[N-] 或 重氮烷 R2C=[N+]=[N-] 或 [N-]=[N+]=[N-]
                        isNitroN[i] = true;
                        hasPosCenter = true;
                        for (int dn : doubleNs) {
                            if (degree[dn] == 1) isNegN[dn] = true;
                        }
                    }
                } else if ("Cl".equals(symbols[i]) && degree[i] == 4) {
                    List<Integer> singleOs = new ArrayList<>();
                    for (int[] rb : rawBonds) {
                        int other = (rb[0] == i) ? rb[1] : (rb[1] == i ? rb[0] : -1);
                        if (other >= 0 && "O".equals(symbols[other]) && degree[other] == 1 && rb[2] == 1) {
                            singleOs.add(other);
                        }
                    }
                    if (singleOs.size() == 4) {
                        isPerchlorateCl[i] = true;
                        hasPosCenter = true;
                        for (int k = 0; k < 3; k++) {
                            isNitroO[singleOs.get(k)] = true;
                        }
                    }
                }
            }
            // v24 live diagrams may still lack metadata. Require both a disconnected
            // halide and four singly bonded carbon neighbours before inferring P+.
            boolean freeX=false;
            for (int i=0;i<n;i++) if (degree[i]==0 && Set.of("Cl","Br","I","F").contains(symbols[i])) freeX=true;
            if (freeX) for (int i=0;i<n;i++) {
                if (!hasExplicitMeta[i] && "P".equals(symbols[i]) && degree[i]==4
                        && bondOrderSum[i]==4 && adj.get(i).stream().allMatch(j -> "C".equals(symbols[j]))) {
                    hasExplicitMeta[i]=true;
                    charges[i]=1;
                    explicitHs[i]=0;
                    hasPosCenter=true;
                }
            }
            if (hasPosCenter) {
                for (int i = 0; i < n; i++) {
                    if (degree[i] == 0 && ("Cl".equals(symbols[i]) || "Br".equals(symbols[i])
                            || "I".equals(symbols[i]) || "F".equals(symbols[i]))) {
                        isFreeHalide[i] = true;
                    }
                }
            }

            // 构建原子节点与智能标签（优先采用 RDKit 精确形式电荷与显式氢，兼顾旧版拓扑兜底）
            List<AtomNode> atoms = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                String sym = symbols[i];
                boolean isCumuleneC = "C".equals(sym) && degree[i] == 2
                        && doubleBondCount[i] == 2 && charges[i] == 0;
                String label;
                if (hasExplicitMeta[i]) {
                    label = computeExplicitAtomLabel(i, sym, n, rawBonds.size(), degree[i], bondOrderSum[i],
                            charges[i], explicitHs[i], adj.get(i), xs, isCumuleneC);
                } else if (isSodiumIon[i]) {
                    label = "Na⁺";
                } else if (isFreeHalide[i]) {
                    label = sym + "⁻";
                } else if (isNegN[i]) {
                    label = "N⁻";
                } else {
                    label = computeAtomLabel(i, sym, n, rawBonds.size(), degree[i], bondOrderSum[i],
                            adj.get(i), xs, isNitroN[i], isNitroO[i], isPerchlorateCl[i], isCumuleneC);
                }
                int inferredCharge = charges[i];
                if (!hasExplicitMeta[i]) {
                    if (isSodiumIon[i] || isNitroN[i]) inferredCharge = 1;
                    else if (isPerchlorateCl[i]) inferredCharge = 3;
                    else if (isFreeHalide[i] || isNegN[i] || isNitroO[i]) inferredCharge = -1;
                }
                atoms.add(new AtomNode(i, sym, xs[i], ys[i], zs[i], label, getElementColor(sym), inferredCharge));
            }

            // 构建化学键列表
            List<BondEdge> bonds = new ArrayList<>(rawBonds.size());
            for (int[] rb : rawBonds) {
                long key = edgeKey(rb[0], rb[1]);
                boolean inArom = (rb[2] == 4) && aromRingEdges.contains(key);
                float[] center = edgeToRingCenter.get(key);
                bonds.add(new BondEdge(
                        rb[0], rb[1], rb[2], inArom,
                        center != null,
                        center != null ? center[0] : 0f,
                        center != null ? center[1] : 0f
                ));
            }

            return new MoleculeGraph2D(atoms, bonds, aromaticRings, minX, maxX, minY, maxY, avgBondLen, hasDepth);
        } catch (Exception e) {
            return new MoleculeGraph2D(List.of(), List.of(), List.of(), 0, 1, 0, 1, 0.2f, false);
        }
    }

    /** 使用 RDKit 预计算的形式电荷与总氢原子数精确生成 2D 结构式原子标签（支持碳负离子 C⁻、二价卡宾 :C 与累积双键中心 C） */
    @Nullable
    private static String computeExplicitAtomLabel(int idx, String sym, int totalAtoms, int totalBonds,
                                                   int deg, double orderSum, int charge, int totalH,
                                                   List<Integer> neighbors, float[] xs, boolean isCumuleneC) {
        int hCount = Math.max(0, totalH);
        String chargeStr = formatChargeSuperscript(charge);
        if (totalBonds == 0) {
            if ("C".equals(sym) && charge == 0 && hCount == 2) {
                return ":CH₂";
            }
            return formatAtomWithH(sym, hCount, false) + chargeStr;
        }
        if ("C".equals(sym)) {
            if (isCumuleneC) {
                return "C"; // 丙二烯/CO2/异氰酸酯等 =C= 中心显式标 C，防止双键粘连
            }
            // 二价卡宾碳（键级和 + 氢数 == 2，电中性，如 :CCl2 / :CBr2 / :CHCOOEt）显式标注孤对电子 ":C"
            if (charge == 0 && Math.abs(orderSum + hCount - 2.0) < 0.1) {
                return ":" + formatAtomWithH("C", hCount, false);
            }
            if (charge == 0 && totalAtoms >= 3) {
                return null; // 标准有机键线式隐藏中性碳骨架顶点
            }
            boolean hFirst = (deg == 1) && neighborIsRight(idx, neighbors, xs);
            return formatAtomWithH("C", hCount, hFirst) + chargeStr;
        }
        boolean hFirst = (deg == 1) && hCount > 0 && charge == 0 && neighborIsRight(idx, neighbors, xs);
        return formatAtomWithH(sym, hCount, hFirst) + chargeStr;
    }

    public static String formatChargeSuperscript(int charge) {
        if (charge == 0) return "";
        if (charge == 1) return "⁺";
        if (charge == -1) return "⁻";
        int abs = Math.abs(charge);
        String sign = charge > 0 ? "⁺" : "⁻";
        String digits = switch (abs) {
            case 2 -> "²";
            case 3 -> "³";
            case 4 -> "⁴";
            default -> Integer.toString(abs);
        };
        return digits + sign;
    }

    @Nullable
    private static String computeAtomLabel(int idx, String sym, int totalAtoms, int totalBonds,
                                           int deg, double orderSum, List<Integer> neighbors,
                                           float[] xs, boolean nitroN, boolean nitroO, boolean perchlorateCl,
                                           boolean isCumuleneC) {
        if (totalBonds == 0) {
            return sym;
        }
        if ("C".equals(sym)) {
            if (isCumuleneC) {
                return "C"; // 丙二烯/CO2/异氰酸酯等 =C= 中心显式标 C
            }
            // 标准有机键线式：>=3 原子时隐藏碳骨架顶点；仅对超小 2 原子含碳分子（如甲醇 CH3-OH、乙烯 H2C=CH2）显式标注
            if (totalAtoms <= 2) {
                int h = Math.max(0, 4 - (int) Math.round(orderSum));
                return formatAtomWithH("C", h, neighborIsRight(idx, neighbors, xs));
            }
            return null;
        }
        if (perchlorateCl) {
            return "Cl³⁺";
        }
        if (nitroN) {
            return "N⁺";
        }
        if (nitroO) {
            return "O⁻";
        }
        int stdValence = standardValence(sym);
        if (stdValence <= 0) {
            return sym;
        }
        int implicitH = Math.max(0, stdValence - (int) Math.round(orderSum));
        if (implicitH == 0) {
            return sym;
        }
        boolean hLeft = (deg == 1) && neighborIsRight(idx, neighbors, xs);
        return formatAtomWithH(sym, implicitH, hLeft);
    }

    private static boolean neighborIsRight(int idx, List<Integer> neighbors, float[] xs) {
        if (neighbors.isEmpty()) return false;
        float avgNx = 0f;
        for (int nb : neighbors) avgNx += xs[nb];
        avgNx /= neighbors.size();
        return avgNx > xs[idx] + 0.03f;
    }

    private static String formatAtomWithH(String sym, int hCount, boolean hFirst) {
        if (hCount <= 0) return sym;
        String hPart = (hCount == 1) ? "H" : ("H" + toSubscript(hCount));
        return hFirst ? (hPart + sym) : (sym + hPart);
    }

    private static int standardValence(String sym) {
        return switch (sym) {
            case "C", "Si" -> 4;
            case "N", "P", "B" -> 3;
            case "O", "S" -> 2;
            case "F", "Cl", "Br", "I" -> 1;
            default -> 0;
        };
    }

    /** 面向深色实验背景优化的高对比度 CPK 元素学术配色 */
    public static int getElementColor(String sym) {
        return switch (sym) {
            case "C" -> 0xDCE6F2;
            case "H" -> 0xE8F1FA;
            case "O" -> 0xFF5E63;
            case "N" -> 0x5CAEFF;
            case "S" -> 0xFFD94A;
            case "P" -> 0xFFA24C;
            case "F" -> 0x72ED9E;
            case "Cl" -> 0x4EDB6A;
            case "Br" -> 0xE6744C;
            case "I" -> 0xCA82FF;
            case "Mg", "Ca", "Na", "K", "Li", "Al", "Zn", "Sn", "Pd", "B", "Si" -> 0x79E2E8;
            case "Cu" -> 0xE68A52;
            case "Fe" -> 0xD97D4A;
            case "Mn" -> 0xC67AE8;
            case "Cr" -> 0x8CA6E8;
            case "Ag" -> 0xE2EAF2;
            default -> 0xCBD6E4;
        };
    }

    /** 将 ASCII 分子式（如 C9H8O4）转为带 Unicode 下标的可读形式（C₉H₈O₄） */
    public static String prettifyFormula(String formula) {
        if (formula == null || formula.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(formula.length());
        for (int i = 0; i < formula.length(); i++) {
            char c = formula.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(toSubscript(c - '0'));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 针对无共价键的单原子/离子化合物（水、盐酸、烧碱、食盐、硼氢化钠等）返回直观展示式 */
    public static String formatNonBondedDisplay(String smiles, String formula) {
        return switch (smiles) {
            case "O" -> "H₂O";
            case "Cl" -> "HCl";
            case "Br" -> "HBr";
            case "[Mg]" -> "Mg";
            case "[Li]" -> "Li";
            case "[Na]" -> "Na";
            case "[K]" -> "K";
            case "[Fe]" -> "Fe";
            case "[Cu]" -> "Cu";
            case "[Zn]" -> "Zn";
            case "[Al]" -> "Al";
            case "[Ag]" -> "Ag";
            case "[Ca+2].[O-2]" -> "Ca²⁺  O²⁻";
            case "[Ca+2].[OH-].[OH-]" -> "Ca²⁺  2OH⁻";
            case "[Ca+2].[Cl-].[Cl-]" -> "Ca²⁺  2Cl⁻";
            case "[Ca+2].[Cl-].[Cl-].O" -> "CaCl₂·H₂O";
            case "[Mg+2].[O-2]" -> "Mg²⁺  O²⁻";
            case "[Mg+2].[Cl-].[Cl-]" -> "Mg²⁺  2Cl⁻";
            case "[Na+].[Na+].[O-2]" -> "2Na⁺  O²⁻";
            case "[Na+].[H-]" -> "Na⁺  H⁻";
            case "[Li+].[OH-]" -> "Li⁺  OH⁻";
            case "[Cu+2].[O-2]" -> "Cu²⁺  O²⁻";
            case "[Cu+].[Cu+].[O-2]" -> "2Cu⁺  O²⁻";
            case "[Cu+2].[OH-].[OH-]" -> "Cu²⁺  2OH⁻";
            case "[Cu+].[I-]" -> "Cu⁺  I⁻";
            case "[Mn+2].[O-2]" -> "Mn²⁺  O²⁻";
            case "[Ag+].[Ag+].[O-2]" -> "2Ag⁺  O²⁻";
            case "[Ag+].[Cl-]" -> "Ag⁺  Cl⁻";
            case "[Na+].[OH-]" -> "Na⁺  OH⁻";
            case "[K+].[OH-]" -> "K⁺  OH⁻";
            case "[Na+].[Cl-]", "[Cl-].[Na+]" -> "Na⁺  Cl⁻";
            case "[Na+].[Br-]", "[Br-].[Na+]" -> "Na⁺  Br⁻";
            case "[BH4-].[Na+]", "[Na+].[BH4-]" -> "Na⁺  BH₄⁻";
            default -> prettifyFormula(formula != null && !formula.isBlank() ? formula : smiles);
        };
    }

    private static String toSubscript(int n) {
        return switch (n) {
            case 0 -> "₀";
            case 1 -> "₁";
            case 2 -> "₂";
            case 3 -> "₃";
            case 4 -> "₄";
            case 5 -> "₅";
            case 6 -> "₆";
            case 7 -> "₇";
            case 8 -> "₈";
            case 9 -> "₉";
            default -> Integer.toString(n);
        };
    }

    private static long edgeKey(int u, int v) {
        int a = Math.min(u, v);
        int b = Math.max(u, v);
        return (((long) a) << 32) | (b & 0xFFFFFFFFL);
    }

    private static List<int[]> findSmallCycles(List<List<Integer>> adj, int n, int minLen, int maxLen) {
        List<int[]> cycles = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] path = new int[maxLen];
        boolean[] visited = new boolean[n];

        for (int start = 0; start < n; start++) {
            if (adj.get(start).size() < 2) continue;
            Arrays.fill(visited, false);
            visited[start] = true;
            path[0] = start;
            dfsCycle(adj, start, start, 1, minLen, maxLen, path, visited, seen, cycles);
        }
        return cycles;
    }

    private static void dfsCycle(List<List<Integer>> adj, int start, int curr, int depth,
                                 int minLen, int maxLen, int[] path, boolean[] visited,
                                 Set<String> seen, List<int[]> out) {
        for (int next : adj.get(curr)) {
            if (next == start && depth >= minLen) {
                int[] cycle = Arrays.copyOf(path, depth);
                int[] sorted = Arrays.copyOf(cycle, depth);
                Arrays.sort(sorted);
                String sig = Arrays.toString(sorted);
                if (seen.add(sig)) {
                    out.add(cycle);
                }
            } else if (depth < maxLen && next > start && !visited[next]) {
                visited[next] = true;
                path[depth] = next;
                dfsCycle(adj, start, next, depth + 1, minLen, maxLen, path, visited, seen, out);
                visited[next] = false;
            }
        }
    }
}
