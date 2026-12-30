package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 不稳定与不可分离化学物种引擎：
 * 还原真实有机/无机化学中“仅可原位生成（in situ）而无法分离纯品”的物种行为：
 * 1. 瞬态活性中间体（STRICT_NON_ISOLABLE）：
 *    - 卡宾（:CCl2、:CBr2、:CH2、:CHCOOEt 及任意裸二价中性卡宾碳）
 *    - 苯炔/芳炔（邻苯炔 c1ccccc#1 / C1=CC#CC=C1 及取代芳炔）
 *    - 亚氯酸（HClO2: [O-][Cl+]O / O=ClO）、游离碳酸（H2CO3）、游离亚硫酸（H2SO3）、游离氨基甲酸、简单未稳定烯醇（乙烯醇）
 *    - 短寿命自由基（排除稳定持久自由基 TEMPO、NO、NO2、ClO2、O2）
 *    行为：无法装瓶、无法蒸馏/冷阱收集、无法充入钢瓶、无法旋蒸/层析/分液/抽滤/升华分离；
 *         在烧瓶中无捕获剂时迅速二聚、歧化或水解为稳定产物。
 * 2. 仅限冷稀水溶液原位存在的不稳定含氧酸（IN_SITU_AQUEOUS_ACID）：
 *    - 亚硝酸（HNO2: O=NO）、次氯酸（HOCl: OCl）、次溴酸（HOBr: OBr）、次碘酸（OI）、氯酸（HClO3: [O-][Cl+2]([O-])O）、高锰酸、铬酸
 *    行为：仅在低温稀水溶液中短暂原位稳定（例如 0~5°C 冰浴下 HNO2 用于芳胺重氮化）；
 *         升温或浓缩时迅速歧化分解（如 3 HNO2 -> HNO3 + 2 NO↑ + H2O）；
 *         绝对不可分离纯品、不可蒸馏/旋蒸/层析/抽滤/充气/装瓶保存。
 * 3. 仅限原位醚溶液使用的活性类卡宾（IN_SITU_CARBENOID）：
 *    - Simmons-Smith 锌类卡宾（I[CH2][Zn][I]）：不可蒸馏/装瓶分离纯品，缺醚或升温迅速分解为 ZnI2 + C2H4↑。
 * 4. 严禁无溶剂纯态分离/高压充气的易爆物（SOLVENT_ONLY_EXPLOSIVE）：
 *    - 重氮甲烷（C=[N+]=[N-]）：允许在乙醚等稀释溶液中操作，但严禁蒸馏纯品、冷阱液化纯品或充入高压气体钢瓶！
 */
public final class UnstableSpeciesHelper {
    private UnstableSpeciesHelper() {}

    public enum InstabilityClass {
        STABLE,
        /** 瞬态活性中间体（卡宾、苯炔、亚氯酸、游离碳酸/亚硫酸、简单烯醇、短寿命自由基）：绝对不可分离 */
        TRANSIENT_INTERMEDIATE,
        /** 仅限冷稀水溶液原位存在的不稳定酸（亚硝酸、次氯酸、次溴酸、氯酸等）：不可分离纯品，受热/浓缩迅速歧化 */
        IN_SITU_AQUEOUS_ACID,
        /** 仅限无水醚原位存在的类卡宾（Simmons-Smith 试剂等）：不可分离纯品，受热/缺醚迅速分解 */
        IN_SITU_CARBENOID,
        /** 仅限稀释溶液操作的高危物（重氮甲烷）：允许稀乙醚溶液，但严禁充入钢瓶或纯态蒸馏/冷阱浓缩 */
        SOLVENT_ONLY_EXPLOSIVE
    }

    /** 尝试装瓶/提取/物理分离时对不可分离物种执行强制转化的报告 */
    public record IsolationReport(boolean decomposedAny, List<String> summaries) {
        public static final IsolationReport CLEAN = new IsolationReport(false, List.of());

        public String shortMessageZh() {
            if (!decomposedAny || summaries.isEmpty()) return "";
            if (summaries.size() == 1) return summaries.get(0);
            return summaries.get(0) + " 等 " + summaries.size() + " 种不稳定物种无法分离，已分解/二聚";
        }
    }

    /** 容器 tick 衰变单步结果 */
    public record DecayResult(boolean changed, boolean formedNewProducts, @Nullable String noticeZh) {
        public static final DecayResult NONE = new DecayResult(false, false, null);
    }

    /** 稳定持久自由基与常见无机气态奇电子分子（允许正常存在，不误判为短寿命自由基） */
    private static final Set<String> STABLE_RADICALS = Set.of(
            "CC1(C)CCCC(C)(C)N1[O]", // TEMPO
            "[N]=O",                 // 一氧化氮 NO
            "O=[N+][O-]",            // 二氧化氮 NO2
            "O=[Cl+][O-]",           // 二氧化氯 ClO2
            "O=O",                   // 氧气 O2
            "[O][O]"
    );

    /** 可保护 Simmons-Smith 类卡宾原位稳定存在的醚类溶剂 */
    private static final Set<String> ETHER_SOLVENTS = Set.of(
            "CCOCC", "C1CCOC1", "COCCOC", "C1COCCO1", "CC(C)OC(C)C", "CCCCOCCCC"
    );

    /** 显式二价自由卡宾 */
    private static final Set<String> KNOWN_CARBENES = Set.of(
            "Cl[C]Cl",
            "Br[C]Br",
            "F[C]F",
            "I[C]I",
            "[CH2]",
            "[CH]C(=O)OCC",
            "[CH]C(=O)OC",
            "[C](c1ccccc1)c1ccccc1"
    );

