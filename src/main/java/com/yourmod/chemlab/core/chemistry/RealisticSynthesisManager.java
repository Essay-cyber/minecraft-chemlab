package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.CreativeReagentCatalog;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.network.SyncRealisticSynthesisPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.util.thread.EffectiveSide;
import net.minecraftforge.server.ServerLifecycleHooks;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 「真实合成（Realistic Synthesis）」核心管理器：
 * - 默认开启：凡创造模式物品栏不存在的分子，在未完成表征解锁前隐藏其结构式、SMILES、分子式、名称与物性。
 * - 解锁条件：使用纯品或杂质含量 ≤ 5%（主组分摩尔占比 ≥ 95%）的样品先后完成 600 MHz 核磁共振（NMR）与傅里叶红外光谱（FTIR）两次测谱。
 * - 混合物（杂质 > 5%）测谱不会记录任何解锁进度。
 */
public final class RealisticSynthesisManager {
    private RealisticSynthesisManager() {}

    /** 允许解锁的最大杂质摩尔分数（5%） */
    public static final double MAX_UNLOCK_IMPURITY = 0.05;
    private static final double PURITY_TOLERANCE = 1e-9;

    public enum ScanType {
        NMR("600 MHz 核磁共振 (NMR)"),
        IR("傅里叶红外光谱 (FTIR)");

        private final String displayZh;

        ScanType(String displayZh) {
            this.displayZh = displayZh;
        }

        public String displayZh() {
            return displayZh;
        }
    }

    public enum ScanStatus {
        /** 开关关闭或样品为空，不触发解锁逻辑 */
        NO_OP,
        /** 样品全部组分均已解锁（含创造栏分子） */
        ALREADY_KNOWN,
        /** 混合物（杂质 > 5%），拒绝记录进度 */
        IMPURE_MIXTURE,
        /** 杂质 ≤ 5%，但主组分已经解锁（仅含 ≤ 5% 未知痕量杂质） */
        MAJOR_ALREADY_KNOWN,
        /** 首次记录该分子的 NMR 或 FTIR 表征 */
        PROGRESS_FIRST,
        /** 重复采集同一项光谱（仍需补测另一项） */
        ALREADY_RECORDED_THIS_TYPE,
        /** 已集齐 NMR + FTIR，本次正式解锁 */
        UNLOCKED_NOW
    }

    public record PurityAnalysis(
            boolean empty,
            String primarySmiles,
            double primaryMoles,
            double totalMoles,
            double purityFraction,
            double impurityFraction,
            int speciesCount
    ) {
        public boolean qualifiesForUnlock() {
            return !empty && totalMoles > Mixture.EPSILON_MOLES
                    && impurityFraction <= MAX_UNLOCK_IMPURITY + PURITY_TOLERANCE;
        }
    }

    public record ScanOutcome(
            ScanStatus status,
            ScanType type,
            PurityAnalysis purity,
            String normalizedKey,
            boolean hasNmr,
            boolean hasIr
    ) {}

