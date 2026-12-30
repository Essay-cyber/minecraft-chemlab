package com.yourmod.chemlab.core.live;

import com.mojang.logging.LogUtils;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.PureJavaOrganicEngine.PredictedReaction;
import com.yourmod.chemlab.core.live.RdkitSidecarClient.RdkitPrediction;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.SyncCompoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 实时未知有机反应推演与在线分子检索调度中枢（全异步、不阻塞 MC 服务器主线程）：
 * - L1：本地 SQLite 精确库（由烧瓶同步查询，< 1ms）
 * - L2：本地未命中时，异步优先走 RDKit 62+ SMARTS 通用有机机理侧车，
 *       若本机未装 Python/RDKit 或未命中，无缝降级到纯 Java 通用有机机理引擎
 * - L3：对新推演出的任意未知产物，自动整合 RDKit 2D 坐标 + PubChem 在线名称/物性/2D 坐标 + 纯 Java 兜底，
 *       持久化写入 config/chemlab/reactions.db，并实时通过 SyncCompoundPacket 广播到所有客户端渲染 2D 键线式
 */
public final class LiveChemistryEngine {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static volatile ExecutorService executor;
    private static final Map<String, CompletableFuture<Optional<ReactionRecord>>> inFlightKeys = new ConcurrentHashMap<>();
    private static final Map<String, Long> negativeCache = new ConcurrentHashMap<>();
    private static final long NEGATIVE_TTL_MS = 45_000L;
    private static final AtomicInteger discoveredThisSession = new AtomicInteger(0);

    private LiveChemistryEngine() {}