    /** 苯炔 / 芳炔常见 SMILES */
    private static final Set<String> KNOWN_ARYNES = Set.of(
            "c1ccccc#1",
            "C1=CC#CC=C1",
            "C1=CC=CC#C1"
    );

    /** 亚氯酸（全部可能 SMILES 写法） */
    private static final Set<String> CHLOROUS_ACIDS = Set.of(
            "[O-][Cl+]O",
            "O=ClO",
            "O=[Cl]O",
            "OCl=O"
    );

    /** 亚硝酸 */
    private static final Set<String> NITROUS_ACIDS = Set.of(
            "O=NO",
            "ON=O"
    );

    /** 次卤酸 */
    private static final Set<String> HYPOHALOUS_ACIDS = Set.of(
            "OCl", "ClO",
            "OBr", "BrO",
            "OI", "IO"
    );

    /** 氯酸 / 溴酸（不可分离无水纯品） */
    private static final Set<String> HALIC_ACIDS = Set.of(
            "[O-][Cl+2]([O-])O",
            "O=Cl(=O)O",
            "[O-][Br+2]([O-])O",
            "O=Br(=O)O"
    );

    /** 游离态瞬间分解的弱酸 / 简单未稳定烯醇 */
    private static final Set<String> INSTANT_DECOMP_ACIDS_AND_ENOLS = Set.of(
            "O=C(O)O",        // 游离碳酸 H2CO3
            "O=S(O)O",        // 游离亚硫酸 H2SO3
            "NC(=O)O",        // 游离氨基甲酸
            "C=CO",           // 乙烯醇（互变异构为乙醛）
            "CC=CO",          // 丙-1-烯-1-醇
            "C=C(C)O"         // 丙-1-烯-2-醇（丙酮烯醇式）
    );

    /** 高锰酸 / 铬酸游离纯品 */
    private static final Set<String> UNSTABLE_METAL_OXOACIDS = Set.of(
            "O=[Mn](=O)(=O)O",
            "O=[Cr](=O)(O)O"
    );

    /** 判定单分子 SMILES 的不稳定性类别 */
    public static InstabilityClass classify(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return InstabilityClass.STABLE;
        if (STABLE_RADICALS.contains(smiles)) return InstabilityClass.STABLE;

        if (KNOWN_CARBENES.contains(smiles) || isGenericCarbene(smiles)) {
            return InstabilityClass.TRANSIENT_INTERMEDIATE;
        }
        if (KNOWN_ARYNES.contains(smiles) || isGenericAryne(smiles)) {
            return InstabilityClass.TRANSIENT_INTERMEDIATE;
        }
        if (CHLOROUS_ACIDS.contains(smiles) || INSTANT_DECOMP_ACIDS_AND_ENOLS.contains(smiles)) {
            return InstabilityClass.TRANSIENT_INTERMEDIATE;
        }
        if (isShortLivedRadical(smiles)) {
            return InstabilityClass.TRANSIENT_INTERMEDIATE;
        }
        if (NITROUS_ACIDS.contains(smiles)
                || HYPOHALOUS_ACIDS.contains(smiles)
                || HALIC_ACIDS.contains(smiles)
                || UNSTABLE_METAL_OXOACIDS.contains(smiles)) {
            return InstabilityClass.IN_SITU_AQUEOUS_ACID;
        }
        if ("I[CH2][Zn][I]".equals(smiles) || "Cl[CH2][Zn][Cl]".equals(smiles) || "Br[CH2][Zn][Br]".equals(smiles)) {
            return InstabilityClass.IN_SITU_CARBENOID;
        }
        if ("C=[N+]=[N-]".equals(smiles)) {
            return InstabilityClass.SOLVENT_ONLY_EXPLOSIVE;
        }
        return InstabilityClass.STABLE;
    }

    /** 是否属于“无法分离纯品”的物种（禁止装瓶纯品、禁止蒸馏/冷阱/层析/抽滤/升华分离、禁止充入钢瓶） */
    public static boolean isNonIsolable(@Nullable String smiles) {
        InstabilityClass c = classify(smiles);
        return c == InstabilityClass.TRANSIENT_INTERMEDIATE
                || c == InstabilityClass.IN_SITU_AQUEOUS_ACID
                || c == InstabilityClass.IN_SITU_CARBENOID;
    }

    /** 是否禁止装入高压气体钢瓶（包含所有不可分离物种以及剧爆的重氮甲烷纯气） */
    public static boolean isForbiddenInGasCylinder(@Nullable String smiles) {
        return classify(smiles) != InstabilityClass.STABLE;
    }

    /** 是否允许通过蒸馏 / 分馏 / 旋蒸 / 冷阱收集到独立接收容器 */
    public static boolean isDistillationOrTrapAllowed(@Nullable String smiles) {
        return classify(smiles) == InstabilityClass.STABLE;
    }

    /** 通用检测 RDKit 生成的任意裸二价卡宾（如 :CF2, :CPh2, :CHMe 等，排除有机金属与碳负/碳正离子） */
    private static boolean isGenericCarbene(String smiles) {
        if (smiles.contains("[Li]") || smiles.contains("[Mg]") || smiles.contains("[Zn]")
                || smiles.contains("[Cu]") || smiles.contains("[Sn]") || smiles.contains("[Al")
                || smiles.contains("[Pd]") || smiles.contains("[Fe]") || smiles.contains("[Ni]")
                || smiles.contains("[B") || smiles.contains("[Si]")) {
            return false;
        }
        // 裸 [C]、[CH]、[CH2]（无正负电荷，非金属配位）
        if (smiles.equals("[CH2]") || smiles.equals("[CH]") || smiles.equals("[C]")) return true;
        // 排除电荷与三键（如 [C-]#[O+]、[C-]#[N+]）和四取代金属碳
        if (smiles.contains("[C]") || smiles.contains("[CH]")) {
            // 排除碳化钙/乙炔化物等离子对
            if (smiles.contains("+") || smiles.contains("-")) return false;
            return true;
        }
        return false;
    }