    /** 完整分子常见非规范 SMILES 别名 → 规范化 key */
    private static final Map<String, String> WHOLE_ALIASES = Map.ofEntries(
            Map.entry("CC(=O)C", "CC(C)=O"),
            Map.entry("OC=O", "O=CO"),
            Map.entry("O=C(N)N", "NC(N)=O"),
            Map.entry("OS(=O)(=O)O", "O=S(=O)(O)O"),
            Map.entry("OP(=O)(O)O", "O=P(O)(O)O"),
            Map.entry("O=Cl(=O)(=O)O", "[O-][Cl+3]([O-])([O-])O"),
            Map.entry("[Cl][Al]([Cl])[Cl]", "Cl[Al](Cl)Cl"),
            Map.entry("[Cl][Fe]([Cl])[Cl]", "Cl[Fe](Cl)Cl"),
            Map.entry("[Cl][Fe][Cl]", "Cl[Fe]Cl"),
            Map.entry("[Cl][Sn][Cl]", "Cl[Sn]Cl"),
            Map.entry("[Cl][Zn][Cl]", "Cl[Zn]Cl"),
            Map.entry("[O]=[Mn]=[O]", "O=[Mn]=O"),
            Map.entry("[O]=[Cr](=[O])=[O]", "[O]=[Cr](=[O])=[O]"),
            Map.entry("CCC(=O)C", "CCC(C)=O"),
            Map.entry("Cc1[nH]c2ccccc2c1", "Cc1cc2ccccc2[nH]1"),
            Map.entry("O=C(N=[N+]=[N-])c1ccccc1", "[N-]=[N+]=NC(=O)c1ccccc1"),
            Map.entry("O=C1CCC=C1", "O=C1C=CCC1"),
            Map.entry("O=C1CCCC=C1", "O=C1C=CCCC1"),
            Map.entry("O=C1c2ccccc2C(=O)c2ccccc12", "O=C1c2ccccc2C(=O)c2ccccc21")
    );

    /** 多离子盐片段别名 → 规范化片段 */
    private static final Map<String, String> FRAGMENT_ALIASES = Map.ofEntries(
            Map.entry("[O-][N+](=O)[O-]", "O=[N+]([O-])[O-]"),
            Map.entry("[O-]S(=O)(=O)[O-]", "O=S(=O)([O-])[O-]"),
            Map.entry("O=C(O)[O-]", "O=C([O-])O"),
            Map.entry("[O]=[Cr](=[O])([O-])[Cl]", "O=[Cr](=O)([O-])Cl"),
            Map.entry("c1cc[nH+]cc1", "[nH+]1ccccc1"),
            Map.entry("[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]", "[O]=[Cr](=[O])([O-])[O][Cr](=[O])(=[O])[O-]")
    );

    private static final Set<String> CREATIVE_NORMALIZED_KEYS;

