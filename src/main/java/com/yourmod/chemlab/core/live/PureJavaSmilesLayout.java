package com.yourmod.chemlab.core.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 纯 Java 轻量级 SMILES 分子图解析器、物性估算器与 2D 键线式布局器：
 * - 零外部依赖，在无 Python / 断网环境下依然能把任意新推演出的 SMILES 实时转化为
 *   CompoundInfo + 与 MoleculeGraph2D 完全兼容的 graph_2d JSON。
 * - 同时为 PureJavaOrganicEngine 提供原子/化学键图数据结构与 SMILES 重建能力。
 */
public final class PureJavaSmilesLayout {
    private static final double BOND_LEN = 1.5;

    private static final Map<String, Double> ATOMIC_MASS = Map.ofEntries(
            Map.entry("H", 1.008), Map.entry("B", 10.81), Map.entry("C", 12.011),
            Map.entry("N", 14.007), Map.entry("O", 15.999), Map.entry("F", 18.998),
            Map.entry("Na", 22.990), Map.entry("Mg", 24.305), Map.entry("Al", 26.982),
            Map.entry("Si", 28.085), Map.entry("P", 30.974), Map.entry("S", 32.06),
            Map.entry("Cl", 35.45), Map.entry("K", 39.098), Map.entry("Ca", 40.078),
            Map.entry("Cr", 51.996), Map.entry("Mn", 54.938), Map.entry("Fe", 55.845),
            Map.entry("Cu", 63.546), Map.entry("Zn", 65.38), Map.entry("Br", 79.904),
            Map.entry("Pd", 106.42), Map.entry("Ag", 107.868), Map.entry("I", 126.904)
    );

    public static final class Atom {
        public int id;
        public String symbol;
        public boolean aromatic;
        public int charge;
        public int explicitH; // -1 表示未在方括号中显式指定
        public boolean bracketed;

        public Atom(int id, String symbol, boolean aromatic, int charge, int explicitH, boolean bracketed) {
            this.id = id;
            this.symbol = symbol;
            this.aromatic = aromatic;
            this.charge = charge;
            this.explicitH = explicitH;
            this.bracketed = bracketed;
        }

        public Atom copy(int newId) {
            return new Atom(newId, symbol, aromatic, charge, explicitH, bracketed);
        }
    }

    public static final class Bond {
        public int a;
        public int b;
        public int order; // 1=单键, 2=双键, 3=三键, 4=芳香键

        public Bond(int a, int b, int order) {
            this.a = a;
            this.b = b;
            this.order = order;
        }

        public int other(int u) {
            return u == a ? b : a;
        }
    }

    public static final class MolGraph {
        public final List<Atom> atoms = new ArrayList<>();
        public final List<Bond> bonds = new ArrayList<>();

        public List<Bond> bondsOf(int atomId) {
            List<Bond> res = new ArrayList<>();
            for (Bond b : bonds) {
                if (b.a == atomId || b.b == atomId) res.add(b);
            }
            return res;
        }

        public List<Integer> neighborsOf(int atomId) {
            List<Integer> res = new ArrayList<>();
            for (Bond b : bonds) {
                if (b.a == atomId) res.add(b.b);
                else if (b.b == atomId) res.add(b.a);
            }
            return res;
        }

        @Nullable
        public Bond findBond(int u, int v) {
            for (Bond b : bonds) {
                if ((b.a == u && b.b == v) || (b.a == v && b.b == u)) return b;
            }
            return null;
        }

        public int addAtom(String symbol, boolean aromatic, int charge, int explicitH, boolean bracketed) {
            int id = atoms.size();
            atoms.add(new Atom(id, symbol, aromatic, charge, explicitH, bracketed));
            return id;
        }

        public void addBond(int u, int v, int order) {
            if (u == v || findBond(u, v) != null) return;
            bonds.add(new Bond(u, v, order));
        }

        public void removeBond(int u, int v) {
            bonds.removeIf(b -> (b.a == u && b.b == v) || (b.a == v && b.b == u));
        }

        public double bondOrderSum(int atomId) {
            double s = 0.0;
            for (Bond b : bonds) {
                if (b.a == atomId || b.b == atomId) {
                    s += (b.order == 4 ? 1.5 : b.order);
                }
            }
            return s;
        }

        public int implicitHydrogens(int atomId) {
            Atom a = atoms.get(atomId);
            if ("H".equals(a.symbol)) return 0;
            if (a.bracketed) {
                return Math.max(0, a.explicitH);
            }
            int std = defaultValenceForCharge(a.symbol, a.charge);
            if (std <= 0) return 0;
            double orderSum = bondOrderSum(atomId);
            int used = (int) Math.ceil(orderSum - 1e-6);
            return Math.max(0, std - used);
        }

        /** 提取去掉已删节点后的连通分量并重编号 */
        public MolGraph subgraph(Set<Integer> keepIds) {
            MolGraph g = new MolGraph();
            Map<Integer, Integer> remap = new HashMap<>();
            List<Integer> sorted = new ArrayList<>(keepIds);
            Collections.sort(sorted);
            for (int oldId : sorted) {
                int newId = g.atoms.size();
                remap.put(oldId, newId);
                g.atoms.add(atoms.get(oldId).copy(newId));
            }
            for (Bond b : bonds) {
                Integer na = remap.get(b.a);
                Integer nb = remap.get(b.b);
                if (na != null && nb != null) {
                    g.bonds.add(new Bond(na, nb, b.order));
                }
            }
            return g;
        }

        public MolGraph copy() {
            Set<Integer> all = new HashSet<>();
            for (int i = 0; i < atoms.size(); i++) all.add(i);
            return subgraph(all);
        }
    }

    private PureJavaSmilesLayout() {}

    @Nullable
    public static MolGraph parseSmiles(String smiles) {
        if (smiles == null || smiles.isBlank()) return null;
        String s = smiles.trim();
        MolGraph g = new MolGraph();
        Deque<Integer> stack = new ArrayDeque<>();
        Map<Integer, int[]> ringOpen = new HashMap<>(); // ringNum -> [atomId, pendingOrder]
        int prevAtom = -1;
        int pendingOrder = 0; // 0 表示默认

        int i = 0;
        int n = s.length();
        while (i < n) {
            char ch = s.charAt(i);
            if (ch == ' ' || ch == '\t') {
                i++;
                continue;
            }
            if (ch == '.') {
                prevAtom = -1;
                pendingOrder = 0;
                i++;
                continue;
            }
            if (ch == '(') {
                if (prevAtom >= 0) stack.push(prevAtom);
                i++;
                continue;
            }
            if (ch == ')') {
                if (!stack.isEmpty()) prevAtom = stack.pop();
                pendingOrder = 0;
                i++;
                continue;
            }
            if (ch == '-') { pendingOrder = 1; i++; continue; }
            if (ch == '=') { pendingOrder = 2; i++; continue; }
            if (ch == '#') { pendingOrder = 3; i++; continue; }
            if (ch == ':') { pendingOrder = 4; i++; continue; }
            if (ch == '/' || ch == '\\') { i++; continue; }

            // 环闭合数字
            if (Character.isDigit(ch) || ch == '%') {
                int ringNum;
                if (ch == '%') {
                    if (i + 2 >= n) return null;
                    ringNum = Integer.parseInt(s.substring(i + 1, i + 3));
                    i += 3;
                } else {
                    ringNum = ch - '0';
                    i++;
                }
                if (prevAtom < 0) return null;
                int[] opened = ringOpen.remove(ringNum);
                if (opened == null) {
                    ringOpen.put(ringNum, new int[]{prevAtom, pendingOrder});
                } else {
                    int order = pendingOrder != 0 ? pendingOrder : opened[1];
                    if (order == 0) {
                        order = (g.atoms.get(opened[0]).aromatic && g.atoms.get(prevAtom).aromatic) ? 4 : 1;
                    }
                    g.addBond(opened[0], prevAtom, order);
                }
                pendingOrder = 0;
                continue;
            }

            // 方括号原子
            if (ch == '[') {
                int close = s.indexOf(']', i + 1);
                if (close < 0) return null;
                String inner = s.substring(i + 1, close);
                Atom parsed = parseBracketAtom(g.atoms.size(), inner);
                if (parsed == null) return null;
                g.atoms.add(parsed);
                if (prevAtom >= 0) {
                    int order = pendingOrder != 0 ? pendingOrder
                            : (g.atoms.get(prevAtom).aromatic && parsed.aromatic ? 4 : 1);
                    g.addBond(prevAtom, parsed.id, order);
                }
                prevAtom = parsed.id;
                pendingOrder = 0;
                i = close + 1;
                continue;
            }

            // 有机子集原子
            String sym = null;
            boolean arom = false;
            if (ch == 'C' && i + 1 < n && s.charAt(i + 1) == 'l') {
                sym = "Cl"; i += 2;
            } else if (ch == 'B' && i + 1 < n && s.charAt(i + 1) == 'r') {
                sym = "Br"; i += 2;
            } else if ("BCNOPSFI".indexOf(ch) >= 0) {
                sym = String.valueOf(ch); i++;
            } else if ("cnospb".indexOf(ch) >= 0) {
                sym = String.valueOf(Character.toUpperCase(ch));
                arom = true;
                i++;
            } else {
                return null;
            }

            int id = g.addAtom(sym, arom, 0, -1, false);
            if (prevAtom >= 0) {
                int order = pendingOrder != 0 ? pendingOrder
                        : (g.atoms.get(prevAtom).aromatic && arom ? 4 : 1);
                g.addBond(prevAtom, id, order);
            }
            prevAtom = id;
            pendingOrder = 0;
        }

        if (g.atoms.isEmpty()) return null;
        return g;
    }

