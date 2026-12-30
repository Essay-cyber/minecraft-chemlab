package com.yourmod.chemlab.core.live;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 实时未知反应推演与在线检索配置（config/chemlab/live_engine.json）
 */
public final class LiveEngineConfig {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public boolean enabled = true;
    public boolean enableJavaRuleEngine = true;
    public boolean enablePubChemLookup = true;
    public boolean enableRdkitSidecar = true;
    public boolean autoStartRdkitSidecar = true;
    public String rdkitEndpoint = "http://127.0.0.1:18473";
    public String pythonExecutable = "auto";
    public int httpTimeoutMs = 6000;
    public int pubChemTimeoutMs = 5500;
    public boolean persistDiscoveredReactions = true;

    private static volatile LiveEngineConfig instance;

    public static LiveEngineConfig get() {
        if (instance == null) {
            reload();
        }
        return instance;
    }

    public static synchronized LiveEngineConfig reload() {
        Path cfgPath = getConfigPath();
        LiveEngineConfig loaded = new LiveEngineConfig();
        try {
            Files.createDirectories(cfgPath.getParent());
            if (Files.exists(cfgPath)) {
                String json = Files.readString(cfgPath, StandardCharsets.UTF_8);
                LiveEngineConfig parsed = GSON.fromJson(json, LiveEngineConfig.class);
                if (parsed != null) {
                    loaded = parsed;
                }
            } else {
                Files.writeString(cfgPath, GSON.toJson(loaded), StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] 读取 live_engine.json 失败，使用默认配置: {}", e.getMessage());
        }
        sanitize(loaded);
        instance = loaded;
        return loaded;
    }

    private static void sanitize(LiveEngineConfig c) {
        if (c.rdkitEndpoint == null || c.rdkitEndpoint.isBlank()) {
            c.rdkitEndpoint = "http://127.0.0.1:18473";
        }
        while (c.rdkitEndpoint.endsWith("/")) {
            c.rdkitEndpoint = c.rdkitEndpoint.substring(0, c.rdkitEndpoint.length() - 1);
        }
        if (c.pythonExecutable == null || c.pythonExecutable.isBlank()) {
            c.pythonExecutable = "auto";
        }
        c.httpTimeoutMs = Math.max(1500, Math.min(30000, c.httpTimeoutMs));
        c.pubChemTimeoutMs = Math.max(1500, Math.min(30000, c.pubChemTimeoutMs));
    }

    public static Path getConfigPath() {
        return FMLPaths.CONFIGDIR.get().resolve("chemlab").resolve("live_engine.json");
    }
}
