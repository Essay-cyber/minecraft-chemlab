package com.yourmod.chemlab.core.model;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 创造模式物品栏分子唯一数据源（纯 Java，无 Minecraft/Forge 依赖）：
 * 同时供 ModCreativeTabs 生成创造栏物品，以及 RealisticSynthesisManager 构建“无需表征即可识别的基准分子集合”。
 * 彻底消除创造栏懒加载导致服务端集合为空、或两份清单漂移的风险。
 */
public final class CreativeReagentCatalog {
    private CreativeReagentCatalog() {}

    /** 创造模式液/固试剂栏条目 */
    public sealed interface ReagentEntry permits Single, Solution, DryIce {}

    /** 单组分试剂瓶 */
    public record Single(String smiles, double moles, String label) implements ReagentEntry {}

    /** 多组分商业溶液试剂瓶 */
    public record Solution(Map<String, Double> composition, String label) implements ReagentEntry {}

    /** 干冰物品占位（CO2(s)） */
    public record DryIce() implements ReagentEntry {}

    /** 4. 液体试剂栏（与 ModCreativeTabs 原先顺序 100% 一致） */
    public static final List<ReagentEntry> LIQUID_ENTRIES = List.of(
            // 水、无机液态强酸、氧化还原液与常用浓水溶液
            new Single("O", 2.0, "水"),
            new Single("O=S(=O)(O)O", 1.0, "浓硫酸 (H2SO4)"),
            new Solution(Map.of("Cl", 1.0, "O", 2.0), "浓盐酸 (HCl)"),
            new Single("[O-][Cl+3]([O-])([O-])O", 1.0, "高氯酸 (HClO4)"),
            new Single("O=S(=O)(O)C(F)(F)F", 0.5, "三氟甲磺酸 (TfOH)"),
            new Single("F[B-](F)(F)F.[H+]", 1.0, "氟硼酸 (HBF4 超强酸)"),
            new Single("O=P(O)(O)O", 1.0, "浓磷酸 (H3PO4)"),
            new Single("O=[N+]([O-])O", 1.0, "浓硝酸 (HNO3)"),
            new Solution(Map.of("Br", 1.0, "O", 2.0), "氢溴酸 (HBr)"),
            new Solution(Map.of("I", 1.0, "O", 2.0), "氢碘酸 (HI)"),
            new Single("OO", 1.0, "过氧化氢 (H2O2)"),
            new Solution(Map.of("N", 2.0, "O", 2.0), "氨水 (NH3·H2O)"),
            new Single("NN", 1.0, "水合肼 (N2H4)"),
            new Single("NO", 1.0, "羟胺 (NH2OH)"),
            new Solution(Map.of("C=O", 1.0, "O", 2.0), "福尔马林 (甲醛水溶液)"),
            new Solution(Map.of("CN", 1.0, "O", 2.0), "甲胺水溶液 (CH3NH2)"),
            new Solution(Map.of("CNC", 1.0, "O", 2.0), "二甲胺水溶液"),

            // 醇类与多元醇液体
            new Single("CO", 1.0, "甲醇"),
            new Single("CCO", 1.0, "乙醇"),
            new Single("CCCO", 1.0, "正丙醇"),
            new Single("CC(C)O", 1.0, "异丙醇"),
            new Single("CCCCO", 1.0, "正丁醇"),
            new Single("CC(C)CCO", 1.0, "异戊醇"),
            new Single("CC(C)(C)O", 1.0, "叔丁醇"),
            new Single("OC1CCCCC1", 1.0, "环己醇"),
            new Single("OCCO", 1.0, "乙二醇"),
            new Single("OCC(O)CO", 1.0, "甘油 / 丙三醇"),
            new Single("OCc1ccccc1", 1.0, "苯甲醇"),

            // 常用有机溶剂与有机碱
            new Single("CCCCC", 1.0, "正戊烷 (Pentane)"),
            new Single("CCCCCC", 1.0, "正己烷 (Hexane)"),
            new Single("CCOCC", 1.0, "乙醚"),
            new Single("C1CCOC1", 1.0, "无水四氢呋喃 (THF)"),
            new Single("ClCCl", 1.0, "二氯甲烷 (DCM)"),
            new Single("ClC(Cl)Cl", 1.0, "氯仿"),
            new Single("CCOC(C)=O", 1.0, "乙酸乙酯"),
            new Single("COC(=O)OC", 1.0, "碳酸二甲酯 (DMC / 绿色酯交换试剂)"),
            new Single("CCOC(=O)OCC", 1.0, "碳酸二乙酯 (DEC / 酯交换试剂)"),
            new Single("c1ccccc1", 1.0, "苯"),
            new Single("Cc1ccccc1", 1.0, "甲苯"),
            new Single("Cc1ccc(C)cc1", 1.0, "对二甲苯"),
            new Single("COc1ccccc1", 1.0, "苯甲醚"),
            new Single("CC(C)=O", 1.0, "丙酮"),
            new Single("O=C1CCCCC1", 1.0, "环己酮"),
            new Single("CC#N", 1.0, "乙腈 (MeCN)"),
            new Single("CN(C)C=O", 1.0, "无水 N,N-二甲基甲酰胺 (DMF)"),
            new Single("CS(C)=O", 1.0, "二甲基亚砜 (DMSO)"),
            new Single("CSC", 1.0, "二甲基硫醚 (DMS / 臭氧化还原剂)"),
            new Single("c1ccncc1", 1.0, "吡啶 (Pyridine)"),
            new Single("CCN(CC)CC", 1.0, "三乙胺 (Et3N)"),
            new Single("C1CCNC1", 1.0, "吡咯烷 (Stork 烯胺试剂)"),
            new Single("CC(C)NC(C)C", 1.0, "二异丙胺 (i-Pr2NH)"),
            new Single("CCN(C(C)C)C(C)C", 1.0, "N,N-二异丙基乙胺 (DIPEA 非亲核碱)"),
            new Single("C[Si](C)(C)N[Si](C)(C)C", 1.0, "六甲基二硅氮烷 (HMDS)"),
            new Single("C1CCC2=NCCCN2CC1", 1.0, "DBU (非亲核强有机碱)"),

            // 有机锂超强碱与氨基锂强碱溶液瓶（Sure/Seal 无水隔膜溶液规格）
            new Solution(Map.of("[Li][CH2]CCC", 1.0, "CCCCCC", 1.5), "正丁基锂 (n-BuLi, 2.5M 正己烷液)"),
            new Solution(Map.of("[Li][C](C)(C)C", 1.0, "CCCCC", 2.0), "叔丁基锂 (t-BuLi, 1.7M 正戊烷液)"),
            new Solution(Map.of("[Li][CH](C)CC", 1.0, "C1CCCCC1", 1.5), "仲丁基锂 (s-BuLi, 1.4M 环己烷液)"),
            new Solution(Map.of("[Li][CH3]", 1.0, "CCOCC", 1.5), "甲基锂 (MeLi, 1.6M 乙醚液)"),
            new Solution(Map.of("[Li][c]1ccccc1", 1.0, "CCOCC", 1.5), "苯基锂 (PhLi, 1.8M 乙醚液)"),
            new Solution(Map.of("CC(C)[N-]C(C)C.[Li+]", 1.0, "C1CCOC1", 1.5), "二异丙基氨基锂 (LDA, 2.0M THF液)"),
            new Solution(Map.of("C[Si](C)(C)[N-][Si](C)(C)C.[Li+]", 1.0, "C1CCOC1", 1.5), "双(三甲基硅基)氨基锂 (LiHMDS, 1M THF液)"),
            new Solution(Map.of("C[Si](C)(C)[N-][Si](C)(C)C.[Na+]", 1.0, "C1CCOC1", 1.5), "双(三甲基硅基)氨基钠 (NaHMDS, 1M THF液)"),
            new Solution(Map.of("C[Si](C)(C)[N-][Si](C)(C)C.[K+]", 1.0, "C1CCOC1", 1.5), "双(三甲基硅基)氨基钾 (KHMDS, 1M THF液)"),
            new Solution(Map.of("C=[N+]=[N-]", 0.5, "CCOCC", 2.0), "重氮甲烷乙醚液 (CH2N2 / 易爆卡宾前体)"),
            new Single("CCOC(=O)C=[N+]=[N-]", 1.0, "重氮乙酸乙酯 (卡宾前体)"),
            new Solution(Map.of("CC(C)[CH2][AlH][CH2]C(C)C", 1.0, "CCCCCC", 1.5), "二异丁基氢化铝 (DIBAL-H, 1M 己烷液)"),

            // 液态羧酸、酸酐、酰氯、卤化剂与保护试剂
            new Single("O=CO", 1.0, "甲酸"),
            new Single("CC(=O)O", 1.0, "乙酸"),
            new Single("O=C(O)C(F)(F)F", 1.0, "三氟乙酸 (TFA 脱Boc酸)"),
            new Single("CCC(=O)O", 1.0, "丙酸"),
            new Single("CCCC(=O)O", 1.0, "正丁酸"),
            new Single("C=CC(=O)O", 1.0, "丙烯酸"),
            new Single("CC(=O)OC(C)=O", 1.0, "乙酸酐"),
            new Single("O=C(Cl)c1ccccc1", 1.0, "苯甲酰氯"),
            new Single("O=C(Cl)C(=O)Cl", 1.0, "草酰氯 ((COCl)2 / Swern)"),
            new Single("O=S(Cl)Cl", 1.0, "氯化亚砜 (SOCl2)"),
            new Single("O=P(Cl)(Cl)Cl", 1.0, "三氯氧磷 (POCl3 / Vilsmeier)"),
            new Single("[Cl][Ti]([Cl])([Cl])[Cl]", 1.0, "四氯化钛 (TiCl4 / McMurry)"),
            new Single("CC[O+](CC)[B-](F)(F)F", 1.0, "三氟化硼乙醚络合物 (BF3·OEt2)"),
            new Solution(Map.of("ClB(Cl)Cl", 1.0, "ClCCl", 1.5), "三氯化硼 (BCl3, 1M 二氯甲烷液)"),
            new Single("BrB(Br)Br", 1.0, "三溴化硼 (BBr3 脱甲基王牌)"),
            new Solution(Map.of("[BH3-][O+]1CCCC1", 1.0, "C1CCOC1", 1.5), "硼烷-四氢呋喃络合物 (BH3·THF, 1M)"),
            new Single("COB(OC)OC", 1.0, "硼酸三甲酯 (B(OMe)3)"),
            new Single("BrBr", 1.0, "液溴 (Br2)"),
            new Single("BrP(Br)Br", 1.0, "三溴化磷 (PBr3)"),
            new Single("ClP(Cl)Cl", 1.0, "三氯化磷 (PCl3)"),
            new Single("CCOP(OCC)OCC", 1.0, "亚磷酸三乙酯 (P(OEt)3 / Arbuzov)"),
            new Single("CCOC(=O)CP(=O)(OCC)OCC", 1.0, "膦酰基乙酸三乙酯 (HWE 试剂)"),
            new Single("C[Si](C)(C)Cl", 1.0, "三甲基氯硅烷 (TMSCl)"),
            new Single("C1=COCCC1", 1.0, "3,4-二氢吡喃 (DHP / THP 保护)"),
            new Single("SCCS", 1.0, "1,2-乙二硫醇 (缩硫醛/缩硫酮)"),
            new Single("SCCCS", 1.0, "1,3-丙二硫醇 (Corey-Seebach 缩硫醛)"),

            // 液态卤代烃、醛酮、活性亚甲基、烯炔与芳香液态前体
            new Single("CI", 1.0, "碘甲烷 (MeI)"),
            new Single("ICI", 1.0, "二碘甲烷 (CH2I2 / Simmons-Smith)"),
            new Single("BrC(Br)Br", 1.0, "溴仿 (CHBr3 / 二溴卡宾前体)"),
            new Single("CCOC(=O)CC#N", 1.0, "氰乙酸乙酯 (活性亚甲基)"),
            new Single("N#CCc1ccccc1", 1.0, "苯乙腈 (苄基活性氢)"),
            new Single("CCBr", 1.0, "溴乙烷"),
            new Single("CCOC(=O)CBr", 1.0, "溴乙酸乙酯"),
            new Single("CCOC(=O)CCl", 1.0, "氯乙酸乙酯 (Darzens 试剂)"),
            new Single("ClCc1ccccc1", 1.0, "苄基氯"),
            new Single("BrCc1ccccc1", 1.0, "苄基溴 (BnBr)"),
            new Single("C[N+](=O)[O-]", 1.0, "硝基甲烷 (Henry/Michael)"),
            new Single("C=CC(=O)OC", 1.0, "丙烯酸甲酯 (Baylis-Hillman)"),
            new Single("C=CC#N", 1.0, "丙烯腈 (Michael 受体)"),
            new Single("O=C1C=CCCC1", 1.0, "2-环己烯-1-酮 (共轭加成底物)"),
            new Single("C=CCOc1ccccc1", 1.0, "烯丙基苯基醚 (Claisen 重排)"),
            new Single("C=CCOCC=C", 1.0, "二烯丙基醚 (Grubbs RCM)"),
            new Single("CN(C)c1ccccc1", 1.0, "N,N-二甲基苯胺 (Vilsmeier 底物)"),
            new Single("NCCc1ccccc1", 1.0, "2-苯乙胺 (Pictet-Spengler)"),
            new Single("Brc1ccccc1", 1.0, "溴苯"),
            new Single("COc1ccc(Br)cc1", 1.0, "4-溴苯甲醚"),
            new Single("Ic1ccccc1", 1.0, "碘苯"),
            new Single("BrC1CCCCC1", 1.0, "溴代环己烷"),
            new Single("CC(C)(C)Br", 1.0, "叔丁基溴"),
            new Single("CC=O", 1.0, "乙醛"),
            new Single("CCC=O", 1.0, "丙醛"),
            new Single("CC(C)C=O", 1.0, "异丁醛"),
            new Single("O=Cc1ccccc1", 1.0, "苯甲醛"),
            new Single("O=Cc1ccccc1O", 1.0, "水杨醛"),
            new Single("CC(=O)c1ccccc1", 1.0, "苯乙酮"),
            new Single("C=CC(C)=O", 1.0, "甲基乙烯基酮 (MVK)"),
            new Single("CCOC(=O)CC(C)=O", 1.0, "乙酰乙酸乙酯"),
            new Single("CCOC(=O)CC(=O)OCC", 1.0, "丙二酸二乙酯"),
            new Single("CC(=O)CC(C)=O", 1.0, "乙酰丙酮"),
            new Single("CC(=O)CCC(C)=O", 1.0, "2,5-己二酮"),
            new Single("C1=CCC=C1", 1.0, "环戊二烯"),
            new Single("c1ccoc1", 1.0, "呋喃"),
            new Single("c1cc[nH]c1", 1.0, "吡咯 (富电子五元杂芳环)"),
            new Single("C=Cc1ccccc1", 1.0, "苯乙烯"),
            new Single("C#Cc1ccccc1", 1.0, "苯乙炔"),
            new Single("Nc1ccccc1", 1.0, "苯胺"),
            new Single("NNc1ccccc1", 1.0, "苯肼")
    );

