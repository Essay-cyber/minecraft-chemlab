package com.yourmod.chemlab.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisSavedData;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.LiveChemistryEngine;
import com.yourmod.chemlab.core.live.LiveEngineConfig;
import com.yourmod.chemlab.core.live.RdkitSidecarClient;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 模组管理与实时热加载指令：
 * - /chemlab stats                 查看当前 reactions.db 统计信息
 * - /chemlab search <关键词>        检索有机反应库（按反应名/中文化合物名/SMILES）
 * - /chemlab recipe <物质名/SMILES> 查询某物质的合成路线与下游反应
 * - /chemlab reload                热重载 config/chemlab/reactions.db
 * - /chemlab resetdb               重新释放模组内置的完整 reactions.db 并重载
 * - /chemlab give <名称或SMILES> [mol] 生成任意试剂瓶（支持直接输入中文名）
 * - /chemlab import <文件名>        从 config/chemlab/extra_reactions/<文件名> 实时导入 JSON 反应到 SQLite
 */
public final class ChemLabCommands {
    private ChemLabCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("chemlab")
                .then(Commands.literal("stats").executes(ctx -> {
                    int[] stats = ChemDatabase.getInstance().getStats();
                    Path dbPath = ChemDatabase.getInstance().getDatabasePath();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            String.format("[ChemLab] 数据库: %s | 化合物: %d | 反应: %d",
                                    dbPath.toAbsolutePath(), stats[0], stats[1])
                    ).withStyle(ChatFormatting.GREEN), false);
                    return 1;
                }))
                .then(Commands.literal("search")
                        .then(Commands.argument("keyword", StringArgumentType.greedyString())
                                .executes(ctx -> searchReactions(ctx.getSource(), StringArgumentType.getString(ctx, "keyword")))))
                .then(Commands.literal("recipe")
                        .then(Commands.argument("compound", StringArgumentType.greedyString())
                                .executes(ctx -> showCompoundRecipes(ctx.getSource(), StringArgumentType.getString(ctx, "compound")))))
                .then(Commands.literal("reload")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            ChemDatabase.getInstance().reload();
                            int[] stats = ChemDatabase.getInstance().getStats();
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    String.format("[ChemLab] 已热重载 reactions.db（化合物: %d | 反应: %d）",
                                            stats[0], stats[1])
                            ).withStyle(ChatFormatting.AQUA), true);
                            return 1;
                        }))
                .then(Commands.literal("resetdb")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            boolean ok = ChemDatabase.getInstance().resetToBundledDatabase();
                            int[] stats = ChemDatabase.getInstance().getStats();
                            if (ok) {
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                        String.format("[ChemLab] 已重新释放内置完整 reactions.db（化合物: %d | 反应: %d）",
                                                stats[0], stats[1])
                                ).withStyle(ChatFormatting.GREEN), true);
                                return 1;
                            }
                            ctx.getSource().sendFailure(Component.literal("[ChemLab] 释放内置数据库失败，请检查日志"));
                            return 0;
                        }))
                .then(Commands.literal("give")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("smiles", StringArgumentType.string())
                                .executes(ctx -> giveBottle(ctx.getSource(), StringArgumentType.getString(ctx, "smiles"), 1.0))
                                .then(Commands.argument("moles", DoubleArgumentType.doubleArg(0.01, 100.0))
                                        .executes(ctx -> giveBottle(
                                                ctx.getSource(),
                                                StringArgumentType.getString(ctx, "smiles"),
                                                DoubleArgumentType.getDouble(ctx, "moles")
                                        )))))
                .then(Commands.literal("import")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("filename", StringArgumentType.string())
                                .executes(ctx -> importJsonReactions(
                                        ctx.getSource(),
                                        StringArgumentType.getString(ctx, "filename")
                                ))))
                .then(Commands.literal("fetch")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("query", StringArgumentType.string())
                                .executes(ctx -> fetchLiveCompound(ctx.getSource(), StringArgumentType.getString(ctx, "query"), 1.0))
                                .then(Commands.argument("moles", DoubleArgumentType.doubleArg(0.01, 100.0))
                                        .executes(ctx -> fetchLiveCompound(
                                                ctx.getSource(),
                                                StringArgumentType.getString(ctx, "query"),
                                                DoubleArgumentType.getDouble(ctx, "moles")
                                        )))))
                .then(Commands.literal("predict")
                        .then(Commands.argument("reactantA", StringArgumentType.string())
                                .then(Commands.argument("reactantB", StringArgumentType.string())
                                        .executes(ctx -> predictLiveReaction(
                                                ctx.getSource(),
                                                StringArgumentType.getString(ctx, "reactantA"),
                                                StringArgumentType.getString(ctx, "reactantB"),
                                                85.0,
                                                null))
                                        .then(Commands.argument("tempC", DoubleArgumentType.doubleArg(-50.0, 400.0))
                                                .executes(ctx -> predictLiveReaction(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "reactantA"),
                                                        StringArgumentType.getString(ctx, "reactantB"),
                                                        DoubleArgumentType.getDouble(ctx, "tempC"),
                                                        null))
                                                .then(Commands.argument("catalyst", StringArgumentType.string())
                                                        .executes(ctx -> predictLiveReaction(
                                                                ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "reactantA"),
                                                                StringArgumentType.getString(ctx, "reactantB"),
                                                                DoubleArgumentType.getDouble(ctx, "tempC"),
                                                                StringArgumentType.getString(ctx, "catalyst"))))))))
                .then(Commands.literal("live")
                        .then(Commands.literal("status").executes(ctx -> showLiveStatus(ctx.getSource())))
                        .then(Commands.literal("start")
                                .requires(src -> src.hasPermission(2))
                                .executes(ctx -> startRdkitSidecar(ctx.getSource())))
                        .then(Commands.literal("stop")
                                .requires(src -> src.hasPermission(2))
                                .executes(ctx -> {
                                    RdkitSidecarClient.stopManaged();
                                    ctx.getSource().sendSuccess(() -> Component.literal("[ChemLab-Live] 已停止本地 RDKit 推演侧车")
                                            .withStyle(ChatFormatting.YELLOW), true);
                                    return 1;
                                }))
                        .then(Commands.literal("reload")
                                .requires(src -> src.hasPermission(2))
                                .executes(ctx -> {
                                    LiveEngineConfig.reload();
                                    LiveChemistryEngine.clearNegativeCache();
                                    RdkitSidecarClient.refreshHealth();
                                    ctx.getSource().sendSuccess(() -> Component.literal("[ChemLab-Live] 已重载 live_engine.json 并清空推演缓存")
                                            .withStyle(ChatFormatting.AQUA), true);
                                    return 1;
                                })))
                .then(buildRealisticSynthesisBranch("realisticsynthesis"))
                .then(buildRealisticSynthesisBranch("realsyn"))
        );
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> buildRealisticSynthesisBranch(String literal) {
        return Commands.literal(literal)
                .executes(ctx -> showRealisticSynthesisStatus(ctx.getSource()))
                .then(Commands.literal("status")
                        .executes(ctx -> showRealisticSynthesisStatus(ctx.getSource())))
                .then(Commands.literal("on")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> setRealisticSynthesisEnabled(ctx.getSource(), true)))
                .then(Commands.literal("true")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> setRealisticSynthesisEnabled(ctx.getSource(), true)))
                .then(Commands.literal("off")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> setRealisticSynthesisEnabled(ctx.getSource(), false)))
                .then(Commands.literal("false")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> setRealisticSynthesisEnabled(ctx.getSource(), false)))
                .then(Commands.literal("unlock")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("compound", StringArgumentType.greedyString())
                                .executes(ctx -> unlockRealisticCompound(
                                        ctx.getSource(),
                                        StringArgumentType.getString(ctx, "compound")
                                ))))
                .then(Commands.literal("reset")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> resetRealisticSynthesis(ctx.getSource())));
    }

    private static int showRealisticSynthesisStatus(CommandSourceStack source) {
        RealisticSynthesisSavedData data = RealisticSynthesisSavedData.get(source.getServer());
        RealisticSynthesisManager.ProgressState st = data.getState();
        boolean on = st.isEnabled();
        source.sendSuccess(() -> Component.literal("=== ChemLab 真实合成模式 ===")
                .withStyle(ChatFormatting.GOLD), false);
        source.sendSuccess(() -> Component.literal(String.format(
                "• 当前开关: %s | 创造栏基准分子: %d 种",
                on ? "开启（未表征分子隐藏结构/名称/物性）" : "关闭（全部可见）",
                RealisticSynthesisManager.getCreativeMoleculeCount()
        )).withStyle(on ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
        source.sendSuccess(() -> Component.literal(String.format(
                "• 本存档已解锁: %d 种 | 待补测第二谱(半表征): %d 种",
                st.getUnlockedCount(),
                st.getPartialCount()
        )).withStyle(ChatFormatting.AQUA), false);
        source.sendSuccess(() -> Component.literal(
                "• 指令: /chemlab realsyn <on|off|status|unlock <分子>|reset>"
        ).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int setRealisticSynthesisEnabled(CommandSourceStack source, boolean enabled) {
        RealisticSynthesisSavedData data = RealisticSynthesisSavedData.get(source.getServer());
        data.setEnabled(enabled);
        RealisticSynthesisManager.syncToAll(source.getServer());
        source.sendSuccess(() -> Component.literal(
                enabled
                        ? "[ChemLab] 已开启「真实合成」模式：非创造栏分子需纯品(杂质≤5%)测 NMR + FTIR 后方可解锁！"
                        : "[ChemLab] 已关闭「真实合成」模式：当前可直接查看全部分子信息（已解锁进度已保留）"
        ).withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int unlockRealisticCompound(CommandSourceStack source, String query) {
        Optional<CompoundInfo> compOpt = ChemDatabase.getInstance().findCompoundByQuery(query);
        String smi = compOpt.map(CompoundInfo::smiles).orElse(query);
        String key = RealisticSynthesisManager.normalizeKey(smi);
        if (key.isEmpty()) {
            source.sendFailure(Component.literal("[ChemLab] 无法识别分子「" + query + "」"));
            return 0;
        }
        String label = compOpt.map(c -> c.nameZh() + " (" + c.formula() + ")").orElse(smi);
        if (RealisticSynthesisManager.isCreativeMolecule(key)) {
            source.sendSuccess(() -> Component.literal("[ChemLab] 该分子属于创造模式物品栏基础分子，无需解锁：" + label)
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }
        RealisticSynthesisSavedData data = RealisticSynthesisSavedData.get(source.getServer());
        boolean newly = data.unlockKey(key);
        RealisticSynthesisManager.syncToAll(source.getServer());
        source.sendSuccess(() -> Component.literal(
                newly
                        ? "[ChemLab] 已手动解锁分子: " + label
                        : "[ChemLab] 该分子此前已解锁: " + label
        ).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int resetRealisticSynthesis(CommandSourceStack source) {
        RealisticSynthesisSavedData data = RealisticSynthesisSavedData.get(source.getServer());
        data.resetProgress();
        RealisticSynthesisManager.syncToAll(source.getServer());
        source.sendSuccess(() -> Component.literal(
                "[ChemLab] 已重置本存档所有「真实合成」解锁与半表征进度（当前开关状态保持不变）"
        ).withStyle(ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int giveBottle(CommandSourceStack source, String query, double moles) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("该指令只能由玩家执行"));
            return 0;
        }
        Optional<CompoundInfo> comp = ChemDatabase.getInstance().findCompoundByQuery(query);
        String smiles = comp.map(CompoundInfo::smiles).orElse(query);
        String label = comp.map(CompoundInfo::nameZh).orElse(null);
        String display = label != null ? (label + " [" + smiles + "]") : smiles;
        if (GasChemistryHelper.isStrictPureGas(smiles)) {
            double cylMol = Math.max(moles, 10.0);
            ItemStack cyl = GasCylinderBlockItem.createWithGas(smiles, cylMol, label);
            if (!player.getInventory().add(cyl)) {
                player.drop(cyl, false);
            }
            source.sendSuccess(() -> Component.literal(
                    String.format("[ChemLab] 该物质为常温气体，已自动发放高压气体钢瓶: %s (%.1f mol)", display, cylMol)
            ).withStyle(ChatFormatting.AQUA), false);
            return 1;
        }
        ItemStack bottle = ReagentBottleItem.createWithSpecies(smiles, moles, label);
        if (!player.getInventory().add(bottle)) {
            player.drop(bottle, false);
        }
        source.sendSuccess(() -> Component.literal(
                String.format("[ChemLab] 已发放试剂瓶: %s (%.2f mol)", display, moles)
        ).withStyle(ChatFormatting.GREEN), false);
        return 1;
    }

    private static int searchReactions(CommandSourceStack source, String keyword) {
        List<ReactionRecord> hits = ChemDatabase.getInstance().searchReactions(keyword, 10);
        if (hits.isEmpty()) {
            source.sendFailure(Component.literal("[ChemLab] 未找到包含「" + keyword + "」的有机反应"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        source.sendSuccess(() -> Component.literal(
                String.format("=== ChemLab 反应库检索「%s」（显示 %d 条）===", keyword, hits.size())
        ).withStyle(ChatFormatting.AQUA), false);
        for (ReactionRecord r : hits) {
            source.sendSuccess(() -> formatReactionLine(level, r), false);
        }
        return hits.size();
    }

    private static int showCompoundRecipes(CommandSourceStack source, String query) {
        Optional<CompoundInfo> compOpt = ChemDatabase.getInstance().findCompoundByQuery(query);
        if (compOpt.isEmpty()) {
            source.sendFailure(Component.literal("[ChemLab] 数据库中未找到化合物「" + query + "」"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        CompoundInfo c = compOpt.get();
        if (RealisticSynthesisManager.isHidden(level, c.smiles())) {
            String anon = RealisticSynthesisManager.unknownLabel(c.smiles());
            String prog = RealisticSynthesisManager.formatScanProgress(level, c.smiles());
            source.sendFailure(Component.literal(
                    String.format("[真实合成] %s 尚未解锁（%s），请先用纯品或杂质 ≤ 5%% 完成 NMR + FTIR 表征后再查看名称、性质与合成路线！",
                            anon, prog)
            ));
            return 0;
        }
        List<ReactionRecord> makeList = ChemDatabase.getInstance().findReactionsForCompound(c.smiles(), true, 6);
        List<ReactionRecord> useList = ChemDatabase.getInstance().findReactionsForCompound(c.smiles(), false, 6);

        source.sendSuccess(() -> Component.literal(
                String.format("=== %s (%s | bp %.0f°C | mp %.0f°C | logP %.2f) ===",
                        c.nameZh(), c.formula(), c.boilingPointK() - 273.15, c.meltingPointK() - 273.15, c.logP())
        ).withStyle(ChatFormatting.GOLD), false);

        if (makeList.isEmpty()) {
            source.sendSuccess(() -> Component.literal("• [合成路线] 基础原料（暂无上游合成反应）").withStyle(ChatFormatting.GRAY), false);
        } else {
            source.sendSuccess(() -> Component.literal("• [上游合成路线 (" + makeList.size() + " 条)]").withStyle(ChatFormatting.GREEN), false);
            for (ReactionRecord r : makeList) {
                source.sendSuccess(() -> formatReactionLine(level, r), false);
            }
        }

        if (useList.isEmpty()) {
            source.sendSuccess(() -> Component.literal("• [下游用途] 终端目标产物").withStyle(ChatFormatting.GRAY), false);
        } else {
            source.sendSuccess(() -> Component.literal("• [可参与下游反应 (" + useList.size() + " 条)]").withStyle(ChatFormatting.AQUA), false);
            for (ReactionRecord r : useList) {
                source.sendSuccess(() -> formatReactionLine(level, r), false);
            }
        }
        return makeList.size() + useList.size();
    }

    private static Component formatReactionLine(@javax.annotation.Nullable ServerLevel level, ReactionRecord r) {
        String lhs = formatSpeciesMap(level, r.reactants());
        String rhs = formatSpeciesMap(level, r.products());
        String cat = AcidCatalysisRules.describeCatalyst(r.catalyst());
        String dry = r.waterSensitive() ? " | 需无水" : "";
        String rxnName = RealisticSynthesisManager.displayReactionName(level, r);
        return Component.literal(String.format("  #%d %s\n     %s -> %s [%.0f~%.0f°C | 催化:%s%s]",
                r.id(), rxnName, lhs, rhs,
                r.minTempK() - 273.15, r.maxTempK() - 273.15, cat, dry))
                .withStyle(ChatFormatting.WHITE);
    }

    private static String formatSpeciesMap(@javax.annotation.Nullable ServerLevel level, Map<String, Double> map) {
        return map.entrySet().stream()
                .map(e -> {
                    String rawName = ChemDatabase.getInstance().getCompound(e.getKey())
                            .map(CompoundInfo::nameZh).orElse(e.getKey());
                    String n = RealisticSynthesisManager.displayName(level, e.getKey(), rawName);
                    double v = e.getValue();
                    if (Math.abs(v - 1.0) < 1e-6) return n;
                    return (Math.abs(v - Math.rint(v)) < 1e-6 ? String.format("%.0f", v) : String.format("%.2f", v)) + " " + n;
                })
                .collect(Collectors.joining(" + "));
    }

    private static int importJsonReactions(CommandSourceStack source, String filename) {
        try {
            Path extraDir = FMLPaths.CONFIGDIR.get().resolve("chemlab").resolve("extra_reactions");
            Files.createDirectories(extraDir);
            Path target = extraDir.resolve(filename).normalize();
            if (!target.startsWith(extraDir) || !Files.exists(target)) {
                source.sendFailure(Component.literal("找不到文件: " + target));
                return 0;
            }

            String content = Files.readString(target, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(content);
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray() : new JsonArray();
            if (root.isJsonObject()) arr.add(root.getAsJsonObject());

            int count = 0;
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                Map<String, Double> reactants = parseDoubleMap(obj.getAsJsonObject("reactants"));
                Map<String, Double> products = parseDoubleMap(obj.getAsJsonObject("products"));
                if (reactants.isEmpty() || products.isEmpty()) continue;

                String name = obj.has("name") ? obj.get("name").getAsString() : "热导入反应";
                String catalyst = obj.has("catalyst") && !obj.get("catalyst").isJsonNull()
                        ? obj.get("catalyst").getAsString() : null;
                boolean waterSensitive = obj.has("water_sensitive") && obj.get("water_sensitive").getAsBoolean();
                double minTempK = obj.has("min_temp_k") ? obj.get("min_temp_k").getAsDouble() : 293.15;
                double maxTempK = obj.has("max_temp_k") ? obj.get("max_temp_k").getAsDouble() : 423.15;
                double baseRate = obj.has("base_rate") ? obj.get("base_rate").getAsDouble() : 0.05;
                double yieldRatio = obj.has("yield_ratio") ? obj.get("yield_ratio").getAsDouble() : 0.85;
                double enthalpyKj = obj.has("enthalpy_kj") ? obj.get("enthalpy_kj").getAsDouble() : -20.0;
                if (!Double.isFinite(minTempK) || !Double.isFinite(maxTempK) || minTempK >= maxTempK) continue;
                if (!Double.isFinite(baseRate) || baseRate <= 0.0) baseRate = 0.05;
                if (!Double.isFinite(yieldRatio)) yieldRatio = 0.85;
                yieldRatio = Math.max(0.01, Math.min(1.0, yieldRatio));
                if (!Double.isFinite(enthalpyKj)) enthalpyKj = -20.0;
                boolean releasesGas = obj.has("releases_gas") && obj.get("releases_gas").getAsBoolean();

                ChemDatabase.getInstance().insertReaction(
                        name, reactants, products, catalyst, waterSensitive,
                        minTempK, maxTempK, baseRate, yieldRatio, enthalpyKj, releasesGas, "hot_import"
                );
                count++;
            }

            final int imported = count;
            source.sendSuccess(() -> Component.literal(
                    String.format("[ChemLab] 实时导入成功：新增 %d 条反应并已立即生效！", imported)
            ).withStyle(ChatFormatting.GREEN), true);
            return imported;
        } catch (Exception e) {
            source.sendFailure(Component.literal("[ChemLab] 导入失败: " + e.getMessage()));
            return 0;
        }
    }

    private static int showLiveStatus(CommandSourceStack source) {
        LiveEngineConfig cfg = LiveEngineConfig.get();
        boolean rdOk = RdkitSidecarClient.refreshHealth();
        int liveSaved = ChemDatabase.getInstance().getLiveReactionCount();
        source.sendSuccess(() -> Component.literal("=== ChemLab 实时未知有机反应推演引擎 ===").withStyle(ChatFormatting.GOLD), false);
        source.sendSuccess(() -> Component.literal(String.format(
                "• 总开关: %s | 纯 Java 通用规则: %s | PubChem 在线检索: %s",
                cfg.enabled ? "开启" : "关闭",
                cfg.enableJavaRuleEngine ? "开启" : "关闭",
                cfg.enablePubChemLookup ? "开启" : "关闭"
        )).withStyle(ChatFormatting.WHITE), false);
        source.sendSuccess(() -> Component.literal(
                "• RDKit SMARTS 侧车: " + (rdOk ? "● " : "○ ") + RdkitSidecarClient.getStatusMessage()
        ).withStyle(rdOk ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
        source.sendSuccess(() -> Component.literal(String.format(
                "• 已实时发现并缓存反应: %d 条（本次会话 +%d） | 配置: %s",
                liveSaved, LiveChemistryEngine.getDiscoveredThisSession(), LiveEngineConfig.getConfigPath().toAbsolutePath()
        )).withStyle(ChatFormatting.AQUA), false);
        return 1;
    }

    private static int startRdkitSidecar(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("[ChemLab-Live] 正在后台探测并启动本地 RDKit 侧车服务...").withStyle(ChatFormatting.AQUA), false);
        var server = source.getServer();
        Thread t = new Thread(() -> {
            boolean ok = RdkitSidecarClient.ensureStarted();
            server.execute(() -> {
                if (ok) {
                    source.sendSuccess(() -> Component.literal("[ChemLab-Live] RDKit 侧车已就绪: " + RdkitSidecarClient.getStatusMessage())
                            .withStyle(ChatFormatting.GREEN), true);
                } else {
                    source.sendFailure(Component.literal("[ChemLab-Live] 未能启动 RDKit 侧车: " + RdkitSidecarClient.getStatusMessage()));
                }
            });
        }, "ChemLab-StartSidecar");
        t.setDaemon(true);
        t.start();
        return 1;
    }

    private static int fetchLiveCompound(CommandSourceStack source, String query, double moles) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("该指令只能由玩家执行"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("[ChemLab-Live] 正在实时检索「" + query + "」的分子物性与 2D 键线式...")
                .withStyle(ChatFormatting.AQUA), false);
        LiveChemistryEngine.fetchCompoundAsync(source.getServer(), query, opt -> {
            if (opt.isEmpty()) {
                source.sendFailure(Component.literal("[ChemLab-Live] 未能解析「" + query + "」（请检查英文名/SMILES 或网络连接）"));
                return;
            }
            CompoundInfo c = opt.get();
            boolean isPureGas = GasChemistryHelper.isStrictPureGas(c.smiles());
            ItemStack item = isPureGas
                    ? GasCylinderBlockItem.createWithGas(c.smiles(), Math.max(moles, 20.0), c.nameZh())
                    : ReagentBottleItem.createWithSpecies(c.smiles(), moles, c.nameZh());
            if (!player.getInventory().add(item)) {
                player.drop(item, false);
            }
            source.sendSuccess(() -> Component.literal(String.format(
                    "[ChemLab-Live] 已实时入库并生成%s: %s (%s | MW %.1f | bp %.0f°C | 2D=%s)",
                    isPureGas ? "高压气体钢瓶" : "试剂瓶",
                    c.nameZh(), c.formula(), c.molarMass(), c.boilingPointK() - 273.15,
                    c.graph2d() != null ? "已生成" : "无"
            )).withStyle(ChatFormatting.GREEN), false);
        });
        return 1;
    }

    private static int predictLiveReaction(CommandSourceStack source, String qA, String qB, double tempC, String catArg) {
        String sA = ChemDatabase.getInstance().findCompoundByQuery(qA).map(CompoundInfo::smiles).orElse(qA);
        String sB = ChemDatabase.getInstance().findCompoundByQuery(qB).map(CompoundInfo::smiles).orElse(qB);
        Set<String> present = new LinkedHashSet<>();
        present.add(sA);
        present.add(sB);
        Set<String> cats = new LinkedHashSet<>();
        if (catArg != null && !catArg.isBlank()) {
            String resolvedCat = ChemDatabase.getInstance().findCompoundByQuery(catArg).map(CompoundInfo::smiles).orElse(catArg);
            cats.add(resolvedCat);
            if (!resolvedCat.equals(catArg)) present.add(resolvedCat);
        }
        double tempK = tempC + 273.15;
        boolean hasWater = present.contains("O");
        source.sendSuccess(() -> Component.literal(String.format(
                "[ChemLab-Live] 正在实时推演: %s + %s (%.0f°C%s)...",
                sA, sB, tempC, cats.isEmpty() ? "" : (", 催化:" + String.join(",", cats))
        )).withStyle(ChatFormatting.AQUA), false);

        LiveChemistryEngine.predictDirectAsync(source.getServer(), present, cats, tempK, hasWater, true, opt -> {
            if (opt.isEmpty()) {
                source.sendFailure(Component.literal("[ChemLab-Live] 当前条件下未推演出可行的有机反应（可尝试调整温度或补充催化剂参数）"));
                return;
            }
            var r = opt.get();
            ServerLevel level = source.getLevel();
            source.sendSuccess(() -> Component.literal(String.format(
                    "[ChemLab-Live] 推演成功并已缓存入库！\n  %s\n  %s -> %s [%.0f~%.0f°C | 催化:%s | 引擎:%s]",
                    RealisticSynthesisManager.displayReactionName(level, r.name(), r.products().keySet()),
                    formatSpeciesMap(level, r.reactants()),
                    formatSpeciesMap(level, r.products()),
                    r.minTempK() - 273.15,
                    r.maxTempK() - 273.15,
                    AcidCatalysisRules.describeCatalyst(r.catalyst()),
                    r.source()
            )).withStyle(ChatFormatting.GREEN), false);
        });
        return 1;
    }

    private static Map<String, Double> parseDoubleMap(JsonObject obj) {
        Map<String, Double> map = new LinkedHashMap<>();
        if (obj == null) return map;
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            double v = e.getValue().getAsDouble();
            if (Double.isFinite(v) && v > 0.0 && !e.getKey().isBlank()) {
                map.put(e.getKey(), v);
            }
        }
        return map;
    }
}
