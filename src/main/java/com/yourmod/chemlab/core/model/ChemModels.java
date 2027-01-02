package com.yourmod.chemlab.core.model;

import javax.annotation.Nullable;
import java.util.Map;

public final class ChemModels {
    private ChemModels() {}

    /**
     * 化合物物性记录（对应 SQLite compounds 表）
     */
    public record CompoundInfo(
            String smiles,           // 规范化 SMILES（全局唯一键，如 "CCO"）
            String nameZh,           // 中文名（如 "乙醇"）
            String formula,          // 分子式（如 "C2H6O"）
            double molarMass,        // 摩尔质量 g/mol
            double boilingPointK,    // 沸点 K
            double meltingPointK,    // 熔点 K
            double density,          // 密度 g/cm³（用于分液漏斗判断上下层）
            double logP,             // 脂水分配系数（用于萃取、柱层析 Rf 计算）
            @Nullable Double pKa,    // 酸度系数（可空，用于酸碱洗成盐判定）
            int colorRgb,            // 液相/固相显示颜色 0xRRGGBB
            @Nullable String graph2d // 预计算的紧凑 2D 键线式顶点 JSON
    ) {
        public boolean isIonicSalt() {
            if ("[Fe+2].c1cc[cH-]c1.c1cc[cH-]c1".equals(smiles)) return false; // 二茂铁为中性夹心配合物，不按离子盐处理
            return smiles.contains(".") && smiles.contains("+") && smiles.contains("-");
        }

        /** 判断在给定温度下是否为气态 */
        public boolean isGasAt(double tempK) {
            return !isIonicSalt() && tempK >= boilingPointK;
        }

        /** 判断在给定温度下是否为固态（升华物到达气化点后仅判定为气态） */
        public boolean isSolidAt(double tempK) {
            return !isGasAt(tempK) && tempK < meltingPointK;
        }
    }

    /**
     * 化学反应记录（对应 SQLite reactions 表）
     */
    public record ReactionRecord(
            int id,
            String name,
            Map<String, Double> reactants, // SMILES -> 化学计量数
            Map<String, Double> products,  // SMILES -> 化学计量数
            @Nullable String catalyst,     // 所需催化剂（如 "H+", "Pd/C", "AlCl3"），可为空
            boolean waterSensitive,        // 是否怕水（格氏试剂/酰氯等）
            double minTempK,               // 最低反应温度 K
            double maxTempK,               // 最高反应温度 K
            double baseRateMolPerSec,      // 基准反应速率 mol/s
            double yieldRatio,             // 主产物产率 (0, 1]
            double enthalpyKjMol,          // 反应焓变 ΔH (kJ/mol，<0 放热，>0 吸热)
            boolean releasesGas,           // 是否产气（用于气泡粒子与密闭升压）
            String source                  // 来源标记：builtin / ord / live
    ) {}
}
