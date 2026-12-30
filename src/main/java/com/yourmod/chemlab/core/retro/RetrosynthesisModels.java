package com.yourmod.chemlab.core.retro;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * 逆合成分析工作站（CASP）纯 Java 数据模型（零 Minecraft/Forge 渲染依赖）：
 * 同时用于服务端引擎计算、GZIP 网络包传输与客户端 UI 展示。
 */
public final class RetrosynthesisModels {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private RetrosynthesisModels() {}

    /** 分子展示快照（携带 2D 键线式、中文名、商业可得性/已解锁起点标记） */
    public record RetroCompound(
            String smiles,
            String nameZh,
            String formula,
            double molarMass,
            double boilingPointK,
            double meltingPointK,
            double logP,
            int colorRgb,
            @Nullable String graph2d,
            boolean isCommercial,
            boolean isUnlockedStart,
            boolean isTarget
    ) {
        public static RetroCompound fromInfo(CompoundInfo ci, boolean isCommercial, boolean isUnlockedStart, boolean isTarget) {
            return new RetroCompound(
                    ci.smiles(),
                    ci.nameZh() != null && !ci.nameZh().isBlank() ? ci.nameZh() : ci.smiles(),
                    ci.formula() != null ? ci.formula() : "",
                    ci.molarMass(),
                    ci.boilingPointK(),
                    ci.meltingPointK(),
                    ci.logP(),
                    ci.colorRgb(),
                    ci.graph2d(),
                    isCommercial,
                    isUnlockedStart,
                    isTarget
            );
        }
    }

    /** 逆合成单步反应记录（按正向实验执行顺序从 Step 1 到 Step N 排列） */
    public record RetroStep(
            String name,
            Map<String, Double> reactants,
            Map<String, Double> products,
            String catalyst,
            String catalystDisplayZh,
            boolean waterSensitive,
            double minTempK,
            double maxTempK,
            double yieldRatio,
            double enthalpyKj,
            boolean releasesGas,
            /** 来源：builtin_db / db_reverse / rdkit_verified / l1_bridge */
            String source
    ) {}

    /** 单条完整或部分逆合成路线 */
    public record RetroRoute(
            int index,
            List<RetroStep> steps,
            List<String> startingMaterials,
            List<String> catalystsUsed,
            boolean complete,
            double estimatedYield,
            /** l1_exact / rdkit_l2 / hybrid */
            String engineMode,
            boolean usesUnlockedStart
    ) {}

    /** 逆合成分析完整返回包 */
    public record RetroResult(
            boolean ok,
            @Nullable String errorMessage,
            String targetSmiles,
            String targetNameZh,
            String targetFormula,
            boolean targetIsCommercial,
            boolean rdkitAvailable,
            long elapsedMs,
            String summaryMessage,
            List<RetroRoute> routes,
            Map<String, RetroCompound> compounds
    ) {}

    /** 搜索栏下拉联想条目 */
    public record SearchSuggestion(
            String smiles,
            String nameZh,
            String formula,
            boolean isCommercial
    ) {}

    /** 载入到 2D 画板的分子数据包 */
    public record CanvasMoleculeData(
            boolean ok,
            @Nullable String errorMessage,
            String smiles,
            String nameZh,
            String formula,
            @Nullable String graph2d,
            boolean isCommercial
    ) {}

    public static String toJson(Object obj) {
        return GSON.toJson(obj);
    }

    public static <T> T fromJson(String json, Class<T> cls) {
        return GSON.fromJson(json, cls);
    }
}
