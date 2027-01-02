package com.yourmod.chemlab.core.retro;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.LiveEngineConfig;
import com.yourmod.chemlab.core.live.PubChemClient;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import com.yourmod.chemlab.core.live.RdkitSidecarClient;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.CreativeReagentCatalog;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.CanvasMoleculeData;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroCompound;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroResult;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroRoute;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroStep;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.SearchSuggestion;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 逆合成分析工作站（CASP）双层融合调度引擎：
 * - L1：纯 Java + reactions.db 3778 条内置反应精确 AND-OR 搜索（毫秒级、零外部依赖）
 * - L2：本地 RDKit 侧车 /retrosynthesis 通用断键逆合成（全部步骤经正向实测验证，支持库外手绘新分子）
 * - 科研模式安全边界：仅规划路线，绝不调用 RealisticSynthesisManager.markUnlocked / handleSpectralScan！
 */
public final class RetrosynthesisEngine {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Set<String> SMALL_TRIVIAL_BYPRODUCTS = Set.of(
            "O", "Cl", "Br", "I", "CO", "CCO", "CC(=O)O", "O=C=O", "O=S=O",
            "O=P(c1ccccc1)(c1ccccc1)c1ccccc1", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]",
            "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]",
            "N#N", "[H][H]"
    );

    private static final Map<String, String> INORGANIC_ALIASES = Map.ofEntries(
            Map.entry("[H-].[Na+]", "[Na+].[H-]"),
            Map.entry("[K+].[H-]", "[H-].[K+]"),
            Map.entry("[Li+].[H-]", "[H-].[Li+]"),
            Map.entry("O=C([O-])[O-].[Ca+2]", "[Ca+2].O=C([O-])[O-]"),
            Map.entry("[C-]#[C-].[Ca+2]", "[Ca+2].[C-]#[C-]"),
            Map.entry("O=Cl(=O)(=O)O", "[O-][Cl+3]([O-])([O-])O"),
            Map.entry("[Cl][Al]([Cl])[Cl]", "Cl[Al](Cl)Cl"),
            Map.entry("[Cl][Fe]([Cl])[Cl]", "Cl[Fe](Cl)Cl"),
            Map.entry("[Cl][Fe][Cl]", "Cl[Fe]Cl"),
            Map.entry("[Cl][Zn][Cl]", "Cl[Zn]Cl"),
            Map.entry("[Cl][Sn][Cl]", "Cl[Sn]Cl"),
            Map.entry("[O]=[Mn]=[O]", "O=[Mn]=O")
    );

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ChemLab-Retrosynthesis");
        t.setDaemon(true);
        return t;
    });

    private static volatile Set<String> baseCommercialKeys;
    private static volatile List<ReactionRecord> cachedAllBuiltin;
    private static volatile Map<String, Integer> cachedDbSolvableDepths;
    private static volatile Map<String, List<ReactionRecord>> cachedByProduct;
    private static volatile Set<String> lastUnlockedKeySnapshot = Set.of();
    private static volatile Map<String, Integer> lastUnlockedDepthMap = Map.of();
    private static volatile int cachedReactionCount = -1;

    private RetrosynthesisEngine() {}

    /** 后台异步执行逆合成分析（不阻塞 Minecraft 服务器主线程） */
    public static void analyzeAsync(
            String input,
            boolean isSmilesInput,
            int maxDepth,
            Set<String> extraUnlockedStarts,
            Consumer<RetroResult> callback
    ) {
        final Set<String> unlockedCopy = extraUnlockedStarts == null ? Set.of() : new LinkedHashSet<>(extraUnlockedStarts);
        EXECUTOR.submit(() -> {
            RetroResult res;
            try {
                res = analyzeSync(input, isSmilesInput, maxDepth, unlockedCopy);
            } catch (Exception e) {
                LOGGER.warn("[ChemLab-Retro] 逆合成分析异常: {}", e.getMessage());
                res = new RetroResult(false, "分析过程发生内部异常: " + e.getMessage(),
                        input, input, "", false, RdkitSidecarClient.isHealthy(), 0L,
                        "分析失败，请检查输入格式", List.of(), Map.of());
            }
            callback.accept(res);
        });
    }

    /** 后台异步搜索联想 */
    public static void searchSuggestionsAsync(String query, Consumer<List<SearchSuggestion>> callback) {
        EXECUTOR.submit(() -> {
            try {
                callback.accept(searchSuggestionsSync(query, 10));
            } catch (Exception e) {
                callback.accept(List.of());
            }
        });
    }

    /** 后台异步解析分子并生成可载入 2D 画板的数据 */
    public static void loadCanvasMoleculeAsync(String query, Consumer<CanvasMoleculeData> callback) {
        EXECUTOR.submit(() -> {
            try {
                callback.accept(resolveForCanvasSync(query));
            } catch (Exception e) {
                callback.accept(new CanvasMoleculeData(false, e.getMessage(), "", "", "", null, false));
            }
        });
    }

    /** 同步联想搜索（供测试与后台线程调用） */
    public static List<SearchSuggestion> searchSuggestionsSync(String query, int limit) {
        if (query == null || query.isBlank()) return List.of();
        ensureIndexes();
        ChemDatabase db = ChemDatabase.getInstance();
        List<CompoundInfo> hits = db.searchCompoundsByQuery(query.trim(), limit);
        Set<String> commercial = getBaseCommercialKeys();
        List<SearchSuggestion> out = new ArrayList<>();
        for (CompoundInfo ci : hits) {
            boolean isComm = isInStartingSet(ci.smiles(), commercial, Set.of());
            out.add(new SearchSuggestion(ci.smiles(), ci.nameZh(), ci.formula(), isComm));
        }
        return out;
    }

    /** 解析名称或 SMILES 用于载入画板（绝不解锁图鉴） */
    public static CanvasMoleculeData resolveForCanvasSync(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return new CanvasMoleculeData(false, "请输入分子名称或 SMILES", "", "", "", null, false);
        }
        ensureIndexes();
        CompoundInfo ci = resolveTargetCompound(rawQuery.trim(), false);
        if (ci == null) {
            return new CanvasMoleculeData(false, "未识别该分子：" + rawQuery.trim(), "", "", "", null, false);
        }
        String graph2d = ensureGraph2D(ci);
        boolean comm = isInStartingSet(ci.smiles(), getBaseCommercialKeys(), Set.of());
        return new CanvasMoleculeData(true, null, ci.smiles(),
                ci.nameZh() != null ? ci.nameZh() : ci.smiles(),
                ci.formula() != null ? ci.formula() : "",
                graph2d, comm);
    }

    /** 核心同步双层逆合成分析（可供离线测试直接调用） */
    public static RetroResult analyzeSync(
            String rawInput,
            boolean isSmilesInput,
            int maxDepth,
            Set<String> extraUnlockedStarts
    ) {
        long t0 = System.currentTimeMillis();
        String input = rawInput == null ? "" : rawInput.trim();
        if (input.isEmpty()) {
            return new RetroResult(false, "请先在左侧画板绘制分子或输入分子名称/SMILES",
                    "", "", "", false, RdkitSidecarClient.isHealthy(), 0L,
                    "输入为空", List.of(), Map.of());
        }

        int depth = Math.max(1, Math.min(maxDepth, 20));
        ensureIndexes();

        CompoundInfo targetInfo = resolveTargetCompound(input, isSmilesInput);
        if (targetInfo == null) {
            return new RetroResult(false, "无法解析目标分子：" + input + "（可尝试直接手绘结构或输入 SMILES）",
                    input, input, "", false, RdkitSidecarClient.isHealthy(),
                    System.currentTimeMillis() - t0, "未找到对应分子结构", List.of(), Map.of());
        }

        String targetSmi = targetInfo.smiles();
        Set<String> commKeys = getBaseCommercialKeys();
        Set<String> unlockedNorm = normalizeSet(extraUnlockedStarts);
        int extraUnlockedCount = extraUnlockedStarts == null ? 0 : extraUnlockedStarts.size();
        boolean targetIsCommercial = isInStartingSet(targetSmi, commKeys, Set.of());
        boolean rdkitUp = RdkitSidecarClient.isHealthy();

        Map<String, Integer> effectiveDepths = getEffectiveDepthMap(commKeys, unlockedNorm, 20);

        // 1. L1 精确数据库 AND-OR 搜索（支持最多 20 步 + 剪枝加速；允许根节点本身即使为商业原料也展示合成路线）
        long l1Deadline = System.currentTimeMillis() + (depth <= 5 ? 1200L : (depth <= 10 ? 2500L : 4000L));
        List<RetroRoute> l1Routes = new ArrayList<>(solveL1(targetSmi, depth, commKeys, unlockedNorm, effectiveDepths, 5, l1Deadline));

        // 双视角补充：若开启已解锁起点且现有完整路线均依赖已解锁起点，补跑一次纯商业路线便于对比
        if (!unlockedNorm.isEmpty()
                && !l1Routes.isEmpty()
                && l1Routes.stream().filter(RetroRoute::complete).allMatch(RetroRoute::usesUnlockedStart)) {
            Map<String, Integer> commOnlyDepths = cachedDbSolvableDepths != null ? cachedDbSolvableDepths : Map.of();
            long commDeadline = System.currentTimeMillis() + 600L;
            l1Routes.addAll(solveL1(targetSmi, depth, commKeys, Set.of(), commOnlyDepths, 2, commDeadline));
        }

        // 2. 判断是否需要融合 L2 RDKit 通用逆合成
        boolean targetInDb = ChemDatabase.getInstance().getCompound(targetSmi).isPresent();
        Map<String, CompoundInfo> extraRdkitCompounds = new HashMap<>();
        List<RetroRoute> l2Routes = new ArrayList<>();

        int shortestCompleteL1Steps = l1Routes.stream()
                .filter(RetroRoute::complete)
                .mapToInt(r -> r.steps().size())
                .min()
                .orElse(Integer.MAX_VALUE);
        if (rdkitUp && (l1Routes.size() < 3 || !targetInDb || shortestCompleteL1Steps >= 6)) {
            Set<String> startPool = new LinkedHashSet<>(commKeys);
            startPool.addAll(unlockedNorm);
            double rdTimeout = depth <= 5 ? 4.0 : (depth <= 10 ? 8.0 : (depth <= 15 ? 11.0 : 14.0));
            Optional<JsonObject> rdOpt = RdkitSidecarClient.requestRetrosynthesis(
                    targetSmi, startPool, effectiveDepths, depth, 5, rdTimeout);
            if (rdOpt.isPresent()) {
                JsonObject resp = rdOpt.get();
                parseRdkitCompounds(resp, extraRdkitCompounds);
                l2Routes = parseAndBridgeRdkitRoutes(resp, targetSmi, depth, commKeys, unlockedNorm, effectiveDepths);
            }
        }

        // 3. 合并、去重并按最优顺序排名
        List<RetroRoute> merged = mergeAndRankRoutes(l1Routes, l2Routes, 6);

        // 4. 补全全部涉及分子的中文名与 2D 键线式字典
        Map<String, RetroCompound> compoundDict = buildCompoundDict(targetInfo, merged, commKeys, unlockedNorm, extraRdkitCompounds);

        long elapsed = System.currentTimeMillis() - t0;
        String summary;
        if (merged.isEmpty()) {
            if (targetIsCommercial) {
                summary = "该分子在创造模式物品栏中可直接获取；在当前深度上限内未搜到额外合成路径。";
            } else if (!rdkitUp) {
                summary = "未能在本地精确库找到 " + depth + " 步内可达路径（当前未连接 RDKit 侧车，仅启用 L1 离线精确库）。";
            } else {
                summary = "在 " + depth + " 步搜索深度内未找到经正向验证的可行合成路线，可尝试提高深度或简化目标结构。";
            }
        } else {
            int fullCount = (int) merged.stream().filter(RetroRoute::complete).count();
            int unlockedRouteCount = (int) merged.stream().filter(RetroRoute::usesUnlockedStart).count();
            String engineTag = rdkitUp ? "L1+L2融合" : "L1离线库";
            String startTag = extraUnlockedCount > 0
                    ? (" · 已解锁起点" + extraUnlockedCount + "种(含" + unlockedRouteCount + "条捷径)")
                    : "";
            summary = "找到 " + merged.size() + " 条路线(" + fullCount + "条完整) · ≤" + depth + "步 · " + engineTag + startTag + " · " + elapsed + "ms";
        }

        return new RetroResult(
                true, null,
                targetSmi,
                targetInfo.nameZh() != null ? targetInfo.nameZh() : targetSmi,
                targetInfo.formula() != null ? targetInfo.formula() : "",
                targetIsCommercial,
                rdkitUp,
                elapsed,
                summary,
                merged,
                compoundDict
        );
    }

    /** 刷新缓存索引（数据库重载或首次调用时自动触发） */
    public static synchronized void invalidateCaches() {
        cachedAllBuiltin = null;
        cachedDbSolvableDepths = null;
        cachedByProduct = null;
        baseCommercialKeys = null;
        lastUnlockedKeySnapshot = Set.of();
        lastUnlockedDepthMap = Map.of();
        cachedReactionCount = -1;
    }

    private static synchronized void ensureIndexes() {
        ChemDatabase db = ChemDatabase.getInstance();
        int[] stats = db.getStats();
        int rxnCount = stats[1];
        if (baseCommercialKeys != null && cachedDbSolvableDepths != null && cachedAllBuiltin != null && rxnCount == cachedReactionCount) {
            return;
        }
        baseCommercialKeys = buildBaseCommercialKeys();
        List<ReactionRecord> allBuiltin = db.getAllBuiltinReactionsForRetro();
        Map<String, List<ReactionRecord>> byProd = new HashMap<>(2048);
        for (ReactionRecord r : allBuiltin) {
            for (String p : r.products().keySet()) {
                byProd.computeIfAbsent(p, k -> new ArrayList<>()).add(r);
            }
        }
        // 按收率降序排序每个产物的产生反应
        for (List<ReactionRecord> list : byProd.values()) {
            list.sort(Comparator.comparingDouble(ReactionRecord::yieldRatio).reversed()
                    .thenComparingInt(ReactionRecord::id));
        }
        cachedAllBuiltin = allBuiltin;
        cachedByProduct = byProd;
        cachedDbSolvableDepths = computeBottomUpReachability(allBuiltin, baseCommercialKeys, 20);
        lastUnlockedKeySnapshot = Set.of();
        lastUnlockedDepthMap = Map.of();
        cachedReactionCount = rxnCount;
        LOGGER.info("[ChemLab-Retro] 逆合成索引就绪: 商业原料={} | 内置反应={} | 20步可达分子={}",
                baseCommercialKeys.size(), allBuiltin.size(), cachedDbSolvableDepths.size());
    }

    /** 获取合并已解锁起点后的 10 跳最小步数可达表（按 unlocked 集合快照缓存） */
    private static Map<String, Integer> getEffectiveDepthMap(Set<String> commKeys, Set<String> unlockedNorm, int maxHops) {
        if (unlockedNorm == null || unlockedNorm.isEmpty()) {
            return cachedDbSolvableDepths != null ? cachedDbSolvableDepths : Map.of();
        }
        if (unlockedNorm.equals(lastUnlockedKeySnapshot) && !lastUnlockedDepthMap.isEmpty()) {
            return lastUnlockedDepthMap;
        }
        List<ReactionRecord> allBuiltin = cachedAllBuiltin;
        if (allBuiltin == null || allBuiltin.isEmpty()) {
            return cachedDbSolvableDepths != null ? cachedDbSolvableDepths : Map.of();
        }
        Set<String> mergedStarts = new HashSet<>(commKeys.size() + unlockedNorm.size());
        mergedStarts.addAll(commKeys);
        mergedStarts.addAll(unlockedNorm);
        Map<String, Integer> computed = computeBottomUpReachability(allBuiltin, mergedStarts, maxHops);
        lastUnlockedKeySnapshot = new HashSet<>(unlockedNorm);
        lastUnlockedDepthMap = computed;
        return computed;
    }

    /** 底向上计算从创造栏 262 种商业原料出发，1..maxHops 步内 L1 可精确合成的分子最小深度 */
    private static Map<String, Integer> computeBottomUpReachability(
            List<ReactionRecord> reactions,
            Set<String> commercialKeys,
            int maxHops
    ) {
        Map<String, Integer> depthMap = new HashMap<>();
        for (String c : commercialKeys) {
            depthMap.put(c, 0);
        }
        for (int step = 1; step <= maxHops; step++) {
            List<String> newlyAdded = new ArrayList<>();
            for (ReactionRecord r : reactions) {
                if (r.reactants().isEmpty() || r.products().isEmpty()) continue;
                boolean allReady = true;
                for (String rs : r.reactants().keySet()) {
                    if (!isReachableInMap(rs, depthMap, step - 1)) {
                        allReady = false;
                        break;
                    }
                }
                if (!allReady) continue;
                for (String ps : r.products().keySet()) {
                    if (!depthMap.containsKey(ps)) {
                        newlyAdded.add(ps);
                    }
                }
            }
            if (newlyAdded.isEmpty()) break;
            for (String p : newlyAdded) {
                depthMap.putIfAbsent(p, step);
            }
        }
        // 只保留深度 >= 1 的非直接商业分子供 RDKit 接轨
        Map<String, Integer> nonZero = new HashMap<>();
        for (Map.Entry<String, Integer> e : depthMap.entrySet()) {
            if (e.getValue() >= 1) {
                nonZero.put(e.getKey(), e.getValue());
            }
        }
        return nonZero;
    }

    private static boolean isReachableInMap(String smi, Map<String, Integer> map, int maxStep) {
        Integer d = map.get(smi);
        if (d != null && d <= maxStep) return true;
        String alias = INORGANIC_ALIASES.get(smi);
        if (alias != null) {
            d = map.get(alias);
            if (d != null && d <= maxStep) return true;
        }
        String norm = RealisticSynthesisManager.normalizeKey(smi);
        d = map.get(norm);
        return d != null && d <= maxStep;
    }

    /** L1 精确数据库 AND-OR 递归求解（带可达步数剪枝与单次请求记忆化，支持最高 10 步） */
    private static List<RetroRoute> solveL1(
            String targetSmi,
            int maxDepth,
            Set<String> commKeys,
            Set<String> unlockedNorm,
            Map<String, Integer> effectiveDepths,
            int maxRoutes,
            long deadlineMs
    ) {
        Map<String, List<RawRoute>> memo = new HashMap<>();
        List<RawRoute> raw = searchL1Rec(targetSmi, maxDepth, maxDepth, new HashSet<>(), true,
                commKeys, unlockedNorm, effectiveDepths, maxRoutes, deadlineMs, memo);
        List<RetroRoute> out = new ArrayList<>();
        int idx = 1;
        for (RawRoute rr : raw) {
            List<RetroStep> dedupSteps = deduplicateSteps(rr.steps);
            if (dedupSteps.isEmpty() || dedupSteps.size() > maxDepth) continue;
            Set<String> produced = new HashSet<>();
            for (RetroStep st : dedupSteps) produced.addAll(st.products().keySet());
            Set<String> starts = new LinkedHashSet<>();
            Set<String> cats = new LinkedHashSet<>();
            boolean usesUnlocked = false;
            for (RetroStep st : dedupSteps) {
                for (String rs : st.reactants().keySet()) {
                    if (produced.contains(rs)) continue;
                    boolean isComm = isInStartingSet(rs, commKeys, Set.of());
                    boolean isUnlk = !isComm && isInStartingSet(rs, Set.of(), unlockedNorm);
                    if (isComm || isUnlk) {
                        starts.add(canonicalDbDisplayKey(rs));
                        if (isUnlk) usesUnlocked = true;
                    }
                }
                if (st.catalyst() != null && !st.catalyst().isBlank()) {
                    cats.add(st.catalyst());
                }
            }
            out.add(new RetroRoute(idx++, dedupSteps, new ArrayList<>(starts), new ArrayList<>(cats),
                    rr.complete, round4(rr.estimatedYield), "l1_exact", usesUnlocked));
        }
        return out;
    }

    private record RawRoute(List<RetroStep> steps, boolean complete, double estimatedYield) {}

    private static int lookupDepth(String smi, Map<String, Integer> depthMap) {
        if (depthMap == null || depthMap.isEmpty()) return -1;
        Integer d = depthMap.get(smi);
        if (d != null) return d;
        String alias = INORGANIC_ALIASES.get(smi);
        if (alias != null) {
            d = depthMap.get(alias);
            if (d != null) return d;
        }
        String norm = RealisticSynthesisManager.normalizeKey(smi);
        d = depthMap.get(norm);
        return d != null ? d : -1;
    }

    private static List<RawRoute> searchL1Rec(
            String nodeSmi,
            int depthLeft,
            int maxTotalSteps,
            Set<String> ancestors,
            boolean isRoot,
            Set<String> commKeys,
            Set<String> unlockedNorm,
            Map<String, Integer> effectiveDepths,
            int maxRoutes,
            long deadlineMs,
            Map<String, List<RawRoute>> memo
    ) {
        if (System.currentTimeMillis() > deadlineMs) return List.of();
        if (!isRoot && isInStartingSet(nodeSmi, commKeys, unlockedNorm)) {
            return List.of(new RawRoute(List.of(), true, 1.0));
        }
        if (depthLeft <= 0) return List.of();
        String memoKey = nodeSmi + "|" + depthLeft;
        if (!isRoot && memo.containsKey(memoKey)) {
            return memo.get(memoKey);
        }

        List<ReactionRecord> producers = findProducersForNode(nodeSmi);
        if (producers.isEmpty()) {
            if (!isRoot) memo.put(memoKey, List.of());
            return List.of();
        }

        // 启发式排序：优先更多前体已是商业/已解锁原料或最小跳数最短的反应、其次高收率
        List<ReactionRecord> ranked = new ArrayList<>(producers);
        ranked.sort((a, b) -> Double.compare(
                scoreL1Reaction(b, nodeSmi, commKeys, unlockedNorm, effectiveDepths),
                scoreL1Reaction(a, nodeSmi, commKeys, unlockedNorm, effectiveDepths)));

        List<RawRoute> found = new ArrayList<>();
        Set<String> nextAnc = new HashSet<>(ancestors);
        nextAnc.add(nodeSmi);

        int tried = 0;
        int tryCap = isRoot ? 16 : (depthLeft >= 6 ? 8 : 5);
        for (ReactionRecord rxn : ranked) {
            if (System.currentTimeMillis() > deadlineMs || tried >= tryCap) break;
            if (isTrivialByproductTarget(rxn, nodeSmi)) continue;
            if (rxn.reactants().containsKey(nodeSmi)) continue;
            boolean hasCycle = false;
            for (String rs : rxn.reactants().keySet()) {
                if (nextAnc.contains(rs)) {
                    hasCycle = true;
                    break;
                }
            }
            if (hasCycle) continue;

            List<String> needSolve = new ArrayList<>();
            boolean pruned = false;
            for (String rs : rxn.reactants().keySet()) {
                if (!isInStartingSet(rs, commKeys, unlockedNorm) && !SMALL_TRIVIAL_BYPRODUCTS.contains(rs)) {
                    // 强剪枝：对内置反应若非起始前体在 10 跳可达表中不可达或超出剩余步数，直接跳过
                    if ("builtin".equals(rxn.source()) && effectiveDepths != null && !effectiveDepths.isEmpty()) {
                        int d = lookupDepth(rs, effectiveDepths);
                        if (d < 0 || d > depthLeft - 1) {
                            pruned = true;
                            break;
                        }
                    }
                    needSolve.add(rs);
                }
            }
            if (pruned || needSolve.size() > 2) continue;
            tried++;

            RetroStep curStep = toRetroStep(rxn, rxn.source().equals("db_reverse") ? "db_reverse" : "builtin_db");
            double stepY = Math.max(0.35, Math.min(1.0, rxn.yieldRatio()));
            if (needSolve.isEmpty()) {
                found.add(new RawRoute(List.of(curStep), true, stepY));
                if (found.size() >= (isRoot ? maxRoutes * 2 : 3)) break;
                continue;
            }
            if (depthLeft <= 1) {
                if (isRoot && found.size() < maxRoutes) {
                    found.add(new RawRoute(List.of(curStep), false, stepY));
                }
                continue;
            }

            if (needSolve.size() == 1) {
                List<RawRoute> sub = searchL1Rec(needSolve.get(0), depthLeft - 1, maxTotalSteps, nextAnc, false,
                        commKeys, unlockedNorm, effectiveDepths, 2, deadlineMs, memo);
                for (RawRoute sr : sub) {
                    if (sr.steps.size() + 1 > maxTotalSteps) continue;
                    List<RetroStep> combined = new ArrayList<>(sr.steps);
                    combined.add(curStep);
                    found.add(new RawRoute(combined, sr.complete, sr.estimatedYield * stepY));
                }
            } else {
                List<RawRoute> s1 = searchL1Rec(needSolve.get(0), depthLeft - 1, maxTotalSteps, nextAnc, false,
                        commKeys, unlockedNorm, effectiveDepths, 2, deadlineMs, memo);
                if (s1.isEmpty()) continue;
                int remForSecond = depthLeft - 1 - s1.get(0).steps.size();
                if (remForSecond <= 0) continue;
                Set<String> anc2 = new HashSet<>(nextAnc);
                anc2.add(needSolve.get(0));
                List<RawRoute> s2 = searchL1Rec(needSolve.get(1), remForSecond, maxTotalSteps, anc2, false,
                        commKeys, unlockedNorm, effectiveDepths, 2, deadlineMs, memo);
                if (s2.isEmpty()) continue;
                RawRoute r1 = s1.get(0);
                RawRoute r2 = s2.get(0);
                if (r1.steps.size() + r2.steps.size() + 1 > maxTotalSteps) continue;
                List<RetroStep> combined = new ArrayList<>(r1.steps);
                combined.addAll(r2.steps);
                combined.add(curStep);
                found.add(new RawRoute(combined, r1.complete && r2.complete,
                        r1.estimatedYield * r2.estimatedYield * stepY));
            }
            if (found.size() >= (isRoot ? maxRoutes * 3 : 4)) break;
        }

        // 去重并排序
        Map<String, RawRoute> dedup = new LinkedHashMap<>();
        for (RawRoute r : found) {
            String sig = routeSignature(r.steps);
            RawRoute prev = dedup.get(sig);
            if (prev == null || (r.complete && !prev.complete)) {
                dedup.put(sig, r);
            }
        }
        List<RawRoute> sorted = new ArrayList<>(dedup.values());
        sorted.sort(Comparator.comparingInt((RawRoute r) -> r.complete ? 0 : 1)
                .thenComparingInt(r -> r.steps.size())
                .thenComparingDouble(r -> -r.estimatedYield));
        List<RawRoute> result = sorted.size() > maxRoutes ? new ArrayList<>(sorted.subList(0, maxRoutes)) : sorted;
        if (!isRoot && System.currentTimeMillis() <= deadlineMs) {
            memo.put(memoKey, result);
        }
        return result;
    }

    private static List<ReactionRecord> findProducersForNode(String smi) {
        List<ReactionRecord> list = new ArrayList<>();
        Map<String, List<ReactionRecord>> byProd = cachedByProduct;
        if (byProd != null) {
            List<ReactionRecord> direct = byProd.get(smi);
            if (direct != null) list.addAll(direct);
            String alias = INORGANIC_ALIASES.get(smi);
            if (alias != null && byProd.containsKey(alias)) {
                list.addAll(byProd.get(alias));
            }
        }
        if (list.isEmpty()) {
            list.addAll(ChemDatabase.getInstance().findReactionsProducingExact(smi, 30));
        }
        // 补充少量可逆反应的逆通道（如缩醛/酯水解）
        if (list.size() < 8) {
            list.addAll(ChemDatabase.getInstance().findReversibleReactionsWithReactant(smi, 8));
        }
        return list;
    }

    private static double scoreL1Reaction(ReactionRecord r, String targetSmi, Set<String> commKeys,
                                          Set<String> unlockedNorm, Map<String, Integer> effectiveDepths) {
        double score = "builtin".equals(r.source()) ? 20.0 : ("db_reverse".equals(r.source()) ? 5.0 : 10.0);
        score += r.yieldRatio() * 25.0;
        int unknown = 0;
        for (String rs : r.reactants().keySet()) {
            if (isInStartingSet(rs, commKeys, Set.of()) || SMALL_TRIVIAL_BYPRODUCTS.contains(rs)) {
                score += 18.0;
            } else if (isInStartingSet(rs, Set.of(), unlockedNorm)) {
                score += 22.0; // 已解锁分子作为起点优先展示捷径
            } else {
                int d = lookupDepth(rs, effectiveDepths);
                if (d > 0) {
                    score += Math.max(2.0, 14.0 - d * 1.4);
                } else {
                    unknown++;
                }
            }
        }
        if (unknown == 0) score += 35.0;
        else score -= unknown * 14.0;
        if (r.reactants().size() <= 2) score += 6.0;
        if (isTrivialByproductTarget(r, targetSmi)) score -= 200.0;
        return score;
    }

    /** 过滤明显把目标分子当作小分子副产物的无效逆推反应 */
    private static boolean isTrivialByproductTarget(ReactionRecord r, String targetSmi) {
        if (!SMALL_TRIVIAL_BYPRODUCTS.contains(targetSmi)) return false;
        CompoundInfo targetCi = ChemDatabase.getInstance().getCompound(targetSmi).orElse(null);
        double targetMw = targetCi != null ? targetCi.molarMass() : 40.0;
        for (String p : r.products().keySet()) {
            if (p.equals(targetSmi)) continue;
            CompoundInfo other = ChemDatabase.getInstance().getCompound(p).orElse(null);
            if (other != null && other.molarMass() > targetMw * 1.8) {
                if (r.name() == null || targetCi == null || !r.name().contains(targetCi.nameZh())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void parseRdkitCompounds(JsonObject resp, Map<String, CompoundInfo> out) {
        if (!resp.has("compounds") || !resp.get("compounds").isJsonObject()) return;
        JsonObject obj = resp.getAsJsonObject("compounds");
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            if (!e.getValue().isJsonObject()) continue;
            JsonObject c = e.getValue().getAsJsonObject();
            String smi = c.has("smiles") ? c.get("smiles").getAsString() : e.getKey();
            String nameZh = c.has("name_zh") && !c.get("name_zh").isJsonNull() ? c.get("name_zh").getAsString() : smi;
            String formula = c.has("formula") && !c.get("formula").isJsonNull() ? c.get("formula").getAsString() : "";
            double mw = c.has("molar_mass") ? c.get("molar_mass").getAsDouble() : 100.0;
            double bpK = c.has("bp_k") ? c.get("bp_k").getAsDouble() : 373.15;
            double mpK = c.has("mp_k") ? c.get("mp_k").getAsDouble() : 273.15;
            double density = c.has("density") ? c.get("density").getAsDouble() : 1.0;
            double logP = c.has("logp") ? c.get("logp").getAsDouble() : 1.0;
            Double pKa = c.has("pka") && !c.get("pka").isJsonNull() ? c.get("pka").getAsDouble() : null;
            int color = c.has("color_rgb") ? c.get("color_rgb").getAsInt() : 0xDDEEFF;
            String graph2d = c.has("graph_2d") && !c.get("graph_2d").isJsonNull() ? c.get("graph_2d").getAsString() : null;
            out.put(smi, new CompoundInfo(smi, nameZh, formula, mw, bpK, mpK, density, logP, pKa, color, graph2d));
        }
    }

    /** 解析 RDKit 返回路线，并将 db_bridge_nodes 自动接轨回 L1 精确数据库子路线 */
    private static List<RetroRoute> parseAndBridgeRdkitRoutes(
            JsonObject resp,
            String targetSmi,
            int maxDepth,
            Set<String> commKeys,
            Set<String> unlockedNorm,
            Map<String, Integer> effectiveDepths
    ) {
        if (!resp.has("routes") || !resp.get("routes").isJsonArray()) return List.of();
        List<RetroRoute> out = new ArrayList<>();
        long bridgeDeadline = System.currentTimeMillis() + (maxDepth > 10 ? 4000L : 1500L);
        int idx = 100;

        for (JsonElement el : resp.getAsJsonArray("routes")) {
            if (!el.isJsonObject()) continue;
            JsonObject ro = el.getAsJsonObject();
            List<RetroStep> steps = new ArrayList<>();
            boolean bridged = false;
            double estYield = ro.has("estimated_yield") ? ro.get("estimated_yield").getAsDouble() : 0.8;
            boolean complete = ro.has("complete") && ro.get("complete").getAsBoolean();
            int rdStepCount = (ro.has("steps") && ro.get("steps").isJsonArray()) ? ro.getAsJsonArray("steps").size() : 0;
            int bridgeBudget = Math.max(1, maxDepth - rdStepCount);

            // 先为 L1 可达的桥接叶节点拼接精确库子路线
            if (ro.has("db_bridge_nodes") && ro.get("db_bridge_nodes").isJsonArray()) {
                for (JsonElement bn : ro.getAsJsonArray("db_bridge_nodes")) {
                    String nodeSmi = bn.getAsString();
                    if (isInStartingSet(nodeSmi, commKeys, unlockedNorm)) continue;
                    List<RetroRoute> sub = solveL1(nodeSmi, Math.max(1, bridgeBudget), commKeys, unlockedNorm,
                            effectiveDepths, 1, bridgeDeadline);
                    if (!sub.isEmpty() && sub.get(0).complete()) {
                        for (RetroStep sst : sub.get(0).steps()) {
                            steps.add(new RetroStep(
                                    sst.name(), sst.reactants(), sst.products(),
                                    sst.catalyst(), sst.catalystDisplayZh(),
                                    sst.waterSensitive(), sst.minTempK(), sst.maxTempK(),
                                    sst.yieldRatio(), sst.enthalpyKj(), sst.releasesGas(),
                                    "l1_bridge"
                            ));
                        }
                        estYield *= sub.get(0).estimatedYield();
                        bridgeBudget = Math.max(1, bridgeBudget - sub.get(0).steps().size());
                        bridged = true;
                    } else if (lookupDepth(nodeSmi, effectiveDepths) > 0) {
                        complete = false;
                    }
                }
            }

            if (ro.has("steps") && ro.get("steps").isJsonArray()) {
                for (JsonElement se : ro.getAsJsonArray("steps")) {
                    if (!se.isJsonObject()) continue;
                    JsonObject so = se.getAsJsonObject();
                    Map<String, Double> rMap = readJsonDoubleMap(so.getAsJsonObject("reactants"));
                    Map<String, Double> pMap = readJsonDoubleMap(so.getAsJsonObject("products"));
                    if (rMap.isEmpty() || pMap.isEmpty()) continue;
                    String cat = so.has("catalyst") && !so.get("catalyst").isJsonNull() ? so.get("catalyst").getAsString() : "";
                    steps.add(new RetroStep(
                            so.get("name").getAsString(),
                            rMap, pMap,
                            cat, formatCatalystDisplay(cat),
                            so.has("water_sensitive") && so.get("water_sensitive").getAsBoolean(),
                            so.has("min_temp_k") ? so.get("min_temp_k").getAsDouble() : 293.15,
                            so.has("max_temp_k") ? so.get("max_temp_k").getAsDouble() : 393.15,
                            so.has("yield_ratio") ? so.get("yield_ratio").getAsDouble() : 0.85,
                            so.has("enthalpy_kj") ? so.get("enthalpy_kj").getAsDouble() : -30.0,
                            so.has("releases_gas") && so.get("releases_gas").getAsBoolean(),
                            "rdkit_verified"
                    ));
                }
            }

            List<RetroStep> cleanSteps = deduplicateSteps(steps);
            if (cleanSteps.isEmpty() || cleanSteps.size() > maxDepth) continue;

            // 汇总实际所需起始商业/已解锁原料与催化剂
            Set<String> produced = new HashSet<>();
            for (RetroStep st : cleanSteps) produced.addAll(st.products().keySet());
            Set<String> starts = new LinkedHashSet<>();
            Set<String> cats = new LinkedHashSet<>();
            boolean usesUnlocked = false;
            for (RetroStep st : cleanSteps) {
                for (String rs : st.reactants().keySet()) {
                    if (produced.contains(rs)) continue;
                    boolean isComm = isInStartingSet(rs, commKeys, Set.of());
                    boolean isUnlk = !isComm && isInStartingSet(rs, Set.of(), unlockedNorm);
                    if (isComm || isUnlk) {
                        starts.add(canonicalDbDisplayKey(rs));
                        if (isUnlk) usesUnlocked = true;
                    }
                }
                if (st.catalyst() != null && !st.catalyst().isBlank()) {
                    cats.add(st.catalyst());
                }
            }
            out.add(new RetroRoute(idx++, cleanSteps, new ArrayList<>(starts), new ArrayList<>(cats),
                    complete, round4(estYield), bridged ? "hybrid" : "rdkit_l2", usesUnlocked));
        }
        return out;
    }

    private static List<RetroRoute> mergeAndRankRoutes(List<RetroRoute> l1, List<RetroRoute> l2, int maxTotal) {
        Map<String, RetroRoute> dedup = new LinkedHashMap<>();
        List<RetroRoute> all = new ArrayList<>(l1.size() + l2.size());
        all.addAll(l1);
        all.addAll(l2);
        for (RetroRoute r : all) {
            String sig = routeSignature(r.steps());
            RetroRoute prev = dedup.get(sig);
            if (prev == null || (r.complete() && !prev.complete())) {
                dedup.put(sig, r);
            }
        }
        List<RetroRoute> sorted = new ArrayList<>(dedup.values());
        sorted.sort(Comparator.comparingInt((RetroRoute r) -> r.complete() ? 0 : 1)
                .thenComparingInt(r -> r.steps().size())
                .thenComparingInt(r -> "l1_exact".equals(r.engineMode()) ? 0 : ("hybrid".equals(r.engineMode()) ? 1 : 2))
                .thenComparingDouble(r -> -r.estimatedYield()));

        List<RetroRoute> numbered = new ArrayList<>();
        int lim = Math.min(maxTotal, sorted.size());
        for (int i = 0; i < lim; i++) {
            RetroRoute r = sorted.get(i);
            numbered.add(new RetroRoute(i + 1, r.steps(), r.startingMaterials(), r.catalystsUsed(),
                    r.complete(), r.estimatedYield(), r.engineMode(), r.usesUnlockedStart()));
        }
        return numbered;
    }

    private static Map<String, RetroCompound> buildCompoundDict(
            CompoundInfo targetInfo,
            List<RetroRoute> routes,
            Set<String> commKeys,
            Set<String> unlockedNorm,
            Map<String, CompoundInfo> extraRdkit
    ) {
        Set<String> smis = new LinkedHashSet<>();
        smis.add(targetInfo.smiles());
        for (RetroRoute r : routes) {
            smis.addAll(r.startingMaterials());
            for (RetroStep st : r.steps()) {
                smis.addAll(st.reactants().keySet());
                smis.addAll(st.products().keySet());
            }
        }
        ChemDatabase db = ChemDatabase.getInstance();
        Map<String, RetroCompound> dict = new LinkedHashMap<>();
        for (String smi : smis) {
            if (smi == null || smi.isBlank()) continue;
            CompoundInfo ci = db.getCompound(smi).orElse(null);
            if (ci == null) {
                String alias = INORGANIC_ALIASES.get(smi);
                if (alias != null) ci = db.getCompound(alias).orElse(null);
            }
            // 若直接 SMILES 未命中数据库，尝试图同构精确匹配回 reactions.db 权威化合物名
            if (ci == null) {
                try {
                    PureJavaSmilesLayout.MolGraph mg = PureJavaSmilesLayout.parseSmiles(smi);
                    if (mg != null && !mg.atoms.isEmpty() && mg.atoms.size() <= 32) {
                        ci = OfflineGraphMatcher.matchDatabaseByGraph(mg, db).orElse(null);
                    }
                } catch (Exception ignored) {}
            }
            CompoundInfo rd = extraRdkit.get(smi);
            // 若数据库（如旧存档 live% 缓存）仅含“合成...”旧泛称，而 RDKit 提供了更精准的系统中文名，则优先采用新系统名
            if (ci != null && ci.nameZh() != null && ci.nameZh().startsWith("合成")
                    && rd != null && rd.nameZh() != null && !rd.nameZh().isBlank()
                    && !rd.nameZh().startsWith("合成") && !rd.nameZh().equals(smi)) {
                String g2d = (ci.graph2d() != null && !ci.graph2d().isBlank()) ? ci.graph2d() : rd.graph2d();
                ci = new CompoundInfo(ci.smiles(), rd.nameZh(), ci.formula(), ci.molarMass(),
                        ci.boilingPointK(), ci.meltingPointK(), ci.density(), ci.logP(), ci.pKa(), ci.colorRgb(), g2d);
            }
            if (ci == null) ci = rd;
            if (ci == null) {
                ci = PureJavaSmilesLayout.buildEstimatedCompound(smi, null);
            }
            if (ci == null) {
                ci = new CompoundInfo(smi, smi, "", 0.0, 373.15, 273.15, 1.0, 0.0, null, 0xDDEEFF, null);
            } else if (ci.graph2d() == null || ci.graph2d().isBlank()) {
                String g2d = (rd != null && rd.graph2d() != null && !rd.graph2d().isBlank())
                        ? rd.graph2d() : ensureGraph2D(ci);
                ci = new CompoundInfo(ci.smiles(), ci.nameZh(), ci.formula(), ci.molarMass(),
                        ci.boilingPointK(), ci.meltingPointK(), ci.density(), ci.logP(), ci.pKa(), ci.colorRgb(), g2d);
            }
            boolean isComm = isInStartingSet(smi, commKeys, Set.of());
            boolean isUnlk = !isComm && isInStartingSet(smi, Set.of(), unlockedNorm);
            boolean isTgt = smi.equals(targetInfo.smiles());
            dict.put(smi, RetroCompound.fromInfo(ci, isComm, isUnlk, isTgt));
        }
        return dict;
    }

    @Nullable
    private static CompoundInfo resolveTargetCompound(String input, boolean isSmilesInput) {
        ChemDatabase db = ChemDatabase.getInstance();
        if (!isSmilesInput) {
            Optional<CompoundInfo> byQuery = db.findCompoundByQuery(input);
            if (byQuery.isPresent()) return byQuery.get();
        } else {
            Optional<CompoundInfo> exact = db.getCompound(input);
            if (exact.isPresent()) return exact.get();
            String alias = INORGANIC_ALIASES.get(input);
            if (alias != null) {
                exact = db.getCompound(alias);
                if (exact.isPresent()) return exact.get();
            }
        }

        boolean looksLikeSmiles = isSmilesInput || looksLikeSmiles(input);
        if (looksLikeSmiles) {
            // 尝试纯 Java 解析 + 凯库勒芳构化 + DB 图同构映射
            PureJavaSmilesLayout.MolGraph mg = PureJavaSmilesLayout.parseSmiles(input);
            if (mg != null && !mg.atoms.isEmpty()) {
                Optional<CompoundInfo> iso = OfflineGraphMatcher.matchDatabaseByGraph(mg, db);
                if (iso.isPresent()) return iso.get();
            }
            // 若 RDKit 在线，优先用 RDKit 规范化 SMILES 并生成权威 2D 坐标（不写解锁状态！）
            if (RdkitSidecarClient.isHealthy()) {
                Optional<CompoundInfo> rd = RdkitSidecarClient.computeCompound(input, null);
                if (rd.isPresent()) {
                    CompoundInfo rci = rd.get();
                    Optional<CompoundInfo> dbCanonical = db.getCompound(rci.smiles());
                    return dbCanonical.orElse(rci);
                }
            }
            if (mg != null && !mg.atoms.isEmpty()) {
                OfflineGraphMatcher.aromatizeKekuleRings(mg);
                String normSmi = PureJavaSmilesLayout.toSmiles(mg);
                CompoundInfo est = PureJavaSmilesLayout.buildEstimatedCompound(normSmi, null);
                if (est != null) return est;
            }
            return null;
        }

        // 非 SMILES 英文名：仅在配置开启 PubChem 时只读拉取（不写解锁状态！）
        LiveEngineConfig cfg = LiveEngineConfig.get();
        if (cfg.enablePubChemLookup) {
            Optional<CompoundInfo> pub = PubChemClient.fetchCompound(input, false, null, cfg.pubChemTimeoutMs);
            if (pub.isPresent()) {
                CompoundInfo pci = pub.get();
                Optional<CompoundInfo> dbHit = db.getCompound(pci.smiles());
                if (dbHit.isPresent()) return dbHit.get();
                if (RdkitSidecarClient.isHealthy()) {
                    Optional<CompoundInfo> rd = RdkitSidecarClient.computeCompound(pci.smiles(), pci.nameZh());
                    if (rd.isPresent()) return rd.get();
                }
                return pci;
            }
        }
        return null;
    }

    private static RetroStep toRetroStep(ReactionRecord r, String sourceTag) {
        String cat = r.catalyst() == null ? "" : r.catalyst();
        return new RetroStep(
                r.name(),
                new LinkedHashMap<>(r.reactants()),
                new LinkedHashMap<>(r.products()),
                cat,
                formatCatalystDisplay(cat),
                r.waterSensitive(),
                r.minTempK(),
                r.maxTempK(),
                r.yieldRatio(),
                r.enthalpyKjMol(),
                r.releasesGas(),
                sourceTag
        );
    }

    private static String formatCatalystDisplay(String cat) {
        if (cat == null || cat.isBlank()) return "无";
        try {
            return AcidCatalysisRules.describeCatalyst(cat);
        } catch (Exception ignored) {
            return cat;
        }
    }

    private static List<RetroStep> deduplicateSteps(List<RetroStep> steps) {
        Set<String> seen = new HashSet<>();
        List<RetroStep> out = new ArrayList<>();
        for (RetroStep st : steps) {
            String sig = st.reactants() + ">>" + st.products();
            if (seen.add(sig)) {
                out.add(st);
            }
        }
        return out;
    }

    private static String routeSignature(List<RetroStep> steps) {
        StringBuilder sb = new StringBuilder();
        for (RetroStep st : steps) {
            sb.append(new TreeMap<>(st.reactants())).append("=>").append(new TreeMap<>(st.products())).append(';');
        }
        return sb.toString();
    }

    private static Set<String> getBaseCommercialKeys() {
        Set<String> c = baseCommercialKeys;
        if (c == null) {
            c = buildBaseCommercialKeys();
            baseCommercialKeys = c;
        }
        return c;
    }

    private static Set<String> buildBaseCommercialKeys() {
        Set<String> raw = CreativeReagentCatalog.getCreativeMoleculeSmiles();
        Set<String> out = new LinkedHashSet<>();
        for (String s : raw) {
            if (s == null || s.isBlank()) continue;
            out.add(s);
            out.add(RealisticSynthesisManager.normalizeKey(s));
            String alias = INORGANIC_ALIASES.get(s);
            if (alias != null) out.add(alias);
        }
        return out;
    }

    private static Set<String> normalizeSet(@Nullable Set<String> in) {
        if (in == null || in.isEmpty()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (String s : in) {
            if (s == null || s.isBlank()) continue;
            out.add(s);
            out.add(RealisticSynthesisManager.normalizeKey(s));
            String alias = INORGANIC_ALIASES.get(s);
            if (alias != null) out.add(alias);
        }
        return out;
    }

    private static boolean isInStartingSet(String smi, Set<String> commKeys, Set<String> unlockedNorm) {
        if (smi == null || smi.isBlank()) return false;
        if (commKeys.contains(smi) || unlockedNorm.contains(smi)) return true;
        String norm = RealisticSynthesisManager.normalizeKey(smi);
        if (commKeys.contains(norm) || unlockedNorm.contains(norm)) return true;
        String alias = INORGANIC_ALIASES.get(smi);
        return alias != null && (commKeys.contains(alias) || unlockedNorm.contains(alias));
    }

    private static String canonicalDbDisplayKey(String smi) {
        return INORGANIC_ALIASES.getOrDefault(smi, smi);
    }

    @Nullable
    private static String ensureGraph2D(CompoundInfo ci) {
        if (ci.graph2d() != null && !ci.graph2d().isBlank()) return ci.graph2d();
        try {
            PureJavaSmilesLayout.MolGraph mg = PureJavaSmilesLayout.parseSmiles(ci.smiles());
            if (mg != null && !mg.atoms.isEmpty()) {
                return PureJavaSmilesLayout.generateGraph2DJson(mg);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static boolean looksLikeSmiles(String s) {
        if (s == null || s.isBlank() || s.contains(" ")) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch > 127) return false; // 含中文必不是 SMILES
        }
        return s.contains("=") || s.contains("#") || s.contains("(") || s.contains("[")
                || s.contains("1") || s.contains("c1") || s.matches("^[A-Z][a-z]?[A-Za-z0-9@+\\-\\[\\]()=#/\\\\.]+$");
    }

    private static Map<String, Double> readJsonDoubleMap(@Nullable JsonObject obj) {
        Map<String, Double> map = new LinkedHashMap<>();
        if (obj == null) return map;
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            double v = e.getValue().getAsDouble();
            if (Double.isFinite(v) && v > 0.0) {
                map.put(e.getKey(), v);
            }
        }
        return map;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