    private static synchronized ExecutorService getExecutor() {
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "ChemLab-LiveChem");
                t.setDaemon(true);
                return t;
            });
        }
        return executor;
    }

    public static void onServerStarted() {
        LiveEngineConfig cfg = LiveEngineConfig.reload();
        negativeCache.clear();
        inFlightKeys.clear();
        if (cfg.enabled && cfg.enableRdkitSidecar && cfg.autoStartRdkitSidecar) {
            getExecutor().submit(RdkitSidecarClient::ensureStarted);
        }
    }

    public static void onServerStopped() {
        negativeCache.clear();
        inFlightKeys.clear();
        RdkitSidecarClient.stopManaged();
        ExecutorService ex = executor;
        executor = null;
        if (ex != null) {
            ex.shutdownNow();
        }
    }

    public static void clearNegativeCache() {
        negativeCache.clear();
    }

    public static int getDiscoveredThisSession() {
        return discoveredThisSession.get();
    }

    /** 向新登录玩家同步本地数据库中由实时推演/在线拉取产生的新化合物（确保联机客户端 2D 渲染完整） */
    public static void syncLiveCompoundsToPlayer(ServerPlayer player) {
        List<CompoundInfo> live = ChemDatabase.getInstance().getLiveCompounds(256);
        for (CompoundInfo ci : live) {
            ModNetwork.sendToPlayer(player, new SyncCompoundPacket(ci));
        }
    }

    /**
     * 当烧瓶在 L1 本地库中未命中反应时调用：
     * 若体系值得尝试且未在负缓存/执行中，立即投递后台推演；返回 true 表示已投递异步任务。
     */
    public static boolean requestFlaskPredictionAsync(
            ServerLevel level,
            Set<String> presentSmiles,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            Consumer<Optional<ReactionRecord>> onCompleteOnMainThread
    ) {
        LiveEngineConfig cfg = LiveEngineConfig.get();
        if (!cfg.enabled || (!cfg.enableRdkitSidecar && !cfg.enableJavaRuleEngine)) {
            return false;
        }
        if (presentSmiles == null || presentSmiles.isEmpty()) {
            return false;
        }
        // 至少包含一个含碳有机物才尝试有机反应推演，避免纯水/无机盐反复触发
        boolean hasOrganic = false;
        for (String s : presentSmiles) {
            if (containsCarbon(s)) {
                hasOrganic = true;
                break;
            }
        }
        if (!hasOrganic) return false;

        String key = buildQueryKey(presentSmiles, catalysts, tempK, hasWater);
        if (negativeCache.size()>1024) {
            long cutoff = System.currentTimeMillis()-NEGATIVE_TTL_MS;
            negativeCache.values().removeIf(time -> time<cutoff);
        }
        Long negAt = negativeCache.get(key);
        if (negAt != null && (System.currentTimeMillis() - negAt) < NEGATIVE_TTL_MS) {
            return false;
        }
        // A shared prediction must wake every waiting flask, not only the first.
        var pending = new CompletableFuture<Optional<ReactionRecord>>();
        var existing = inFlightKeys.putIfAbsent(key,pending);
        (existing == null ? pending : existing).thenAcceptAsync(onCompleteOnMainThread, level.getServer());
        if (existing != null) return true;

        Set<String> smilesCopy = new LinkedHashSet<>(presentSmiles);
        Set<String> catsCopy = new LinkedHashSet<>(catalysts);
        MinecraftServer server = level.getServer();

        getExecutor().submit(() -> {
            Optional<ReactionRecord> recordOpt = Optional.empty();
            try {
                Optional<PredictedReaction> result = runPredictionPipeline(smilesCopy, catsCopy, tempK, hasWater, cfg, true);
                if (result.isPresent()) {
                    PredictedReaction pr = result.get();
                    discoveredThisSession.incrementAndGet();
                    LOGGER.info("[ChemLab-Live] 实时推演并入库新反应: {} | {} -> {}",
                            pr.name(), pr.reactants().keySet(), pr.products().keySet());
                    recordOpt = Optional.of(new ReactionRecord(
                            -1, pr.name(), pr.reactants(), pr.products(), pr.catalyst(),
                            pr.waterSensitive(), pr.minTempK(), pr.maxTempK(),
                            pr.baseRate(), pr.yieldRatio(), pr.enthalpyKj(), pr.releasesGas(), pr.source()
                    ));
                } else {
                    negativeCache.put(key, System.currentTimeMillis());
                }
            } catch (Exception e) {
                LOGGER.warn("[ChemLab-Live] 异步推演异常: {}", e.getMessage());
                negativeCache.put(key, System.currentTimeMillis());
            } finally {
                if (inFlightKeys.remove(key,pending)) pending.complete(recordOpt);
            }
        });
        return true;
    }

    /** 供 /chemlab predict 指令调用的直接异步试算接口 */
    public static void predictDirectAsync(
            MinecraftServer server,
            Set<String> presentSmiles,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            boolean persist,
            Consumer<Optional<PredictedReaction>> callback
    ) {
        LiveEngineConfig cfg = LiveEngineConfig.get();
        getExecutor().submit(() -> {
            Optional<PredictedReaction> res = Optional.empty();
            try {
                res = runPredictionPipeline(presentSmiles, catalysts, tempK, hasWater, cfg, persist);
            } catch (Exception e) {
                LOGGER.warn("[ChemLab-Live] /chemlab predict 异常: {}", e.getMessage());
            }
            final Optional<PredictedReaction> finalRes = res;
            server.execute(() -> callback.accept(finalRes));
        });
    }

    /**
     * 供 /chemlab fetch <名称或SMILES> 使用：
     * 实时从 PubChem / RDKit / 纯 Java 解析任意全球有机分子并写入本地库 + 广播 2D 坐标给所有客户端。
     */
    public static void fetchCompoundAsync(
            MinecraftServer server,
            String query,
            Consumer<Optional<CompoundInfo>> callback
    ) {
        LiveEngineConfig cfg = LiveEngineConfig.get();
        getExecutor().submit(() -> {
            Optional<CompoundInfo> result = Optional.empty();
            try {
                // 1. 先查本地是否已有
                Optional<CompoundInfo> local = ChemDatabase.getInstance().findCompoundByQuery(query);
                if (local.isPresent()) {
                    result = local;
                } else {
                    boolean looksLikeSmiles = looksLikeSmiles(query);
                    CompoundInfo info = null;

                    // 2. 尝试 PubChem 在线检索（支持英文名如 caffeine / ibuprofen 以及 SMILES）
                    if (cfg.enablePubChemLookup) {
                        info = PubChemClient.fetchCompound(query, looksLikeSmiles, null, cfg.pubChemTimeoutMs).orElse(null);
                        if (info == null && looksLikeSmiles) {
                            info = PubChemClient.fetchCompound(query, false, null, cfg.pubChemTimeoutMs).orElse(null);
                        }
                    }

                    // 3. 若本机有 RDKit 侧车，用 RDKit 规范化 SMILES 并生成超精准 2D 坐标
                    if (cfg.enableRdkitSidecar && RdkitSidecarClient.isHealthy()) {
                        String targetSmiles = info != null ? info.smiles() : query;
                        Optional<CompoundInfo> rdInfo = RdkitSidecarClient.computeCompound(
                                targetSmiles, info != null ? info.nameZh() : null);
                        if (rdInfo.isPresent()) {
                            info = mergeCompoundInfo(rdInfo.get(), info);
                        }
                    }

                    // 4. 若仍为空且输入像 SMILES，用纯 Java 2D 布局兜底
                    if (info == null && looksLikeSmiles) {
                        info = PureJavaSmilesLayout.buildEstimatedCompound(query, null);
                    }

                    if (info != null) {
                        persistAndBroadcastCompound(info);
                        result = Optional.of(info);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[ChemLab-Live] 拉取化合物 '{}' 异常: {}", query, e.getMessage());
            }
            final Optional<CompoundInfo> finalResult = result;
            server.execute(() -> callback.accept(finalResult));
        });
    }

    /** 异步近命中实验诊断：合并 L1 本地库与 RDKit /diagnose，精确反馈缺少的温度/水分/催化剂条件 */
    public static void diagnoseAsync(
            ServerLevel level,
            com.yourmod.chemlab.core.model.Mixture mixture,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            Consumer<List<String>> callbackOnMainThread
    ) {
        if (mixture == null || mixture.isEmpty()) {
            callbackOnMainThread.accept(List.of());
            return;
        }
        Set<String> smilesCopy = new LinkedHashSet<>(mixture.getPresentSpecies());
        Set<String> catsCopy = new LinkedHashSet<>(catalysts);
        // 先在主线程同步抓 L1 毫秒级诊断，避免后台读取可变 Mixture 引发并发修改
        List<String> localHints = ChemDatabase.getInstance().diagnoseNearMisses(mixture, catsCopy, tempK, hasWater, 3);
        LiveEngineConfig cfg = LiveEngineConfig.get();
        if (!cfg.enabled || !cfg.enableRdkitSidecar || !RdkitSidecarClient.isHealthy() || localHints.size() >= 3) {
            callbackOnMainThread.accept(localHints);
            return;
        }
        MinecraftServer server = level.getServer();
        getExecutor().submit(() -> {
            LinkedHashSet<String> merged = new LinkedHashSet<>(localHints);
            try {
                for (String h : RdkitSidecarClient.diagnose(smilesCopy, catsCopy, tempK, hasWater)) {
                    if (merged.size() >= 3) break;
                    merged.add(h);
                }
            } catch (Exception e) {
                LOGGER.debug("[ChemLab-Live] 异步诊断异常: {}", e.getMessage());
            }
            List<String> finalList = List.copyOf(merged);
            server.execute(() -> callbackOnMainThread.accept(finalList));
        });
    }

    private static Optional<PredictedReaction> runPredictionPipeline(
            Set<String> presentSmiles,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            LiveEngineConfig cfg,
            boolean persist
    ) {
        List<PredictedReaction> rawCandidates = new ArrayList<>();
        Map<String, CompoundInfo> rdkitCompounds = new HashMap<>();

        // L2-A: 优先走本地 RDKit 840+ SMARTS 多候选竞争排序引擎（取 Top-4 全部规范化入库，打破多官能团互卡）
        if (cfg.enableRdkitSidecar && RdkitSidecarClient.isHealthy()) {
            List<RdkitPrediction> rdList = RdkitSidecarClient.predictCandidates(presentSmiles, catalysts, tempK, hasWater, 4);
            for (RdkitPrediction rd : rdList) {
                var candidate = rd.reaction();
                if (candidate != null && LiveBalance.balanced(candidate.reactants(), candidate.products())) {
                    rawCandidates.add(candidate);
                }
                for (CompoundInfo ci : rd.compounds()) {
                    rdkitCompounds.putIfAbsent(ci.smiles(), ci);
                }
            }
        }

        // L2-B: 无缝回退至纯 Java 通用有机机理引擎
        if (rawCandidates.isEmpty() && cfg.enableJavaRuleEngine) {
            PureJavaOrganicEngine.predict(presentSmiles, catalysts, tempK, hasWater)
                    .filter(c -> LiveBalance.balanced(c.reactants(), c.products()))
                    .ifPresent(rawCandidates::add);
        }

        if (rawCandidates.isEmpty()) return Optional.empty();

        PredictedReaction primaryResult = null;
        for (PredictedReaction candidate : rawCandidates) {
            Optional<PredictedReaction> finalized = finalizeAndPersistPrediction(candidate, rdkitCompounds, cfg, persist);
            if (finalized.isPresent() && primaryResult == null) {
                primaryResult = finalized.get();
            }
        }
        return Optional.ofNullable(primaryResult);
    }

    private static Optional<PredictedReaction> finalizeAndPersistPrediction(
            PredictedReaction predicted,
            Map<String, CompoundInfo> rdkitCompounds,
            LiveEngineConfig cfg,
            boolean persist
    ) {
        if (predicted == null || !LiveBalance.balanced(predicted.reactants(), predicted.products())) {
            return Optional.empty();
        }

        // L3: 规范化并重映射产物 SMILES（解决纯 Java 引擎非规范 SMILES 与内置库/RDKit 主键不一致导致 2D 图缺失的 bug）
        ChemDatabase db = ChemDatabase.getInstance();
        Map<String, Double> remappedProducts = new LinkedHashMap<>();
        Map<String, String> remappedHints = new LinkedHashMap<>(predicted.productHintNames());
        for (Map.Entry<String, Double> pe : predicted.products().entrySet()) {
            String prodSmiles = pe.getKey();
            double stoich = pe.getValue();

            if (db.getCompound(prodSmiles).isPresent()) {
                remappedProducts.merge(prodSmiles, stoich, Double::sum);
                continue;
            }

            CompoundInfo rdComp = rdkitCompounds.get(prodSmiles);
            if (rdComp == null && cfg.enableRdkitSidecar && RdkitSidecarClient.isHealthy()) {
                String hint = predicted.productHintNames().get(prodSmiles);
                rdComp = RdkitSidecarClient.computeCompound(prodSmiles, hint).orElse(null);
            }

            String targetSmiles = prodSmiles;
            if (rdComp != null && rdComp.smiles() != null && !rdComp.smiles().isBlank()) {
                targetSmiles = rdComp.smiles();
                // 若规范化后的 SMILES 已在内置库/本地库中存在（如 O=C(Cc1ccccc1)O -> O=C(O)Cc1ccccc1 苯乙酸），直接复用，不覆盖原名！
                if (db.getCompound(targetSmiles).isPresent()) {
                    remappedProducts.merge(targetSmiles, stoich, Double::sum);
                    continue;
                }
            }

            CompoundInfo pubComp = null;
            if (cfg.enablePubChemLookup) {
                pubComp = PubChemClient.fetchCompound(targetSmiles, true, null, cfg.pubChemTimeoutMs).orElse(null);
            }

            CompoundInfo finalComp;
            if (rdComp != null) {
                finalComp = mergeCompoundInfo(rdComp, pubComp);
            } else if (pubComp != null) {
                // 保持 SMILES 与产物映射键严格一致，防止 PubChem 规范化写法微差导致查表未命中
                finalComp = new CompoundInfo(
                        targetSmiles,
                        pubComp.nameZh(),
                        pubComp.formula(),
                        pubComp.molarMass(),
                        pubComp.boilingPointK(),
                        pubComp.meltingPointK(),
                        pubComp.density(),
                        pubComp.logP(),
                        pubComp.pKa(),
                        pubComp.colorRgb(),
                        pubComp.graph2d()
                );
            } else {
                String hint = predicted.productHintNames().get(prodSmiles);
                finalComp = PureJavaSmilesLayout.buildEstimatedCompound(targetSmiles, hint);
            }

            if (finalComp != null) {
                targetSmiles = finalComp.smiles();
                if (db.getCompound(targetSmiles).isEmpty()) {
                    persistAndBroadcastCompound(finalComp);
                }
            }
            remappedProducts.merge(targetSmiles, stoich, Double::sum);
            if (!targetSmiles.equals(prodSmiles) && predicted.productHintNames().containsKey(prodSmiles)) {
                remappedHints.put(targetSmiles, predicted.productHintNames().get(prodSmiles));
            }
        }

        if (!LiveBalance.balanced(predicted.reactants(), remappedProducts)) return Optional.empty();
        predicted = new PredictedReaction(
                predicted.name(),
                predicted.reactants(),
                remappedProducts,
                predicted.catalyst(),
                predicted.waterSensitive(),
                predicted.minTempK(),
                predicted.maxTempK(),
                predicted.baseRate(),
                predicted.yieldRatio(),
                predicted.enthalpyKj(),
                predicted.releasesGas(),
                predicted.source(),
                remappedHints
        );

        // 持久化反应到 SQLite（下次 L1 <1ms 离线命中）
        if (persist && cfg.persistDiscoveredReactions) {
            try {
                db.insertReaction(
                        predicted.name(),
                        predicted.reactants(),
                        predicted.products(),
                        predicted.catalyst(),
                        predicted.waterSensitive(),
                        predicted.minTempK(),
                        predicted.maxTempK(),
                        predicted.baseRate(),
                        predicted.yieldRatio(),
                        predicted.enthalpyKj(),
                        predicted.releasesGas(),
                        predicted.source()
                );
            } catch (Exception e) {
                LOGGER.warn("[ChemLab-Live] 写入推演反应失败: {}", e.getMessage());
            }
        }

        return Optional.of(predicted);
    }

    private static CompoundInfo mergeCompoundInfo(CompoundInfo rd, @Nullable CompoundInfo pub) {
        if (pub == null) return rd;
        String name = rd.nameZh();
        // 若 RDKit 未给出有效中文名或仍为旧版占位符名称，且 PubChem 查到了具体通用名，则采用 PubChem 名
        if (pub.nameZh() != null && !pub.nameZh().isBlank() && !pub.nameZh().equals(rd.smiles())
                && pub.nameZh().length() <= 64 && ChineseIupacNamer.isPlaceholderName(name)) {
            name = pub.nameZh();
        }
        String graph2d = (rd.graph2d() != null && !rd.graph2d().isBlank()) ? rd.graph2d() : pub.graph2d();
        double mw = pub.molarMass() > 0.1 ? pub.molarMass() : rd.molarMass();
        double logP = Double.isFinite(pub.logP()) ? pub.logP() : rd.logP();
        return new CompoundInfo(
                rd.smiles(), name,
                !rd.formula().isBlank() ? rd.formula() : pub.formula(),
                mw, rd.boilingPointK(), rd.meltingPointK(), rd.density(),
                logP, rd.pKa(), rd.colorRgb(), graph2d
        );
    }

    private static void persistAndBroadcastCompound(CompoundInfo ci) {
        try {
            ChemDatabase.getInstance().upsertCompound(ci, true);
        } catch (Exception e) {
            LOGGER.warn("[ChemLab-Live] 写入化合物 {} 失败: {}", ci.smiles(), e.getMessage());
        }
        try {
            ModNetwork.sendToAll(new SyncCompoundPacket(ci));
        } catch (Exception ignored) {
            // 非联机早期或单人未就绪时忽略广播异常
        }
    }

    private static boolean containsCarbon(String smiles) {
        if (smiles == null) return false;
        for (int i = 0; i < smiles.length(); i++) {
            char ch = smiles.charAt(i);
            if (ch == 'c') return true;
            if (ch == 'C') {
                // 排除 Cl / Ca / Cu / Cr 等非碳元素
                if (i + 1 >= smiles.length() || !Character.isLowerCase(smiles.charAt(i + 1))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean looksLikeSmiles(String q) {
        if (q == null || q.isBlank()) return false;
        String s = q.trim();
        if (s.contains(" ")) return false;
        if (s.contains("=") || s.contains("#") || s.contains("(") || s.contains("[")
                || s.contains("c1") || s.contains("C1")) {
            return true;
        }
        // 纯大写+数字短串（如 CCO, CCCO）视作 SMILES，普通英文单词（如 caffeine, aspirin）视作名称
        boolean hasLowerNonArom = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLowerCase(ch) && "cnopsblri".indexOf(ch) < 0) {
                hasLowerNonArom = true;
                break;
            }
        }
        return !hasLowerNonArom && s.length() <= 16 && PureJavaSmilesLayout.parseSmiles(s) != null;
    }

    private static String buildQueryKey(Set<String> present, Set<String> cats, double tempK, boolean hasWater) {
        List<String> ps = new ArrayList<>(present);
        Collections.sort(ps);
        List<String> cs = new ArrayList<>(cats);
        Collections.sort(cs);
        // 按 2K 分桶，避免升降温时 0.001K 浮点抖动击穿 negativeCache 与 inFlightKeys 并发去重
        long tempBucket = Math.round(tempK / 2.0) * 2L;
        return String.join("|", ps) + "#" + String.join(",", cs) + "#" + tempBucket + "#" + hasWater;
    }
}
