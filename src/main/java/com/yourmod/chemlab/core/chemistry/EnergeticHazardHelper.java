package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.block.LargeFumeHoodPartBlock;
import com.yourmod.chemlab.block.entity.LargeFumeHoodBlockEntity;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;

/**
 * 实验室高能/热敏/撞击敏感化合物安全引擎：
 * 覆盖重氮盐（如氯化重氮苯）、重氮烷/重氮酯（如重氮甲烷、重氮乙酸乙酯）、
 * 叠氮化物（如叠氮化钠、叠氮苯、有机叠氮）及高能过氧化物。
 * - 自动识别内置库与 RDKit 实时推演生成的任意重氮/叠氮结构
 * - 模拟现实中的低温冰浴稳定、温暖缓慢放氮分解、高温/蒸干/密闭热失控爆炸、以及撞击/研钵研磨引爆
 */
public final class EnergeticHazardHelper {
    private EnergeticHazardHelper() {}

    /** 常见可钝化稀释含能物的惰性液体溶剂 */
    private static final Set<String> DILUENT_SOLVENTS = Set.of(
            "O", "CCO", "CO", "CC(=O)C", "CC(C)=O", "CCOCC", "C1CCOC1", "ClCCl",
            "Cc1ccccc1", "c1ccccc1", "CCCCCC", "CCCCC", "C1CCCCC1", "CCOC(C)=O", "CC#N", "CN(C)C=O", "CS(C)=O"
    );

    /** 易燃烷烃与醚类有机溶剂（自燃有机锂遇空气/水放热时易引燃） */
    private static final Set<String> FLAMMABLE_ETHER_ALKANE_SOLVENTS = Set.of(
            "CCCCC", "CCCCCC", "C1CCCCC1", "CCOCC", "C1CCOC1", "Cc1ccccc1", "c1ccccc1"
    );

    /** 温和醇类低温淬灭剂（-78~-20°C 敞口下可安全平稳淬灭有机锂与强碱） */
    private static final Set<String> ALCOHOL_QUENCHERS = Set.of(
            "CO", "CCO", "CCCO", "CC(C)O", "CCCCO", "CC(C)(C)O"
    );

    /** 剧烈水/强酸质子淬灭剂（与有机锂接触瞬间剧烈放热喷火） */
    private static final Set<String> VIOLENT_PROTIC_QUENCHERS = Set.of(
            "O", "Cl", "Br", "I", "O=S(=O)(O)O", "CC(=O)O", "O=CO", "O=S(=O)(O)C(F)(F)F"
    );

    /** 极度自燃有机锂（遇空气喷火、且遇质子溶剂剧烈放热）：t-BuLi、s-BuLi */
    public static final Set<String> PYROPHORIC_ORGANOLITHIUMS = Set.of(
            "[Li][C](C)(C)C",
            "[Li][CH](C)CC"
    );

    /** 极度自燃低级三烷基膦（见空气中 O2 立即喷火，但对无氧醇/水不发生质子爆炸）：PMe3、PEt3 */
    public static final Set<String> PYROPHORIC_PHOSPHINES = Set.of(
            "CP(C)C",
            "CCP(CC)CC"
    );

    /** 高度空气/水敏感有机锂、强氨基碱与离子型氢化物 */
    public static final Set<String> AIR_SENSITIVE_STRONG_BASES = Set.of(
            "[Li][C](C)(C)C",
            "[Li][CH](C)CC",
            "[Li][CH2]CCC",
            "[Li][CH3]",
            "[Li][c]1ccccc1",
            "CC(C)[N-]C(C)C.[Li+]",
            "C[Si](C)(C)[N-][Si](C)(C)C.[Li+]",
            "C[Si](C)(C)[N-][Si](C)(C)C.[Na+]",
            "C[Si](C)(C)[N-][Si](C)(C)C.[K+]",
            "[Li][C]#Cc1ccccc1",
            "[Li][c]1ccc(OC)cc1",
            "[Li][c]1ccco1",
            "[Li][CH2]c1ccccc1"
    );

    public static boolean isPyrophoricOrganolithium(@Nullable String smiles) {
        return smiles != null && (PYROPHORIC_ORGANOLITHIUMS.contains(smiles) || PYROPHORIC_PHOSPHINES.contains(smiles));
    }

    public static boolean isPyrophoricLithiumOnly(@Nullable String smiles) {
        return smiles != null && PYROPHORIC_ORGANOLITHIUMS.contains(smiles);
    }

    public static boolean isPyrophoricPhosphine(@Nullable String smiles) {
        return smiles != null && PYROPHORIC_PHOSPHINES.contains(smiles);
    }

    public static boolean isAirSensitiveOrganolithium(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return false;
        if (AIR_SENSITIVE_STRONG_BASES.contains(smiles)) return true;
        // 兼容 RDKit 实时推演生成的任意 ArLi / RLi 有机锂物种
        return smiles.contains("[Li][C") || smiles.contains("[Li][c") || smiles.contains("C[Li]") || smiles.contains("c[Li]");
    }