    @Nullable
    private static Atom parseBracketAtom(int id, String inner) {
        int i = 0;
        int n = inner.length();
        // 跳过同位素数字
        while (i < n && Character.isDigit(inner.charAt(i))) i++;
        if (i >= n) return null;

        char c1 = inner.charAt(i);
        boolean arom = Character.isLowerCase(c1);
        String sym;
        if (arom) {
            sym = String.valueOf(Character.toUpperCase(c1));
            i++;
        } else {
            if (i + 1 < n && Character.isLowerCase(inner.charAt(i + 1))) {
                sym = inner.substring(i, i + 2);
                i += 2;
            } else {
                sym = String.valueOf(c1);
                i++;
            }
        }

        // 跳过手性 @ / @@
        while (i < n && inner.charAt(i) == '@') i++;

        int explicitH = 0;
        if (i < n && inner.charAt(i) == 'H') {
            i++;
            if (i < n && Character.isDigit(inner.charAt(i))) {
                explicitH = inner.charAt(i) - '0';
                i++;
            } else {
                explicitH = 1;
            }
        }

        int charge = 0;
        if (i < n && (inner.charAt(i) == '+' || inner.charAt(i) == '-')) {
            int sign = inner.charAt(i) == '+' ? 1 : -1;
            i++;
            int mag = 1;
            if (i < n && Character.isDigit(inner.charAt(i))) {
                mag = inner.charAt(i) - '0';
                i++;
            } else {
                while (i < n && inner.charAt(i) == (sign > 0 ? '+' : '-')) {
                    mag++;
                    i++;
                }
            }
            charge = sign * mag;
        }
        return new Atom(id, sym, arom, charge, explicitH, true);
    }

    /** 将分子图重新序列化为紧凑 SMILES（支持环闭合、分支与多片段） */
    public static String toSmiles(MolGraph g) {
        if (g.atoms.isEmpty()) return "";
        int n = g.atoms.size();
        boolean[] visited = new boolean[n];
        List<String> frags = new ArrayList<>();

        for (int start = 0; start < n; start++) {
            if (visited[start]) continue;
            // 先找当前连通分量的所有环闭合边
            Set<Long> treeEdges = new HashSet<>();
            List<int[]> backEdges = new ArrayList<>();
            boolean[] dfsVis = new boolean[n];
            int[] parent = new int[n];
            Arrays.fill(parent, -1);
            buildSpanningTree(g, start, -1, dfsVis, parent, treeEdges, backEdges);

            Map<Integer, List<int[]>> ringLabels = new HashMap<>(); // atom -> list of [ringId, bondOrder, isClosing]
            int nextRing = 1;
            for (int[] be : backEdges) {
                int u = be[0], v = be[1], ord = be[2];
                int rid = nextRing++;
                ringLabels.computeIfAbsent(u, k -> new ArrayList<>()).add(new int[]{rid, ord, 0});
                ringLabels.computeIfAbsent(v, k -> new ArrayList<>()).add(new int[]{rid, ord, 1});
            }

            StringBuilder sb = new StringBuilder();
            emitSmilesDfs(g, start, -1, visited, treeEdges, ringLabels, sb);
            frags.add(sb.toString());
        }
        Collections.sort(frags);
        return String.join(".", frags);
    }

    private static void buildSpanningTree(MolGraph g, int u, int p, boolean[] vis, int[] parent,
                                          Set<Long> treeEdges, List<int[]> backEdges) {
        vis[u] = true;
        parent[u] = p;
        for (Bond b : g.bondsOf(u)) {
            int v = b.other(u);
            if (v == p) continue;
            if (!vis[v]) {
                treeEdges.add(edgeKey(u, v));
                buildSpanningTree(g, v, u, vis, parent, treeEdges, backEdges);
            } else if (u < v && !treeEdges.contains(edgeKey(u, v))) {
                backEdges.add(new int[]{u, v, b.order});
            }
        }
    }

    private static void emitSmilesDfs(MolGraph g, int u, int p, boolean[] vis, Set<Long> treeEdges,
                                      Map<Integer, List<int[]>> ringLabels, StringBuilder sb) {
        vis[u] = true;
        sb.append(formatAtomSmiles(g, g.atoms.get(u)));
        List<int[]> rls = ringLabels.get(u);
        if (rls != null) {
            for (int[] rl : rls) {
                int rid = rl[0], ord = rl[1], isClose = rl[2];
                if (isClose == 0) {
                    sb.append(bondSymbol(g.atoms.get(u).aromatic, ord));
                }
                sb.append(rid < 10 ? String.valueOf(rid) : ("%" + rid));
            }
        }

        List<Bond> children = new ArrayList<>();
        for (Bond b : g.bondsOf(u)) {
            int v = b.other(u);
            if (v == p || vis[v] || !treeEdges.contains(edgeKey(u, v))) continue;
            children.add(b);
        }
        for (int idx = 0; idx < children.size(); idx++) {
            Bond b = children.get(idx);
            int v = b.other(u);
            boolean branch = idx < children.size() - 1;
            if (branch) sb.append('(');
            sb.append(bondSymbol(g.atoms.get(u).aromatic && g.atoms.get(v).aromatic, b.order));
            emitSmilesDfs(g, v, u, vis, treeEdges, ringLabels, sb);
            if (branch) sb.append(')');
        }
    }

    private static String bondSymbol(boolean bothArom, int order) {
        if (order == 2) return "=";
        if (order == 3) return "#";
        if (order == 4) return "";
        return bothArom ? "-" : "";
    }

    private static String formatAtomSmiles(MolGraph g, Atom a) {
        boolean organic = Set.of("B", "C", "N", "O", "P", "S", "F", "Cl", "Br", "I").contains(a.symbol);
        if (organic && !a.bracketed && a.charge == 0) {
            return a.aromatic ? a.symbol.toLowerCase(Locale.ROOT) : a.symbol;
        }
        StringBuilder sb = new StringBuilder("[");
        sb.append(a.aromatic ? a.symbol.toLowerCase(Locale.ROOT) : a.symbol);
        int hCount = a.bracketed ? Math.max(0, a.explicitH)
                : (a.explicitH >= 0 ? a.explicitH : g.implicitHydrogens(a.id));
        if (hCount > 0) {
            sb.append('H');
            if (hCount > 1) sb.append(hCount);
        }
        if (a.charge != 0) {
            sb.append(a.charge > 0 ? '+' : '-');
            if (Math.abs(a.charge) > 1) sb.append(Math.abs(a.charge));
        }
        sb.append(']');
        return sb.toString();
    }

    /** 根据 SMILES 构建完整的纯 Java 估算 CompoundInfo（含实时生成的 graph_2d） */
    @Nullable
    public static CompoundInfo buildEstimatedCompound(String smiles, @Nullable String preferredNameZh) {
        MolGraph g = parseSmiles(smiles);
        if (g == null) return null;

        Map<String, Integer> counts = new LinkedHashMap<>();
        int totalH = 0;
        int heavy = 0;
        int aromCount = 0;
        int ohNhCount = 0;
        int polarAtoms = 0;
        int halogens = 0;
        int nitroCount = 0;
        boolean hasCharge = false;

        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            int ih = g.implicitHydrogens(i);
            if ("H".equals(a.symbol)) {
                totalH++;
                continue;
            }
            heavy++;
            counts.merge(a.symbol, 1, Integer::sum);
            totalH += ih;
            if (a.aromatic) aromCount++;
            if (a.charge != 0) hasCharge = true;
            if ("O".equals(a.symbol) || "N".equals(a.symbol)) {
                polarAtoms++;
                if (ih > 0) ohNhCount++;
            }
            if ("F".equals(a.symbol) || "Cl".equals(a.symbol) || "Br".equals(a.symbol) || "I".equals(a.symbol)) {
                halogens++;
            }
            if ("N".equals(a.symbol) && a.charge > 0) {
                int oNeighbors = 0;
                for (int nb : g.neighborsOf(i)) {
                    if ("O".equals(g.atoms.get(nb).symbol)) oNeighbors++;
                }
                if (oNeighbors >= 2) nitroCount++;
            }
        }
        if (totalH > 0) counts.merge("H", totalH, Integer::sum);