    /** 5. 固体试剂栏（不含催化剂包；顺序与 ModCreativeTabs 原先一致） */
    public static final List<ReagentEntry> SOLID_ENTRIES = List.of(
            // 碱土/碱金属氧化物、氢氧化物、碳酸盐、碳化物与强碱
            new Single("[Ca+2].[O-2]", 2.0, "氧化钙 / 生石灰 (CaO)"),
            new Single("[Ca+2].[OH-].[OH-]", 1.0, "氢氧化钙 / 熟石灰 (Ca(OH)2)"),
            new Single("[Ca+2].O=C([O-])[O-]", 2.0, "碳酸钙 (CaCO3)"),
            new Single("[Ca+2].[C-]#[C-]", 1.0, "碳化钙 / 电石 (CaC2)"),
            new Single("[Mg+2].[O-2]", 1.0, "氧化镁 (MgO)"),
            new Single("[Na+].[Na+].[O-2]", 1.0, "氧化钠 (Na2O)"),
            new Single("[Na+].[H-]", 1.0, "氢化钠 (NaH / 离子型非亲核碱)"),
            new Single("[H-].[K+]", 1.0, "氢化钾 (KH / 离子型非亲核超强碱)"),
            new Single("[H-].[Li+]", 1.0, "氢化锂 (LiH / 离子型非亲核碱)"),
            new Single("[Ca+2].[H-].[H-]", 1.0, "氢化钙 (CaH2 / 离子型碱与干燥剂)"),
            new Single("[NH2-].[Na+]", 1.0, "氨基钠 (NaNH2 / Chichibabin)"),
            new Single("CC(C)(C)[O-].[K+]", 1.0, "叔丁醇钾 (KOtBu)"),
            new Single("C[Si](C)(C)[N-][Si](C)(C)C.[Li+]", 1.0, "无水 LiHMDS 固体"),
            new Single("N#CCC#N", 1.0, "丙二腈 (活性亚甲基固体)"),
            new DryIce(),
            new Single("[Na+].[OH-]", 1.0, "氢氧化钠 (NaOH)"),
            new Single("[K+].[OH-]", 1.0, "氢氧化钾 (KOH)"),
            new Single("[Li+].[OH-]", 1.0, "氢氧化锂 (LiOH)"),
            new Single("CC[O-].[Na+]", 1.0, "乙醇钠 (NaOEt)"),
            new Single("C[O-].[Na+]", 1.0, "甲醇钠 (NaOMe)"),
            new Single("O=C([O-])[O-].[K+].[K+]", 1.0, "碳酸钾 (K2CO3)"),
            new Single("O=C([O-])[O-].[Na+].[Na+]", 1.0, "碳酸钠 (Na2CO3)"),
            new Single("O=C([O-])O.[Na+]", 1.0, "碳酸氢钠 (NaHCO3)"),
            new Single("CC(=O)[O-].[Na+]", 1.0, "乙酸钠 (NaOAc)"),

            // 干燥剂、无机卤盐与常用无机盐
            new Single("O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3", 1.0, "十氧化四磷 (P4O10 / 五氧化二磷)"),
            new Single("[Ca+2].[Cl-].[Cl-]", 2.0, "无水氯化钙 (CaCl2)"),
            new Single("[Mg+2].[O-]S(=O)(=O)[O-]", 2.0, "无水硫酸镁 (MgSO4)"),
            new Single("[Na+].[Na+].[O-]S(=O)(=O)[O-]", 2.0, "无水硫酸钠 (Na2SO4)"),
            new Single("[Mg+2].[Cl-].[Cl-]", 1.0, "无水氯化镁 (MgCl2)"),
            new Single("Cl[Zn]Cl", 1.0, "无水氯化锌 (ZnCl2)"),
            new Single("Cl[Fe]Cl", 1.0, "无水氯化亚铁 (FeCl2 / 二茂铁)"),
            new Single("Cl[Fe](Cl)Cl", 1.0, "无水三氯化铁 (FeCl3)"),
            new Single("Cl[Al](Cl)Cl", 1.0, "无水三氯化铝 (AlCl3)"),
            new Single("IB(I)I", 1.0, "三碘化硼 (BI3 超强路易斯酸)"),
            new Single("OB(O)O", 1.0, "硼酸 (H3BO3)"),
            new Single("O=BOB=O", 1.0, "三氧化二硼 (B2O3)"),
            new Single("[Cu+2].[O-]S(=O)(=O)[O-]", 2.0, "无水硫酸铜 (CuSO4)"),
            new Single("[Cu+2].[OH-].[OH-]", 1.0, "氢氧化铜 (Cu(OH)2)"),
            new Single("O=N[O-].[Na+]", 1.0, "亚硝酸钠 (NaNO2)"),
            new Single("[C-]#N.[Na+]", 1.0, "氰化钠 (NaCN)"),
            new Single("[I-].[K+]", 1.0, "碘化钾 (KI)"),
            new Single("[I-].[Na+]", 1.0, "碘化钠 (NaI)"),
            new Single("[N-]=[N+]=[N-].[Na+]", 1.0, "叠氮化钠 (NaN3)"),
            new Single("F[B-](F)(F)F.[Na+]", 1.0, "氟硼酸钠 (NaBF4)"),
            new Single("[K+].[O-][Cl+2]([O-])[O-]", 1.0, "氯酸钾 (KClO3)"),
            new Single("[Cl-].[NH4+]", 1.0, "氯化铵 (NH4Cl)"),
            new Single("O=S([O-])[O-].[Na+].[Na+]", 1.0, "亚硫酸钠 (Na2SO3)"),
            new Single("[Fe+2].[S-2]", 1.0, "硫化亚铁 (FeS)"),

            // 金属单质、过渡金属氧化物与固态氧化还原剂
            new Single("[Na]", 2.0, "金属钠 (Na)"),
            new Single("[Li]", 2.0, "金属锂 (Li)"),
            new Single("[K]", 2.0, "金属钾 (K)"),
            new Single("[Mg]", 1.0, "镁屑 (Mg)"),
            new Single("[Zn]", 2.0, "锌粉 (Zn)"),
            new Single("[Fe]", 2.0, "还原铁粉 (Fe)"),
            new Single("[Al]", 2.0, "金属铝粉 (Al)"),
            new Single("[Cu]", 2.0, "铜粉 (Cu)"),
            new Single("[Cu+2].[O-2]", 1.0, "氧化铜 (CuO)"),
            new Single("[Cu+].[Cu+].[O-2]", 1.0, "氧化亚铜 (Cu2O)"),
            new Single("O=[Mn]=O", 1.0, "二氧化锰 (MnO2)"),
            new Single("[Ag+].[Ag+].[O-2]", 1.0, "氧化银 (Ag2O)"),
            new Single("[Ag+].[O-][N+](=O)[O-]", 1.0, "硝酸银 (AgNO3)"),
            new Single("Cl[Sn]Cl", 1.0, "氯化亚锡 (SnCl2)"),
            new Single("[K+].[O]=[Mn](=[O])(=[O])[O-]", 1.0, "高锰酸钾 (KMnO4)"),
            new Single("[K+].[K+].[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]", 1.0, "重铬酸钾 (K2Cr2O7)"),
            new Single("[O]=[Cr](=[O])=[O]", 1.0, "三氧化铬 (CrO3)"),
            new Single("O=[Cr](=O)([O-])Cl.[nH+]1ccccc1", 1.0, "氯铬酸吡啶盐 (PCC)"),
            new Single("II", 1.0, "单质碘 (I2)"),
            new Single("[BH4-].[Na+]", 1.0, "硼氢化钠 (NaBH4)"),
            new Single("[AlH4-].[Li+]", 1.0, "氢化铝锂 (LiAlH4)"),
            new Single("O=C(OO)c1cccc(Cl)c1", 1.0, "间氯过氧苯甲酸 (mCPBA)"),
            new Single("O=C1CCC(=O)N1Br", 1.0, "N-溴代丁二酰亚胺 (NBS)"),
            new Single("O=C1CCC(=O)N1Cl", 1.0, "N-氯代丁二酰亚胺 (NCS)"),
            new Single("CC(C)(C#N)N=NC(C)(C)C#N", 0.5, "偶氮二异丁腈 (AIBN 自由基引发剂)"),
            new Single("O=C(OOC(=O)c1ccccc1)c1ccccc1", 0.5, "过氧化苯甲酰 (BPO 自由基引发剂)"),
            new Single("O=C(c1ccccc1)c1ccccc1", 1.0, "二苯甲酮 (光敏剂/光偶联底物)"),
            new Single("c1ccc(P(c2ccccc2)c2ccccc2)cc1", 1.0, "三苯基膦 (PPh3 配体/Wittig/Appel)"),
            new Single("C[P+](c1ccccc1)(c1ccccc1)c1ccccc1.[I-]", 1.0, "甲基三苯基碘化鏻 (Wittig 季鏻盐)"),
            new Single("CC1(C)CCCC(C)(C)N1[O]", 0.5, "TEMPO (催化氧化自由基)"),
            new Single("[O]=[Os](=[O])(=[O])=[O]", 0.5, "四氧化锇 (OsO4 顺式双羟化)"),
            new Single("[Na+].[O-][I+3]([O-])([O-])[O-]", 1.0, "高碘酸钠 (NaIO4 邻二醇断裂)"),
            new Single("[Na+].[O-][Cl+][O-]", 1.0, "亚氯酸钠 (NaClO2 Pinnick 氧化)"),
            new Single("[Na+].[O-]Cl", 1.0, "次氯酸钠 (NaClO)"),
            new Single("O=[Se]=O", 1.0, "二氧化硒 (SeO2 Riley 氧化)"),
            new Single("CC(C)[O][Al]([O]C(C)C)[O]C(C)C", 1.0, "异丙醇铝 (MPV/Oppenauer/Tishchenko)"),
            new Single("[Cu+].[I-]", 1.0, "碘化亚铜 (CuI / Gilman 铜锂)"),
            new Single("CC(=O)[O][Hg][O]C(C)=O", 1.0, "乙酸汞 (Hg(OAc)2 羟汞化)"),
            new Single("C(=NC1CCCCC1)=NC1CCCCC1", 1.0, "DCC (酰胺脱水缩合剂)"),
            new Single("CCOC(=O)N=NC(=O)OCC", 1.0, "DEAD (Mitsunobu 光延试剂)"),
            new Single("BrC(Br)(Br)Br", 1.0, "四溴化碳 (CBr4 / Appel/Corey-Fuchs)"),
            new Single("C1CN2CCN1CC2", 1.0, "DABCO (Baylis-Hillman 催化剂)"),
            new Single("C[S+](C)C.[I-]", 1.0, "三甲基碘化锍 (Corey-Chaykovsky)"),
            new Single("CC(C)(C)[Si](C)(C)Cl", 1.0, "TBSCl (醇硅醚保护剂)"),
            new Single("CCCC[N+](CCCC)(CCCC)CCCC.[F-]", 1.0, "TBAF (脱 TBS 硅醚试剂)"),
            new Single("NC(N)=S", 1.0, "硫脲 (Hantzsch 噻唑合成)"),
            new Single("[S]", 1.0, "单质硫 (S8 / Gewald 噻吩)"),
            new Single("O=C(C(=O)c1ccccc1)c1ccccc1", 1.0, "联苯酰 (二苯羟乙酸重排)"),
            new Single("CC(C)(O)C(C)(C)O", 1.0, "频哪醇 (Pinacol 重排底物)"),

            // 固态有机酸、酚、胺、保护剂与合成砌块
            new Single("Cc1ccc(S(=O)(=O)O)cc1", 0.5, "对甲苯磺酸 (TsOH)"),
            new Single("O=C(O)C(=O)O", 1.0, "草酸"),
            new Single("O=C(O)CC(=O)O", 1.0, "丙二酸"),
            new Single("O=C1C=CC(=O)O1", 1.0, "顺丁烯二酸酐"),
            new Single("O=C(O)c1ccccc1", 1.0, "苯甲酸"),
            new Single("O=C(O)c1ccccc1O", 1.0, "水杨酸"),
            new Single("O=C(O)c1ccccc1C(=O)O", 1.0, "邻苯二甲酸"),
            new Single("O=C(O)CCCCC(=O)O", 1.0, "己二酸"),
            new Single("Oc1ccccc1", 1.0, "苯酚"),
            new Single("NCCCCCCN", 1.0, "1,6-己二胺"),
            new Single("NC(N)=O", 1.0, "尿素"),
            new Single("Nc1ccccc1N", 1.0, "邻苯二胺"),
            new Single("OB(O)c1ccccc1", 1.0, "苯硼酸"),
            new Single("c1ccc2ccccc2c1", 1.0, "萘"),
            new Single("CC(C)(C)OC(=O)OC(=O)OC(C)(C)C", 1.0, "Boc2O (氨基保护剂)"),
            new Single("C1CSCSC1", 1.0, "1,3-二噻烷 (极性反转缩硫醛)"),
            new Single("OCC(CO)(CO)CO", 1.0, "季戊四醇")
    );