    public static boolean hasAnyAirSensitiveStrongBase(@Nullable Mixture mix) {
        if (mix == null || mix.isEmpty()) return false;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            if (e.getValue() > Mixture.EPSILON_MOLES
                    && (isAirSensitiveOrganolithium(e.getKey()) || isPyrophoricPhosphine(e.getKey()))) {
                return true;
            }
        }
        return false;
    }

    public enum HazardKind {
        NONE("", 0),
        DIAZONIUM("重氮盐", 3),
        DIAZO("重氮化合物", 3),
        AZIDE("叠氮化物", 3),
        NITRATE_ESTER("高能硝酸酯", 3),
        CHLORINE_OXIDE("高能高氯酸酐", 3),
        PYROPHORIC("极度自燃强碱", 3),
        WATER_REACTIVE("遇湿易燃物", 3),
        ORGANIC_PEROXIDE("高能过氧化物", 2);

        private final String labelZh;
        private final int severity;

        HazardKind(String labelZh, int severity) {
            this.labelZh = labelZh;
            this.severity = severity;
        }

        public String getLabelZh() { return labelZh; }
        public int getSeverity() { return severity; }
        public boolean isExplosive() { return this != NONE; }
    }

    public record HazardReport(
            HazardKind kind,
            String smiles,
            String displayNameZh,
            double energeticMoles,
            boolean isDryOrConcentrated,
            boolean isHighConcentration,
            double slowDecompTempK,
            double thermalExplodeTempK,
            boolean shockSensitive
    ) {
        public static final HazardReport SAFE = new HazardReport(
                HazardKind.NONE, "", "", 0.0, false, false, 9999.0, 9999.0, false
        );

        /** 是否达到足以引发爆炸与警报的危险当量（>0.015 mol） */
        public boolean isHazardous() {
            return kind != HazardKind.NONE && energeticMoles > 0.015;
        }

        /** 是否存在可继续热分解的含能组分（含微量残留，避免永远卡在 0.01 mol） */
        public boolean hasDecomposableSpecies() {
            return kind != HazardKind.NONE && energeticMoles > 0.001;
        }

        public double safeMaxTempC() {
            return switch (kind) {
                case DIAZONIUM -> 5.0;
                case DIAZO -> 15.0;
                case AZIDE -> 45.0;
                case NITRATE_ESTER -> 60.0;
                case CHLORINE_OXIDE -> 45.0;
                case PYROPHORIC -> -40.0;
                case WATER_REACTIVE -> 10.0;
                case ORGANIC_PEROXIDE -> 60.0;
                case NONE -> 999.0;
            };
        }

        public String shortWarningZh() {
            return switch (kind) {
                case DIAZONIUM -> isDryOrConcentrated
                        ? "⚠ 干态重氮盐极易自爆! 禁室温放置/升温/撞击!"
                        : "⚠ 易爆重氮盐: 需 ≤5°C 冰浴, 禁高温/蒸干/密闭/撞击!";
                case DIAZO -> "⚠ 易爆重氮物: 禁高温/磨口摩擦/撞击!";
                case AZIDE -> "⚠ 易爆叠氮化物: 禁高温/蒸干/研磨/撞击!";
                case NITRATE_ESTER -> "⚠ 含能硝酸酯: 需低温操作, 严禁高温(>120°C)、密闭蓄压或干态研钵撞击!";
                case CHLORINE_OXIDE -> "⚠ 易爆七氧化二氯 (Cl2O7): 需低温减压蒸馏，严禁高温(>70°C)、密闭蓄压或撞击研磨!";
                case PYROPHORIC -> "🔥 极度自燃(Pyrophoric): 见空气即喷火! 需手套箱或 Ar/N2 + 翻口塞 + 丙酮-干冰浴(-78°C)!";
                case WATER_REACTIVE -> "⚠ 空气/水敏感强碱: 严禁直接遇水或敞口久置，需无水无氧低温操作!";
                case ORGANIC_PEROXIDE -> "⚠ 过氧化物: 禁高温蒸干!";
                case NONE -> "";
            };
        }
    }

    /** 温暖热分解单步执行结果 */
    public record DecompStepResult(double decomposedMoles, double selfHeatK, double pressureRisePa, boolean formedProducts) {
        public static final DecompStepResult NONE = new DecompStepResult(0.0, 0.0, 0.0, false);
    }

    /** 基于 SMILES 官能团特征识别单分子的含能爆炸类别（对未知 RDKit 产物同样生效） */
    public static HazardKind classifySmiles(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return HazardKind.NONE;
        // 排除惰性/非爆炸笑气 N2O ([N-]=[N+]=O 或 O=[N+]=[N-])
        if ("[N-]=[N+]=O".equals(smiles) || "O=[N+]=[N-]".equals(smiles)) {
            return HazardKind.NONE;
        }
        // 1. 叠氮化物：含连续三个氮的叠氮基团 N3- / -N3
        if (smiles.contains("[N-]=[N+]=[N-]")
                || smiles.contains("[N-]=[N+]=N")
                || smiles.contains("N=[N+]=[N-]")
                || smiles.contains("N=[N+]([N-])")
                || smiles.contains("[N-][N+]#N")
                || smiles.contains("N#[N+][N-]")) {
            return HazardKind.AZIDE;
        }
        // 2. 重氮盐：R-[N+]#N / N#[N+]R
        if (smiles.contains("N#[N+]") || smiles.contains("[N+]#N")) {
            return HazardKind.DIAZONIUM;
        }
        // 3. 重氮烷 / 重氮酯：R2C=[N+]=[N-] / [N-]=[N+]=CR2
        if (smiles.contains("=[N+]=[N-]") || smiles.contains("[N-]=[N+]=")) {
            return HazardKind.DIAZO;
        }
        // 3b. 七氧化二氯 (高氯酸酐 Cl2O7)：高能热敏与撞击敏感爆炸物
        if ("[O-][Cl+3]([O-])([O-])O[Cl+3]([O-])([O-])[O-]".equals(smiles)
                || "O=Cl(=O)(=O)OCl(=O)(=O)=O".equals(smiles)) {
            return HazardKind.CHLORINE_OXIDE;
        }
        // 3c. 多硝酸酯（含 >=2 个 -O-NO2 硝酸酯基，如 PETN / GTN / EGDN）与硝酸甲酯：热敏/干态撞击敏感含能物
        if (!smiles.contains(".") && (smiles.contains("C") || smiles.contains("c"))) {
            int nitrateGroups = countSubstr(smiles, "O[N+](=O)[O-]")
                    + countSubstr(smiles, "O=[N+]([O-])OC")
                    + countSubstr(smiles, "O=[N+]([O-])Oc");
            if (nitrateGroups >= 2 || "CO[N+](=O)[O-]".equals(smiles)) {
                return HazardKind.NITRATE_ESTER;
            }
        }
        // 4. 极度自燃有机锂 (t-BuLi / s-BuLi) 与高度空气/水敏感有机锂强碱
        if (isPyrophoricOrganolithium(smiles)) {
            return HazardKind.PYROPHORIC;
        }
        if (isAirSensitiveOrganolithium(smiles)) {
            return HazardKind.WATER_REACTIVE;
        }
        // 5. 有机过氧化物（排除普通双氧水 OO 在此低优先级，含碳过氧键）
        if (smiles.contains("OO") && (smiles.contains("C") || smiles.contains("c"))) {
            return HazardKind.ORGANIC_PEROXIDE;
        }
        return HazardKind.NONE;
    }

    /** 检查混合物是否存在含能爆炸风险，并综合溶剂稀释与密闭度计算失控温度 */
    public static HazardReport analyze(@Nullable Mixture mix, boolean sealed) {
        if (mix == null || mix.isEmpty()) return HazardReport.SAFE;

        HazardKind worstKind = HazardKind.NONE;
        String worstSmiles = "";
        double energeticMoles = 0.0;
        double solventMoles = 0.0;
        double totalMoles = mix.getTotalMoles();

        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            HazardKind k = classifySmiles(smi);
            if (k != HazardKind.NONE) {
                energeticMoles += mol;
                if (k.getSeverity() > worstKind.getSeverity()
                        || (k.getSeverity() == worstKind.getSeverity() && mol > 0.05 && worstSmiles.isEmpty())) {
                    worstKind = k;
                    worstSmiles = smi;
                }
            } else if (DILUENT_SOLVENTS.contains(smi)) {
                solventMoles += mol;
            }
        }

        if (worstKind == HazardKind.NONE || energeticMoles <= 0.001) {
            return HazardReport.SAFE;
        }

        // 1. 干燥/结晶湿饼态：惰性溶剂极少（<0.12 mol 且占总摩尔 <22%），或含能物摩尔数远超溶剂（无足够液相缓冲）
        boolean isDry = ((solventMoles < 0.12) && (solventMoles / Math.max(0.01, totalMoles) < 0.22))
                || (energeticMoles >= 0.05 && solventMoles <= energeticMoles * 0.45);
        // 2. 高浓度溶液态：虽未完全干燥，但重氮盐等含能物总量大且稀释倍数低于正常重氮化水比（<1.2×，易自放热失控）
        boolean isHighConc = !isDry && energeticMoles >= 0.35 && solventMoles < energeticMoles * 1.2;

        double slowDecompK;
        double explodeK;
        boolean shockSensitive;
        switch (worstKind) {
            case DIAZONIUM -> {
                slowDecompK = 283.15; // 10°C 开始明显放氮水解/热分解（0~5°C 冰浴安全）
                if (isDry) {
                    explodeK = 299.15; // 干态/湿饼 26°C：离开冰浴到室温很快自放热失控自爆
                } else if (sealed) {
                    explodeK = 303.15; // 密闭 30°C：放氮憋压 + 自放热爆裂
                } else if (isHighConc) {
                    explodeK = 311.15; // 高浓度溶液 38°C：敞口不冷却也会自放热爬升至失控
                } else {
                    explodeK = 338.15; // 敞口稀水溶液 65°C：允许 20~55°C 做 Sandmeyer 与 50~62°C 水解制酚，过热则爆燃
                }
                shockSensitive = true;
            }
            case DIAZO -> {
                slowDecompK = 290.15; // 17°C
                explodeK = isDry ? 303.15 : (sealed ? 308.15 : 325.15); // 干态 30°C；密闭 35°C；溶液 52°C
                shockSensitive = true;
            }
            case AZIDE -> {
                slowDecompK = 328.15; // 55°C
                explodeK = (isDry || sealed) ? 338.15 : 363.15; // 干态/密闭 65°C；溶液 90°C
                shockSensitive = true;
            }
            case NITRATE_ESTER -> {
                slowDecompK = 393.15; // 120°C 开始缓慢热分解放氮氧化物（常规合成与丙酮重结晶安全）
                explodeK = (isDry || sealed) ? 433.15 : 463.15; // 干态/密闭 160°C；溶液 190°C 发生热失控
                shockSensitive = isDry; // 仅干态结晶/油滴忌剧烈研钵撞击，湿态抽滤与溶液安全
            }
            case CHLORINE_OXIDE -> {
                slowDecompK = 328.15; // 55°C 开始缓慢热分解（允许低温减压蒸馏 <50°C）
                explodeK = sealed ? 333.15 : 348.15; // 密闭 60°C 或常压逼近沸点 75°C 剧烈爆炸
                shockSensitive = true;
            }
            case ORGANIC_PEROXIDE -> {
                slowDecompK = 353.15; // 80°C
                explodeK = isDry ? 383.15 : 443.15; // 仅高温蒸干 110°C 时引爆
                shockSensitive = isDry;
            }
            case PYROPHORIC, WATER_REACTIVE -> {
                // 自燃与空气/水敏感有机锂由专门的 handlePyrophoricAndAirSensitiveHazard 处理，不走重氮盐热分解通道
                slowDecompK = 9999.0;
                explodeK = 9999.0;
                shockSensitive = false;
            }
            default -> {
                return HazardReport.SAFE;
            }
        }

        String nameZh = ChemDatabase.getInstance().getCompound(worstSmiles)
                .map(CompoundInfo::nameZh)
                .orElse(worstKind.getLabelZh());

        return new HazardReport(worstKind, worstSmiles, nameZh, energeticMoles, isDry, isHighConc,
                slowDecompK, explodeK, shockSensitive);
    }

    /**
     * 将芳基重氮盐 SMILES 准确转化为对应的取代酚 SMILES（完整保留邻/间/对取代基与稠环骨架）。
     * 若无法可靠解析则返回 null（严禁回退硬编码生成无取代苯酚 Oc1ccccc1）。
     */
    @Nullable
    public static String hydrolyzeDiazoniumToPhenolSmiles(@Nullable String smi) {
        if (smi == null || smi.isBlank()) return null;
        if ("N#[N+]c1ccccc1.[Cl-]".equals(smi) || "c1ccc([N+]#N)cc1.[Cl-]".equals(smi)
                || "N#[N+]c1ccccc1".equals(smi) || "c1ccc([N+]#N)cc1".equals(smi)) {
            return "Oc1ccccc1";
        }
        if ("N#[N+]c1ccccc1O.[Cl-]".equals(smi) || "Oc1ccccc1[N+]#N.[Cl-]".equals(smi)
                || "N#[N+]c1ccccc1O".equals(smi) || "Oc1ccccc1[N+]#N".equals(smi)) {
            return "Oc1ccccc1O";
        }
        if ("N#[N+]c1ccc(O)cc1.[Cl-]".equals(smi) || "Oc1ccc([N+]#N)cc1.[Cl-]".equals(smi)) {
            return "Oc1ccc(O)cc1";
        }
        if ("N#[N+]c1cccc(O)c1.[Cl-]".equals(smi) || "Oc1cccc([N+]#N)c1.[Cl-]".equals(smi)) {
            return "Oc1cccc(O)c1";
        }
        com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph g =
                com.yourmod.chemlab.core.live.PureJavaSmilesLayout.parseSmiles(smi);
        if (g == null || g.atoms.isEmpty()) return null;

        int nInternal = -1;
        int nTerminal = -1;
        for (com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond b : g.bonds) {
            if (b.order != 3) continue;
            var a1 = g.atoms.get(b.a);
            var a2 = g.atoms.get(b.b);
            if (!"N".equals(a1.symbol) || !"N".equals(a2.symbol)) continue;
            boolean a1Ar = false, a2Ar = false;
            for (int nb : g.neighborsOf(a1.id)) {
                if (nb != a2.id && "C".equals(g.atoms.get(nb).symbol) && g.atoms.get(nb).aromatic) a1Ar = true;
            }
            for (int nb : g.neighborsOf(a2.id)) {
                if (nb != a1.id && "C".equals(g.atoms.get(nb).symbol) && g.atoms.get(nb).aromatic) a2Ar = true;
            }
            if (a1Ar && !a2Ar) {
                nInternal = a1.id;
                nTerminal = a2.id;
                break;
            } else if (a2Ar && !a1Ar) {
                nInternal = a2.id;
                nTerminal = a1.id;
                break;
            }
        }
        if (nInternal < 0 || nTerminal < 0) return null;

        // 提取含重氮基的有机连通分量（自动剔除 [Cl-] / [Br-] / BF4- 等游离抗衡阴离子）
        java.util.Set<Integer> keep = new java.util.LinkedHashSet<>();
        java.util.Deque<Integer> q = new java.util.ArrayDeque<>();
        q.add(nInternal);
        keep.add(nInternal);
        while (!q.isEmpty()) {
            int u = q.poll();
            for (int nb : g.neighborsOf(u)) {
                if (nb == nTerminal) continue;
                if (keep.add(nb)) q.add(nb);
            }
        }

        com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph out =
                new com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph();
        java.util.Map<Integer, Integer> remap = new java.util.HashMap<>();
        for (int oldId : keep) {
            var oldA = g.atoms.get(oldId);
            int newId = out.atoms.size();
            remap.put(oldId, newId);
            if (oldId == nInternal) {
                out.atoms.add(new com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Atom(
                        newId, "O", false, 0, -1, false));
            } else {
                out.atoms.add(oldA.copy(newId));
            }
        }
        for (com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond b : g.bonds) {
            Integer na = remap.get(b.a);
            Integer nb = remap.get(b.b);
            if (na != null && nb != null) {
                out.bonds.add(new com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond(na, nb, b.order));
            }
        }
        String res = com.yourmod.chemlab.core.live.PureJavaSmilesLayout.toSmiles(out);
        return (res == null || res.isBlank()) ? null : res;
    }

    /**
     * 执行单秒（1 s）的温和热分解：
     * - 重氮盐在水存在时发生真实水解：ArN2+Cl- + H2O -> ArOH (保留全部取代基的对应酚) + HCl (盐酸) + N2↑
     * - 无水部分发生热裂解放氮（无取代氯化重氮苯部分生成副产物氯苯 Clc1ccccc1）
     * - 根据稀释度与密闭状态产生真实的分解自放热（稀水溶液微热可控；高浓度/干态/密闭会持续推高温压直至热失控）
     */
    public static DecompStepResult applySlowDecomposition(Mixture mix, HazardReport report, boolean sealed) {
        if (mix == null || report == null || !report.hasDecomposableSpecies()) {
            return DecompStepResult.NONE;
        }
        double tempK = mix.getTemperatureK();
        if (tempK < report.slowDecompTempK()) {
            return DecompStepResult.NONE;
        }
        String smi = report.smiles();
        double avail = mix.getMoles(smi);
        if (avail <= Mixture.EPSILON_MOLES) {
            return DecompStepResult.NONE;
        }

        double deltaT = Math.max(0.0, tempK - report.slowDecompTempK());
        // 拟真速率：随温升加速，且按剩余摩尔一阶衰减（25°C 下 0.5 mol 氯化重氮苯约 50~70 秒渐进水解）
        double kPerSec = switch (report.kind()) {
            case DIAZONIUM -> 0.0035 + 0.00055 * deltaT + 0.000035 * deltaT * deltaT;
            case DIAZO -> 0.0030 + 0.00045 * deltaT + 0.00003 * deltaT * deltaT;
            case AZIDE -> 0.0020 + 0.00035 * deltaT;
            case NITRATE_ESTER -> 0.0022 + 0.00038 * deltaT;
            case CHLORINE_OXIDE -> 0.0025 + 0.00040 * deltaT;
            case ORGANIC_PEROXIDE -> 0.0015 + 0.00025 * deltaT;
            case PYROPHORIC, WATER_REACTIVE, NONE -> 0.0;
        };
        double decomp = Math.min(avail, Math.min(0.024, Math.max(0.0012, avail * kPerSec)));
        if (avail - decomp < 0.0006) {
            decomp = avail; // 收尾清零，不留无意义微量尾巴
        }

        mix.consumeSpecies(smi, decomp);
        boolean formedProducts = false;

        if (report.kind() == HazardKind.DIAZONIUM) {
            double waterAvail = mix.getMoles("O");
            boolean isBenzeneDiazoniumCl = "N#[N+]c1ccccc1.[Cl-]".equals(smi);
            String phenolSmiles = hydrolyzeDiazoniumToPhenolSmiles(smi);

            if (waterAvail > Mixture.EPSILON_MOLES && phenolSmiles != null) {
                double hydro = Math.min(decomp, waterAvail);
                if (hydro > Mixture.EPSILON_MOLES) {
                    mix.consumeSpecies("O", hydro);
                    mix.addSpecies(phenolSmiles, hydro, tempK);
                    if (smi.contains("[Cl-]")) {
                        mix.addSpecies("Cl", hydro, tempK); // 氯化氢 / 盐酸
                    }
                    formedProducts = true;
                }
                double dryPart = decomp - hydro;
                if (dryPart > Mixture.EPSILON_MOLES && isBenzeneDiazoniumCl) {
                    // 无水热裂解部分生成氯苯副产物（其余焦油/氮气逸散）
                    mix.addSpecies("Clc1ccccc1", dryPart * 0.5, tempK);
                    formedProducts = true;
                }
            } else if (isBenzeneDiazoniumCl) {
                mix.addSpecies("Clc1ccccc1", decomp * 0.5, tempK);
                formedProducts = true;
            }
        }

        // 自放热温升（K/s）：干态 > 密闭 > 高浓溶液 > 稀水溶液
        double selfHeatK;
        if (report.isDryOrConcentrated()) {
            selfHeatK = Math.min(3.6, 1.35 + decomp * 150.0);
        } else if (sealed) {
            selfHeatK = Math.min(2.8, 1.05 + decomp * 125.0);
        } else if (report.isHighConcentration()) {
            selfHeatK = Math.min(2.4, 0.85 + decomp * 110.0);
        } else {
            // 稀水溶液有大量水比热容吸热，仅轻微发热（敞口室温约稳定在 27~30°C 冒泡水解）
            selfHeatK = Math.min(0.65, 0.22 + decomp * 26.0);
        }
        // 微量残留不再产生明显升温
        if (!report.isHazardous()) {
            selfHeatK *= 0.2;
        }
        mix.setTemperatureK(tempK + selfHeatK);

        // 密闭体系下分解放出的 N2 气剧烈憋压
        double pressureRisePa = 0.0;
        if (sealed && report.isHazardous()) {
            pressureRisePa = decomp * 220_000.0;
            mix.setPressurePa(mix.getPressurePa() + pressureRisePa);
        }

        return new DecompStepResult(decomp, selfHeatK, pressureRisePa, formedProducts);
    }

    /**
     * 触发可控化学爆炸：
     * - 销毁发生事故的当前容器方块（不破坏周围建筑方块，避免炸平实验室）
     * - 产生真实爆炸音效、火焰烟雾冲击波和近距离伤害；若位于防爆玻璃半关/全关的通风橱内则大幅减伤
     */
    public static void triggerExplosion(ServerLevel level, BlockPos pos, HazardReport report,
                                        String causeZh, boolean destroyContainer) {
        if (level == null || report == null || !report.isHazardous()) return;

        boolean shieldedByHood = isShieldedByFumeHood(level, pos);
        float basePower = (float) Math.max(1.5, Math.min(3.8, 1.35 + report.energeticMoles() * 1.25));
        float effectivePower = shieldedByHood ? Math.max(0.8f, basePower * 0.35f) : basePower;

        if (destroyContainer) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }

        level.playSound(null, pos, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 1.2f, 1.05f);
        level.playSound(null, pos, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 1.1f, 0.75f);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.FLAME,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 24, 0.45, 0.45, 0.45, 0.12);
        level.sendParticles(ParticleTypes.LARGE_SMOKE,
                pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, 18, 0.4, 0.5, 0.4, 0.06);

        // ExplosionInteraction.NONE：造成真实冲击波伤害与击退，但保护实验室建筑与邻近精密仪器不被炸成大坑
        level.explode(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                effectivePower, false, Level.ExplosionInteraction.NONE);

        String shieldNote = shieldedByHood ? "（通风橱防爆玻璃挡下了大部分冲击！）" : "";
        String advice = switch (report.kind()) {
            case DIAZONIUM -> "提示：重氮盐需在冰水浴 (0~5°C) 湿润条件下操作，严禁升温、蒸干或撞击研磨！";
            case DIAZO -> "提示：重氮化合物极不稳定，严禁高温加热或粗糙摩擦撞击！";
            case AZIDE -> "提示：叠氮化物对热和机械撞击高度敏感，严禁研磨、敲击或高温蒸干！";
            case NITRATE_ESTER -> "提示：高能硝酸酯（如 PETN、硝化甘油等）请低温保存与操作，严禁高温加热、密闭蓄压或干态研磨撞击！";
            case CHLORINE_OXIDE -> "提示：七氧化二氯 (Cl2O7) 为高能爆炸性液体，需在低温下用十氧化四磷脱水制得并减压低温蒸出，严禁常压高温加热或机械撞击！";
            case PYROPHORIC -> "提示：叔丁基锂 (t-BuLi) / 仲丁基锂 (s-BuLi) 极度自燃！请务必在无水无氧手套箱内操作，或用 Schlenk 双排管 / Ar·N2 钢瓶保护 + 橡胶翻口塞 + 丙酮-干冰浴 (-78°C) + 气密玻璃注射器穿刺加料！";
            case WATER_REACTIVE -> "提示：有机锂试剂、金属钠/钾、氢化铝锂与氢化钠严禁室温直接遇水！请无水无氧操作，淬灭须在丙酮-干冰浴 (-78°C) 或冰水浴下缓慢微量滴加！";
            case ORGANIC_PEROXIDE -> "提示：有机过氧化物严禁高温蒸干浓缩！";
            case NONE -> "";
        };

        Component alert = Component.literal(
                String.format("[化学爆炸事故] %s（%s）因【%s】发生剧烈分解爆炸！%s",
                        report.displayNameZh(), report.kind().getLabelZh(), causeZh, shieldNote)
        ).withStyle(ChatFormatting.RED, ChatFormatting.BOLD);
        Component tip = Component.literal(advice).withStyle(ChatFormatting.GOLD);

        for (ServerPlayer sp : level.players()) {
            if (sp.blockPosition().distSqr(pos) <= 256.0) {
                sp.displayClientMessage(alert, false);
                if (!advice.isEmpty()) {
                    sp.displayClientMessage(tip, false);
                }
            }
        }
    }

    /**
     * 检查活泼碱金属（Na/K/Li）与强金属氢化物（LiAlH4/NaH）遇水时的剧烈放热嘶嘶火光与过量爆燃事故。
     * 返回 true 表示容器已因遇湿氢氧爆燃炸毁。
     */
    public static boolean handleWaterReactiveHazard(ServerLevel level, BlockPos pos,
                                                    Mixture mix, boolean sealed,
                                                    Runnable onClearContainer) {
        if (mix == null || mix.isEmpty()) return false;
        double water = mix.getMoles("O");
        if (water < 0.04) return false;

        double kMol = mix.getMoles("[K]");
        double liahMol = mix.getMoles("[AlH4-].[Li+]");
        double dibalMol = mix.getMoles("CC(C)[CH2][AlH][CH2]C(C)C");
        double naMol = mix.getMoles("[Na]");
        double nahMol = mix.getMoles("[Na+].[H-]");
        double khMol = mix.getMoles("[H-].[K+]") + mix.getMoles("[K+].[H-]");
        double lihMol = mix.getMoles("[H-].[Li+]") + mix.getMoles("[Li+].[H-]");
        double cah2Mol = mix.getMoles("[Ca+2].[H-].[H-]");
        double nanh2Mol = mix.getMoles("[NH2-].[Na+]");
        double liMol = mix.getMoles("[Li]");
        double totalReactive = kMol + liahMol + dibalMol + naMol + nahMol + khMol + lihMol + cah2Mol + nanh2Mol + liMol;
        if (totalReactive < 0.01) return false;

        // 无论是否炸杯，遇水都会喷出剧烈火花、水花、气泡与嘶嘶沸腾声
        level.sendParticles(ParticleTypes.FLAME,
                pos.getX() + 0.5, pos.getY() + 0.52, pos.getZ() + 0.5,
                (kMol > 0.01 || khMol > 0.01 || liahMol > 0.01 || dibalMol > 0.05 || naMol > 0.05) ? 6 : 2, 0.14, 0.10, 0.14, 0.04);
        level.sendParticles(ParticleTypes.BUBBLE_POP,
                pos.getX() + 0.5, pos.getY() + 0.45, pos.getZ() + 0.5,
                5, 0.12, 0.06, 0.12, 0.03);
        level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.45f, 1.45f);

        // 冰水浴低温（<12°C）且敞口时允许温和慢淬灭不炸杯；常温/密闭且一次性过量投入则触发真实遇湿氢氧爆燃！
        boolean coldQuench = mix.getTemperatureK() < 285.15 && !sealed;
        if (coldQuench) return false;

        String offenderSmiles = null;
        String offenderName = null;
        String cause = null;
        double offenderMol = 0.0;

        if (kMol >= 0.35 || (sealed && kMol >= 0.08)) {
            offenderSmiles = "[K]";
            offenderName = "金属钾 (K)";
            offenderMol = kMol;
            cause = "金属钾遇水剧烈放氢并引燃氢气爆燃";
        } else if (liahMol >= 0.35 || (sealed && liahMol >= 0.08)) {
            offenderSmiles = "[AlH4-].[Li+]";
            offenderName = "氢化铝锂 (LiAlH4)";
            offenderMol = liahMol;
            cause = "氢化铝锂遇水剧烈放氢起火爆燃";
        } else if (naMol >= 1.20 || (sealed && naMol >= 0.25)) {
            offenderSmiles = "[Na]";
            offenderName = "金属钠 (Na)";
            offenderMol = naMol;
            cause = "大块金属钠遇水剧烈放氢爆燃";
        } else if (khMol >= 0.45 || (sealed && khMol >= 0.10)) {
            offenderSmiles = "[H-].[K+]";
            offenderName = "氢化钾 (KH)";
            offenderMol = khMol;
            cause = "氢化钾遇水极剧烈放氢并引燃氢气爆燃";
        } else if (nahMol >= 1.00 || (sealed && nahMol >= 0.20)) {
            offenderSmiles = "[Na+].[H-]";
            offenderName = "氢化钠 (NaH)";
            offenderMol = nahMol;
            cause = "大量氢化钠遇水剧烈放氢闪燃爆炸";
        } else if (cah2Mol >= 1.20 || (sealed && cah2Mol >= 0.25)) {
            offenderSmiles = "[Ca+2].[H-].[H-]";
            offenderName = "氢化钙 (CaH2)";
            offenderMol = cah2Mol;
            cause = "大量氢化钙密闭/常温遇水剧烈放氢冲料爆燃";
        } else if (dibalMol >= 0.60 || (sealed && dibalMol >= 0.15)) {
            offenderSmiles = "CC(C)[CH2][AlH][CH2]C(C)C";
            offenderName = "二异丁基氢化铝 (DIBAL-H)";
            offenderMol = dibalMol;
            cause = "未降温 DIBAL-H 直接遇水剧烈放氢闪燃";
        } else if (nanh2Mol >= 1.00 || (sealed && nanh2Mol >= 0.25)) {
            offenderSmiles = "[NH2-].[Na+]";
            offenderName = "氨基钠 (NaNH2)";
            offenderMol = nanh2Mol;
            cause = "大量氨基钠遇水剧烈放热喷氨冲料爆炸";
        }

        if (offenderSmiles != null && water >= 0.15) {
            HazardReport rep = new HazardReport(
                    HazardKind.WATER_REACTIVE, offenderSmiles, offenderName,
                    Math.min(offenderMol, water), false, true, 273.15, 285.15, false
            );
            onClearContainer.run();
            triggerExplosion(level, pos, rep, cause, true);
            return true;
        }
        return false;
    }

    /**
     * 还原现实有机锂超强碱（t-BuLi / s-BuLi / n-BuLi / MeLi / PhLi / LDA / LiHMDS）的空气自燃与遇质子溶剂剧烈淬灭逻辑：
     * 1. 遇水/醇/强酸：即使在惰气保护下也剧烈放热淬灭；在丙酮-干冰浴 (<-25°C) 敞口下可控不炸，室温或密闭大量接触则喷火闪燃爆燃！
     * 2. 暴露空气（未入达标手套箱、未接 Ar/N2/Schlenk 保护、且未装橡胶翻口塞/密闭）：
     *    - t-BuLi / s-BuLi：立即喷出橙红火柱自燃（Pyrophoric Flash Fire），急剧放热消耗，大量敞口或伴随戊烷/乙醚高温将引发溶剂闪燃！
     *    - n-BuLi / MeLi / PhLi / LDA / LiHMDS：持续冒白烟并放热氧化失活为 LiOH 与烷烃/胺，提醒补通惰气或封口！
     * 返回 true 表示容器已因剧烈爆燃炸毁。
     */
    public static boolean handlePyrophoricAndAirSensitiveHazard(
            ServerLevel level,
            BlockPos pos,
            Mixture mix,
            boolean sealed,
            boolean inertProtected,
            Runnable onClearContainer
    ) {
        if (mix == null || mix.isEmpty()) return false;

        double pyrophoricMol = 0.0;       // 所有见空气自燃物种（含 t-BuLi/s-BuLi 与 PEt3/PMe3）
        String pyrophoricSmi = null;
        double pyrophoricLiMol = 0.0;     // 仅自燃有机锂（对质子溶剂剧烈反应，排除 PEt3/PMe3）
        String pyrophoricLiSmi = null;
        double airSensLiMol = 0.0;        // 仅有机锂/氨基锂强碱（对质子溶剂敏感，排除 PEt3/PMe3）
        String airSensLiSmi = null;
        double alcoholMol = 0.0;
        double violentProticMol = 0.0;
        double flammableSolventMol = 0.0;

        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            if (isPyrophoricLithiumOnly(smi)) {
                pyrophoricMol += mol;
                if (pyrophoricSmi == null) pyrophoricSmi = smi;
                pyrophoricLiMol += mol;
                if (pyrophoricLiSmi == null) pyrophoricLiSmi = smi;
                airSensLiMol += mol;
                if (airSensLiSmi == null) airSensLiSmi = smi;
            } else if (isPyrophoricPhosphine(smi)) {
                // 三烷基膦只对空气 O2 自燃，不计入对醇/水的质子淬灭危险
                pyrophoricMol += mol;
                if (pyrophoricSmi == null) pyrophoricSmi = smi;
            } else if (isAirSensitiveOrganolithium(smi)) {
                airSensLiMol += mol;
                if (airSensLiSmi == null) airSensLiSmi = smi;
            } else if (ALCOHOL_QUENCHERS.contains(smi)) {
                alcoholMol += mol;
            } else if (VIOLENT_PROTIC_QUENCHERS.contains(smi)) {
                violentProticMol += mol;
            } else if (FLAMMABLE_ETHER_ALKANE_SOLVENTS.contains(smi)) {
                flammableSolventMol += mol;
            }
        }

        if (pyrophoricMol <= 0.002 && airSensLiMol <= 0.002) return false;

        double tempK = mix.getTemperatureK();
        double proticMol = alcoholMol + violentProticMol;

        // 1. 仅有机锂/氨基锂遇水/醇/酸质子淬灭安全判定（PEt3/PMe3 不受无氧醇/水影响）
        if (airSensLiMol > 0.002 && proticMol >= 0.04) {
            boolean mildColdAlcoholQuench = !sealed && tempK <= 253.15 && violentProticMol < 0.04 && alcoholMol >= 0.04;
            boolean superColdControlled = !sealed && tempK <= 248.15; // <= -25°C（干冰浴低温可控慢淬灭）

            if (mildColdAlcoholQuench) {
                // 标准实验室低温醇淬灭（如 -78°C ~ -20°C 滴加异丙醇/乙醇）：温和冒白雾、平稳放热，由真实化学反应安全消耗
                level.sendParticles(ParticleTypes.CLOUD,
                        pos.getX() + 0.5, pos.getY() + 0.62, pos.getZ() + 0.5,
                        3, 0.10, 0.08, 0.10, 0.015);
                level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH,
                        SoundSource.BLOCKS, 0.35f, 1.5f);
            } else {
                level.sendParticles(ParticleTypes.FLAME,
                        pos.getX() + 0.5, pos.getY() + 0.56, pos.getZ() + 0.5,
                        superColdControlled ? 2 : 10, 0.14, 0.12, 0.14, 0.05);
                level.sendParticles(ParticleTypes.LARGE_SMOKE,
                        pos.getX() + 0.5, pos.getY() + 0.65, pos.getZ() + 0.5,
                        superColdControlled ? 3 : 8, 0.14, 0.12, 0.14, 0.03);
                level.playSound(null, pos, superColdControlled ? SoundEvents.FIRE_EXTINGUISH : SoundEvents.FIRECHARGE_USE,
                        SoundSource.BLOCKS, 0.6f, 1.35f);

                double quenchStep = Math.min(airSensLiMol, Math.min(proticMol, superColdControlled ? 0.10 : 0.35));
                mix.setTemperatureK(tempK + (superColdControlled ? 4.0 : 24.0) * Math.min(2.0, quenchStep * 4.0));

                boolean violentTrigger = !superColdControlled && (
                        (pyrophoricLiMol >= 0.15 && (violentProticMol >= 0.10 || (alcoholMol >= 0.25 && tempK >= 268.15)))
                                || (airSensLiMol >= 0.35 && violentProticMol >= 0.20 && tempK >= 278.15)
                                || (sealed && airSensLiMol >= 0.12 && proticMol >= 0.10)
                );
                if (violentTrigger) {
                    String offender = pyrophoricLiSmi != null ? pyrophoricLiSmi : airSensLiSmi;
                    String nameZh = ChemDatabase.getInstance().getCompound(offender)
                            .map(CompoundInfo::nameZh).orElse("有机锂强碱");
                    HazardReport rep = new HazardReport(
                            pyrophoricLiSmi != null ? HazardKind.PYROPHORIC : HazardKind.WATER_REACTIVE,
                            offender, nameZh, Math.min(airSensLiMol, proticMol), false, true, 243.15, 278.15, false
                    );
                    onClearContainer.run();
                    triggerExplosion(level, pos, rep,
                            sealed ? "有机锂密闭遇水/质子溶剂剧烈放气爆燃" : "有机锂未降温直接遇水/质子溶剂喷火闪燃", true);
                    return true;
                }
            }
        }

        // 2. 暴露于空气中（未受手套箱 / Ar·N2 钢瓶 / Schlenk 保护，且未加翻口塞/玻璃塞密闭）
        if (!inertProtected && !sealed) {
            if (pyrophoricMol > 0.005 && pyrophoricSmi != null) {
                // t-BuLi / s-BuLi / PEt3 / PMe3：现实中见空气立即喷火自燃（Pyrophoric Flash Fire）！
                level.sendParticles(ParticleTypes.FLAME,
                        pos.getX() + 0.5, pos.getY() + 0.62, pos.getZ() + 0.5,
                        14, 0.18, 0.16, 0.18, 0.06);
                level.sendParticles(ParticleTypes.LAVA,
                        pos.getX() + 0.5, pos.getY() + 0.68, pos.getZ() + 0.5,
                        4, 0.12, 0.10, 0.12, 0.04);
                level.sendParticles(ParticleTypes.LARGE_SMOKE,
                        pos.getX() + 0.5, pos.getY() + 0.78, pos.getZ() + 0.5,
                        8, 0.16, 0.14, 0.16, 0.03);
                level.playSound(null, pos, SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 0.75f, 1.15f);

                double burned = Math.min(pyrophoricMol, Math.max(0.08, pyrophoricMol * 0.35));
                double left = burned;
                for (String ps : PYROPHORIC_ORGANOLITHIUMS) {
                    if (left <= Mixture.EPSILON_MOLES) break;
                    double av = mix.getMoles(ps);
                    if (av > Mixture.EPSILON_MOLES) {
                        double take = Math.min(av, left);
                        mix.consumeSpecies(ps, take);
                        mix.addSpecies("[Li+].[OH-]", take, tempK);
                        left -= take;
                    }
                }
                for (String ps : PYROPHORIC_PHOSPHINES) {
                    if (left <= Mixture.EPSILON_MOLES) break;
                    double av = mix.getMoles(ps);
                    if (av > Mixture.EPSILON_MOLES) {
                        double take = Math.min(av, left);
                        mix.consumeSpecies(ps, take);
                        if ("CCP(CC)CC".equals(ps)) {
                            mix.addSpecies("CCP(=O)(CC)CC", take, tempK); // 三乙基膦遇空气自燃氧化成三乙基氧化膦
                        } else if ("CP(C)C".equals(ps)) {
                            mix.addSpecies("CP(C)(C)=O", take, tempK); // 三甲基膦遇空气自燃氧化成三甲基氧化膦（DB 主键）
                        }
                        left -= take;
                    }
                }
                double nextTempK = mix.getTemperatureK() + Math.min(45.0, 20.0 + burned * 60.0);
                mix.setTemperatureK(nextTempK);

                // 近距离未隔护玩家短暂受热浪波及并弹出精准实验室规范提醒
                boolean shielded = isShieldedByFumeHood(level, pos);
                String nameZh = ChemDatabase.getInstance().getCompound(pyrophoricSmi)
                        .map(CompoundInfo::nameZh).orElse("叔丁基锂");
                Component warn = Component.literal(String.format(
                        "[自燃火情] %s 敞口接触空气立即喷火自燃！(%.1f°C) 请入无水无氧手套箱，或接 Ar/N2 + 橡胶翻口塞 + 丙酮-干冰浴(-78°C)！",
                        nameZh, nextTempK - 273.15)).withStyle(ChatFormatting.RED, ChatFormatting.BOLD);
                for (ServerPlayer sp : level.players()) {
                    double distSq = sp.blockPosition().distSqr(pos);
                    if (distSq <= 144.0 && (level.getGameTime() / 20) % 2 == 0) {
                        sp.displayClientMessage(warn, false);
                    }
                    if (!shielded && distSq <= 6.25 && !sp.isCreative()) {
                        sp.setSecondsOnFire(2);
                    }
                }

                // 伴随大量易燃戊烷/己烷/乙醚溶剂且敞口大剂量或高温冲顶 -> 触发真实溶剂闪燃爆燃事故！
                if ((pyrophoricMol >= 0.45 && flammableSolventMol >= 0.30) || nextTempK >= 348.15) {
                    HazardReport rep = new HazardReport(
                            HazardKind.PYROPHORIC, pyrophoricSmi, nameZh, pyrophoricMol, false, true, 243.15, 338.15, false
                    );
                    onClearContainer.run();
                    triggerExplosion(level, pos, rep,
                            String.format("敞口接触空气自燃并引燃易燃有机溶剂 (%.1f°C)", nextTempK - 273.15), true);
                    return true;
                }
            } else if (airSensLiMol > 0.005 && airSensLiSmi != null) {
                // n-BuLi / MeLi / PhLi / LDA / LiHMDS：敞口接触空气剧烈发白烟、放热氧化失活
                level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                        pos.getX() + 0.5, pos.getY() + 0.65, pos.getZ() + 0.5,
                        3, 0.08, 0.06, 0.08, 0.015);
                if (airSensLiMol >= 0.35 && tempK >= 285.15) {
                    level.sendParticles(ParticleTypes.FLAME,
                            pos.getX() + 0.5, pos.getY() + 0.58, pos.getZ() + 0.5,
                            2, 0.08, 0.06, 0.08, 0.02);
                }
                double ox = Math.min(airSensLiMol, Math.max(0.015, airSensLiMol * 0.06));
                double av = mix.getMoles(airSensLiSmi);
                double take = Math.min(av, ox);
                if (take > Mixture.EPSILON_MOLES) {
                    mix.consumeSpecies(airSensLiSmi, take);
                    if ("C[Si](C)(C)[N-][Si](C)(C)C.[Na+]".equals(airSensLiSmi)) {
                        mix.addSpecies("[Na+].[OH-]", take, tempK);
                        mix.addSpecies("C[Si](C)(C)N[Si](C)(C)C", take, tempK);
                    } else if ("C[Si](C)(C)[N-][Si](C)(C)C.[K+]".equals(airSensLiSmi)) {
                        mix.addSpecies("[K+].[OH-]", take, tempK);
                        mix.addSpecies("C[Si](C)(C)N[Si](C)(C)C", take, tempK);
                    } else if ("C[Si](C)(C)[N-][Si](C)(C)C.[Li+]".equals(airSensLiSmi)) {
                        mix.addSpecies("[Li+].[OH-]", take, tempK);
                        mix.addSpecies("C[Si](C)(C)N[Si](C)(C)C", take, tempK);
                    } else if ("CC(C)[N-]C(C)C.[Li+]".equals(airSensLiSmi)) {
                        mix.addSpecies("[Li+].[OH-]", take, tempK);
                        mix.addSpecies("CC(C)NC(C)C", take, tempK);
                    } else {
                        mix.addSpecies("[Li+].[OH-]", take, tempK);
                    }
                    mix.setTemperatureK(tempK + Math.min(12.0, 3.0 + take * 45.0));
                }
                if ((level.getGameTime() / 20) % 4 == 0) {
                    String nameZh = ChemDatabase.getInstance().getCompound(airSensLiSmi)
                            .map(CompoundInfo::nameZh).orElse("有机锂强碱");
                    Component tip = Component.literal(String.format(
                            "[空气失活预警] %s 敞口接触空气正在冒烟氧化失活！请移入手套箱、接 Ar/N2 钢瓶/Schlenk 或封橡胶翻口塞",
                            nameZh)).withStyle(ChatFormatting.GOLD);
                    for (ServerPlayer sp : level.players()) {
                        if (sp.blockPosition().distSqr(pos) <= 100.0) {
                            sp.displayClientMessage(tip, true);
                        }
                    }
                }
            }
        }
        return false;
    }

    private static int countSubstr(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) >= 0) {
            count++;
            idx += sub.length();
        }
        return count;
    }

    /** 监测容器是否位于防爆玻璃处于半开/全关保护状态的大型通风橱内部 */
    private static boolean isShieldedByFumeHood(ServerLevel level, BlockPos pos) {
        for (int dy = 1; dy <= 2; dy++) {
            BlockPos below = pos.below(dy);
            BlockState bs = level.getBlockState(below);
            if (bs.getBlock() instanceof LargeFumeHoodPartBlock) {
                LargeFumeHoodBlockEntity master = LargeFumeHoodPartBlock.findMaster(level, below);
                if (master != null && master.getSashStage() >= 1) {
                    return true;
                }
            } else if (bs.getBlock() instanceof com.yourmod.chemlab.block.LargeFumeHoodBlock) {
                if (level.getBlockEntity(below) instanceof LargeFumeHoodBlockEntity master && master.getSashStage() >= 1) {
                    return true;
                }
            }
        }
        return false;
    }
}
