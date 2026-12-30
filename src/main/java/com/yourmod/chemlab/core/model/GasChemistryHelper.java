package com.yourmod.chemlab.core.model;

import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 实验室气体分类、钢瓶国标色标（参考 GB/T 7144）与钢瓶/试剂瓶容器准入规则。
 */
public final class GasChemistryHelper {
    private GasChemistryHelper() {}

    /** 常温气态阈值（20°C = 293.15 K） */
    public static final double ROOM_GAS_BP_THRESHOLD_K = 293.15;

    /**
     * 现实实验室中既可以浓水溶液形式装入玻璃试剂瓶（如浓盐酸、氢溴酸、氢碘酸、氨水、福尔马林），
     * 也可以无水纯气体形式装入高压钢瓶的物种集合。
     */
    private static final Set<String> AQUEOUS_BOTTLE_ALLOWED = Set.of(
            "Cl",  // 浓盐酸 / 无水 HCl
            "Br",  // 氢溴酸 / 无水 HBr
            "I",   // 氢碘酸 / 无水 HI
            "N",   // 氨水 / 液氨 NH3
            "C=O", // 福尔马林 / 甲醛气体
            "CN",  // 甲胺水溶液 / 无水甲胺
            "CNC", // 二甲胺水溶液 / 无水二甲胺
            "CCN"  // 乙胺水溶液 / 无水乙胺
    );

    /** 惰性保护气（可用于手套箱与 Schlenk 线无水无氧保护） */
    private static final Set<String> INERT_GASES = Set.of(
            "[Ar]",
            "N#N"
    );

    /** 钢瓶 UI 中提供快速切换/充装的标准实验室气源列表 */
    public record GasPreset(String smiles, String shortName, String fullName, int bodyColor, int bandColor, String category) {}

    public static final List<GasPreset> STANDARD_GASES = List.of(
            new GasPreset("[Ar]", "氩气 Ar", "高纯氩气 (Ar)", 0x8C98A4, 0x1F9D55, "惰性保护气"),
            new GasPreset("N#N", "氮气 N2", "高纯氮气 (N2)", 0x262B32, 0xF2C94C, "惰性保护气"),
            new GasPreset("[H][H]", "氢气 H2", "高纯氢气 (H2)", 0x1E6B3A, 0xE53935, "易燃还原气"),
            new GasPreset("O=O", "氧气 O2", "高纯氧气 (O2)", 0x2B93D1, 0x22262C, "助燃氧化气"),
            new GasPreset("O=C=O", "CO2", "二氧化碳 (CO2)", 0xD2DCE6, 0x22262C, "压缩液化气"),
            new GasPreset("ClCl", "氯气 Cl2", "氯气 (Cl2)", 0x6B8E23, 0xF5F5DC, "剧毒氧化气"),
            new GasPreset("Cl", "HCl气", "无水氯化氢 (HCl)", 0x626C78, 0xF2994A, "酸性腐蚀气"),
            new GasPreset("N", "氨气 NH3", "无水液氨 (NH3)", 0xE2B422, 0x22262C, "碱性刺激气"),
            new GasPreset("CN", "甲胺", "无水甲胺 (CH3NH2)", 0x8F4D2A, 0xF2C94C, "易燃液化胺气"),
            new GasPreset("C=C", "乙烯", "乙烯 (C2H4)", 0x7A3B2E, 0xF2994A, "易燃烯烃气"),
            new GasPreset("C=CC", "丙烯", "丙烯 (C3H6)", 0x7A3B2E, 0xE8C547, "易燃烯烃气"),
            new GasPreset("C#C", "乙炔", "溶解乙炔 (C2H2)", 0xECEFF4, 0xD9383A, "易燃炔烃气"),
            new GasPreset("C=CC=C", "丁二烯", "1,3-丁二烯 (C4H6)", 0x854434, 0xF2C94C, "易燃二烯气"),
            new GasPreset("C", "甲烷 CH4", "高纯甲烷 (CH4)", 0x7A3B2E, 0xE53935, "易燃烷烃气"),
            new GasPreset("C1CO1", "环氧乙烷", "环氧乙烷 (C2H4O)", 0x8B4A3B, 0xE8D24A, "易燃有毒气"),
            new GasPreset("O=S=O", "SO2", "二氧化硫 (SO2)", 0x4E5A68, 0xF2C94C, "有毒腐蚀气"),
            new GasPreset("[C-]#[O+]", "CO", "一氧化碳 (CO)", 0xC6CFD8, 0xD9383A, "剧毒可燃气"),
            new GasPreset("S", "H2S", "硫化氢 (H2S)", 0xD5DCE3, 0xE8B923, "剧毒腐蚀气"),
            new GasPreset("O=[O+][O-]", "臭氧 O3", "臭氧 (O3)", 0x3A86C8, 0xF2C94C, "强氧化气体"),
            new GasPreset("FB(F)F", "BF3", "三氟化硼 (BF3 路易斯酸气)", 0x5E6C7A, 0xE8B923, "剧毒路易斯酸气"),
            new GasPreset("ClB(Cl)Cl", "BCl3", "三氯化硼 (BCl3 路易斯酸气)", 0x526573, 0xD96B27, "腐蚀路易斯酸气"),
            new GasPreset("B.B", "乙硼烷", "乙硼烷 (B2H6 剧毒自燃气)", 0x4E6860, 0xD9383A, "剧毒自燃气体")
    );