        String formula = formatHillFormula(counts);
        double mw = 0.0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            mw += ATOMIC_MASS.getOrDefault(e.getKey(), 12.011) * e.getValue();
        }
        mw = Math.round(mw * 100.0) / 100.0;

        // 基团经验估算物性
        int cCount = counts.getOrDefault("C", 0);
        double logP = 0.45 * cCount - 0.85 * polarAtoms - 0.55 * ohNhCount + 0.55 * halogens - (hasCharge ? 2.5 : 0.0);
        logP = Math.round(Math.max(-5.0, Math.min(8.5, logP)) * 100.0) / 100.0;

        double bpK;
        double mpK;
        double density = 0.78 + 0.03 * polarAtoms + 0.025 * aromCount + 0.18 * halogens + (hasCharge ? 0.45 : 0.0);
        density = Math.round(Math.max(0.62, Math.min(2.2, density)) * 100.0) / 100.0;

        boolean isIonicSalt = smiles.contains(".") && smiles.contains("+") && smiles.contains("-");
        boolean hasMetal = counts.containsKey("Na") || counts.containsKey("K") || counts.containsKey("Li")
                || counts.containsKey("Mg") || counts.containsKey("Ca") || counts.containsKey("Ba")
                || counts.containsKey("Al") || counts.containsKey("Zn") || counts.containsKey("Fe")
                || counts.containsKey("Cu") || counts.containsKey("Ag") || counts.containsKey("Mn")
                || counts.containsKey("Sn") || counts.containsKey("Pd") || counts.containsKey("Pt");
        if (isIonicSalt || (hasCharge && hasMetal)) {
            if (cCount == 0) {
                bpK = 1050.0;
                mpK = 620.0;
                density = Math.max(density, 1.85);
            } else if (hasMetal) {
                bpK = 780.0;
                mpK = 520.0;
                density = Math.max(density, 1.30);
            } else {
                bpK = 660.0;
                mpK = 430.0;
                density = Math.max(density, 1.18);
            }
        } else {
            bpK = 225.0 + 18.5 * Math.pow(Math.max(1, heavy), 0.72)
                    + 36.0 * ohNhCount + 14.0 * polarAtoms + 4.5 * aromCount + 12.0 * halogens;
            bpK = Math.max(200.0, Math.min(720.0, Math.round(bpK * 10.0) / 10.0));
            mpK = Math.max(130.0, Math.min(bpK - 25.0,
                    155.0 + 11.0 * heavy + 22.0 * ohNhCount + 8.0 * aromCount));
            mpK = Math.round(mpK * 10.0) / 10.0;
        }

        int colorRgb = estimateColorRgb(nitroCount, aromCount, counts, mpK, hasCharge);
        String nameZh = (preferredNameZh != null && !preferredNameZh.isBlank())
                ? preferredNameZh
                : autoChineseName(g, formula, nitroCount, aromCount, hasCharge);
        String graph2d = generateGraph2DJson(g);

        return new CompoundInfo(smiles, nameZh, formula, mw, bpK, mpK, density, logP, null, colorRgb, graph2d);
    }

    /** 为任意 MolGraph 生成与 MoleculeGraph2D 兼容的 2D 键线式 JSON */
    public static String generateGraph2DJson(MolGraph g) {
        int n = g.atoms.size();
        if (n == 0) return null;

        // 找出所有连通分量分别排版后水平拼接
        boolean[] seenComp = new boolean[n];
        double[] x = new double[n];
        double[] y = new double[n];
        double[] z = new double[n];
        Arrays.fill(z, 0.5);
        boolean any3d = false;
        double offsetX = 0.0;

        for (int s = 0; s < n; s++) {
            if (seenComp[s]) continue;
            List<Integer> comp = new ArrayList<>();
            Deque<Integer> q = new ArrayDeque<>();
            q.add(s);
            seenComp[s] = true;
            while (!q.isEmpty()) {
                int u = q.poll();
                comp.add(u);
                for (int v : g.neighborsOf(u)) {
                    if (!seenComp[v]) {
                        seenComp[v] = true;
                        q.add(v);
                    }
                }
            }
            if (layoutComponent(g, comp, x, y, z)) {
                any3d = true;
            }

            // 计算包围盒并按 offsetX 平移
            double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
            double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (int u : comp) {
                if (x[u] < minX) minX = x[u];
                if (x[u] > maxX) maxX = x[u];
                if (y[u] < minY) minY = y[u];
                if (y[u] > maxY) maxY = y[u];
            }
            double cy = (minY + maxY) * 0.5;
            for (int u : comp) {
                x[u] = x[u] - minX + offsetX;
                y[u] = y[u] - cy;
            }
            offsetX += Math.max(1.2, maxX - minX) + 2.2;
        }

        // 归一化中心到原点并序列化为 {"a":[...],"b":[...](,"z":[...])}
        JsonObject root = new JsonObject();
        JsonArray aArr = new JsonArray();
        for (int i = 0; i < n; i++) {
            JsonArray item = new JsonArray();
            item.add(g.atoms.get(i).symbol);
            item.add(Math.round(x[i] * 100.0) / 100.0);
            item.add(Math.round(y[i] * 100.0) / 100.0);
            item.add(g.atoms.get(i).charge);
            item.add(g.implicitHydrogens(i));
            aArr.add(item);
        }
        JsonArray bArr = new JsonArray();
        for (Bond b : g.bonds) {
            JsonArray item = new JsonArray();
            item.add(b.a);
            item.add(b.b);
            item.add(b.order);
            bArr.add(item);
        }
        root.add("a", aArr);
        root.add("b", bArr);
        if (any3d) {
            double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
            for (double zv : z) {
                if (zv < minZ) minZ = zv;
                if (zv > maxZ) maxZ = zv;
            }
            if (maxZ - minZ > 0.05) {
                JsonArray zArr = new JsonArray();
                for (int i = 0; i < n; i++) {
                    zArr.add(Math.round(z[i] * 1000.0) / 1000.0);
                }
                root.add("z", zArr);
            }
        }
        return root.toString();
    }

    private static boolean layoutComponent(MolGraph g, List<Integer> comp, double[] x, double[] y, double[] z) {
        if (comp.size() == 1) {
            int u = comp.get(0);
            x[u] = 0.0;
            y[u] = 0.0;
            z[u] = 0.5;
            return false;
        }
        Set<Integer> compSet = new HashSet<>(comp);
        if (comp.size() >= 4 && is3dCageComponent(g, comp, compSet)) {
            layout3dCageComponent(g, comp, compSet, x, y, z);
            return true;
        }
        boolean[] placed = new boolean[g.atoms.size()];
        List<int[]> rings = findSmallRings(g, comp, 3, 8);
        boolean[] inSmallRing = new boolean[g.atoms.size()];
        for (int[] ring : rings) {
            if (ring.length <= 7) {
                for (int v : ring) inSmallRing[v] = true;
            }
        }
        // 优先排 6 元和 5 元环；同环长时优先选择度之和更大的中心环（如 1,3,5-三苯基苯的中心苯环）
        rings.sort((r1, r2) -> {
            int pCmp = Integer.compare(ringPriority(r1.length), ringPriority(r2.length));
            if (pCmp != 0) return pCmp;
            int d1 = 0, d2 = 0;
            for (int v : r1) d1 += g.neighborsOf(v).size();
            for (int v : r2) d2 += g.neighborsOf(v).size();
            return Integer.compare(d2, d1);
        });

        if (!rings.isEmpty()) {
            placeRegularRing(rings.get(0), x, y, placed);
            // 迭代放置与已放置原子共享边或顶点的并环 / 螺环（含进展判定与上限守卫，杜绝非相邻双点死循环）
            boolean progress = true;
            int guard = 0;
            int maxIter = rings.size() * 2 + 4;
            while (progress && guard++ < maxIter) {
                progress = false;
                for (int[] ring : rings) {
                    int placedCnt = 0;
                    for (int v : ring) if (placed[v]) placedCnt++;
                    if (placedCnt == ring.length || placedCnt == 0) continue;
                    if (placedCnt == 2) {
                        if (placeFusedRing(ring, x, y, placed)) {
                            progress = true;
                        }
                    } else if (placedCnt == 1) {
                        if (placeSpiroRing(ring, x, y, placed)) {
                            progress = true;
                        }
                    }
                }
            }
        } else {
            // 纯开链：从最长路径端点开始
            int start = findChainStart(g, comp);
            x[start] = 0.0;
            y[start] = 0.0;
            placed[start] = true;
        }

        // BFS 展开所有环外取代基与开链
        Deque<Integer> q = new ArrayDeque<>();
        for (int u : comp) if (placed[u]) q.add(u);
        while (!q.isEmpty()) {
            int u = q.poll();
            List<Integer> placedNbs = new ArrayList<>();
            List<Integer> unplacedNbs = new ArrayList<>();
            for (int nb : g.neighborsOf(u)) {
                if (!compSet.contains(nb)) continue;
                if (placed[nb]) placedNbs.add(nb);
                else unplacedNbs.add(nb);
            }
            if (unplacedNbs.isEmpty()) continue;

            // 计算基准延伸方向与子原子键角（严格区分 sp 180° / sp2 120° / 季碳十字 90°）
            int k = unplacedNbs.size();
            if (placedNbs.isEmpty()) {
                if (k == 1) {
                    int v = unplacedNbs.get(0);
                    if (placed[v]) continue;
                    Bond vb = g.findBond(u, v);
                    boolean flat = (comp.size() == 2)
                            || (vb != null && vb.order == 3)
                            || isLinearSpCenter(g, v, inSmallRing);
                    double ang = flat ? 0.0 : (Math.PI / 6.0);
                    x[v] = x[u] + BOND_LEN * Math.cos(ang);
                    y[v] = y[u] + BOND_LEN * Math.sin(ang);
                    placed[v] = true;
                    q.add(v);
                    expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                } else if (k == 2) {
                    double[] angs = isLinearSpCenter(g, u, inSmallRing)
                            ? new double[]{0.0, Math.PI}
                            : new double[]{-Math.PI / 6.0, -5.0 * Math.PI / 6.0};
                    for (int idx = 0; idx < 2; idx++) {
                        int v = unplacedNbs.get(idx);
                        if (placed[v]) continue;
                        x[v] = x[u] + BOND_LEN * Math.cos(angs[idx]);
                        y[v] = y[u] + BOND_LEN * Math.sin(angs[idx]);
                        placed[v] = true;
                        q.add(v);
                        expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                    }
                } else if (k == 3) {
                    for (int idx = 0; idx < 3; idx++) {
                        int v = unplacedNbs.get(idx);
                        if (placed[v]) continue;
                        double ang = -Math.PI / 2.0 + 2.0 * Math.PI * idx / 3.0;
                        x[v] = x[u] + BOND_LEN * Math.cos(ang);
                        y[v] = y[u] + BOND_LEN * Math.sin(ang);
                        placed[v] = true;
                        q.add(v);
                        expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                    }
                } else {
                    for (int idx = 0; idx < k; idx++) {
                        int v = unplacedNbs.get(idx);
                        if (placed[v]) continue;
                        double ang = 2.0 * Math.PI * idx / k;
                        x[v] = x[u] + BOND_LEN * Math.cos(ang);
                        y[v] = y[u] + BOND_LEN * Math.sin(ang);
                        placed[v] = true;
                        q.add(v);
                        expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                    }
                }
            } else if (placedNbs.size() == 1) {
                int p = placedNbs.get(0);
                double inAngle = Math.atan2(y[u] - y[p], x[u] - x[p]);
                if (k == 1) {
                    int v = unplacedNbs.get(0);
                    if (placed[v]) continue;
                    double ang;
                    if (isLinearSpCenter(g, u, inSmallRing)) {
                        ang = inAngle; // 精确 180° 直线（丙二烯、炔烃、腈、异氰酸酯、CO2、叠氮等）
                    } else {
                        // 优先依据祖父节点叉积做严格反式交替锯齿，避免垂直链卷曲成 C 形
                        int gp = -1;
                        int gpCount = 0;
                        for (int pnb : g.neighborsOf(p)) {
                            if (pnb == u || !compSet.contains(pnb) || !placed[pnb]) continue;
                            gp = pnb;
                            gpCount++;
                        }
                        double sign;
                        if (gpCount == 1 && gp >= 0) {
                            double cross = (x[p] - x[gp]) * (y[u] - y[p]) - (y[p] - y[gp]) * (x[u] - x[p]);
                            if (Math.abs(cross) > 1e-4) {
                                sign = cross > 0 ? -1.0 : 1.0;
                            } else {
                                sign = (y[u] >= y[p]) ? -1.0 : 1.0;
                            }
                        } else {
                            sign = (y[u] >= y[p]) ? -1.0 : 1.0;
                        }
                        ang = inAngle + sign * (Math.PI / 3.0);
                    }
                    x[v] = x[u] + BOND_LEN * Math.cos(ang);
                    y[v] = y[u] + BOND_LEN * Math.sin(ang);
                    placed[v] = true;
                    q.add(v);
                    expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                } else if (k == 2) {
                    // 精确 120°/120°/120° 平面三角形（羰基、羧基、硝基、异丙基、双取代烯等）
                    double[] angs = {inAngle - Math.PI / 3.0, inAngle + Math.PI / 3.0};
                    for (int idx = 0; idx < 2; idx++) {
                        int v = unplacedNbs.get(idx);
                        if (placed[v]) continue;
                        x[v] = x[u] + BOND_LEN * Math.cos(angs[idx]);
                        y[v] = y[u] + BOND_LEN * Math.sin(angs[idx]);
                        placed[v] = true;
                        q.add(v);
                        expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                    }
                } else if (k == 3) {
                    // 精确 90°×4 十字投影（t-Bu、-CF3、-CCl3、-SO3H、CCl4 等）
                    double[] angs = {inAngle - Math.PI / 2.0, inAngle, inAngle + Math.PI / 2.0};
                    for (int idx = 0; idx < 3; idx++) {
                        int v = unplacedNbs.get(idx);
                        if (placed[v]) continue;
                        x[v] = x[u] + BOND_LEN * Math.cos(angs[idx]);
                        y[v] = y[u] + BOND_LEN * Math.sin(angs[idx]);
                        placed[v] = true;
                        q.add(v);
                        expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                    }
                } else {
                    double spread = 1.3 * Math.PI;
                    for (int idx = 0; idx < k; idx++) {
                        int v = unplacedNbs.get(idx);
                        if (placed[v]) continue;
                        double ang = inAngle - spread * 0.5 + spread * idx / (k - 1);
                        x[v] = x[u] + BOND_LEN * Math.cos(ang);
                        y[v] = y[u] + BOND_LEN * Math.sin(ang);
                        placed[v] = true;
                        q.add(v);
                        expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                    }
                }
            } else {
                // 多个已放置邻居（例如环上顶点）：取邻居平均方向的反方向（向外伸展）
                double sx = 0.0, sy = 0.0;
                for (int p : placedNbs) {
                    double dx = x[p] - x[u];
                    double dy = y[p] - y[u];
                    double len = Math.hypot(dx, dy);
                    if (len > 1e-4) {
                        sx += dx / len;
                        sy += dy / len;
                    }
                }
                double baseAngle = Math.atan2(-sy, -sx);
                double spread = (k == 1) ? 0.0 : (k == 2 ? (Math.PI * 0.45) : (Math.PI * 0.85));
                for (int idx = 0; idx < k; idx++) {
                    int v = unplacedNbs.get(idx);
                    if (placed[v]) continue;
                    double ang = (k == 1) ? baseAngle : (baseAngle - spread * 0.5 + spread * idx / (k - 1));
                    x[v] = x[u] + BOND_LEN * Math.cos(ang);
                    y[v] = y[u] + BOND_LEN * Math.sin(ang);
                    placed[v] = true;
                    q.add(v);
                    expandAttachedRings(rings, v, Math.atan2(y[v] - y[u], x[v] - x[u]), x, y, placed, q);
                }
            }
        }

        // 轻量斥力微调（仅在存在原子碰撞时启用，并保持 sp 中心直线共线）
        if (comp.size() >= 4 && comp.size() <= 60) {
            relaxCoordinates(g, comp, x, y, inSmallRing);
        }
        return false;
    }

    /** 判断任意分子图是否包含 3D 立体笼状或桥环连通分量 */
    public static boolean is3dCageGraph(MolGraph g) {
        if (g == null || g.atoms.size() < 4) return false;
        int n = g.atoms.size();
        boolean[] seen = new boolean[n];
        for (int s = 0; s < n; s++) {
            if (seen[s]) continue;
            List<Integer> comp = new ArrayList<>();
            Deque<Integer> q = new ArrayDeque<>();
            q.add(s);
            seen[s] = true;
            while (!q.isEmpty()) {
                int u = q.poll();
                comp.add(u);
                for (int v : g.neighborsOf(u)) {
                    if (!seen[v]) { seen[v] = true; q.add(v); }
                }
            }
            if (comp.size() >= 4 && is3dCageComponent(g, comp, new HashSet<>(comp))) {
                return true;
            }
        }
        return false;
    }

    /** 基于每条边的最小环（类 SSSR，无数量上限截断）识别 3D 立体笼状与桥环分子 */
    private static boolean is3dCageComponent(MolGraph g, List<Integer> comp, Set<Integer> compSet) {
        List<int[]> compBonds = new ArrayList<>();
        for (Bond b : g.bonds) {
            if (compSet.contains(b.a) && compSet.contains(b.b)) {
                compBonds.add(new int[]{b.a, b.b});
            }
        }
        int cyclomatic = compBonds.size() - comp.size() + 1;
        if (cyclomatic < 2) return false;

        Map<String, List<Integer>> uniqueRings = new LinkedHashMap<>();
        int n = g.atoms.size();
        int[] parent = new int[n];
        int[] dist = new int[n];
        int[] q = new int[comp.size()];

        // 对每条键找所有最短环（精确捕获立方烷 6 个四元面、金刚烷 4 个六元面、P4 四面体 4 个三元面）
        for (int[] e : compBonds) {
            int u = e[0], v = e[1];
            Arrays.fill(dist, -1);
            Arrays.fill(parent, -1);
            int head = 0, tail = 0;
            dist[u] = 0;
            q[tail++] = u;
            int minD = Integer.MAX_VALUE;
            while (head < tail) {
                int cur = q[head++];
                if (dist[cur] >= minD) continue;
                for (int nb : g.neighborsOf(cur)) {
                    if (!compSet.contains(nb)) continue;
                    if ((cur == u && nb == v) || (cur == v && nb == u)) continue;
                    if (nb == v) {
                        minD = dist[cur] + 1;
                    }
                    if (dist[nb] == -1) {
                        dist[nb] = dist[cur] + 1;
                        parent[nb] = cur;
                        q[tail++] = nb;
                    }
                }
            }
            if (minD == Integer.MAX_VALUE || minD > 7) continue;
            for (int nb : g.neighborsOf(v)) {
                if (!compSet.contains(nb) || nb == u) continue;
                if (dist[nb] == minD - 1) {
                    List<Integer> ring = new ArrayList<>();
                    ring.add(v);
                    int curr = nb;
                    while (curr != -1) {
                        ring.add(curr);
                        curr = parent[curr];
                    }
                    int[] sorted = new int[ring.size()];
                    for (int i = 0; i < ring.size(); i++) sorted[i] = ring.get(i);
                    Arrays.sort(sorted);
                    String key = Arrays.toString(sorted);
                    uniqueRings.putIfAbsent(key, ring);
                }
            }
        }

        List<List<Integer>> rings = new ArrayList<>(uniqueRings.values());
        if (rings.size() < 2) return false;

        Map<Integer, Integer> ringCnt = new HashMap<>();
        Map<Integer, Integer> minRingSz = new HashMap<>();
        Map<Integer, Set<Integer>> ringAdj = new HashMap<>();
        for (List<Integer> r : rings) {
            int sz = r.size();
            for (int a : r) {
                ringCnt.merge(a, 1, Integer::sum);
                minRingSz.merge(a, sz, Math::min);
            }
            for (int i = 0; i < sz; i++) {
                int a = r.get(i);
                int b = r.get((i + 1) % sz);
                ringAdj.computeIfAbsent(a, k -> new HashSet<>()).add(b);
                ringAdj.computeIfAbsent(b, k -> new HashSet<>()).add(a);
            }
        }

        // 条件 A：多面体笼状（>= 3 个原子属于 >= 3 个小环，且非芳香或包含 <= 4 元环）
        int cageAtoms = 0;
        for (int a : comp) {
            int cnt = ringCnt.getOrDefault(a, 0);
            if (cnt >= 3) {
                boolean arom = g.atoms.get(a).aromatic;
                int mrs = minRingSz.getOrDefault(a, 99);
                if (!arom || mrs <= 4) {
                    cageAtoms++;
                }
            }
        }
        if (cageAtoms >= 3) return true;

        // 条件 B：典型桥环（两个小环共享 >= 3 个原子，且至少 2 个共享非芳香原子环度 >= 3）
        for (int i = 0; i < rings.size(); i++) {
            Set<Integer> s1 = new HashSet<>(rings.get(i));
            for (int j = i + 1; j < rings.size(); j++) {
                int shared = 0;
                int bridgeheads = 0;
                for (int a : rings.get(j)) {
                    if (s1.contains(a)) {
                        shared++;
                        if (!g.atoms.get(a).aromatic && ringAdj.getOrDefault(a, Set.of()).size() >= 3) {
                            bridgeheads++;
                        }
                    }
                }
                if (shared >= 3 && bridgeheads >= 2) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 确定性 3D Kamada-Kawai 弹簧嵌入 + 96 方向最优正交投影（供无 RDKit 兜底与画板“整”按钮使用） */
    private static void layout3dCageComponent(MolGraph g, List<Integer> comp, Set<Integer> compSet,
                                              double[] x, double[] y, double[] z) {
        int m = comp.size();
        Map<Integer, Integer> toLocal = new HashMap<>(m * 2);
        for (int i = 0; i < m; i++) toLocal.put(comp.get(i), i);

        List<List<Integer>> adj = new ArrayList<>(m);
        for (int i = 0; i < m; i++) adj.add(new ArrayList<>());
        List<int[]> localBonds = new ArrayList<>();
        boolean[][] bonded = new boolean[m][m];
        for (Bond b : g.bonds) {
            if (!compSet.contains(b.a) || !compSet.contains(b.b)) continue;
            int u = toLocal.get(b.a), v = toLocal.get(b.b);
            if (!bonded[u][v]) {
                bonded[u][v] = bonded[v][u] = true;
                adj.get(u).add(v);
                adj.get(v).add(u);
                localBonds.add(new int[]{u, v});
            }
        }

        double[][] dist = new double[m][m];
        for (int i = 0; i < m; i++) Arrays.fill(dist[i], 999.0);
        int[] q = new int[m];
        for (int s = 0; s < m; s++) {
            dist[s][s] = 0.0;
            int head = 0, tail = 0;
            q[tail++] = s;
            while (head < tail) {
                int u = q[head++];
                double du = dist[s][u] + 1.0;
                for (int v : adj.get(u)) {
                    if (dist[s][v] > du) {
                        dist[s][v] = du;
                        q[tail++] = v;
                    }
                }
            }
        }
        double maxD = 1.0;
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < m; j++) {
                if (dist[i][j] < 900.0 && dist[i][j] > maxD) maxD = dist[i][j];
            }
        }
        double scaleNb = maxD >= 5.0 ? 0.62 : (maxD >= 3.0 ? 0.78 : 0.90);

        double[][] p3 = new double[m][3];
        double phi = (1.0 + Math.sqrt(5.0)) * 0.5;
        for (int i = 0; i < m; i++) {
            double zi = 1.0 - 2.0 * (i + 0.5) / Math.max(1, m);
            double ri = Math.sqrt(Math.max(0.0, 1.0 - zi * zi));
            double th = 2.0 * Math.PI * i / phi;
            p3[i][0] = ri * Math.cos(th) * 1.7;
            p3[i][1] = ri * Math.sin(th) * 1.7;
            p3[i][2] = zi * 1.7;
        }

        int iters = 220;
        double[] fx = new double[m], fy = new double[m], fz = new double[m];
        for (int it = 0; it < iters; it++) {
            double lr = 0.09 * (1.0 - 0.7 * (it / (double) iters));
            Arrays.fill(fx, 0.0);
            Arrays.fill(fy, 0.0);
            Arrays.fill(fz, 0.0);
            for (int i = 0; i < m; i++) {
                for (int j = i + 1; j < m; j++) {
                    double dij = dist[i][j];
                    if (dij >= 900.0) continue;
                    double target, w;
                    if (bonded[i][j]) {
                        target = 1.0;
                        w = 3.0;
                    } else if (dij == 2.0) {
                        target = 1.62;
                        w = 1.0;
                    } else {
                        target = scaleNb * dij;
                        w = 1.0 / (dij * dij);
                    }
                    double dx = p3[j][0] - p3[i][0];
                    double dy = p3[j][1] - p3[i][1];
                    double dz = p3[j][2] - p3[i][2];
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d < 1e-4) {
                        dx = 0.05 * ((i + 1) % 3 - 1);
                        dy = 0.05;
                        dz = 0.03;
                        d = 0.08;
                    }
                    double f = w * (d - target) / d;
                    double dfx = f * dx, dfy = f * dy, dfz = f * dz;
                    fx[i] += dfx; fy[i] += dfy; fz[i] += dfz;
                    fx[j] -= dfx; fy[j] -= dfy; fz[j] -= dfz;
                }
            }
            for (int i = 0; i < m; i++) {
                double mag = Math.sqrt(fx[i] * fx[i] + fy[i] * fy[i] + fz[i] * fz[i]);
                if (mag > 1e-6) {
                    double step = Math.min(0.35, lr * mag);
                    p3[i][0] += fx[i] / mag * step;
                    p3[i][1] += fy[i] / mag * step;
                    p3[i][2] += fz[i] / mag * step;
                }
            }
        }

        double bestScore = -1e9;
        double[] bestX = new double[m], bestY = new double[m], bestZ = new double[m];
        double[] curX = new double[m], curY = new double[m], curZ = new double[m];
        int nDirs = 96;
        for (int k = 0; k < nDirs; k++) {
            double vz = 1.0 - 2.0 * (k + 0.5) / nDirs;
            double rxy = Math.sqrt(Math.max(0.0, 1.0 - vz * vz));
            double th = 2.0 * Math.PI * k / phi;
            double vx = rxy * Math.cos(th), vy = rxy * Math.sin(th);
            double upx = Math.abs(vz) < 0.9 ? 0.0 : 1.0;
            double upy = 0.0;
            double upz = Math.abs(vz) < 0.9 ? 1.0 : 0.0;
            double ux = upy * vz - upz * vy;
            double uy = upz * vx - upx * vz;
            double uz = upx * vy - upy * vx;
            double ul = Math.sqrt(ux * ux + uy * uy + uz * uz);
            ux /= ul; uy /= ul; uz /= ul;
            double wx = vy * uz - vz * uy;
            double wy = vz * ux - vx * uz;
            double wz = vx * uy - vy * ux;

            for (int i = 0; i < m; i++) {
                curX[i] = p3[i][0] * ux + p3[i][1] * uy + p3[i][2] * uz;
                curY[i] = p3[i][0] * wx + p3[i][1] * wy + p3[i][2] * wz;
                curZ[i] = p3[i][0] * vx + p3[i][1] * vy + p3[i][2] * vz;
            }
            double sumB = 0.0, minB = Double.MAX_VALUE, maxB = 0.0;
            for (int[] b : localBonds) {
                double bl = Math.hypot(curX[b[0]] - curX[b[1]], curY[b[0]] - curY[b[1]]);
                sumB += bl;
                if (bl < minB) minB = bl;
                if (bl > maxB) maxB = bl;
            }
            double avgB = localBonds.isEmpty() ? 1.0 : sumB / localBonds.size();
            if (avgB < 1e-6) continue;
            minB /= avgB;
            maxB /= avgB;

            double minNb = 1.0;
            boolean hasNb = false;
            for (int i = 0; i < m; i++) {
                for (int j = i + 1; j < m; j++) {
                    if (!bonded[i][j]) {
                        double d = Math.hypot(curX[i] - curX[j], curY[i] - curY[j]) / avgB;
                        if (!hasNb || d < minNb) { minNb = d; hasNb = true; }
                    }
                }
            }
            double minAb = 1.0;
            boolean hasAb = false;
            for (int i = 0; i < m; i++) {
                for (int[] b : localBonds) {
                    if (i == b[0] || i == b[1]) continue;
                    double ax = curX[b[0]], ay = curY[b[0]];
                    double dx = curX[b[1]] - ax, dy = curY[b[1]] - ay;
                    double l2 = dx * dx + dy * dy;
                    double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((curX[i] - ax) * dx + (curY[i] - ay) * dy) / l2)) : 0.0;
                    double d = Math.hypot(curX[i] - (ax + t * dx), curY[i] - (ay + t * dy)) / avgB;
                    if (!hasAb || d < minAb) { minAb = d; hasAb = true; }
                }
            }
            int cross = 0;
            for (int i = 0; i < localBonds.size(); i++) {
                int[] b1 = localBonds.get(i);
                for (int j = i + 1; j < localBonds.size(); j++) {
                    int[] b2 = localBonds.get(j);
                    if (b1[0] == b2[0] || b1[0] == b2[1] || b1[1] == b2[0] || b1[1] == b2[1]) continue;
                    if (segmentsCrossStrict(curX[b1[0]], curY[b1[0]], curX[b1[1]], curY[b1[1]],
                            curX[b2[0]], curY[b2[0]], curX[b2[1]], curY[b2[1]])) {
                        cross++;
                    }
                }
            }
            double score = 3.2 * Math.min(minAb, 0.48)
                    + 2.4 * Math.min(minNb, 0.72)
                    + 2.0 * Math.min(minB, 0.68)
                    - 0.65 * Math.max(0.0, maxB - 1.32)
                    - 0.08 * cross;
            if (score > bestScore) {
                bestScore = score;
                System.arraycopy(curX, 0, bestX, 0, m);
                System.arraycopy(curY, 0, bestY, 0, m);
                System.arraycopy(curZ, 0, bestZ, 0, m);
            }
        }

        double mx = 0.0, my = 0.0;
        for (int i = 0; i < m; i++) { mx += bestX[i]; my += bestY[i]; }
        mx /= m; my /= m;
        double cxx = 0.0, cyy = 0.0, cxy = 0.0;
        for (int i = 0; i < m; i++) {
            double dx = bestX[i] - mx, dy = bestY[i] - my;
            cxx += dx * dx; cyy += dy * dy; cxy += dx * dy;
        }
        if (Math.abs(cxx - cyy) > 1e-6 || Math.abs(cxy) > 1e-6) {
            double ang = -0.5 * Math.atan2(2.0 * cxy, cxx - cyy);
            double ca = Math.cos(ang), sa = Math.sin(ang);
            for (int i = 0; i < m; i++) {
                double dx = bestX[i] - mx, dy = bestY[i] - my;
                bestX[i] = dx * ca - dy * sa;
                bestY[i] = dx * sa + dy * ca;
            }
        }
        double sumB = 0.0;
        for (int[] b : localBonds) sumB += Math.hypot(bestX[b[0]] - bestX[b[1]], bestY[b[0]] - bestY[b[1]]);
        double scale = (localBonds.isEmpty() || sumB < 1e-5) ? 1.0 : (BOND_LEN * localBonds.size() / sumB);
        double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (double zv : bestZ) {
            if (zv < minZ) minZ = zv;
            if (zv > maxZ) maxZ = zv;
        }
        double zSpan = maxZ - minZ;
        for (int i = 0; i < m; i++) {
            int orig = comp.get(i);
            x[orig] = bestX[i] * scale;
            y[orig] = -bestY[i] * scale;
            z[orig] = zSpan > 1e-4 ? (bestZ[i] - minZ) / zSpan : 0.5;
        }
    }

    private static boolean segmentsCrossStrict(double ax, double ay, double bx, double by,
                                               double cx, double cy, double dx, double dy) {
        return ccwStrict(ax, ay, cx, cy, dx, dy) != ccwStrict(bx, by, cx, cy, dx, dy)
                && ccwStrict(ax, ay, bx, by, cx, cy) != ccwStrict(ax, ay, bx, by, dx, dy);
    }

    private static boolean ccwStrict(double ax, double ay, double bx, double by, double cx, double cy) {
        return (cy - ay) * (bx - ax) > (by - ay) * (cx - ax);
    }

    /** 判断具有两条双键（=X=）的中心原子是否应呈 180° 直线构型（SO2/O3 等含孤对电子者保持折线） */
    private static boolean isLinearCumuleneAtom(MolGraph g, int u) {
        Atom a = g.atoms.get(u);
        return ("C".equals(a.symbol) && a.charge == 0)
                || ("N".equals(a.symbol) && a.charge >= 0)
                || ("B".equals(a.symbol) && a.charge < 0);
    }

    /** 判断原子是否为 180° 直线型 sp 杂化/二配位中心 */
    private static boolean isLinearSpCenter(MolGraph g, int u, boolean[] inSmallRing) {
        if (u < 0 || u >= g.atoms.size()) return false;
        if (inSmallRing != null && u < inSmallRing.length && inSmallRing[u]) return false;
        List<Bond> bs = g.bondsOf(u);
        if (bs.size() != 2) return false;
        int o1 = bs.get(0).order;
        int o2 = bs.get(1).order;
        if ((o1 == 3 && o2 == 1) || (o1 == 1 && o2 == 3)) return true;
        if (o1 == 2 && o2 == 2) return isLinearCumuleneAtom(g, u);
        if (o1 == 1 && o2 == 1) {
            String sym = g.atoms.get(u).symbol;
            return "Be".equals(sym) || "Hg".equals(sym) || "Ag".equals(sym)
                    || "Au".equals(sym) || "Cu".equals(sym) || "Zn".equals(sym) || "Cd".equals(sym);
        }
        return false;
    }

    private static int ringPriority(int len) {
        if (len == 6) return 0;
        if (len == 5) return 1;
        return 2 + Math.abs(len - 6);
    }

    private static void placeRegularRing(int[] ring, double[] x, double[] y, boolean[] placed) {
        int m = ring.length;
        double r = BOND_LEN / (2.0 * Math.sin(Math.PI / m));
        for (int i = 0; i < m; i++) {
            double ang = -Math.PI / 2.0 + 2.0 * Math.PI * i / m;
            x[ring[i]] = r * Math.cos(ang);
            y[ring[i]] = r * Math.sin(ang);
            placed[ring[i]] = true;
        }
    }

    private static boolean placeFusedRing(int[] ring, double[] x, double[] y, boolean[] placed) {
        int m = ring.length;
        // 找到相邻的两个已放置节点 (ring[i], ring[(i+1)%m])
        int idxA = -1, idxB = -1;
        for (int i = 0; i < m; i++) {
            int j = (i + 1) % m;
            if (placed[ring[i]] && placed[ring[j]]) {
                idxA = i;
                idxB = j;
                break;
            }
        }
        if (idxA < 0) return false;
        int a = ring[idxA], b = ring[idxB];
        double mx = (x[a] + x[b]) * 0.5;
        double my = (y[a] + y[b]) * 0.5;
        double dx = x[b] - x[a];
        double dy = y[b] - y[a];
        double edgeLen = Math.max(0.5, Math.hypot(dx, dy));
        double nx = -dy / edgeLen;
        double ny = dx / edgeLen;

        // 选择远离已有已放置质心的那一侧作为新环圆心
        double existingCx = 0.0, existingCy = 0.0;
        int cnt = 0;
        for (int i = 0; i < placed.length; i++) {
            if (placed[i]) { existingCx += x[i]; existingCy += y[i]; cnt++; }
        }
        if (cnt > 0) { existingCx /= cnt; existingCy /= cnt; }
        double apothem = (edgeLen * 0.5) / Math.tan(Math.PI / m);
        double c1x = mx + nx * apothem, c1y = my + ny * apothem;
        double c2x = mx - nx * apothem, c2y = my - ny * apothem;
        double d1 = Math.hypot(c1x - existingCx, c1y - existingCy);
        double d2 = Math.hypot(c2x - existingCx, c2y - existingCy);
        double cx = d1 >= d2 ? c1x : c2x;
        double cy = d1 >= d2 ? c1y : c2y;

        double r = edgeLen / (2.0 * Math.sin(Math.PI / m));
        double angA = Math.atan2(y[a] - cy, x[a] - cx);
        double angB = Math.atan2(y[b] - cy, x[b] - cx);
        double step = angB - angA;
        while (step > Math.PI) step -= 2.0 * Math.PI;
        while (step < -Math.PI) step += 2.0 * Math.PI;
        double dir = step >= 0 ? 1.0 : -1.0;

        boolean placedAny = false;
        for (int k = 1; k < m; k++) {
            int pos = (idxA + k) % m;
            if (!placed[ring[pos]]) {
                double ang = angA + dir * k * (2.0 * Math.PI / m);
                x[ring[pos]] = cx + r * Math.cos(ang);
                y[ring[pos]] = cy + r * Math.sin(ang);
                placed[ring[pos]] = true;
                placedAny = true;
            }
        }
        return placedAny;
    }

    private static boolean placeSpiroRing(int[] ring, double[] x, double[] y, boolean[] placed) {
        int m = ring.length;
        int anchorIdx = -1;
        for (int i = 0; i < m; i++) {
            if (placed[ring[i]]) { anchorIdx = i; break; }
        }
        if (anchorIdx < 0) return false;
        int a = ring[anchorIdx];
        double r = BOND_LEN / (2.0 * Math.sin(Math.PI / m));
        // 沿远离已有已放置原子质心的方向向外展开，避免螺环与左侧原环重叠
        double existingCx = 0.0, existingCy = 0.0;
        int otherCnt = 0;
        for (int i = 0; i < placed.length; i++) {
            if (placed[i] && i != a) {
                existingCx += x[i];
                existingCy += y[i];
                otherCnt++;
            }
        }
        double dirAngle = 0.0;
        if (otherCnt > 0) {
            existingCx /= otherCnt;
            existingCy /= otherCnt;
            double ox = x[a] - existingCx;
            double oy = y[a] - existingCy;
            if (Math.hypot(ox, oy) >= 1e-4) {
                dirAngle = Math.atan2(oy, ox);
            }
        }
        double cx = x[a] + r * Math.cos(dirAngle);
        double cy = y[a] + r * Math.sin(dirAngle);
        double startAngle = dirAngle + Math.PI;
        boolean placedAny = false;
        for (int k = 1; k < m; k++) {
            int pos = (anchorIdx + k) % m;
            if (!placed[ring[pos]]) {
                double ang = startAngle + k * (2.0 * Math.PI / m);
                x[ring[pos]] = cx + r * Math.cos(ang);
                y[ring[pos]] = cy + r * Math.sin(ang);
                placed[ring[pos]] = true;
                placedAny = true;
            }
        }
        return placedAny;
    }

    /** 将通过单键挂载到 anchorAtom 上的独立环按正多边形向外排布 */
    private static void placeAttachedRing(int[] ring, int anchorAtom, double dirAngle,
                                          double[] x, double[] y, boolean[] placed) {
        int m = ring.length;
        int anchorIdx = -1;
        for (int i = 0; i < m; i++) {
            if (ring[i] == anchorAtom) { anchorIdx = i; break; }
        }
        if (anchorIdx < 0) return;
        double r = BOND_LEN / (2.0 * Math.sin(Math.PI / m));
        double cx = x[anchorAtom] + r * Math.cos(dirAngle);
        double cy = y[anchorAtom] + r * Math.sin(dirAngle);
        double startAngle = dirAngle + Math.PI;
        for (int k = 1; k < m; k++) {
            int pos = (anchorIdx + k) % m;
            if (!placed[ring[pos]]) {
                double ang = startAngle + k * (2.0 * Math.PI / m);
                x[ring[pos]] = cx + r * Math.cos(ang);
                y[ring[pos]] = cy + r * Math.sin(ang);
                placed[ring[pos]] = true;
            }
        }
    }

    /** 放置刚挂载的独立环及其共边/共点的稠环或螺环，并全部加入 BFS 队列 */
    private static void expandAttachedRings(List<int[]> rings, int anchorAtom, double dirAngle,
                                            double[] x, double[] y, boolean[] placed, Deque<Integer> q) {
        int[] seedRing = null;
        for (int[] ring : rings) {
            boolean hasAnchor = false;
            int placedCnt = 0;
            for (int v : ring) {
                if (v == anchorAtom) hasAnchor = true;
                if (placed[v]) placedCnt++;
            }
            if (hasAnchor && placedCnt == 1) {
                seedRing = ring;
                break;
            }
        }
        if (seedRing == null) return;
        placeAttachedRing(seedRing, anchorAtom, dirAngle, x, y, placed);
        for (int v : seedRing) {
            if (v != anchorAtom) q.add(v);
        }
        // 传播与之共边（稠环，如 1,1'-联萘）或共点（螺环）的其他小环（含进展判定与上限守卫）
        boolean progress = true;
        int guard = 0;
        int maxIter = rings.size() * 2 + 4;
        while (progress && guard++ < maxIter) {
            progress = false;
            for (int[] ring : rings) {
                int placedCnt = 0;
                for (int v : ring) if (placed[v]) placedCnt++;
                if (placedCnt == ring.length || placedCnt == 0) continue;
                if (placedCnt == 2) {
                    boolean[] before = new boolean[ring.length];
                    for (int i = 0; i < ring.length; i++) before[i] = placed[ring[i]];
                    if (placeFusedRing(ring, x, y, placed)) {
                        for (int i = 0; i < ring.length; i++) {
                            if (!before[i] && placed[ring[i]]) q.add(ring[i]);
                        }
                        progress = true;
                    }
                } else if (placedCnt == 1) {
                    boolean[] before = new boolean[ring.length];
                    for (int i = 0; i < ring.length; i++) before[i] = placed[ring[i]];
                    if (placeSpiroRing(ring, x, y, placed)) {
                        for (int i = 0; i < ring.length; i++) {
                            if (!before[i] && placed[ring[i]]) q.add(ring[i]);
                        }
                        progress = true;
                    }
                }
            }
        }
    }

    private static int findChainStart(MolGraph g, List<Integer> comp) {
        for (int u : comp) {
            if (g.neighborsOf(u).size() <= 1) return u;
        }
        return comp.get(0);
    }

    private static void relaxCoordinates(MolGraph g, List<Integer> comp, double[] x, double[] y, boolean[] inSmallRing) {
        // 先检测是否真正存在非键合原子碰撞；无碰撞时保留精确几何键角
        boolean hasClash = false;
        double clashThreshold = 0.85 * BOND_LEN;
        for (int i = 0; i < comp.size() && !hasClash; i++) {
            int u = comp.get(i);
            for (int j = i + 1; j < comp.size(); j++) {
                int v = comp.get(j);
                if (g.findBond(u, v) != null) continue;
                if (Math.hypot(x[v] - x[u], y[v] - y[u]) < clashThreshold) {
                    hasClash = true;
                    break;
                }
            }
        }
        if (!hasClash) return;

        Set<Integer> compSet = new HashSet<>(comp);
        double[] fx = new double[g.atoms.size()];
        double[] fy = new double[g.atoms.size()];
        for (int iter = 0; iter < 18; iter++) {
            Arrays.fill(fx, 0.0);
            Arrays.fill(fy, 0.0);
            // 非键合近距离排斥
            for (int i = 0; i < comp.size(); i++) {
                int u = comp.get(i);
                for (int j = i + 1; j < comp.size(); j++) {
                    int v = comp.get(j);
                    double dx = x[v] - x[u];
                    double dy = y[v] - y[u];
                    double dist = Math.hypot(dx, dy);
                    if (dist < 1e-4) { dx = 0.05; dy = 0.03; dist = 0.058; }
                    if (dist < 1.15 && g.findBond(u, v) == null) {
                        double push = (1.15 - dist) * 0.12;
                        double ux = dx / dist, uy = dy / dist;
                        fx[u] -= ux * push; fy[u] -= uy * push;
                        fx[v] += ux * push; fy[v] += uy * push;
                    }
                }
            }
            // 键长弹性保持
            for (Bond b : g.bonds) {
                if (!compSet.contains(b.a) || !compSet.contains(b.b)) continue;
                double dx = x[b.b] - x[b.a];
                double dy = y[b.b] - y[b.a];
                double dist = Math.max(0.1, Math.hypot(dx, dy));
                double pull = (dist - BOND_LEN) * 0.22;
                double ux = dx / dist, uy = dy / dist;
                fx[b.a] += ux * pull; fy[b.a] += uy * pull;
                fx[b.b] -= ux * pull; fy[b.b] -= uy * pull;
            }
            // sp 直线中心共线归位力，防止弛豫掰弯丙二烯/炔烃/腈/异氰酸酯等
            for (int u : comp) {
                if (!isLinearSpCenter(g, u, inSmallRing)) continue;
                List<Integer> nbs = g.neighborsOf(u);
                if (nbs.size() == 2) {
                    int p = nbs.get(0), v = nbs.get(1);
                    double mx = (x[p] + x[v]) * 0.5;
                    double my = (y[p] + y[v]) * 0.5;
                    double gx = (mx - x[u]) * 0.45;
                    double gy = (my - y[u]) * 0.45;
                    fx[u] += gx;
                    fy[u] += gy;
                    fx[p] -= gx * 0.25;
                    fy[p] -= gy * 0.25;
                    fx[v] -= gx * 0.25;
                    fy[v] -= gy * 0.25;
                }
            }
            for (int u : comp) {
                x[u] += Math.max(-0.25, Math.min(0.25, fx[u]));
                y[u] += Math.max(-0.25, Math.min(0.25, fy[u]));
            }
        }
    }

    private static List<int[]> findSmallRings(MolGraph g, List<Integer> comp, int minLen, int maxLen) {
        Set<Integer> compSet = new HashSet<>(comp);
        List<int[]> rings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] path = new int[maxLen];
        boolean[] visited = new boolean[g.atoms.size()];
        for (int start : comp) {
            path[0] = start;
            visited[start] = true;
            dfsRings(g, compSet, start, start, 1, minLen, maxLen, path, visited, seen, rings);
            visited[start] = false;
        }
        return rings;
    }

    private static void dfsRings(MolGraph g, Set<Integer> compSet, int start, int curr, int depth,
                                 int minLen, int maxLen, int[] path, boolean[] visited,
                                 Set<String> seen, List<int[]> out) {
        if (ringsCapReached(out)) return;
        for (int next : g.neighborsOf(curr)) {
            if (!compSet.contains(next)) continue;
            if (next == start && depth >= minLen) {
                int[] copy = Arrays.copyOf(path, depth);
                int[] sorted = copy.clone();
                Arrays.sort(sorted);
                String key = Arrays.toString(sorted);
                if (seen.add(key)) out.add(copy);
            } else if (next > start && !visited[next] && depth < maxLen) {
                visited[next] = true;
                path[depth] = next;
                dfsRings(g, compSet, start, next, depth + 1, minLen, maxLen, path, visited, seen, out);
                visited[next] = false;
            }
        }
    }

    private static boolean ringsCapReached(List<int[]> out) {
        return out.size() >= 16;
    }

    public static int defaultValenceForCharge(String symbol, int charge) {
        if (charge == 0) return defaultValence(symbol);
        return switch (symbol) {
            case "C" -> Math.max(0, 4 - Math.abs(charge));
            case "Si" -> charge > 0 ? Math.max(0, 4 - charge) : (charge == -1 ? 3 : 0);
            case "N", "P" -> charge > 0 ? (charge == 1 ? 4 : Math.max(0, 5 - charge)) : Math.max(0, 3 + charge);
            case "O", "S" -> charge > 0 ? (charge == 1 ? 3 : Math.max(0, 4 - charge)) : Math.max(0, 2 + charge);
            case "B" -> charge == -1 ? 4 : (charge < -1 ? Math.max(0, 5 + charge) : Math.max(0, 3 - charge));
            case "F", "Cl", "Br", "I" -> charge < 0 ? 0 : (charge == 1 ? 2 : 0);
            default -> 0;
        };
    }

    private static int defaultValence(String sym) {
        return switch (sym) {
            case "C", "Si" -> 4;
            case "N", "P", "B" -> 3;
            case "O", "S" -> 2;
            case "F", "Cl", "Br", "I", "H" -> 1;
            default -> 0;
        };
    }

    private static String formatHillFormula(Map<String, Integer> counts) {
        StringBuilder sb = new StringBuilder();
        if (counts.containsKey("C")) {
            appendElem(sb, "C", counts.get("C"));
            if (counts.containsKey("H")) appendElem(sb, "H", counts.get("H"));
            counts.keySet().stream()
                    .filter(k -> !"C".equals(k) && !"H".equals(k))
                    .sorted()
                    .forEach(k -> appendElem(sb, k, counts.get(k)));
        } else {
            counts.keySet().stream().sorted()
                    .forEach(k -> appendElem(sb, k, counts.get(k)));
        }
        return sb.toString();
    }

    private static void appendElem(StringBuilder sb, String elem, int cnt) {
        if (cnt <= 0) return;
        sb.append(elem);
        if (cnt > 1) sb.append(cnt);
    }

    private static int estimateColorRgb(int nitroCount, int aromCount, Map<String, Integer> counts,
                                        double mpK, boolean hasCharge) {
        if (nitroCount > 0) return 0xF5E06B; // 硝基芳烃淡黄色
        if (counts.containsKey("Br") && aromCount >= 6) return 0xEFE6CC;
        if (counts.containsKey("I")) return 0xE6D3B3;
        if (aromCount >= 12) return 0xF5F3E6; // 多芳环淡米白晶体
        if (hasCharge || mpK > 305.0) return 0xF2F5F8; // 白色晶体
        return 0xDDEEFF; // 无色澄清液体
    }

    private static String autoChineseName(MolGraph g, String formula, int nitroCount, int aromCount, boolean hasCharge) {
        return ChineseIupacNamer.name(g, formula);
    }

    private static long edgeKey(int u, int v) {
        int a = Math.min(u, v);
        int b = Math.max(u, v);
        return (((long) a) << 32) | (b & 0xFFFFFFFFL);
    }
}
