package com.yourmod.chemlab.core.retro;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Atom;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 离线纯 Java 分子图规范化与同构匹配器：
 * - 自动将画板绘制的凯库勒苯环（6 元单双键交替碳环）芳构化为 aromatic/bondOrder=4
 * - 当手绘 SMILES 与 reactions.db 键名不完全一致时，按分子式进行精确图同构匹配，映射回 DB 标准 SMILES
 * - 提供实时价态校验（返回超价原子索引集合，供画板标红警示）
 */
public final class OfflineGraphMatcher {
    private static final int MAX_ISO_ATOMS = 40;
    private static final long MAX_ISO_NODES = 12_000L;

    private OfflineGraphMatcher() {}

    /** 检测并芳构化 6 元单双键交替全碳环（凯库勒苯环/稠芳环），原地修改 MolGraph */
    public static int aromatizeKekuleRings(MolGraph g) {
        if (g == null || g.atoms.size() < 6 || g.bonds.size() < 6) return 0;
        List<int[]> cycles = findSixMemberedAromaticCandidateRings(g);
        if (cycles.isEmpty()) return 0;

        Set<Long> allCandidateEdges = new HashSet<>();
        for (int[] ring : cycles) {
            for (int i = 0; i < 6; i++) {
                allCandidateEdges.add(edgeKey(ring[i], ring[(i + 1) % 6]));
            }
        }

        Set<Integer> aromAtoms = new HashSet<>();
        Set<Long> aromEdges = new HashSet<>();
        int count = 0;
        for (int[] ring : cycles) {
            if (hasExocyclicNonRingMultipleBond(g, ring, allCandidateEdges)) continue;
            boolean allSingleOrDouble = true;
            int dblCount = 0;
            int aromBondCount = 0;
            for (int i = 0; i < 6; i++) {
                int u = ring[i];
                int v = ring[(i + 1) % 6];
                Bond b = g.findBond(u, v);
                if (b == null) {
                    allSingleOrDouble = false;
                    break;
                }
                if (b.order == 4) {
                    aromBondCount++;
                } else if (b.order == 2) {
                    dblCount++;
                } else if (b.order != 1) {
                    allSingleOrDouble = false;
                    break;
                }
            }
            if (!allSingleOrDouble) continue;
            // 标准凯库勒环：交替 1-2-1-2-1-2，或与已芳构化环共边的稠芳环（如萘/喹啉）
            boolean isKekule = (dblCount == 3 && aromBondCount == 0 && hasAlternatingOrders(g, ring))
                    || (aromBondCount > 0 && (dblCount + aromBondCount >= 3));
            if (isKekule) {
                count++;
                for (int i = 0; i < 6; i++) {
                    int u = ring[i];
                    int v = ring[(i + 1) % 6];
                    aromAtoms.add(u);
                    aromEdges.add(edgeKey(u, v));
                }
            }
        }
        // 迭代检查与已芳构化环并环的凯库勒环（如一次遍历先标了萘左环再标右环）
        if (count > 0) {
            for (int idx : aromAtoms) {
                g.atoms.get(idx).aromatic = true;
            }
            for (Bond b : g.bonds) {
                if (aromEdges.contains(edgeKey(b.a, b.b))) {
                    b.order = 4;
                }
            }
            // 若存在第二环共边但尚未标满，再跑一轮（排除 1,4-萘醌等含环外双键的环）
            for (int[] ring : cycles) {
                if (hasExocyclicNonRingMultipleBond(g, ring, allCandidateEdges)) continue;
                int cArom = 0, cDbl = 0, cOther = 0;
                for (int i = 0; i < 6; i++) {
                    Bond b = g.findBond(ring[i], ring[(i + 1) % 6]);
                    if (b == null) { cOther++; continue; }
                    if (b.order == 4) cArom++;
                    else if (b.order == 2) cDbl++;
                    else if (b.order == 3) cOther++;
                }
                if (cOther == 0 && cArom > 0 && cArom < 6 && cDbl >= 2) {
                    for (int i = 0; i < 6; i++) {
                        int u = ring[i];
                        int v = ring[(i + 1) % 6];
                        g.atoms.get(u).aromatic = true;
                        Bond b = g.findBond(u, v);
                        if (b != null) b.order = 4;
                    }
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 将画板常见中性五价硝基 (-N(=O)=O) 与叠氮 (-N=N#N) 原地规范化为标准两性离子形式
     * (-[N+](=O)[O-] / -N=[N+]=[N-])，避免被误判超价拦截并确保与 RDKit / DB 图同构。
     */
    public static int normalizePentavalentNitrogen(MolGraph g) {
        if (g == null || g.atoms.isEmpty()) return 0;
        int converted = 0;
        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            if (!"N".equals(a.symbol) || a.charge != 0) continue;
            if (g.bondOrderSum(i) < 4.5) continue;

            List<Bond> bs = g.bondsOf(i);
            // 1. 硝基 -N(=O)=O：恰好 2 个双键连向终端中性氧
            List<Bond> termDblO = new ArrayList<>(2);
            for (Bond b : bs) {
                if (b.order != 2) continue;
                Atom nb = g.atoms.get(b.other(i));
                if ("O".equals(nb.symbol) && nb.charge == 0 && g.bondsOf(nb.id).size() == 1) {
                    termDblO.add(b);
                }
            }
            if (termDblO.size() == 2) {
                Bond toIonize = termDblO.get(0);
                Atom oAtom = g.atoms.get(toIonize.other(i));
                toIonize.order = 1;
                a.charge = 1;
                a.explicitH = 0;
                a.bracketed = true;
                oAtom.charge = -1;
                oAtom.explicitH = 0;
                oAtom.bracketed = true;
                converted++;
                continue;
            }

            // 2. 叠氮 -N=N#N：恰好 1 个三键连向终端中性氮且 1 个双键连向另一原子
            Bond termTrpN = null;
            int dblCount = 0;
            for (Bond b : bs) {
                if (b.order == 3) {
                    Atom nb = g.atoms.get(b.other(i));
                    if ("N".equals(nb.symbol) && nb.charge == 0 && g.bondsOf(nb.id).size() == 1) {
                        if (termTrpN != null) { termTrpN = null; break; }
                        termTrpN = b;
                    }
                } else if (b.order == 2) {
                    dblCount++;
                }
            }
            if (termTrpN != null && dblCount == 1) {
                Atom nTerm = g.atoms.get(termTrpN.other(i));
                termTrpN.order = 2;
                a.charge = 1;
                a.explicitH = 0;
                a.bracketed = true;
                nTerm.charge = -1;
                nTerm.explicitH = 0;
                nTerm.bracketed = true;
                converted++;
            }
        }
        return converted;
    }

    private static boolean hasAlternatingOrders(MolGraph g, int[] ring) {
        int prev = -1;
        for (int i = 0; i < 6; i++) {
            Bond b = g.findBond(ring[i], ring[(i + 1) % 6]);
            if (b == null || (b.order != 1 && b.order != 2)) return false;
            if (prev != -1 && b.order == prev) return false;
            prev = b.order;
        }
        return true;
    }

    private static boolean isSixRingAromCandidate(MolGraph g, int idx) {
        Atom a = g.atoms.get(idx);
        if ("C".equals(a.symbol) && a.charge == 0) return true;
        if ("N".equals(a.symbol) && (a.charge == 0 || a.charge == 1)) return true;
        return "O".equals(a.symbol) && a.charge == 1;
    }

    /** 检查环内原子是否带有非候选芳环的环外双/三键（排除醌类、2-吡啶酮等） */
    private static boolean hasExocyclicNonRingMultipleBond(MolGraph g, int[] ring, Set<Long> allCandidateEdges) {
        Set<Integer> inRing = new HashSet<>(8);
        for (int idx : ring) inRing.add(idx);
        for (int idx : ring) {
            for (Bond b : g.bondsOf(idx)) {
                int other = b.other(idx);
                if (inRing.contains(other)) continue;
                if ((b.order == 2 || b.order == 3) && !allCandidateEdges.contains(edgeKey(idx, other))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 查找图中的所有 6 元芳香候选环（全碳或含 N/N+/O+ 杂芳环，去重） */
    private static List<int[]> findSixMemberedAromaticCandidateRings(MolGraph g) {
        int n = g.atoms.size();
        List<int[]> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] path = new int[6];
        boolean[] used = new boolean[n];

        for (int start = 0; start < n; start++) {
            if (!isSixRingAromCandidate(g, start)) continue;
            path[0] = start;
            used[start] = true;
            dfsSixRing(g, start, start, 1, path, used, results, seen);
            used[start] = false;
        }
        return results;
    }

    private static void dfsSixRing(MolGraph g, int start, int curr, int depth,
                                   int[] path, boolean[] used,
                                   List<int[]> results, Set<String> seen) {
        if (depth == 6) {
            if (g.findBond(curr, start) != null) {
                int[] copy = path.clone();
                String key = canonicalRingKey(copy);
                if (seen.add(key)) {
                    results.add(copy);
                }
            }
            return;
        }
        for (int nxt : g.neighborsOf(curr)) {
            if (nxt < start || used[nxt]) continue;
            if (!isSixRingAromCandidate(g, nxt)) continue;
            used[nxt] = true;
            path[depth] = nxt;
            dfsSixRing(g, start, nxt, depth + 1, path, used, results, seen);
            used[nxt] = false;
        }
    }

    private static String canonicalRingKey(int[] ring) {
        int[] sorted = ring.clone();
        Arrays.sort(sorted);
        return Arrays.toString(sorted);
    }

    /** 计算标准 Hill 分子式（C 在前，H 次之，其余元素按字母序） */
    public static String computeFormula(MolGraph g) {
        Map<String, Integer> counts = new TreeMap<>();
        int totalH = 0;
        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            if ("H".equals(a.symbol)) {
                totalH++;
                continue;
            }
            counts.merge(a.symbol, 1, Integer::sum);
            totalH += g.implicitHydrogens(i);
        }
        StringBuilder sb = new StringBuilder();
        Integer cCount = counts.remove("C");
        if (cCount != null && cCount > 0) {
            sb.append("C");
            if (cCount > 1) sb.append(cCount);
        }
        if (totalH > 0) {
            sb.append("H");
            if (totalH > 1) sb.append(totalH);
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            sb.append(e.getKey());
            if (e.getValue() > 1) sb.append(e.getValue());
        }
        return sb.toString();
    }

    /** 将分子图规范化并尝试通过精确图同构匹配回 reactions.db 中的权威化合物 */
    public static Optional<CompoundInfo> matchDatabaseByGraph(MolGraph rawGraph, ChemDatabase db) {
        if (rawGraph == null || rawGraph.atoms.isEmpty()) return Optional.empty();
        MolGraph g = rawGraph.copy();
        aromatizeKekuleRings(g);
        normalizePentavalentNitrogen(g);

        // 1. 直接序列化查 DB
        String directSmi = PureJavaSmilesLayout.toSmiles(g);
        Optional<CompoundInfo> direct = db.getCompound(directSmi);
        if (direct.isPresent()) return direct;

        // 2. 按分子式拉取同分异构体候选，执行精确图同构比对
        String formula = computeFormula(g);
        if (formula.isBlank()) return Optional.empty();
        List<CompoundInfo> candidates = db.getCompoundsByFormula(formula);
        if (candidates.isEmpty()) return Optional.empty();

        for (CompoundInfo ci : candidates) {
            MolGraph cg = PureJavaSmilesLayout.parseSmiles(ci.smiles());
            if (cg == null) continue;
            aromatizeKekuleRings(cg);
            if (areGraphsIsomorphic(g, cg)) {
                return Optional.of(ci);
            }
        }
        return Optional.empty();
    }

    /** 判断两个 MolGraph 是否在原子元素/芳香性/形式电荷与键阶上完全同构 */
    public static boolean areGraphsIsomorphic(MolGraph a, MolGraph b) {
        int n = a.atoms.size();
        if (n != b.atoms.size() || a.bonds.size() != b.bonds.size()) return false;
        if (n == 0) return true;
        if (n > MAX_ISO_ATOMS) return false;

        int[] degA = new int[n];
        int[] degB = new int[n];
        int[][] adjA = new int[n][n];
        int[][] adjB = new int[n][n];
        for (Bond bd : a.bonds) {
            degA[bd.a]++; degA[bd.b]++;
            adjA[bd.a][bd.b] = bd.order;
            adjA[bd.b][bd.a] = bd.order;
        }
        for (Bond bd : b.bonds) {
            degB[bd.a]++; degB[bd.b]++;
            adjB[bd.a][bd.b] = bd.order;
            adjB[bd.b][bd.a] = bd.order;
        }

        // 快速签名过滤
        String[] sigA = new String[n];
        String[] sigB = new String[n];
        for (int i = 0; i < n; i++) {
            sigA[i] = atomSignature(a, i, degA[i], adjA[i]);
            sigB[i] = atomSignature(b, i, degB[i], adjB[i]);
        }
        String[] sortedA = sigA.clone();
        String[] sortedB = sigB.clone();
        Arrays.sort(sortedA);
        Arrays.sort(sortedB);
        if (!Arrays.equals(sortedA, sortedB)) return false;

        // 按候选数最少优先排序搜索顺序
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Map<String, List<Integer>> bBySig = new HashMap<>();
        for (int j = 0; j < n; j++) {
            bBySig.computeIfAbsent(sigB[j], k -> new ArrayList<>()).add(j);
        }
        Arrays.sort(order, Comparator.comparingInt(i -> bBySig.getOrDefault(sigA[i], List.of()).size()));

        int[] mapAB = new int[n];
        Arrays.fill(mapAB, -1);
        boolean[] usedB = new boolean[n];
        long[] budget = {MAX_ISO_NODES};
        return matchRec(0, order, sigA, bBySig, adjA, adjB, mapAB, usedB, budget);
    }

    private static boolean matchRec(int pos, Integer[] order, String[] sigA,
                                    Map<String, List<Integer>> bBySig,
                                    int[][] adjA, int[][] adjB,
                                    int[] mapAB, boolean[] usedB, long[] budget) {
        if (pos == order.length) return true;
        if (--budget[0] <= 0) return false;
        int u = order[pos];
        List<Integer> cands = bBySig.get(sigA[u]);
        if (cands == null) return false;
        for (int v : cands) {
            if (usedB[v]) continue;
            boolean ok = true;
            for (int k = 0; k < pos; k++) {
                int pu = order[k];
                int pv = mapAB[pu];
                int oa = adjA[u][pu];
                int ob = adjB[v][pv];
                if (oa != ob) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            mapAB[u] = v;
            usedB[v] = true;
            if (matchRec(pos + 1, order, sigA, bBySig, adjA, adjB, mapAB, usedB, budget)) {
                return true;
            }
            mapAB[u] = -1;
            usedB[v] = false;
        }
        return false;
    }

    private static String atomSignature(MolGraph g, int i, int deg, int[] row) {
        Atom at = g.atoms.get(i);
        int single = 0, dbl = 0, trp = 0, arom = 0;
        for (int ord : row) {
            if (ord == 1) single++;
            else if (ord == 2) dbl++;
            else if (ord == 3) trp++;
            else if (ord == 4) arom++;
        }
        return at.symbol + "|" + (at.aromatic ? 1 : 0) + "|" + at.charge
                + "|" + deg + "|" + single + "," + dbl + "," + trp + "," + arom
                + "|" + g.implicitHydrogens(i);
    }

    /** 校验分子图中是否存在超价原子，返回超价原子 ID 集合（供画板实时标红） */
    public static Set<Integer> validateValence(MolGraph g) {
        Set<Integer> bad = new HashSet<>();
        if (g == null) return bad;
        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            double sum = g.bondOrderSum(i);
            // 芳香键按 1.5 计入；真实允许最高价态
            double maxVal = switch (a.symbol) {
                case "C" -> a.charge != 0 ? Math.max(0.5, 4.5 - Math.abs(a.charge)) : 4.5;
                case "H" -> a.charge != 0 ? 0.5 : 1.5;
                case "F", "Cl", "Br", "I" -> a.charge < 0 ? 0.5 : (a.charge > 0 ? 2.5 : 1.5);
                case "O" -> a.charge > 0 ? 3.5 : (a.charge == 0 ? 2.5 : (a.charge == -1 ? 1.5 : 0.5));
                case "N" -> a.charge > 0 ? 4.5 : (a.charge == 0 ? 3.5 : (a.charge == -1 ? 2.5 : 1.5));
                case "B" -> a.charge == -1 ? 4.5
                        : (a.charge < -1 ? Math.max(0.5, 5.5 + a.charge) : (a.charge > 0 ? Math.max(0.5, 3.5 - a.charge) : 3.5));
                case "Si" -> a.charge < 0 ? 5.5 : (a.charge > 0 ? 3.5 : 4.5);
                case "P" -> a.charge > 0 ? 4.5 : (a.charge < 0 ? 2.5 : 5.5);
                case "S" -> a.charge > 0 ? 5.5 : (a.charge == 0 ? 6.5 : (a.charge == -1 ? 1.5 : 0.5));
                default -> 8.0;
            };
            if (sum > maxVal + 1e-6) {
                bad.add(i);
            }
        }
        return bad;
    }

    private static long edgeKey(int u, int v) {
        int a = Math.min(u, v);
        int b = Math.max(u, v);
        return (((long) a) << 32) | (b & 0xFFFFFFFFL);
    }
}