    /** 判断某 SMILES 在常温（20°C）下是否为可装入高压气体钢瓶的稳定气体 */
    public static boolean isGasSpecies(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return false;
        // 瞬态卡宾（如 :CH2、:CCl2）、苯炔、亚氯酸、亚硝酸及剧爆纯态重氮甲烷严禁充装进高压气体钢瓶
        if (UnstableSpeciesHelper.isForbiddenInGasCylinder(smiles)) return false;
        if (INERT_GASES.contains(smiles)) return true;
        for (GasPreset p : STANDARD_GASES) {
            if (p.smiles.equals(smiles)) return true;
        }
        Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(smiles);
        return info.isPresent() && info.get().boilingPointK() < ROOM_GAS_BP_THRESHOLD_K;
    }

    /**
     * 判断某 SMILES 是否为“纯气体”（不可用普通玻璃试剂瓶装盛，必须装入高压气体钢瓶）。
     * 浓盐酸、氢溴酸、氢碘酸、氨水、福尔马林等常规水溶液仍允许玻璃试剂瓶盛装。
     */
    public static boolean isStrictPureGas(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return false;
        if (AQUEOUS_BOTTLE_ALLOWED.contains(smiles)) return false;
        return isGasSpecies(smiles);
    }

    /** 是否为可与水形成高沸点/氢键水合溶液的常规气态酸碱或醛（如 HCl、HBr、HI、NH3、甲醛、甲胺） */
    public static boolean isAqueousBottleSolute(@Nullable String smiles) {
        return smiles != null && AQUEOUS_BOTTLE_ALLOWED.contains(smiles);
    }

    /**
     * 判断该组分在当前混合体系与有效沸点下是否属于“常规 20°C 水冷无法冷凝液化的不凝气体”。
     * - 有效沸点 < 12°C (285.15 K) 且不是被水充分溶解的水合酸/碱/甲醛 -> true
     * - 注意：永久气体如 N2/H2/CO2/SO2/CO/O2/CH4/B2H6/BF3 等在任何无深冷条件下均无法被水冷回流
     */
    public static boolean isTapWaterNonCondensable(@Nullable String smiles, double effectiveBpK, @Nullable Mixture mix) {
        if (smiles == null || smiles.isBlank()) return false;
        if (mix != null && isAqueousBottleSolute(smiles)) {
            double waterMol = mix.getMoles(Mixture.WATER_SMILES);
            double solMol = Math.max(Mixture.EPSILON_MOLES, mix.getMoles(smiles));
            if (waterMol > 1e-4 && waterMol >= solMol * 0.5) {
                return false;
            }
        }
        return effectiveBpK < 285.15 || isStrictPureGas(smiles);
    }

    /** 判断是否为惰性保护气（高纯 Ar 或 N2） */
    public static boolean isInertGas(@Nullable String smiles) {
        return smiles != null && INERT_GASES.contains(smiles);
    }

    /** 获取钢瓶瓶身主色（RGB） */
    public static int getCylinderBodyColor(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return 0x6C7A89;
        for (GasPreset p : STANDARD_GASES) {
            if (p.smiles.equals(smiles)) return p.bodyColor;
        }
        return 0x5C6F82;
    }

    /** 获取钢瓶肩部色环颜色（RGB） */
    public static int getCylinderBandColor(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return 0xAAB7C4;
        for (GasPreset p : STANDARD_GASES) {
            if (p.smiles.equals(smiles)) return p.bandColor;
        }
        return 0xF2C94C;
    }

    /** 获取气体分类标签 */
    public static String getGasCategory(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return "空钢瓶";
        for (GasPreset p : STANDARD_GASES) {
            if (p.smiles.equals(smiles)) return p.category;
        }
        return isGasSpecies(smiles) ? "特种压缩气体" : "非气态介质";
    }

    /** 获取气体友好中文名称 */
    public static String getGasDisplayName(@Nullable String smiles) {
        if (smiles == null || smiles.isBlank()) return "空钢瓶";
        for (GasPreset p : STANDARD_GASES) {
            if (p.smiles.equals(smiles)) return p.fullName;
        }
        return ChemDatabase.getInstance().getCompound(smiles)
                .map(c -> c.nameZh() + " (" + c.formula() + ")")
                .orElse(smiles);
    }

    /** 判断某反应是否属于强水氧敏感反应（在手套箱或惰性气体保护下获益显著） */
    public static boolean isAirMoistureSensitive(ChemModels.ReactionRecord rxn) {
        if (rxn == null) return false;
        if (rxn.waterSensitive()) return true;
        if (rxn.catalyst() != null && (rxn.catalyst().contains("Pd") || rxn.catalyst().equals("AlCl3"))) {
            return true;
        }
        for (String s : rxn.reactants().keySet()) {
            if (s.equals("[Mg]") || s.equals("[Na]") || s.contains("[Mg]")
                    || s.contains("[AlH4-]") || s.contains("[Li]")) {
                return true;
            }
        }
        return false;
    }

    /** 判断是否为极度水氧敏感体系（格氏/金属钠/氢化铝锂等） */
    public static boolean isStrictlyAirSensitive(ChemModels.ReactionRecord rxn) {
        if (rxn == null) return false;
        for (String s : rxn.reactants().keySet()) {
            if (s.equals("[Mg]") || s.equals("[Na]") || s.contains("[Mg]") || s.contains("[AlH4-]")) {
                return true;
            }
        }
        return false;
    }
}
