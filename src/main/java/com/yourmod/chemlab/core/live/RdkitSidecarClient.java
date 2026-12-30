package com.yourmod.chemlab.core.live;

import com.google.gson.*;
import com.mojang.logging.LogUtils;
import com.yourmod.chemlab.core.live.PureJavaOrganicEngine.PredictedReaction;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;

/**
 * 本地 Python RDKit SMARTS 反应推演侧车客户端与生命周期管理器：
 * - 自动从模组 JAR 释放 chemlab_rdkit_server.py 到 config/chemlab/
 * - 自动探测本机可用的带 RDKit 的 Python 解释器并无窗口启动守护服务
 * - 若本机未安装 Python/RDKit，自动静默降级，不抛出异常、不影响单 JAR 独立运行
 */
public final class RdkitSidecarClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String BUNDLED_SCRIPT = "/data/chemlab/chemlab_rdkit_server.py";
    private static final Gson GSON = new Gson();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private static volatile Process managedProcess;
    private static volatile boolean healthy = false;
    private static volatile int templateCount = 0;
    private static volatile String rdkitVersion = "";
    private static volatile String statusMessage = "未启动";
    private static volatile long lastHealthCheckMs = 0L;

    private RdkitSidecarClient() {}

    public static boolean isHealthy() {
        long now = System.currentTimeMillis();
        long interval = (!healthy && managedProcess != null && managedProcess.isAlive()) ? 2_000L : 15_000L;
        if (now - lastHealthCheckMs > interval) {
            refreshHealth();
        }
        return healthy;
    }

    public static int getTemplateCount() {
        return templateCount;
    }

    public static String getRdkitVersion() {
        return rdkitVersion;
    }

    public static String getStatusMessage() {
        return statusMessage;
    }

    public static synchronized boolean refreshHealth() {
        LiveEngineConfig cfg = LiveEngineConfig.get();
        lastHealthCheckMs = System.currentTimeMillis();
        if (!cfg.enabled || !cfg.enableRdkitSidecar) {
            healthy = false;
            statusMessage = "已在配置中禁用";
            return false;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(cfg.rdkitEndpoint + "/health"))
                    .timeout(Duration.ofMillis(1200))
                    .GET()
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 200) {
                JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
                healthy = obj.has("ok") && obj.get("ok").getAsBoolean();
                templateCount = obj.has("templates") ? obj.get("templates").getAsInt() : 0;
                rdkitVersion = obj.has("rdkit") ? obj.get("rdkit").getAsString() : "";
                statusMessage = healthy
                        ? ("已连接 (RDKit " + rdkitVersion + ", " + templateCount + " 条 SMARTS 模板)")
                        : "健康检查返回异常";
                return healthy;
            }
        } catch (Exception ignored) {
        }
        healthy = false;
        if (managedProcess == null || !managedProcess.isAlive()) {
            statusMessage = "未连接（将自动使用纯 Java 规则引擎 + PubChem）";
        }
        return false;
    }

    /** 尝试连接已有服务；若未运行且允许自动拉起，则释放脚本并后台启动 */
    public static synchronized boolean ensureStarted() {
        LiveEngineConfig cfg = LiveEngineConfig.get();
        if (!cfg.enabled || !cfg.enableRdkitSidecar) {
            statusMessage = "已在配置中禁用";
            return false;
        }
        if (refreshHealth()) {
            return true;
        }
        if (!cfg.autoStartRdkitSidecar) {
            statusMessage = "等待外部 RDKit 服务 (" + cfg.rdkitEndpoint + ")";
            return false;
        }

        // 仅当端点指向本机时才自动拉起
        URI uri;
        try {
            uri = URI.create(cfg.rdkitEndpoint);
        } catch (Exception e) {
            statusMessage = "端点 URL 无效: " + cfg.rdkitEndpoint;
            return false;
        }
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 18473;
        if (!"127.0.0.1".equals(host) && !"localhost".equalsIgnoreCase(host)) {
            statusMessage = "远程服务未响应: " + cfg.rdkitEndpoint;
            return false;
        }

        Path scriptPath = extractScript();
        if (scriptPath == null) {
            statusMessage = "无法释放内置 chemlab_rdkit_server.py";
            return false;
        }

        List<String> pyCmd = detectPythonWithRdkit(cfg.pythonExecutable);
        if (pyCmd == null) {
            statusMessage = "本机未检测到带 RDKit 的 Python（已无缝降级为纯 Java + PubChem 引擎）";
            LOGGER.info("[ChemLab] {}", statusMessage);
            return false;
        }

        try {
            stopManaged();
            List<String> fullCmd = new ArrayList<>(pyCmd);
            fullCmd.add(scriptPath.toAbsolutePath().toString());
            fullCmd.add("--host");
            fullCmd.add(host);
            fullCmd.add("--port");
            fullCmd.add(String.valueOf(port));

            ProcessBuilder pb = new ProcessBuilder(fullCmd);
            pb.directory(scriptPath.getParent().toFile());
            pb.redirectErrorStream(true);
            Path logFile = scriptPath.getParent().resolve("rdkit_sidecar.log");
            pb.redirectOutput(ProcessBuilder.Redirect.to(logFile.toFile()));
            managedProcess = pb.start();

            // 最多等待 8.0 秒直到 /health 就绪（兼容 1000+ SMARTS 模板首次编译）
            for (int i = 0; i < 32; i++) {
                Thread.sleep(250);
                if (!managedProcess.isAlive()) {
                    statusMessage = "RDKit 侧车进程异常退出，请查看 config/chemlab/rdkit_sidecar.log";
                    LOGGER.warn("[ChemLab] {}", statusMessage);
                    return false;
                }
                if (refreshHealth()) {
                    LOGGER.info("[ChemLab] 本地 RDKit SMARTS 推演服务已启动: {}", statusMessage);
                    return true;
                }
            }
            statusMessage = "RDKit 侧车启动超时";
            return false;
        } catch (Exception e) {
            statusMessage = "启动 RDKit 侧车失败: " + e.getMessage();
            LOGGER.warn("[ChemLab] {}", statusMessage);
            return false;
        }
    }

    public static synchronized void stopManaged() {
        Process p = managedProcess;
        managedProcess = null;
        if (p != null && p.isAlive()) {
            try {
                p.destroy();
                if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
            } catch (Exception ignored) {
            }
        }
        healthy = false;
        statusMessage = "已停止";
    }

    public record RdkitPrediction(
            PredictedReaction reaction,
            List<CompoundInfo> compounds
    ) {}

    public static Optional<RdkitPrediction> predict(
            Set<String> reactants,
            Set<String> catalysts,
            double tempK,
            boolean hasWater
    ) {
        List<RdkitPrediction> list = predictCandidates(reactants, catalysts, tempK, hasWater, 1);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** 批量返回经化学选择性排序后的 Top-K 候选反应，避免多官能团体系因第一条平衡/受阻而卡死 */
    public static List<RdkitPrediction> predictCandidates(
            Set<String> reactants,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            int maxResults
    ) {
        if (!isHealthy()) return List.of();
        LiveEngineConfig cfg = LiveEngineConfig.get();
        try {
            JsonObject payload = new JsonObject();
            JsonArray rArr = new JsonArray();
            reactants.forEach(rArr::add);
            JsonArray cArr = new JsonArray();
            catalysts.forEach(cArr::add);
            payload.add("reactants", rArr);
            payload.add("catalysts", cArr);
            payload.addProperty("temp_k", tempK);
            payload.addProperty("has_water", hasWater);
            payload.addProperty("max_results", Math.max(1, Math.min(maxResults, 6)));

            JsonObject resp = postJson(cfg.rdkitEndpoint + "/predict", payload, cfg.httpTimeoutMs);
            if (resp == null || !resp.has("matched") || !resp.get("matched").getAsBoolean()) {
                return List.of();
            }

            List<RdkitPrediction> results = new ArrayList<>();
            if (resp.has("candidates") && resp.get("candidates").isJsonArray()) {
                for (JsonElement el : resp.getAsJsonArray("candidates")) {
                    if (!el.isJsonObject()) continue;
                    RdkitPrediction parsed = parsePredictionObject(el.getAsJsonObject());
                    if (parsed != null) results.add(parsed);
                }
            }
            if (results.isEmpty()) {
                RdkitPrediction fallback = parsePredictionObject(resp);
                if (fallback != null) results.add(fallback);
            }
            return results;
        } catch (Exception e) {
            LOGGER.debug("[ChemLab] RDKit /predict 调用失败: {}", e.getMessage());
            healthy = false;
            return List.of();
        }
    }

    /** 近命中实验诊断：当精确匹配失败时，放宽温度/水分/催化剂条件定位最接近的可行机理 */
    public static List<String> diagnose(
            Set<String> reactants,
            Set<String> catalysts,
            double tempK,
            boolean hasWater
    ) {
        if (!isHealthy() || reactants == null || reactants.isEmpty()) return List.of();
        LiveEngineConfig cfg = LiveEngineConfig.get();
        try {
            JsonObject payload = new JsonObject();
            JsonArray rArr = new JsonArray();
            reactants.forEach(rArr::add);
            JsonArray cArr = new JsonArray();
            catalysts.forEach(cArr::add);
            payload.add("reactants", rArr);
            payload.add("catalysts", cArr);
            payload.addProperty("temp_k", tempK);
            payload.addProperty("has_water", hasWater);

            JsonObject resp = postJson(cfg.rdkitEndpoint + "/diagnose", payload, cfg.httpTimeoutMs);
            if (resp == null || !resp.has("hints") || !resp.get("hints").isJsonArray()) {
                return List.of();
            }
            List<String> hints = new ArrayList<>();
            for (JsonElement el : resp.getAsJsonArray("hints")) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                if (obj.has("summary") && !obj.get("summary").isJsonNull()) {
                    String s = obj.get("summary").getAsString().trim();
                    if (!s.isBlank()) hints.add(s);
                }
            }
            return hints;
        } catch (Exception e) {
            LOGGER.debug("[ChemLab] RDKit /diagnose 调用失败: {}", e.getMessage());
            return List.of();
        }
    }

    @Nullable
    private static RdkitPrediction parsePredictionObject(@Nullable JsonObject obj) {
        if (obj == null || !obj.has("reaction") || !obj.get("reaction").isJsonObject()) return null;
        JsonObject rxnObj = obj.getAsJsonObject("reaction");
        Map<String, Double> rMap = readDoubleMap(rxnObj.getAsJsonObject("reactants"));
        Map<String, Double> pMap = readDoubleMap(rxnObj.getAsJsonObject("products"));
        if (rMap.isEmpty() || pMap.isEmpty()) return null;

        String catalyst = rxnObj.has("catalyst") && !rxnObj.get("catalyst").isJsonNull()
                ? rxnObj.get("catalyst").getAsString() : null;

        PredictedReaction pr = new PredictedReaction(
                rxnObj.get("name").getAsString(),
                rMap,
                pMap,
                catalyst,
                rxnObj.has("water_sensitive") && rxnObj.get("water_sensitive").getAsBoolean(),
                rxnObj.has("min_temp_k") ? rxnObj.get("min_temp_k").getAsDouble() : 293.15,
                rxnObj.has("max_temp_k") ? rxnObj.get("max_temp_k").getAsDouble() : 423.15,
                rxnObj.has("base_rate") ? rxnObj.get("base_rate").getAsDouble() : 0.05,
                rxnObj.has("yield_ratio") ? rxnObj.get("yield_ratio").getAsDouble() : 0.85,
                rxnObj.has("enthalpy_kj") ? rxnObj.get("enthalpy_kj").getAsDouble() : -30.0,
                rxnObj.has("releases_gas") && rxnObj.get("releases_gas").getAsBoolean(),
                "live_rdkit",
                Map.of()
        );

        List<CompoundInfo> compounds = new ArrayList<>();
        if (obj.has("compounds") && obj.get("compounds").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("compounds")) {
                if (!el.isJsonObject()) continue;
                CompoundInfo ci = parseCompound(el.getAsJsonObject());
                if (ci != null) compounds.add(ci);
            }
        }
        return new RdkitPrediction(pr, compounds);
    }

    /** 请求本地 RDKit 侧车执行 L2 通用多步逆合成分析（含全步正向验证闭环） */
    public static Optional<JsonObject> requestRetrosynthesis(
            String targetSmiles,
            Set<String> startingMaterials,
            Map<String, Integer> dbSolvableDepths,
            int maxDepth,
            int maxRoutes,
            double timeoutSec
    ) {
        if (!isHealthy() || targetSmiles == null || targetSmiles.isBlank()) return Optional.empty();
        LiveEngineConfig cfg = LiveEngineConfig.get();
        try {
            JsonObject payload = new JsonObject();
            payload.addProperty("target_smiles", targetSmiles.trim());
            JsonArray startArr = new JsonArray();
            if (startingMaterials != null) {
                startingMaterials.forEach(startArr::add);
            }
            payload.add("starting_materials", startArr);

            JsonObject depthObj = new JsonObject();
            if (dbSolvableDepths != null) {
                for (Map.Entry<String, Integer> e : dbSolvableDepths.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        depthObj.addProperty(e.getKey(), e.getValue());
                    }
                }
            }
            payload.add("db_solvable_depths", depthObj);
            payload.addProperty("max_depth", Math.max(1, Math.min(maxDepth, 20)));
            payload.addProperty("max_routes", Math.max(1, Math.min(maxRoutes, 8)));
            payload.addProperty("timeout_sec", Math.max(0.5, Math.min(timeoutSec, 18.0)));

            int httpTimeout = Math.max(cfg.httpTimeoutMs, (int) (timeoutSec * 1000.0) + 4000);
            JsonObject resp = postJson(cfg.rdkitEndpoint + "/retrosynthesis", payload, httpTimeout);
            if (resp == null || !resp.has("ok") || !resp.get("ok").getAsBoolean()) {
                return Optional.empty();
            }
            return Optional.of(resp);
        } catch (Exception e) {
            LOGGER.debug("[ChemLab] RDKit /retrosynthesis 调用失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public static Optional<CompoundInfo> computeCompound(String smiles, @Nullable String preferredNameZh) {
        if (!isHealthy() || smiles == null || smiles.isBlank()) return Optional.empty();
        LiveEngineConfig cfg = LiveEngineConfig.get();
        try {
            JsonObject payload = new JsonObject();
            payload.addProperty("smiles", smiles);
            if (preferredNameZh != null && !preferredNameZh.isBlank()) {
                payload.addProperty("name_zh", preferredNameZh);
            }
            JsonObject resp = postJson(cfg.rdkitEndpoint + "/compound", payload, cfg.httpTimeoutMs);
            if (resp == null || !resp.has("ok") || !resp.get("ok").getAsBoolean()) {
                return Optional.empty();
            }
            return Optional.ofNullable(parseCompound(resp.getAsJsonObject("compound")));
        } catch (Exception e) {
            LOGGER.debug("[ChemLab] RDKit /compound 调用失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Nullable
    private static CompoundInfo parseCompound(@Nullable JsonObject o) {
        if (o == null || !o.has("smiles")) return null;
        String smiles = o.get("smiles").getAsString();
        String nameZh = o.has("name_zh") && !o.get("name_zh").isJsonNull() ? o.get("name_zh").getAsString() : smiles;
        String formula = o.has("formula") && !o.get("formula").isJsonNull() ? o.get("formula").getAsString() : "";
        double mw = o.has("molar_mass") ? o.get("molar_mass").getAsDouble() : 100.0;
        double bpK = o.has("bp_k") ? o.get("bp_k").getAsDouble() : 373.15;
        double mpK = o.has("mp_k") ? o.get("mp_k").getAsDouble() : 273.15;
        double density = o.has("density") ? o.get("density").getAsDouble() : 1.0;
        double logP = o.has("logp") ? o.get("logp").getAsDouble() : 1.0;
        Double pKa = (o.has("pka") && !o.get("pka").isJsonNull()) ? o.get("pka").getAsDouble() : null;
        int colorRgb = o.has("color_rgb") ? o.get("color_rgb").getAsInt() : 0xDDEEFF;
        String graph2d = (o.has("graph_2d") && !o.get("graph_2d").isJsonNull()) ? o.get("graph_2d").getAsString() : null;
        return new CompoundInfo(smiles, nameZh, formula, mw, bpK, mpK, density, logP, pKa, colorRgb, graph2d);
    }

    @Nullable
    private static JsonObject postJson(String url, JsonObject payload, int timeoutMs) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) return null;
        JsonElement el = JsonParser.parseString(resp.body());
        return el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static Map<String, Double> readDoubleMap(@Nullable JsonObject obj) {
        Map<String, Double> map = new LinkedHashMap<>();
        if (obj == null) return map;
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            double v = e.getValue().getAsDouble();
            if (Double.isFinite(v) && v > 0.0) map.put(e.getKey(), v);
        }
        return map;
    }

    @Nullable
    private static Path extractScript() {
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("chemlab");
            Files.createDirectories(dir);
            Path target = dir.resolve("chemlab_rdkit_server.py");
            try (InputStream in = RdkitSidecarClient.class.getResourceAsStream(BUNDLED_SCRIPT)) {
                if (in == null) {
                    return Files.exists(target) ? target : null;
                }
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return target;
        } catch (IOException e) {
            LOGGER.warn("[ChemLab] 释放 chemlab_rdkit_server.py 失败: {}", e.getMessage());
            return null;
        }
    }

    @Nullable
    private static List<String> detectPythonWithRdkit(String configured) {
        List<List<String>> candidates = new ArrayList<>();
        if (configured != null && !configured.isBlank() && !"auto".equalsIgnoreCase(configured)) {
            candidates.add(List.of(configured));
        }
        String localAppData = System.getenv("LOCALAPPDATA");
        String userHome = System.getProperty("user.home", "");
        if (localAppData != null && !localAppData.isBlank()) {
            for (String ver : new String[]{"Python312", "Python311", "Python313", "Python310", "Python39"}) {
                Path p = Path.of(localAppData, "Programs", "Python", ver, "python.exe");
                if (Files.isRegularFile(p)) candidates.add(List.of(p.toString()));
            }
        }
        if (!userHome.isBlank()) {
            for (String rel : new String[]{"miniconda3/python.exe", "anaconda3/python.exe", ".conda/python.exe"}) {
                Path p = Path.of(userHome, rel);
                if (Files.isRegularFile(p)) candidates.add(List.of(p.toString()));
            }
        }
        candidates.add(List.of("python"));
        candidates.add(List.of("python3"));
        candidates.add(List.of("py", "-3"));

        for (List<String> cmd : candidates) {
            if (probeRdkit(cmd)) return cmd;
        }
        return null;
    }

    private static boolean probeRdkit(List<String> pyCmd) {
        try {
            List<String> check = new ArrayList<>(pyCmd);
            check.add("-c");
            check.add("import rdkit; from rdkit.Chem import AllChem");
            Process p = new ProcessBuilder(check)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = p.waitFor(4, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