    /** 通用检测苯炔/取代芳炔（芳香环或 6 元共轭环内含三键 #，如 c1ccccc#1, Cc1ccc#cc1, C1=CC#CC=C1） */
    private static boolean isGenericAryne(String smiles) {
        if (!smiles.contains("#")) return false;
        // RDKit 对苯炔及取代苯炔的规范化写法包含 "c#" 或 "#1"/"#2" 闭合芳香三键
        if (smiles.contains("c#") || smiles.contains("#c")) return true;
        if ((smiles.contains("c1") || smiles.contains("C1="))
                && (smiles.contains("c#1") || smiles.contains("C#C1") || smiles.contains("C#CC=C1"))) {
            return true;
        }
        return false;
    }

    /** 检测极短寿命单原子/裸自由基（如 [Cl], [Br], [I], [F], [OH], [CH3], [H]，排除金属单质与稳定自由基） */
    private static boolean isShortLivedRadical(String smiles) {
        return "[Cl]".equals(smiles) || "[Br]".equals(smiles) || "[I]".equals(smiles)
                || "[F]".equals(smiles) || "[OH]".equals(smiles) || "[CH3]".equals(smiles)
                || "[H]".equals(smiles) || "[O]".equals(smiles) || "[N]".equals(smiles);
    }

    /** 悬停提示用的中文警示说明（非不稳定物种返回 null） */
    @Nullable
    public static String tooltipWarningZh(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return null;
        if (NITROUS_ACIDS.contains(smiles)) {
            return "⚠ 极不稳定弱酸：仅限 ≤10°C 冷稀水溶液原位使用，无法分离纯品（升温/取样将歧化为 HNO3 + NO↑ + H2O）";
        }
        if (CHLOROUS_ACIDS.contains(smiles)) {
            return "⚠ 极不稳定酸：绝对无法分离纯品，会迅速歧化放出黄绿色 ClO2↑ 气体";
        }
        if (HYPOHALOUS_ACIDS.contains(smiles)) {
            return "⚠ 不稳定次卤酸：仅限冷稀水溶液原位存在，无法分离纯品（受热/浓缩迅速分解放 O2↑）";
        }
        if (HALIC_ACIDS.contains(smiles)) {
            return "⚠ 不稳定含氧酸：无法分离无水纯品（浓缩/受热即歧化分解放出 ClO2↑）";
        }
        if (KNOWN_ARYNES.contains(smiles) || isGenericAryne(smiles)) {
            return "⚡ 瞬态芳炔中间体：极度不稳定无法分离，仅可同锅原位捕获（无捕获剂即二聚为联苯撑）";
        }
        if (KNOWN_CARBENES.contains(smiles) || isGenericCarbene(smiles)) {
            return "⚡ 瞬态活性卡宾：极短寿命无法分离，仅可同锅原位捕获（无捕获剂即迅速二聚/水解）";
        }
        return switch (classify(smiles)) {
            case TRANSIENT_INTERMEDIATE -> "⚡ 瞬态不稳定物种：无法分离纯品，会迅速分解/互变异构";
            case IN_SITU_AQUEOUS_ACID -> "⚠ 极不稳定酸：仅限冷稀水溶液原位存在，无法分离纯品";
            case IN_SITU_CARBENOID -> "⚠ 原位活性类卡宾：仅限无水醚低温原位使用，无法分离纯品（离开原位即分解）";
            case SOLVENT_ONLY_EXPLOSIVE -> "⚠ 极易爆重氮甲烷：仅限乙醚稀溶液操作，严禁蒸馏纯品或充入高压钢瓶";
            case STABLE -> null;
        };
    }

    /**
     * 在装瓶、提取、层析、旋蒸、分液、抽滤、升华等“分离操作”前，强制将混合物中所有无法分离的物种
     * 按真实化学机理转化为对应的分解/二聚/歧化产物（确保无法以试剂瓶或纯馏分形式被分离出来）。
     */
    public static IsolationReport decomposeNonIsolableForIsolation(@Nullable Mixture mix) {
        if (mix == null || mix.isEmpty()) return IsolationReport.CLEAN;
        List<String> summaries = new ArrayList<>();
        boolean any = false;
        double tempK = mix.getTemperatureK();

        for (String smi : List.copyOf(mix.getPresentSpecies())) {
            if (!isNonIsolable(smi)) continue;
            double mol = mix.getMoles(smi);
            if (mol <= Mixture.EPSILON_MOLES) continue;
            String summary = applyDecayStoichiometry(mix, smi, mol, tempK, true);
            if (summary != null) {
                summaries.add(summary);
            }
            any = true;
        }
        return any ? new IsolationReport(true, List.copyOf(summaries)) : IsolationReport.CLEAN;
    }