    /** 气体钢瓶栏的预设 SMILES（避免离线测试类加载时触发 ChemDatabase/Forge 类） */
    private static final List<String> STANDARD_GAS_SMILES = List.of(
            "[Ar]", "N#N", "[H][H]", "O=O", "O=C=O", "ClCl", "Cl", "N", "CN",
            "C=C", "C=CC", "C#C", "C=CC=C", "C", "C1CO1", "O=S=O",
            "[C-]#[O+]", "S", "O=[O+][O-]", "FB(F)F", "ClB(Cl)Cl", "B.B"
    );

    private static final Set<String> CREATIVE_MOLECULE_SMILES;

    static {
        LinkedHashSet<String> set = new LinkedHashSet<>(STANDARD_GAS_SMILES);
        set.add("O=C=O"); // 干冰
        collectEntries(set, LIQUID_ENTRIES);
        collectEntries(set, SOLID_ENTRIES);
        CREATIVE_MOLECULE_SMILES = Collections.unmodifiableSet(set);
    }

    private static void collectEntries(Set<String> out, List<ReagentEntry> entries) {
        for (ReagentEntry e : entries) {
            if (e instanceof Single s) {
                out.add(s.smiles());
            } else if (e instanceof Solution sol) {
                out.addAll(sol.composition().keySet());
            } else if (e instanceof DryIce) {
                out.add("O=C=O");
            }
        }
    }

    /** 返回全部创造模式物品栏中预置的分子 SMILES（共 262 个去重条目） */
    public static Set<String> getCreativeMoleculeSmiles() {
        return CREATIVE_MOLECULE_SMILES;
    }
}