    static {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String smi : CreativeReagentCatalog.getCreativeMoleculeSmiles()) {
            String key = normalizeKey(smi);
            if (!key.isEmpty()) {
                set.add(key);
            }
        }
        CREATIVE_NORMALIZED_KEYS = Collections.unmodifiableSet(set);
    }

    /** 统一 SMILES 规范化 key（处理已知非规范写法与离子盐片段顺序差异） */
    public static String normalizeKey(@Nullable String smiles) {
        if (smiles == null) return "";
        String s = smiles.trim();
        if (s.isEmpty()) return "";
        String whole = WHOLE_ALIASES.get(s);
        if (whole != null) {
            s = whole;
        }
        if (s.indexOf('.') >= 0) {
            String[] parts = s.split("\\.");
            List<String> normParts = new ArrayList<>(parts.length);
            for (String p : parts) {
                String pt = p.trim();
                if (pt.isEmpty()) continue;
                String mappedWhole = WHOLE_ALIASES.get(pt);
                if (mappedWhole != null) pt = mappedWhole;
                String mappedFrag = FRAGMENT_ALIASES.get(pt);
                if (mappedFrag != null) pt = mappedFrag;
                normParts.add(pt);
            }
            Collections.sort(normParts);
            return String.join(".", normParts);
        }
        String frag = FRAGMENT_ALIASES.get(s);
        return frag != null ? frag : s;
    }

    public static Set<String> getCreativeNormalizedKeys() {
        return CREATIVE_NORMALIZED_KEYS;
    }

    public static int getCreativeMoleculeCount() {
        return CREATIVE_NORMALIZED_KEYS.size();
    }

    public static boolean isCreativeMolecule(@Nullable String smiles) {
        String key = normalizeKey(smiles);
        return !key.isEmpty() && CREATIVE_NORMALIZED_KEYS.contains(key);
    }

    /** 基于规范化 key 的 FNV-1a 16 位稳定匿名短码（双端完全一致，且不泄露分子结构信息） */
    public static String shortCode(@Nullable String smiles) {
        String key = normalizeKey(smiles);
        int h = 0x811C9DC5;
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            h ^= (b & 0xFF);
            h *= 0x01000193;
        }
        int code16 = (h ^ (h >>> 16)) & 0xFFFF;
        return String.format(Locale.ROOT, "%04X", code16);
    }

    public static String unknownLabel(@Nullable String smiles) {
        return "未知化合物 #" + shortCode(smiles);
    }

    public static String unknownShortLabel(@Nullable String smiles) {
        return "未知物 #" + shortCode(smiles);
    }

    public static String unknownGasLabel(@Nullable String smiles) {
        return "未知气体 #" + shortCode(smiles);
    }

    /** 分析混合物的主组分纯度与杂质摩尔占比 */
    public static PurityAnalysis analyzePurity(@Nullable Mixture mix) {
        if (mix == null || mix.isEmpty()) {
            return new PurityAnalysis(true, "", 0.0, 0.0, 0.0, 1.0, 0);
        }
        double total = 0.0;
        double maxMol = -1.0;
        String primary = "";
        int count = 0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            double mol = e.getValue();
            if (!Double.isFinite(mol) || mol <= Mixture.EPSILON_MOLES) continue;
            total += mol;
            count++;
            if (mol > maxMol) {
                maxMol = mol;
                primary = e.getKey();
            }
        }
        if (count == 0 || total <= Mixture.EPSILON_MOLES) {
            return new PurityAnalysis(true, "", 0.0, 0.0, 0.0, 1.0, 0);
        }
        double purity = Math.max(0.0, Math.min(1.0, maxMol / total));
        double impurity = Math.max(0.0, 1.0 - purity);
        return new PurityAnalysis(false, primary, maxMol, total, purity, impurity, count);
    }

    /**
     * 纯逻辑状态容器（供 SavedData、客户端镜像及离线单元测试共享，零 Minecraft 依赖）
     */
    public static final class ProgressState {
        private boolean enabled = true;
        private final Set<String> nmrScanned = new LinkedHashSet<>();
        private final Set<String> irScanned = new LinkedHashSet<>();
        private final Set<String> unlocked = new LinkedHashSet<>();

        public synchronized boolean isEnabled() {
            return enabled;
        }

        public synchronized void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public synchronized boolean isKnownKey(String key) {
            if (key == null || key.isEmpty()) return true;
            return CREATIVE_NORMALIZED_KEYS.contains(key) || unlocked.contains(key);
        }

        public synchronized boolean isHiddenKey(String key) {
            return enabled && key != null && !key.isEmpty() && !isKnownKey(key);
        }

        public synchronized boolean hasNmrKey(String key) {
            return key != null && !key.isEmpty() && (unlocked.contains(key) || nmrScanned.contains(key));
        }

        public synchronized boolean hasIrKey(String key) {
            return key != null && !key.isEmpty() && (unlocked.contains(key) || irScanned.contains(key));
        }

        public synchronized boolean unlockKey(String key) {
            if (key == null || key.isEmpty() || CREATIVE_NORMALIZED_KEYS.contains(key)) {
                return false;
            }
            boolean added = unlocked.add(key);
            nmrScanned.remove(key);
            irScanned.remove(key);
            return added;
        }

        public synchronized void resetProgress() {
            nmrScanned.clear();
            irScanned.clear();
            unlocked.clear();
        }

        public synchronized void loadSnapshot(boolean enabled, Set<String> nmr, Set<String> ir, Set<String> unlockedSet) {
            this.enabled = enabled;
            this.nmrScanned.clear();
            this.irScanned.clear();
            this.unlocked.clear();
            if (unlockedSet != null) {
                for (String s : unlockedSet) {
                    String k = normalizeKey(s);
                    if (!k.isEmpty() && !CREATIVE_NORMALIZED_KEYS.contains(k)) this.unlocked.add(k);
                }
            }
            if (nmr != null) {
                for (String s : nmr) {
                    String k = normalizeKey(s);
                    if (!k.isEmpty() && !CREATIVE_NORMALIZED_KEYS.contains(k) && !this.unlocked.contains(k)) {
                        this.nmrScanned.add(k);
                    }
                }
            }
            if (ir != null) {
                for (String s : ir) {
                    String k = normalizeKey(s);
                    if (!k.isEmpty() && !CREATIVE_NORMALIZED_KEYS.contains(k) && !this.unlocked.contains(k)) {
                        this.irScanned.add(k);
                    }
                }
            }
        }

        public synchronized Set<String> getNmrScannedCopy() {
            return new LinkedHashSet<>(nmrScanned);
        }

        public synchronized Set<String> getIrScannedCopy() {
            return new LinkedHashSet<>(irScanned);
        }

        public synchronized Set<String> getUnlockedCopy() {
            return new LinkedHashSet<>(unlocked);
        }

        public synchronized int getUnlockedCount() {
            return unlocked.size();
        }

        public synchronized int getPartialCount() {
            Set<String> all = new LinkedHashSet<>(nmrScanned);
            all.addAll(irScanned);
            all.removeAll(unlocked);
            return all.size();
        }

        /** 执行一次 NMR 或 FTIR 测谱判定与进度更新 */
        public synchronized ScanOutcome applyScan(@Nullable Mixture sample, ScanType type) {
            PurityAnalysis purity = analyzePurity(sample);
            if (!enabled || purity.empty()) {
                return new ScanOutcome(ScanStatus.NO_OP, type, purity, "", false, false);
            }
            boolean anyUnknown = false;
            for (Map.Entry<String, Double> e : sample.getMolesView().entrySet()) {
                if (e.getValue() <= Mixture.EPSILON_MOLES) continue;
                if (!isKnownKey(normalizeKey(e.getKey()))) {
                    anyUnknown = true;
                    break;
                }
            }
            String primaryKey = normalizeKey(purity.primarySmiles());
            if (!anyUnknown) {
                return new ScanOutcome(ScanStatus.ALREADY_KNOWN, type, purity, primaryKey, true, true);
            }
            if (!purity.qualifiesForUnlock()) {
                return new ScanOutcome(ScanStatus.IMPURE_MIXTURE, type, purity, primaryKey,
                        hasNmrKey(primaryKey), hasIrKey(primaryKey));
            }
            if (isKnownKey(primaryKey)) {
                return new ScanOutcome(ScanStatus.MAJOR_ALREADY_KNOWN, type, purity, primaryKey, true, true);
            }

            boolean added;
            if (type == ScanType.NMR) {
                added = nmrScanned.add(primaryKey);
            } else {
                added = irScanned.add(primaryKey);
            }
            boolean hasNmr = nmrScanned.contains(primaryKey);
            boolean hasIr = irScanned.contains(primaryKey);
            if (hasNmr && hasIr) {
                unlocked.add(primaryKey);
                nmrScanned.remove(primaryKey);
                irScanned.remove(primaryKey);
                return new ScanOutcome(ScanStatus.UNLOCKED_NOW, type, purity, primaryKey, true, true);
            }
            return new ScanOutcome(
                    added ? ScanStatus.PROGRESS_FIRST : ScanStatus.ALREADY_RECORDED_THIS_TYPE,
                    type, purity, primaryKey, hasNmr, hasIr
            );
        }
    }

    // ==================== 客户端镜像快照 ====================

    private static final ProgressState clientState = new ProgressState();
    private static volatile int clientRevision = 0;

    public static void applyClientSync(boolean enabled, List<String> nmr, List<String> ir, List<String> unlocked) {
        clientState.loadSnapshot(
                enabled,
                nmr != null ? new LinkedHashSet<>(nmr) : Set.of(),
                ir != null ? new LinkedHashSet<>(ir) : Set.of(),
                unlocked != null ? new LinkedHashSet<>(unlocked) : Set.of()
        );
        clientRevision++;
    }

    public static void resetClientState() {
        clientState.loadSnapshot(true, Set.of(), Set.of(), Set.of());
        clientRevision++;
    }

    public static int getClientRevision() {
        return clientRevision;
    }

    /** 根据 Level 或当前线程环境获取对应的进度状态 */
    public static ProgressState resolveState(@Nullable Level level) {
        if (level instanceof ServerLevel sl) {
            return RealisticSynthesisSavedData.get(sl).getState();
        }
        if (level == null) {
            try {
                if (EffectiveSide.get().isServer()) {
                    MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
                    if (server != null) {
                        return RealisticSynthesisSavedData.get(server).getState();
                    }
                }
            } catch (Throwable ignored) {
                // 离线单元测试无 Forge/Server 运行时时回退至 clientState
            }
        }
        return clientState;
    }

    public static ProgressState getClientStateForTests() {
        return clientState;
    }

    // ==================== 对外状态查询 ====================

    public static boolean isEnabled(@Nullable Level level) {
        return resolveState(level).isEnabled();
    }

    public static boolean isEnabled() {
        return isEnabled(null);
    }

    public static boolean isHidden(@Nullable Level level, @Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return false;
        return resolveState(level).isHiddenKey(normalizeKey(smiles));
    }

    public static boolean isHidden(@Nullable String smiles) {
        return isHidden(null, smiles);
    }

    public static boolean hasNmr(@Nullable Level level, @Nullable String smiles) {
        return resolveState(level).hasNmrKey(normalizeKey(smiles));
    }

    public static boolean hasIr(@Nullable Level level, @Nullable String smiles) {
        return resolveState(level).hasIrKey(normalizeKey(smiles));
    }

    public static boolean hasHiddenSpecies(@Nullable Level level, @Nullable Mixture mix) {
        if (mix == null || mix.isEmpty()) return false;
        ProgressState st = resolveState(level);
        if (!st.isEnabled()) return false;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            if (e.getValue() <= Mixture.EPSILON_MOLES) continue;
            if (st.isHiddenKey(normalizeKey(e.getKey()))) return true;
        }
        return false;
    }

    public static boolean hasHiddenProduct(@Nullable Level level, @Nullable ReactionRecord rxn) {
        return rxn != null && hasHiddenProductKeySet(level, rxn.products().keySet());
    }

    public static boolean hasHiddenProductKeySet(@Nullable Level level, @Nullable Iterable<String> productSmiles) {
        if (productSmiles == null) return false;
        ProgressState st = resolveState(level);
        if (!st.isEnabled()) return false;
        for (String p : productSmiles) {
            if (st.isHiddenKey(normalizeKey(p))) return true;
        }
        return false;
    }

    // ==================== 统一展示与遮蔽辅助 ====================

    public static String displayName(@Nullable Level level, @Nullable String smiles, @Nullable String trueName) {
        if (isHidden(level, smiles)) return unknownLabel(smiles);
        return (trueName != null && !trueName.isBlank()) ? trueName : (smiles == null ? "" : smiles);
    }

    public static String displayShortName(@Nullable Level level, @Nullable String smiles, @Nullable String trueName) {
        if (isHidden(level, smiles)) return unknownShortLabel(smiles);
        return (trueName != null && !trueName.isBlank()) ? trueName : (smiles == null ? "" : smiles);
    }

    public static String displayGasName(@Nullable Level level, @Nullable String smiles, @Nullable String trueName) {
        if (isHidden(level, smiles)) return unknownGasLabel(smiles);
        return (trueName != null && !trueName.isBlank()) ? trueName : (smiles == null ? "" : smiles);
    }

    public static String displayReactionName(@Nullable Level level, @Nullable ReactionRecord rxn) {
        if (rxn == null) return "";
        return displayReactionName(level, rxn.name(), rxn.products().keySet());
    }

    public static String displayReactionName(@Nullable Level level, @Nullable String rawName,
                                             @Nullable Iterable<String> productSmiles) {
        if (hasHiddenProductKeySet(level, productSmiles)) {
            return "未知合成反应（生成未表征产物）";
        }
        return rawName == null ? "" : rawName;
    }

    public static String formatScanProgress(@Nullable Level level, @Nullable String smiles) {
        boolean n = hasNmr(level, smiles);
        boolean i = hasIr(level, smiles);
        return String.format(Locale.ROOT, "NMR: %s | FTIR: %s", n ? "✔" : "○", i ? "✔" : "○");
    }

    public static String formatScanProgressCompact(@Nullable Level level, @Nullable String smiles) {
        boolean n = hasNmr(level, smiles);
        boolean i = hasIr(level, smiles);
        return String.format(Locale.ROOT, "NMR%s FTIR%s", n ? "✔" : "○", i ? "✔" : "○");
    }

    /** 未解锁分子在各类容器/仪器界面悬停时统一显示的 Tooltip 行（严禁包含任何名称/分子式/SMILES/物性） */
    public static List<Component> buildLockedTooltipLines(@Nullable Level level, String smiles, double moles) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.literal(unknownLabel(smiles)).withStyle(ChatFormatting.GOLD));
        tips.add(Component.literal(String.format(Locale.ROOT, "物质的量: %.4f mol", moles)).withStyle(ChatFormatting.AQUA));
        tips.add(Component.literal("结构式、名称与物性已锁定").withStyle(ChatFormatting.RED));
        tips.add(Component.literal("需纯品或杂质 ≤ 5% 测 NMR + FTIR 解锁").withStyle(ChatFormatting.GRAY));
        tips.add(Component.literal("进度: " + formatScanProgress(level, smiles)).withStyle(ChatFormatting.YELLOW));
        return tips;
    }

    /** 为 NMR / FTIR 光谱界面底部/状态条生成简洁的真实合成提示 */
    public static String buildSpectraStatusLine(@Nullable Level level, @Nullable Mixture sample) {
        ProgressState st = resolveState(level);
        if (!st.isEnabled()) return "";
        PurityAnalysis p = analyzePurity(sample);
        if (p.empty()) return "";
        boolean anyUnknown = false;
        for (Map.Entry<String, Double> e : sample.getMolesView().entrySet()) {
            if (e.getValue() <= Mixture.EPSILON_MOLES) continue;
            if (st.isHiddenKey(normalizeKey(e.getKey()))) {
                anyUnknown = true;
                break;
            }
        }
        if (!anyUnknown) {
            return "真实合成: 全部组分已识别";
        }
        if (!p.qualifiesForUnlock()) {
            return String.format(Locale.ROOT, "真实合成: 杂质 %.1f%% > 5%%，混合物无法解锁", p.impurityFraction() * 100.0);
        }
        if (!st.isHiddenKey(normalizeKey(p.primarySmiles()))) {
            return String.format(Locale.ROOT, "真实合成: 主组分已解锁（含 %.1f%% 未知痕量杂质）", p.impurityFraction() * 100.0);
        }
        return String.format(Locale.ROOT, "真实合成: 纯度 %.1f%% · %s · %s",
                p.purityFraction() * 100.0,
                unknownShortLabel(p.primarySmiles()),
                formatScanProgressCompact(level, p.primarySmiles()));
    }

    // ==================== 服务端测谱入口与同步 ====================

    public static void syncToPlayer(ServerPlayer player) {
        RealisticSynthesisSavedData.syncToPlayer(player);
    }

    public static void syncToAll(MinecraftServer server) {
        RealisticSynthesisSavedData.syncToAll(server);
    }

    public static SyncRealisticSynthesisPacket buildPacket(ProgressState state) {
        return new SyncRealisticSynthesisPacket(
                state.isEnabled(),
                new ArrayList<>(state.getNmrScannedCopy()),
                new ArrayList<>(state.getIrScannedCopy()),
                new ArrayList<>(state.getUnlockedCopy())
        );
    }

    public static ScanOutcome handleSpectralScan(ServerLevel level, @Nullable ServerPlayer player,
                                                 Mixture sample, ScanType type) {
        RealisticSynthesisSavedData data = RealisticSynthesisSavedData.get(level);
        ScanOutcome outcome = data.getState().applyScan(sample, type);

        if (outcome.status() == ScanStatus.PROGRESS_FIRST || outcome.status() == ScanStatus.UNLOCKED_NOW) {
            data.setDirty();
            syncToAll(level.getServer());
        }

        if (player == null) return outcome;

        String typeName = type.displayZh();
        switch (outcome.status()) {
            case IMPURE_MIXTURE -> player.displayClientMessage(Component.literal(String.format(
                    Locale.ROOT,
                    "[真实合成] %s 采样完成，但当前为混合物（主组分 %.1f%%，杂质 %.1f%% > 5%%），无法解锁！请先纯化至杂质 ≤ 5%%",
                    typeName,
                    outcome.purity().purityFraction() * 100.0,
                    outcome.purity().impurityFraction() * 100.0
            )).withStyle(ChatFormatting.YELLOW), false);
            case MAJOR_ALREADY_KNOWN -> player.displayClientMessage(Component.literal(String.format(
                    Locale.ROOT,
                    "[真实合成] %s 采样完成，但主组分已解锁，其中 %.1f%% 未知杂质含量过低无法单独表征解锁",
                    typeName,
                    outcome.purity().impurityFraction() * 100.0
            )).withStyle(ChatFormatting.GRAY), true);
            case PROGRESS_FIRST -> {
                String missing = (type == ScanType.NMR) ? "FTIR 红外光谱" : "600 MHz 核磁共振 (NMR)";
                player.displayClientMessage(Component.literal(String.format(
                        Locale.ROOT,
                        "[真实合成] 已记录 %s 的 %s 图谱（纯度 %.1f%%），请继续测定 %s 以解锁！",
                        unknownLabel(outcome.normalizedKey()),
                        typeName,
                        outcome.purity().purityFraction() * 100.0,
                        missing
                )).withStyle(ChatFormatting.AQUA), false);
            }
            case ALREADY_RECORDED_THIS_TYPE -> {
                String missing = outcome.hasNmr() ? "FTIR 红外光谱" : "600 MHz 核磁共振 (NMR)";
                player.displayClientMessage(Component.literal(String.format(
                        Locale.ROOT,
                        "[真实合成] %s 已完成过 %s，尚缺 %s 才能解锁",
                        unknownLabel(outcome.normalizedKey()),
                        typeName,
                        missing
                )).withStyle(ChatFormatting.GOLD), true);
            }
            case UNLOCKED_NOW -> {
                var infoOpt = ChemDatabase.getInstance().getCompound(outcome.purity().primarySmiles());
                if (infoOpt.isEmpty()) {
                    infoOpt = ChemDatabase.getInstance().getCompound(outcome.normalizedKey());
                }
                String name = infoOpt.map(c -> c.nameZh() + " (" + c.formula() + ")")
                        .orElse(outcome.normalizedKey());
                level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.7f, 1.25f);
                player.displayClientMessage(Component.literal(String.format(
                        Locale.ROOT,
                        "[真实合成] ★ 已集齐 NMR + FTIR 双谱！成功解锁新分子：%s（结构式与物性现已全部开放）",
                        name
                )).withStyle(ChatFormatting.GREEN), false);
            }
            default -> {}
        }
        return outcome;
    }

    /** 便于构建指令或排查输出的简短列表分隔 */
    public static List<String> joinClean(String... items) {
        return Arrays.stream(items).filter(s -> s != null && !s.isBlank()).toList();
    }
}