    /**
     * 反应容器（烧瓶 / 三颈烧瓶 / 反应釜 / 旋蒸仪）每秒 tick 的原位寿命与自发衰变逻辑：
     * - 若当前有活跃反应正在消耗该瞬态中间体，则保留原位捕获窗口（让同锅捕获顺利进行）；
     * - 否则按真实化学寿命迅速二聚、歧化或水解；
     * - 对于亚硝酸（HNO2）等冷稀水溶液酸：仅在低温（≤12°C）且有足量水稀释时短暂稳定，升温或无水浓缩立即歧化！
     */
    public static DecayResult tickContainerDecay(
            @Nullable ServerLevel level,
            @Nullable BlockPos pos,
            @Nullable Mixture mix,
            @Nullable List<ReactionRecord> activeReactions,
            boolean sealed
    ) {
        if (mix == null || mix.isEmpty()) return DecayResult.NONE;

        double tempK = mix.getTemperatureK();
        double waterMol = mix.getMoles(Mixture.WATER_SMILES);
        double etherMol = computeEtherSolventMoles(mix);
        boolean changed = false;
        boolean formedProducts = false;
        String firstNotice = null;
        boolean emitSmoke = false;
        boolean emitBubbles = false;

        for (String smi : List.copyOf(mix.getPresentSpecies())) {
            InstabilityClass cls = classify(smi);
            if (cls == InstabilityClass.STABLE || cls == InstabilityClass.SOLVENT_ONLY_EXPLOSIVE) continue;

            double mol = mix.getMoles(smi);
            if (mol <= Mixture.EPSILON_MOLES) continue;

            boolean beingCaptured = isConsumedByActiveReactions(smi, activeReactions);

            double decayFraction = 0.0;
            if (cls == InstabilityClass.TRANSIENT_INTERMEDIATE) {
                if (CHLOROUS_ACIDS.contains(smi) || INSTANT_DECOMP_ACIDS_AND_ENOLS.contains(smi)) {
                    // 亚氯酸、游离碳酸、游离亚硫酸、简单烯醇：无论有无捕获几乎瞬间分解/歧化
                    decayFraction = beingCaptured ? 0.25 : 0.85;
                    emitBubbles = true;
                    if (CHLOROUS_ACIDS.contains(smi)) emitSmoke = true;
                } else {
                    // 卡宾、苯炔、短寿命自由基：有同锅捕获剂（如烯烃/炔烃或正在进行的卡宾反应）时保留原位捕获窗口；
                    // 仅当确实无捕获剂时才迅速二聚/失活，杜绝无水烯烃捕获体系下刚生成就被误水解！
                    boolean isCarbene = KNOWN_CARBENES.contains(smi) || isGenericCarbene(smi);
                    boolean trapped = beingCaptured || (isCarbene && (isCarbenePathActive(activeReactions) || hasCarbeneTrapInMixture(mix)));
                    if (!trapped) {
                        decayFraction = 0.72;
                        emitSmoke = true;
                    }
                }
            } else if (cls == InstabilityClass.IN_SITU_AQUEOUS_ACID) {
                boolean diluteColdWater = waterMol >= Math.max(0.12, mol * 0.35);
                if (NITROUS_ACIDS.contains(smi)) {
                    // 亚硝酸：≤12°C 且冷稀水溶液可短暂稳定供重氮化；>15°C 或缺水浓缩迅速歧化为 HNO3 + 2 NO↑ + H2O
                    if (!diluteColdWater) {
                        decayFraction = beingCaptured ? 0.20 : 0.65;
                        emitSmoke = true;
                        emitBubbles = true;
                    } else if (tempK > 288.15) { // > 15°C
                        double excess = tempK - 288.15;
                        decayFraction = Math.min(0.65, 0.08 + excess * 0.015);
                        emitSmoke = true;
                        emitBubbles = true;
                    }
                } else if (HYPOHALOUS_ACIDS.contains(smi)) {
                    // 次氯酸/次溴酸：≤20°C 冷稀水溶液短暂稳定，升温或浓缩分解放 O2↑
                    if (!diluteColdWater) {
                        decayFraction = 0.55;
                        emitBubbles = true;
                    } else if (tempK > 298.15) { // > 25°C
                        decayFraction = Math.min(0.50, 0.06 + (tempK - 298.15) * 0.012);
                        emitBubbles = true;
                    }
                } else if (HALIC_ACIDS.contains(smi)) {
                    // 氯酸：不可无水浓缩，>40°C 或缺水歧化放 ClO2↑
                    if (!diluteColdWater || tempK > 313.15) {
                        decayFraction = !diluteColdWater ? 0.60 : Math.min(0.50, 0.08 + (tempK - 313.15) * 0.015);
                        emitSmoke = true;
                        emitBubbles = true;
                    }
                } else {
                    // 高锰酸/铬酸无水纯品迅速脱水/分解
                    if (!diluteColdWater) {
                        decayFraction = 0.60;
                        emitSmoke = true;
                    }
                }
            } else if (cls == InstabilityClass.IN_SITU_CARBENOID) {
                // Simmons-Smith 锌类卡宾：无水醚溶液中 ≤45°C 可原位使用；遇水迅速水解，缺醚或 >55°C 无捕获剂即分解
                if (waterMol > 0.01) {
                    decayFraction = 0.80;
                    emitBubbles = true;
                } else if (!beingCaptured && (etherMol < 0.05 || tempK > 328.15)) {
                    decayFraction = 0.45;
                    emitBubbles = true;
                }
            }

            if (decayFraction <= 0.0) continue;

            double stepMol = mol * decayFraction;
            // 收尾清零，防止残留极小尾巴永远挂在列表里
            if (mol - stepMol < 0.015 || decayFraction >= 0.85 && mol < 0.05) {
                stepMol = mol;
            }
            String notice = applyDecayStoichiometry(mix, smi, stepMol, tempK, false);
            if (firstNotice == null && notice != null) {
                firstNotice = notice;
            }
            // 歧化/二聚伴有轻微放热与（密闭下）气体增压
            mix.setTemperatureK(Math.min(tempK + Math.min(2.2, stepMol * 14.0), tempK + 2.5));
            if (sealed && emitBubbles) {
                mix.setPressurePa(mix.getPressurePa() + stepMol * 65_000.0);
            }
            changed = true;
            formedProducts = true;
        }

        if (changed && level != null && pos != null) {
            if (emitBubbles) {
                level.sendParticles(ParticleTypes.BUBBLE_POP,
                        pos.getX() + 0.5, pos.getY() + 0.44, pos.getZ() + 0.5,
                        3, 0.08, 0.05, 0.08, 0.02);
            }
            if (emitSmoke) {
                level.sendParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 0.72, pos.getZ() + 0.5,
                        2, 0.06, 0.05, 0.06, 0.012);
            }
            if (firstNotice != null && (level.getGameTime() / 20) % 3 == 0) {
                Component msg = Component.literal("⚠ " + firstNotice).withStyle(ChatFormatting.GOLD);
                for (ServerPlayer sp : level.players()) {
                    if (sp.blockPosition().distSqr(pos) <= 100.0) {
                        sp.displayClientMessage(msg, true);
                    }
                }
            }
        }
        return changed ? new DecayResult(true, formedProducts, firstNotice) : DecayResult.NONE;
    }

    /** 按严格原子守恒的化学方程式，将不可分离物种转化为稳定分解/二聚/歧化产物 */
    @Nullable
    private static String applyDecayStoichiometry(Mixture mix, String smi, double amount, double tempK, boolean forIsolation) {
        if (amount <= Mixture.EPSILON_MOLES) return null;
        mix.consumeSpecies(smi, amount);

        // 1. 二氯卡宾 :CCl2 -> 仅在明显水相 (>0.05 mol) 时发生水解；若含强碱 (NaOH/KOH) 则碱性水解为 CO↑ + 2 MCl + H2O（绝不生成游离 HCl！）；无水时二聚为四氯乙烯
        if ("Cl[C]Cl".equals(smi)) {
            double water = mix.getMoles(Mixture.WATER_SMILES);
            double naoh = mix.getMoles("[Na+].[OH-]");
            double koh = mix.getMoles("[K+].[OH-]");
            if (water > 0.05) {
                if (naoh >= 0.02 || koh >= 0.02) {
                    String baseSmi = naoh >= koh ? "[Na+].[OH-]" : "[K+].[OH-]";
                    String saltSmi = naoh >= koh ? "[Cl-].[Na+]" : "[Cl-].[K+]";
                    double baseMol = Math.max(naoh, koh);
                    double alkHydro = Math.min(amount, baseMol * 0.5);
                    if (alkHydro > Mixture.EPSILON_MOLES) {
                        mix.consumeSpecies(baseSmi, alkHydro * 2.0);
                        mix.addSpecies("[C-]#[O+]", alkHydro, tempK);
                        mix.addSpecies(saltSmi, alkHydro * 2.0, tempK);
                        mix.addSpecies(Mixture.WATER_SMILES, alkHydro, tempK);
                    }
                    double rem = amount - alkHydro;
                    if (rem > Mixture.EPSILON_MOLES) {
                        mix.addSpecies("ClC(Cl)=C(Cl)Cl", rem * 0.5, tempK);
                    }
                    return forIsolation
                            ? "二氯卡宾 (:CCl2) 极不稳定无法分离，已碱性水解/二聚失活"
                            : "二氯卡宾 (:CCl2) 无捕获剂，已在强碱水相中水解为 CO↑+氯化物并部分二聚";
                }
                double hydro = Math.min(amount, water);
                mix.consumeSpecies(Mixture.WATER_SMILES, hydro);
                mix.addSpecies("[C-]#[O+]", hydro, tempK);
                mix.addSpecies("Cl", hydro * 2.0, tempK);
                double rem = amount - hydro;
                if (rem > Mixture.EPSILON_MOLES) {
                    mix.addSpecies("ClC(Cl)=C(Cl)Cl", rem * 0.5, tempK);
                }
                return forIsolation
                        ? "二氯卡宾 (:CCl2) 极不稳定无法分离，已水解/二聚失活"
                        : "二氯卡宾 (:CCl2) 无捕获剂，已水解为 CO↑+HCl 并二聚为四氯乙烯";
            }
            mix.addSpecies("ClC(Cl)=C(Cl)Cl", amount * 0.5, tempK);
            return forIsolation
                    ? "二氯卡宾 (:CCl2) 极不稳定无法分离，已二聚为四氯乙烯"
                    : "二氯卡宾 (:CCl2) 无捕获剂，已迅速二聚为四氯乙烯";
        }

        // 2. 二溴卡宾 :CBr2 -> 同样区分明显水相/强碱碱性水解/无水二聚为四溴乙烯
        if ("Br[C]Br".equals(smi)) {
            double water = mix.getMoles(Mixture.WATER_SMILES);
            double naoh = mix.getMoles("[Na+].[OH-]");
            double koh = mix.getMoles("[K+].[OH-]");
            if (water > 0.05) {
                if (naoh >= 0.02 || koh >= 0.02) {
                    String baseSmi = naoh >= koh ? "[Na+].[OH-]" : "[K+].[OH-]";
                    String saltSmi = naoh >= koh ? "[Br-].[Na+]" : "[Br-].[K+]";
                    double alkHydro = Math.min(amount, Math.max(naoh, koh) * 0.5);
                    if (alkHydro > Mixture.EPSILON_MOLES) {
                        mix.consumeSpecies(baseSmi, alkHydro * 2.0);
                        mix.addSpecies("[C-]#[O+]", alkHydro, tempK);
                        mix.addSpecies(saltSmi, alkHydro * 2.0, tempK);
                        mix.addSpecies(Mixture.WATER_SMILES, alkHydro, tempK);
                    }
                    double rem = amount - alkHydro;
                    if (rem > Mixture.EPSILON_MOLES) {
                        mix.addSpecies("BrC(Br)=C(Br)Br", rem * 0.5, tempK);
                    }
                    return "二溴卡宾 (:CBr2) 无捕获剂，已在强碱水相中水解为 CO↑+溴化物并部分二聚";
                }
                double hydro = Math.min(amount, water);
                mix.consumeSpecies(Mixture.WATER_SMILES, hydro);
                mix.addSpecies("[C-]#[O+]", hydro, tempK);
                mix.addSpecies("Br", hydro * 2.0, tempK);
                double rem = amount - hydro;
                if (rem > Mixture.EPSILON_MOLES) {
                    mix.addSpecies("BrC(Br)=C(Br)Br", rem * 0.5, tempK);
                }
                return "二溴卡宾 (:CBr2) 无法分离，已水解/二聚失活";
            }
            mix.addSpecies("BrC(Br)=C(Br)Br", amount * 0.5, tempK);
            return forIsolation
                    ? "二溴卡宾 (:CBr2) 极不稳定无法分离，已二聚为四溴乙烯"
                    : "二溴卡宾 (:CBr2) 无捕获剂，已迅速二聚为四溴乙烯";
        }

        // 3. 亚甲基卡宾 :CH2 -> 2 :CH2 -> 乙烯 C2H4↑
        if ("[CH2]".equals(smi)) {
            mix.addSpecies("C=C", amount * 0.5, tempK);
            return forIsolation
                    ? "亚甲基卡宾 (:CH2) 瞬态不稳定无法分离，已二聚为乙烯逸散"
                    : "亚甲基卡宾 (:CH2) 无捕获剂，已瞬间二聚为乙烯 (C2H4↑)";
        }

        // 4. 乙氧羰基卡宾 :CHCOOEt -> 2 :CHCOOEt -> 富马酸二乙酯
        if ("[CH]C(=O)OCC".equals(smi)) {
            mix.addSpecies("CCOC(=O)/C=C/C(=O)OCC", amount * 0.5, tempK);
            return forIsolation
                    ? "乙氧羰基卡宾 (:CHCOOEt) 无法分离，已二聚为富马酸二乙酯"
                    : "乙氧羰基卡宾 (:CHCOOEt) 无捕获剂，已迅速二聚为富马酸二乙酯";
        }

        // 5. 邻苯炔 / 取代芳炔 -> 无取代二聚为联苯撑；取代芳炔优先水合为取代酚或按分子图二聚为取代联苯撑（严格守恒）
        if (KNOWN_ARYNES.contains(smi) || isGenericAryne(smi)) {
            if (KNOWN_ARYNES.contains(smi)) {
                mix.addSpecies("c1ccc2c(c1)-c1ccccc1-2", amount * 0.5, tempK);
                return forIsolation
                        ? "苯炔 (Benzyne) 极不稳定无法分离，已二聚为联苯撑"
                        : "苯炔 (Benzyne) 无捕获剂，已瞬间二聚为联苯撑";
            }
            String hydrated = hydrateSubstitutedAryne(smi);
            double water = mix.getMoles(Mixture.WATER_SMILES);
            if (hydrated != null && water >= amount * 0.5) {
                double hydro = Math.min(amount, water);
                mix.consumeSpecies(Mixture.WATER_SMILES, hydro);
                mix.addSpecies(hydrated, hydro, tempK);
                double rem = amount - hydro;
                if (rem > Mixture.EPSILON_MOLES) {
                    String dimer = dimerizeSubstitutedAryne(smi);
                    mix.addSpecies(dimer != null ? dimer : "c1ccc2c(c1)-c1ccccc1-2", rem * 0.5, tempK);
                }
                return "取代芳炔极不稳定无法分离，已水合为对应酚并部分二聚";
            }
            String dimer = dimerizeSubstitutedAryne(smi);
            mix.addSpecies(dimer != null ? dimer : "c1ccc2c(c1)-c1ccccc1-2", amount * 0.5, tempK);
            return forIsolation
                    ? "取代芳炔极不稳定无法分离，已二聚为取代联苯撑"
                    : "取代芳炔无捕获剂，已迅速二聚为取代联苯撑";
        }

        // 6. 亚硝酸 HNO2 -> 3 HNO2 -> HNO3 + 2 NO↑ + H2O
        if (NITROUS_ACIDS.contains(smi)) {
            mix.addSpecies("O=[N+]([O-])O", amount / 3.0, tempK);
            mix.addSpecies("[N]=O", (amount * 2.0) / 3.0, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount / 3.0, tempK);
            return forIsolation
                    ? "亚硝酸 (HNO2) 无法分离纯品，已歧化分解为硝酸、水与 NO↑"
                    : "亚硝酸 (HNO2) 不稳定（需 ≤10°C 冷稀水溶液原位使用），已歧化为 HNO3 + NO↑ + H2O";
        }

        // 7. 亚氯酸 HClO2 -> 5 HClO2 -> 4 ClO2↑ + HCl + 2 H2O
        if (CHLOROUS_ACIDS.contains(smi)) {
            mix.addSpecies("O=[Cl+][O-]", (amount * 4.0) / 5.0, tempK);
            mix.addSpecies("Cl", amount / 5.0, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, (amount * 2.0) / 5.0, tempK);
            return forIsolation
                    ? "亚氯酸 (HClO2) 极不稳定无法分离，已歧化分解为 ClO2↑、HCl 与水"
                    : "亚氯酸 (HClO2) 极不稳定无法存在，已迅速歧化放出黄绿色 ClO2↑";
        }

        // 8. 次氯酸 / 次溴酸 -> 2 HOX -> 2 HX + O2↑
        if ("OCl".equals(smi) || "ClO".equals(smi)) {
            mix.addSpecies("Cl", amount, tempK);
            mix.addSpecies("O=O", amount * 0.5, tempK);
            return forIsolation
                    ? "次氯酸 (HOCl) 无法分离纯品，已分解为 HCl 与 O2↑"
                    : "次氯酸 (HOCl) 不稳定，已分解为 HCl 与 O2↑";
        }
        if ("OBr".equals(smi) || "BrO".equals(smi)) {
            mix.addSpecies("Br", amount, tempK);
            mix.addSpecies("O=O", amount * 0.5, tempK);
            return "次溴酸 (HOBr) 无法分离纯品，已分解为 HBr 与 O2↑";
        }

        // 9. 氯酸 HClO3 -> 3 HClO3 -> HClO4 + 2 ClO2↑ + H2O
        if ("[O-][Cl+2]([O-])O".equals(smi) || "O=Cl(=O)O".equals(smi)) {
            mix.addSpecies("[O-][Cl+3]([O-])([O-])O", amount / 3.0, tempK);
            mix.addSpecies("O=[Cl+][O-]", (amount * 2.0) / 3.0, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount / 3.0, tempK);
            return "氯酸 (HClO3) 无法分离无水纯品，已歧化为高氯酸、ClO2↑ 与水";
        }

        // 10. 游离碳酸 / 亚硫酸 / 氨基甲酸 / 简单乙烯醇
        if ("O=C(O)O".equals(smi)) {
            mix.addSpecies("O=C=O", amount, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount, tempK);
            return "游离碳酸 (H2CO3) 无法分离，已分解为 CO2↑ 与水";
        }
        if ("O=S(O)O".equals(smi)) {
            mix.addSpecies("O=S=O", amount, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount, tempK);
            return "游离亚硫酸 (H2SO3) 无法分离，已分解为 SO2↑ 与水";
        }
        if ("NC(=O)O".equals(smi)) {
            mix.addSpecies("N", amount, tempK);
            mix.addSpecies("O=C=O", amount, tempK);
            return "氨基甲酸无法分离，已分解为 NH3↑ 与 CO2↑";
        }
        if ("C=CO".equals(smi)) {
            mix.addSpecies("CC=O", amount, tempK);
            return "乙烯醇极不稳定无法分离，已互变异构为乙醛";
        }
        if ("C=C(C)O".equals(smi)) {
            mix.addSpecies("CC(C)=O", amount, tempK);
            return "丙酮烯醇式无法分离，已互变异构为丙酮";
        }
        if ("CC=CO".equals(smi)) {
            mix.addSpecies("CCC=O", amount, tempK);
            return "简单烯醇无法分离，已互变异构为丙醛";
        }

        // 11. Simmons-Smith 锌类卡宾 XCH2ZnX -> ZnX2 + 0.5 C2H4↑
        if ("I[CH2][Zn][I]".equals(smi)) {
            mix.addSpecies("[I][Zn][I]", amount, tempK);
            mix.addSpecies("C=C", amount * 0.5, tempK);
            return forIsolation
                    ? "Simmons-Smith 类卡宾 (ICH2ZnI) 仅可原位使用无法分离，已分解为碘化锌与乙烯↑"
                    : "Simmons-Smith 类卡宾 (ICH2ZnI) 失去无水醚/低温保护，已分解为碘化锌与乙烯↑";
        }
        if ("Cl[CH2][Zn][Cl]".equals(smi)) {
            mix.addSpecies("Cl[Zn]Cl", amount, tempK);
            mix.addSpecies("C=C", amount * 0.5, tempK);
            return "氯甲基锌类卡宾 (ClCH2ZnCl) 仅可原位使用无法分离，已分解为氯化锌与乙烯↑";
        }
        if ("Br[CH2][Zn][Br]".equals(smi)) {
            mix.addSpecies("[Br][Zn][Br]", amount, tempK);
            mix.addSpecies("C=C", amount * 0.5, tempK);
            return "溴甲基锌类卡宾 (BrCH2ZnBr) 仅可原位使用无法分离，已分解为溴化锌与乙烯↑";
        }

        // 11b. 高锰酸 / 次碘酸 / 溴酸原子守恒分解
        if ("O=[Mn](=O)(=O)O".equals(smi)) {
            // 2 HMnO4 -> 2 MnO2 + H2O + 1.5 O2↑
            mix.addSpecies("O=[Mn]=O", amount, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount * 0.5, tempK);
            mix.addSpecies("O=O", amount * 0.75, tempK);
            return "游离高锰酸 (HMnO4) 无法分离纯品，已分解为 MnO2、水与 O2↑";
        }
        if ("OI".equals(smi) || "IO".equals(smi)) {
            // 2 HOI -> 2 HI + O2↑
            mix.addSpecies("I", amount, tempK);
            mix.addSpecies("O=O", amount * 0.5, tempK);
            return "次碘酸 (HOI) 无法分离纯品，已分解为 HI 与 O2↑";
        }
        if ("[O-][Br+2]([O-])O".equals(smi) || "O=Br(=O)O".equals(smi)) {
            // 2 HBrO3 -> Br2 + H2O + 2.5 O2↑
            mix.addSpecies("BrBr", amount * 0.5, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount * 0.5, tempK);
            mix.addSpecies("O=O", amount * 1.25, tempK);
            return "溴酸 (HBrO3) 无法分离无水纯品，已分解为液溴、水与 O2↑";
        }

        // 12. 铬酸脱水 -> CrO3 + H2O（严格采用 reactions.db 主键 [O]=[Cr](=[O])=[O]）
        if ("O=[Cr](=O)(O)O".equals(smi)) {
            mix.addSpecies("[O]=[Cr](=[O])=[O]", amount, tempK);
            mix.addSpecies(Mixture.WATER_SMILES, amount, tempK);
            return "游离铬酸 (H2CrO4) 无法分离纯品，已脱水为三氧化铬与水";
        }

        // 13. 其余通用卡宾 / 短寿命自由基：直接猝灭消亡
        String displayName = smi;
        try {
            displayName = ChemDatabase.getInstance().getCompound(smi)
                    .map(CompoundInfo::nameZh)
                    .orElse(smi);
        } catch (Throwable ignored) {
            // 离线/单元测试环境无 FMLPaths 时直接回退 SMILES
        }
        return displayName + " 属于瞬态不稳定物种，无法分离，已迅速失活分解";
    }

    private static boolean isConsumedByActiveReactions(String smiles, @Nullable List<ReactionRecord> activeReactions) {
        if (activeReactions == null || activeReactions.isEmpty()) return false;
        for (ReactionRecord r : activeReactions) {
            if (r.reactants().containsKey(smiles)) {
                return true;
            }
        }
        return false;
    }

    /** 当前活跃反应是否正处于卡宾捕获/一锅法环丙烷化/异腈/扩环路径中 */
    private static boolean isCarbenePathActive(@Nullable List<ReactionRecord> activeReactions) {
        if (activeReactions == null || activeReactions.isEmpty()) return false;
        for (ReactionRecord r : activeReactions) {
            String n = r.name() == null ? "" : r.name();
            if (n.contains("环丙烷") || n.contains("环丙烯") || n.contains("异腈")
                    || n.contains("Reimer-Tiemann") || n.contains("Ciamician") || n.contains("Buchner")) {
                return true;
            }
        }
        return false;
    }

    /** 判定混合物中是否存在常见卡宾捕获剂（烯烃 C=C、炔烃 C#C、吡咯等），存在时给予正常原位捕获窗口 */
    public static boolean hasCarbeneTrapInMixture(Mixture mix) {
        for (String smi : mix.getPresentSpecies()) {
            if (smi == null || smi.isBlank() || isNonIsolable(smi)) continue;
            if (smi.equals("ClC(Cl)=C(Cl)Cl") || smi.equals("BrC(Br)=C(Br)Br")) continue;
            // 排除仅含 C=O / S=O / N=O / P=O 的非烯烃化合物，识别真实 C=C / C#C 捕获剂
            if (smi.contains("C=C") || smi.contains("C#C") || smi.equals("c1cc[nH]c1")) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static String hydrateSubstitutedAryne(String smi) {
        try {
            var g = com.yourmod.chemlab.core.live.PureJavaSmilesLayout.parseSmiles(smi);
            if (g == null) return null;
            for (var b : g.bonds) {
                if (b.order == 3) {
                    var a1 = g.atoms.get(b.a);
                    var a2 = g.atoms.get(b.b);
                    if ("C".equals(a1.symbol) && "C".equals(a2.symbol)) {
                        b.order = 4;
                        a1.aromatic = true;
                        a2.aromatic = true;
                        int oh = g.addAtom("O", false, 0, -1, false);
                        g.addBond(a1.id, oh, 1);
                        return com.yourmod.chemlab.core.live.PureJavaSmilesLayout.toSmiles(g);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    @Nullable
    private static String dimerizeSubstitutedAryne(String smi) {
        try {
            var g1 = com.yourmod.chemlab.core.live.PureJavaSmilesLayout.parseSmiles(smi);
            if (g1 == null) return null;
            int u = -1, v = -1;
            for (var b : g1.bonds) {
                if (b.order == 3) {
                    var a1 = g1.atoms.get(b.a);
                    var a2 = g1.atoms.get(b.b);
                    if ("C".equals(a1.symbol) && "C".equals(a2.symbol)) {
                        b.order = 4;
                        a1.aromatic = true;
                        a2.aromatic = true;
                        u = b.a;
                        v = b.b;
                        break;
                    }
                }
            }
            if (u < 0 || v < 0) return null;
            int offset = g1.atoms.size();
            for (int i = 0; i < offset; i++) {
                var a = g1.atoms.get(i);
                g1.addAtom(a.symbol, a.aromatic, a.charge, a.explicitH, a.bracketed);
            }
            int origBonds = g1.bonds.size();
            for (int i = 0; i < origBonds; i++) {
                var b = g1.bonds.get(i);
                g1.addBond(b.a + offset, b.b + offset, b.order);
            }
            g1.addBond(u, u + offset, 1);
            g1.addBond(v, v + offset, 1);
            return com.yourmod.chemlab.core.live.PureJavaSmilesLayout.toSmiles(g1);
        } catch (Throwable ignored) {}
        return null;
    }

    private static double computeEtherSolventMoles(Mixture mix) {
        double sum = 0.0;
        for (String eth : ETHER_SOLVENTS) {
            sum += mix.getMoles(eth);
        }
        return sum;
    }
}
