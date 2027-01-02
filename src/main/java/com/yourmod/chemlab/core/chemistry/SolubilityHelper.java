package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.Mixture;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 实验室真实溶解度与固液相态分析引擎（基于「相似相溶」4 档溶剂极性模型）：
 * 1. 水相 (WATER): H2O
 * 2. 极性质子有机溶剂 (POLAR_PROTIC): 甲醇、乙醇、异丙醇、乙二醇、甘油、乙酸、甲酸等
 * 3. 极性非质子有机溶剂 (POLAR_APROTIC): 丙酮、THF、乙腈、乙酸乙酯、DMF、DMSO、吡啶、环己酮等
 * 4. 低极性/非极性有机溶剂 (NONPOLAR): 乙醚、二氯甲烷、氯仿、苯、甲苯、对二甲苯、己烷等
 *
 * 严格遵循真实有机/无机化学规律：
 * - 季戊四醇：溶于热水（冷水微溶），不溶于丙酮/乙醚/DCM/氯仿/苯/甲苯，极微溶于乙醇
 * - 离子盐（甲酸钙、NaCl、Na2CO3 等）：绝大多数溶于水但不溶于丙酮/非极性溶剂（特例：NaI 易溶于丙酮用于 Finkelstein 反应）
 * - 氨基酸（甘氨酸/丙氨酸）：两性离子内盐，溶于水，不溶于丙酮/醇/非极性有机溶剂
 * - 尿素：易溶于水、溶于甲醇/乙醇，几乎不溶于丙酮/乙醚/氯仿/甲苯
 * - 氢氧化钙：水中极微溶（且升温溶解度反降），不溶于任何有机溶剂
 * - 对苯二甲酸、尼龙-6,6 寡聚体：几乎不溶于所有常规溶剂
 * - 单质碘、TNT、二硝基苯、联苯、萘等：不溶于水，易溶于有机溶剂
 */
public final class SolubilityHelper {
    private SolubilityHelper() {}

    /** 1. 极性质子有机溶剂（醇类、多元醇、液态有机酸） */
    private static final Set<String> POLAR_PROTIC_SOLVENTS = Set.of(
            "CO", "CCO", "CCCO", "CC(C)O", "CCCCO", "CC(C)CCO", "CC(C)(C)O",
            "OC1CCCCC1", "OCCO", "OCC(O)CO", "OCc1ccccc1",
            "O=CO", "CC(=O)O", "CCC(=O)O", "CCCC(=O)O"
    );

    /** 2. 极性非质子有机溶剂（丙酮、THF、乙腈、乙酸乙酯、吡啶等） */
    private static final Set<String> POLAR_APROTIC_SOLVENTS = Set.of(
            "CC(C)=O", "C1CCOC1", "CC#N", "CCOC(C)=O",
            "CN(C)C=O", "CS(C)=O", "c1ccncc1", "O=C1CCCCC1",
            "CC(=O)OC(C)=O", "CCCCOC(C)=O"
    );

    /** 3. 低极性 / 非极性有机溶剂（乙醚、卤代烃、芳烃、烷烃） */
    private static final Set<String> NONPOLAR_SOLVENTS = Set.of(
            "CCOCC", "ClCCl", "ClC(Cl)Cl", "c1ccccc1", "Cc1ccccc1",
            "Cc1ccc(C)cc1", "CCCCCC", "CCCCC", "C1CCCCC1", "COc1ccccc1", "CCN(CC)CC",
            "Brc1ccccc1", "Ic1ccccc1", "CCc1ccccc1"
    );

    /** 商业水溶液/气体酸碱试剂介质（≥ -10°C 视为液相介质，避免被误判为瓶底未溶沉淀） */
    static final Set<String> AQUEOUS_ACID_OR_GAS_MEDIA = Set.of(
            "O=S(=O)(O)O", "Cl", "Br", "I", "O=[N+]([O-])O",
            "[O-][Cl+3]([O-])([O-])O", "O=S(=O)(O)C(F)(F)F", "O=P(O)(O)O",
            "OO", "N", "NN", "NO", "C=O", "CNC", "CN"
    );

    /** 常温本身为液态的浓酸/过氧化物/肼介质（在 isLiquidSolventAt 中跳过低温气体沸点拦截） */
    static final Set<String> LIQUID_ACID_OR_BASE_MEDIA = Set.of(
            "O=S(=O)(O)O", "O=[N+]([O-])O", "[O-][Cl+3]([O-])([O-])O",
            "O=S(=O)(O)C(F)(F)F", "O=P(O)(O)O", "OO", "NN"
    );

    /** 近室温低熔液体（仅 ≥ 20°C 视为液态；降温至冰浴时可正常凝固） */
    private static final Set<String> NEAR_ROOM_TEMP_LIQUIDS = Set.of(
            "CC(C)(C)O", "OC1CCCCC1"
    );

    /** 无论高压釜压强多高，均不作为液态溶解溶剂的永久气体 */
    static final Set<String> PERMANENT_GASES = Set.of(
            "[H][H]", "N#N", "[Ar]", "O=O", "[C-]#[O+]", "O=C=O",
            "C", "C=C", "C#C", "CC", "ClCl", "FF", "S", "O=S=O",
            "[N-]=[N+]=O", "[N]=O", "O=[N+][O-]", "B.B"
    );

    /** 气体酸碱/水溶液溶质（溶于水时属于溶质而非有机溶剂） */
    static final Set<String> AQUEOUS_GAS_SOLUTES = Set.of(
            "Cl", "Br", "I", "N", "NN", "NO", "C=O", "CNC", "CN"
    );

    /** 典型难溶于水及常规有机溶剂的无机沉淀、金属单质、氧化物与高晶格难溶聚合物 */
    private static final Set<String> UNIVERSALLY_INSOLUBLE = Set.of(
            "[Ca+2].O=C([O-])[O-]",                         // CaCO3
            "[Ag+].[Cl-]",                                  // AgCl
            "[Ag+].[Br-]",                                  // AgBr
            "[Ag+].[I-]",                                   // AgI
            "[Cu+2].[O-2]",                                 // CuO
            "[Cu+].[Cu+].[O-2]",                            // Cu2O
            "[Cu+2].[OH-].[OH-]",                           // Cu(OH)2
            "[Cu+].[I-]",                                   // CuI
            "O=[Mn]=O",                                     // MnO2
            "[Mn+2].[O-2]",                                 // MnO
            "O=[Cr]O[Cr]=O",                                // Cr2O3
            "[Ag+].[Ag+].[O-2]",                            // Ag2O
            "[Fe+2].[S-2]",                                 // FeS
            "[Mg+2].[O-2]",                                 // MgO
            "[O]=[Ti]=[O]",                                 // TiO2
            "[O]=[Zn]",                                     // ZnO
            "[F][Al]([F])[F]",                              // AlF3
            "[Al+3].[Li+].[O-2].[O-2]",                     // 铝酸锂
            "[Br-].[OH-].[Zn+2]",                           // 碱式溴化锌
            "O=C([O-])C(=O)[O-].[Ca+2]",                    // 草酸钙
            "O=S(=O)([O-])[O-].[Ca+2]",                     // 硫酸钙
            "[OH][Al]([OH])[OH]", "O[Al](O)O",              // Al(OH)3 白色絮状沉淀（兼容 DB 主键与旧写法）
            "[Fe]", "[Cu]", "[Zn]", "[Al]", "[Ag]", "[Mg]", "[Se]", // 常见难溶金属/类金属单质
            "O=C(O)c1ccc(C(=O)O)cc1",                       // 对苯二甲酸（极难溶于所有常规溶剂）
            "O=C(O)CCCCC(=O)NCCCCCCNC(=O)CCCCC(=O)O",       // 尼龙-6,6 寡聚体
            "O=C(NC1CCCCC1)NC1CCCCC1"                       // 二环己基脲 (DCU 副产物)
    );

    /** 三档水相溶解度温度曲线 */
    private enum WaterTempCurve {
        NORMAL,   // 绝大多数有机固体与 KNO3/K2Cr2O7/硼酸/季戊四醇：低温显著析晶、高温大幅增溶
        FLAT,     // NaCl/KCl/Na2SO4/NaBr/KBr/NaHCO3 等：温度变化温和
        INVERSE   // Ca(OH)2、Li2CO3 等逆溶解度：升温溶解度反而下降
    }

    /** 四档溶剂基准溶解度配置 (mol 溶质 / mol 溶剂 @ 25°C) */
    private record SolProfile(double water, double protic, double aprotic, double nonpolar, WaterTempCurve waterCurve) {
        SolProfile(double water, double protic, double aprotic, double nonpolar) {
            this(water, protic, aprotic, nonpolar, WaterTempCurve.NORMAL);
        }
    }

    /** 重点精细校准的经典化学试剂四档溶解度表（覆盖极性特例与经典实验试剂） */
    private static final Map<String, SolProfile> EXPLICIT_PROFILES = Map.ofEntries(
            // ---- 多元醇 / 氨基酸 / 尿素 / 强氢键极性固体（严禁误溶于丙酮与非极性溶剂！）----
            Map.entry("OCC(CO)(CO)CO", new SolProfile(0.015, 0.004, 0.0, 0.0)),           // 季戊四醇：冷水微溶、热水很易溶，不溶于丙酮/乙醚/苯/DCM！
            Map.entry("O=[N+]([O-])OCC(CO[N+](=O)[O-])(CO[N+](=O)[O-])CO[N+](=O)[O-]", new SolProfile(0.0, 0.002, 0.14, 0.004)), // 季戊四醇四硝酸酯 (PETN)：不溶于水，极微溶于乙醇，易溶于丙酮
            Map.entry("O=[N+]([O-])OCC(CO[N+](=O)[O-])O[N+](=O)[O-]", new SolProfile(0.001, 0.16, 0.35, 0.18)),                 // 丙三醇三硝酸酯 (GTN)：难溶于水，溶于乙醇/丙酮/乙醚
            Map.entry("O=[N+]([O-])OCCO[N+](=O)[O-]", new SolProfile(0.002, 0.22, 0.40, 0.24)),                                 // 乙二醇二硝酸酯 (EGDN)：难溶于水，溶于常规有机溶剂
            Map.entry("CCC(CO)(CO)CO", new SolProfile(0.35, 0.25, 0.08, 0.0)),            // 三羟甲基丙烷：易溶水/醇，略溶丙酮，不溶非极性
            Map.entry("CC(C)(CO)CO", new SolProfile(0.32, 0.28, 0.14, 0.01)),             // 新戊二醇：易溶水/醇，可溶丙酮，难溶烷烃
            Map.entry("NCC(=O)O", new SolProfile(0.06, 0.0, 0.0, 0.0)),                   // 甘氨酸（两性离子）：溶水，不溶于醇/丙酮/非极性溶剂
            Map.entry("CC(N)C(=O)O", new SolProfile(0.035, 0.0, 0.0, 0.0)),               // 丙氨酸（两性离子）：溶水，不溶于醇/丙酮/非极性溶剂
            Map.entry("NC(N)=O", new SolProfile(0.32, 0.12, 0.0, 0.0)),                   // 尿素：极易溶水、溶于甲醇/乙醇，几乎不溶于丙酮/乙醚/氯仿/苯
            Map.entry("OB(O)O", new SolProfile(0.016, 0.03, 0.0, 0.0)),                   // 硼酸：冷水微溶/热水易溶、溶于醇，不溶丙酮/非极性
            Map.entry("O=C(O)C(=O)O", new SolProfile(0.025, 0.12, 0.06, 0.0)),            // 草酸：溶水/醇/略溶丙酮，不溶苯/甲苯/氯仿
            Map.entry("O=C(O)CC(=O)O", new SolProfile(0.24, 0.20, 0.09, 0.0)),            // 丙二酸：易溶水/醇，略溶丙酮，不溶非极性

            // ---- 钙盐与特殊无机碱/盐（严格遵循真实溶解度）----
            Map.entry("[Ca+2].[OH-].[OH-]", new SolProfile(0.0005, 0.0, 0.0, 0.0, WaterTempCurve.INVERSE)), // 氢氧化钙：水中极微溶且升温溶解度降低，完全不溶于丙酮等有机溶剂
            Map.entry("O=C([O-])[O-].[Li+].[Li+]", new SolProfile(0.003, 0.0, 0.0, 0.0, WaterTempCurve.INVERSE)), // 碳酸锂：水微溶且升温溶解度下降
            Map.entry("O=C([O-])O.[Na+]", new SolProfile(0.021, 0.0, 0.0, 0.0, WaterTempCurve.FLAT)),     // NaHCO3：冷水溶解度较低
            Map.entry("O=C([O-])O.[K+]", new SolProfile(0.065, 0.0, 0.0, 0.0)),                           // KHCO3
            Map.entry("O=C([O-])[O-].[K+].[K+]", new SolProfile(0.15, 0.004, 0.008, 0.0, WaterTempCurve.FLAT)), // K2CO3
            Map.entry("O=C([O-])[O-].[Na+].[Na+]", new SolProfile(0.055, 0.0, 0.0, 0.0)),                 // Na2CO3
            Map.entry("O=[N+]([O-])[O-].[K+]", new SolProfile(0.068, 0.001, 0.0, 0.0, WaterTempCurve.NORMAL)), // KNO3：经典热水重结晶无机盐
            Map.entry("O=C[O-].O=C[O-].[Ca+2]", new SolProfile(0.024, 0.0, 0.0, 0.0)),    // 甲酸钙：溶于水，完全不溶于丙酮/乙醇/非极性有机溶剂
            Map.entry("O=C[O-].[Na+]", new SolProfile(0.26, 0.02, 0.0, 0.0)),             // 甲酸钠：易溶水，不溶丙酮/非极性
            Map.entry("O=C[O-].[K+]", new SolProfile(0.55, 0.06, 0.0, 0.0)),              // 甲酸钾：极易溶水，不溶丙酮/非极性
            Map.entry("[Ca+2].[Cl-].[Cl-]", new SolProfile(0.14, 0.08, 0.02, 0.0)),       // 无水氯化钙：易溶水/醇，几乎不溶非极性
            Map.entry("[Ca+2].[Cl-].[Cl-].O", new SolProfile(0.14, 0.06, 0.0, 0.0)),

            // ---- 特殊溶于特定有机溶剂的离子盐与试剂 ----
            Map.entry("[I-].[Na+]", new SolProfile(0.22, 0.14, 0.06, 0.0)),               // NaI：Finkelstein 经典特例，可溶于丙酮与醇！
            Map.entry("[I-].[K+]", new SolProfile(0.16, 0.02, 0.008, 0.0)),               // KI：易溶水，极微溶丙酮
            Map.entry("[Na+].[OH-]", new SolProfile(0.50, 0.14, 0.0, 0.0)),               // NaOH：极易溶水、可溶甲醇/乙醇，不溶丙酮/乙醚
            Map.entry("[K+].[OH-]", new SolProfile(0.45, 0.18, 0.0, 0.0)),                // KOH：极易溶水/醇，不溶丙酮/乙醚
            Map.entry("[Li+].[OH-]", new SolProfile(0.10, 0.02, 0.0, 0.0)),
            Map.entry("CC[O-].[Na+]", new SolProfile(0.40, 0.22, 0.0, 0.0)),              // 乙醇钠：溶于乙醇，不溶非极性/丙酮
            Map.entry("C[O-].[Na+]", new SolProfile(0.40, 0.25, 0.0, 0.0)),               // 甲醇钠：溶于甲醇
            Map.entry("[BH4-].[Na+]", new SolProfile(0.28, 0.12, 0.04, 0.0)),             // NaBH4：溶于水/醇/略溶THF
            Map.entry("[AlH4-].[Li+]", new SolProfile(0.0, 0.0, 0.18, 0.14)),             // LiAlH4：溶于 THF / 乙醚（遇水剧烈反应）
            Map.entry("O=[Cr](=O)([O-])Cl.[nH+]1ccccc1", new SolProfile(0.10, 0.08, 0.18, 0.12)), // PCC：溶于 DCM / 丙酮
            Map.entry("[K+].[O]=[Mn](=[O])(=[O])[O-]", new SolProfile(0.012, 0.0, 0.02, 0.0)),    // KMnO4：溶于水与丙酮（热水溶解度大幅提高）
            Map.entry("[K+].[K+].[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]", new SolProfile(0.012, 0.0, 0.0, 0.0)), // K2Cr2O7：冷水微溶/热水易溶，不溶有机溶剂
            Map.entry("[O]=[Cr](=[O])=[O]", new SolProfile(0.30, 0.05, 0.06, 0.0)),       // CrO3：极易溶水，略溶丙酮（Jones 试剂）
            Map.entry("[Cl][Mn][Cl]", new SolProfile(0.12, 0.08, 0.0, 0.0)),              // MnCl2：易溶水/醇，不溶丙酮/乙醚
            Map.entry("Cl[Zn]Cl", new SolProfile(0.55, 0.25, 0.16, 0.02)),                // ZnCl2：极易溶水/醇/丙酮
            Map.entry("Cl[Fe](Cl)Cl", new SolProfile(0.12, 0.18, 0.15, 0.08)),            // FeCl3：溶于水/醇/丙酮/乙醚
            Map.entry("Cl[Fe]Cl", new SolProfile(0.10, 0.06, 0.0, 0.0)),
            Map.entry("Cl[Sn]Cl", new SolProfile(0.14, 0.12, 0.08, 0.0)),
            Map.entry("Cl[Al](Cl)Cl", new SolProfile(0.15, 0.12, 0.10, 0.06)),
            Map.entry("O=[N+]([O-])[O-].O=[N+]([O-])[O-].[Cu+2]", new SolProfile(0.16, 0.12, 0.02, 0.0)),
            Map.entry("[Cu+2].[O-]S(=O)(=O)[O-]", new SolProfile(0.028, 0.0, 0.0, 0.0)),  // CuSO4：溶水，不溶乙醇/丙酮
            Map.entry("[Cu+2].[O-]S(=O)(=O)[O-].O", new SolProfile(0.028, 0.0, 0.0, 0.0)),
            Map.entry("[Ag+].[O-][N+](=O)[O-]", new SolProfile(0.28, 0.015, 0.0, 0.0)),   // AgNO3：极易溶水，微溶乙醇，不溶丙酮
            Map.entry("N#[N+]c1ccccc1.[Cl-]", new SolProfile(0.30, 0.08, 0.0, 0.0)),      // 氯化重氮苯：易溶水、可溶乙醇，不溶于乙醚/丙酮/苯

            // ---- 单质碘、典型不溶于水的硝基芳烃、高熔点芳烃与重结晶经典有机固体 ----
            Map.entry("II", new SolProfile(0.0, 0.12, 0.18, 0.14)),                       // 单质碘：几乎不溶纯水，易溶乙醇/丙酮/氯仿/乙醚/甲苯
            Map.entry("Cc1c([N+](=O)[O-])cc([N+](=O)[O-])cc1[N+](=O)[O-]", new SolProfile(0.0, 0.015, 0.25, 0.18)), // TNT：不溶水，易溶丙酮/甲苯/苯
            Map.entry("Cc1ccc([N+](=O)[O-])cc1[N+](=O)[O-]", new SolProfile(0.0, 0.02, 0.24, 0.18)), // DNT
            Map.entry("O=[N+]([O-])c1ccc([N+](=O)[O-])cc1", new SolProfile(0.0, 0.01, 0.15, 0.12)),  // 对二硝基苯
            Map.entry("O=[N+]([O-])c1cccc([N+](=O)[O-])c1", new SolProfile(0.0, 0.02, 0.20, 0.16)),  // 间二硝基苯
            Map.entry("O=C1c2ccccc2C(=O)c2ccccc21", new SolProfile(0.0, 0.004, 0.01, 0.03)),         // 蒽醌：难溶于水/冷醇/冷丙酮
            Map.entry("O=C(O)c1ccccc1", new SolProfile(0.001, 0.18, 0.20, 0.10)),         // 苯甲酸：冷水微溶、热水重结晶、易溶乙醇/丙酮
            Map.entry("O=C(O)c1cccc(Cl)c1", new SolProfile(0.0006, 0.16, 0.22, 0.12)),    // 间氯苯甲酸 (mCBA)：不溶冷水，易溶有机溶剂
            Map.entry("[Br-].[Mg+2].[OH-]", new SolProfile(0.004, 0.0, 0.0, 0.0)),        // 碱式溴化镁：水微溶沉淀，不溶有机溶剂
            Map.entry("[Br-].[Cl-].[Mg+2]", new SolProfile(0.24, 0.08, 0.0, 0.0)),        // 氯化溴化镁：易溶水，不溶非极性溶剂
            Map.entry("[Cl-].[Li+]", new SolProfile(0.32, 0.14, 0.04, 0.0)),              // 氯化锂：极易溶水/醇
            Map.entry("[Br-].[Li+]", new SolProfile(0.36, 0.16, 0.08, 0.0)),              // 溴化锂：极易溶水/醇/略溶丙酮
            Map.entry("[Cl-].[Na+]", new SolProfile(0.11, 0.001, 0.0, 0.0, WaterTempCurve.FLAT)),              // NaCl：溶于水（温度曲线平缓），几乎不溶于丙酮（驱动 Finkelstein 沉淀右移！）
            Map.entry("[Br-].[Na+]", new SolProfile(0.16, 0.015, 0.002, 0.0, WaterTempCurve.FLAT)),            // NaBr：溶于水，极难溶丙酮
            Map.entry("[Br-].[K+]", new SolProfile(0.10, 0.005, 0.0, 0.0, WaterTempCurve.FLAT)),               // KBr：溶于水，不溶丙酮/非极性
            Map.entry("[Cl-].[K+]", new SolProfile(0.08, 0.001, 0.0, 0.0, WaterTempCurve.FLAT)),               // KCl：溶于水，不溶丙酮/非极性
            Map.entry("[Cl-].[NH4+]", new SolProfile(0.13, 0.006, 0.0, 0.0)),             // NH4Cl：溶于水，不溶丙酮/非极性
            Map.entry("[Br-].[NH4+]", new SolProfile(0.14, 0.015, 0.0, 0.0)),             // NH4Br：溶于水，不溶丙酮/非极性
            Map.entry("O=S(=O)([O-])[O-].[Na+].[Na+]", new SolProfile(0.036, 0.0, 0.0, 0.0, WaterTempCurve.FLAT)), // Na2SO4：溶于水，不溶有机溶剂
            Map.entry("[Na+].[Na+].[O-]S(=O)(=O)[O-]", new SolProfile(0.036, 0.0, 0.0, 0.0, WaterTempCurve.FLAT)),
            Map.entry("CC[NH+](CC)CC.[Cl-]", new SolProfile(0.20, 0.08, 0.005, 0.0)),     // 三乙胺盐酸盐：溶水/醇，析出于乙醚/THF/丙酮
            Map.entry("c1cc[nH+]cc1.[Cl-]", new SolProfile(0.25, 0.10, 0.01, 0.0)),       // 吡啶盐酸盐：易溶水/醇
            Map.entry("[Cl-].c1cc[nH+]cc1", new SolProfile(0.25, 0.10, 0.01, 0.0)),
            Map.entry("O=C(O)c1ccccc1O", new SolProfile(0.001, 0.18, 0.22, 0.08)),        // 水杨酸：冷水微溶、热水重结晶、易溶乙醇/丙酮
            Map.entry("CC(=O)Oc1ccccc1C(=O)O", new SolProfile(0.001, 0.14, 0.16, 0.04)),  // 阿司匹林：冷水微溶，易溶乙醇/丙酮
            Map.entry("CC(=O)Nc1ccc(O)cc1", new SolProfile(0.003, 0.14, 0.12, 0.01)),     // 扑热息痛：冷水微溶/热水重结晶，易溶乙醇/丙酮，难溶非极性
            Map.entry("CC(=O)Nc1ccccc1", new SolProfile(0.002, 0.16, 0.16, 0.04)),        // 乙酰苯胺：经典热水重结晶标准物！
            Map.entry("O=C(O)CCCCC(=O)O", new SolProfile(0.005, 0.12, 0.08, 0.0)),        // 己二酸：冷水微溶/热水易溶、溶乙醇，不溶苯/甲苯
            Map.entry("O=C(O)c1ccccc1C(=O)O", new SolProfile(0.002, 0.10, 0.04, 0.0)),    // 邻苯二甲酸：冷水微溶/热水溶，不溶非极性
            Map.entry("Oc1ccccc1", new SolProfile(0.02, 0.45, 0.45, 0.30)),               // 苯酚：常温一定溶解度，>65°C 与水互溶，易溶各类有机溶剂
            Map.entry("[Fe+2].c1cc[cH-]c1.c1cc[cH-]c1", new SolProfile(0.0, 0.04, 0.22, 0.24)), // 二茂铁：不溶于水，易溶于甲苯/THF/乙醚
            Map.entry("O=P(c1ccccc1)(c1ccccc1)c1ccccc1", new SolProfile(0.0, 0.16, 0.18, 0.008)), // Ph3P=O：易溶醇/丙酮/DCM/THF，极难溶乙醚/己烷
            Map.entry("c1ccc(P(c2ccccc2)c2ccccc2)cc1", new SolProfile(0.0, 0.04, 0.24, 0.22)),   // PPh3：不溶水，易溶有机溶剂
            Map.entry("OCC1OC(O)C(O)C(O)C1O", new SolProfile(0.10, 0.005, 0.0, 0.0)),     // 葡萄糖：易溶水，极微溶醇
            Map.entry("Cn1cnc2c1c(=O)n(C)c(=O)n2C", new SolProfile(0.002, 0.015, 0.05, 0.08)), // 咖啡因
            Map.entry("Oc1ccccc1O", new SolProfile(0.075, 0.35, 0.35, 0.14)),             // 邻苯二酚
            Map.entry("Oc1cccc(O)c1", new SolProfile(0.18, 0.38, 0.32, 0.06)),            // 间苯二酚
            Map.entry("Oc1ccc(O)cc1", new SolProfile(0.012, 0.22, 0.20, 0.02)),           // 对苯二酚
            Map.entry("c1ccc2cc3ccccc3cc2c1", new SolProfile(0.0, 0.003, 0.015, 0.035)),  // 蒽
            Map.entry("c1ccc2ccccc2c1", new SolProfile(0.0, 0.03, 0.20, 0.24)),           // 萘
            Map.entry("c1ccc(-c2ccccc2)cc1", new SolProfile(0.0, 0.04, 0.22, 0.26)),      // 联苯
            Map.entry("[S]", new SolProfile(0.0, 0.001, 0.004, 0.018)),                   // 单质硫
            // ---- 格氏试剂与有机锂/氨基锂强碱（与乙醚/THF 氧配位形成高溶解度溶剂合物，极易溶于乙醚/THF/烷烃）----
            Map.entry("[Br][Mg][c]1ccccc1", new SolProfile(0.0, 0.0, 2.50, 2.00)),        // 苯基溴化镁：极易溶于 THF / 乙醚
            Map.entry("C[CH2][Mg][Br]", new SolProfile(0.0, 0.0, 2.50, 2.00)),            // 乙基溴化镁：极易溶于 THF / 乙醚
            Map.entry("[Br][Mg][CH2]c1ccccc1", new SolProfile(0.0, 0.0, 2.50, 2.00)),     // 苄基溴化镁：极易溶于 THF / 乙醚
            Map.entry("[CH3][Mg][Br]", new SolProfile(0.0, 0.0, 2.50, 2.00)),             // 甲基溴化镁：极易溶于 THF / 乙醚
            Map.entry("[Li][CH2]CCC", new SolProfile(0.0, 0.0, 2.50, 2.50)),              // 正丁基锂：极易溶于己烷/戊烷/乙醚/THF
            Map.entry("[Li][C](C)(C)C", new SolProfile(0.0, 0.0, 2.50, 2.50)),            // 叔丁基锂：极易溶于戊烷/乙醚/THF
            Map.entry("[Li][CH](C)CC", new SolProfile(0.0, 0.0, 2.50, 2.50)),             // 仲丁基锂：极易溶于环己烷/乙醚/THF
            Map.entry("[Li][CH3]", new SolProfile(0.0, 0.0, 2.50, 2.20)),                 // 甲基锂：极易溶于乙醚/THF
            Map.entry("[Li][c]1ccccc1", new SolProfile(0.0, 0.0, 2.50, 2.20)),            // 苯基锂：极易溶于乙醚/THF
            Map.entry("CC(C)[N-]C(C)C.[Li+]", new SolProfile(0.0, 0.0, 2.50, 2.00)),      // LDA：极易溶于 THF / 己烷 / 乙醚
            Map.entry("C[Si](C)(C)[N-][Si](C)(C)C.[Li+]", new SolProfile(0.0, 0.0, 2.50, 1.80)), // LiHMDS：极易溶于 THF / 乙醚
            Map.entry("CC(C)(C)[O-].[K+]", new SolProfile(0.35, 0.55, 0.85, 0.15))        // 叔丁醇钾：易溶于 THF / 叔丁醇 / DMSO
    );

    public enum PhaseState {
        LIQUID_OR_GAS("液相", 0xFF7FD9FF),
        DISSOLVED("已溶解(澄清)", 0xFF5CE1E6),
        DISSOLVING("溶解中(搅拌/加热加速)", 0xFFFFD166),
        SATURATED("过饱和析出(可加热/补溶剂)", 0xFFFFAE42),
        INSOLUBLE("难溶沉淀", 0xFFD0D8E2),
        DRY_SOLID("固态", 0xFFE2E8F0);

        private final String labelZh;
        private final int colorArgb;

        PhaseState(String labelZh, int colorArgb) {
            this.labelZh = labelZh;
            this.colorArgb = colorArgb;
        }

        public String getLabelZh() { return labelZh; }
        public int getColorArgb() { return colorArgb; }
    }

    public record SpeciesPhase(
            String smiles,
            String nameZh,
            PhaseState state,
            double totalMoles,
            double dissolvedMoles,
            double undissolvedMoles
    ) {}

    public record MixturePhaseSummary(
            List<SpeciesPhase> species,
            double totalSolidMoles,
            double undissolvedSolidMoles,
            double waterMoles,
            double solventMoles,
            int precipitateColorRgb
    ) {
        public boolean hasUndissolvedPrecipitate() {
            return undissolvedSolidMoles > 0.005;
        }

        public boolean isClearSolution() {
            return solventMoles > 0.01 && undissolvedSolidMoles <= 0.005;
        }
    }

    /** 判断混合物中是否含显著比例的极性非质子溶剂（DMF/DMSO/乙腈/丙酮/THF/乙酸乙酯等，加速 SN2 亲核取代） */
    public static boolean hasPolarAproticSolvent(Mixture mix) {
        if (mix == null || mix.isEmpty()) return false;
        double aprotic = 0.0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            if (e.getValue() > Mixture.EPSILON_MOLES && POLAR_APROTIC_SOLVENTS.contains(e.getKey())) {
                aprotic += e.getValue();
            }
        }
        return aprotic >= 0.05;
    }

    /** 判断某组分在给定混合物中是否析出为几乎不溶的固相沉淀（仅针对真实离子盐，纯固相活度≈1，用于 Finkelstein 等沉淀驱动反应） */
    public static boolean isInsolublePrecipitateInMixture(String smiles, Mixture mix) {
        if (smiles == null || mix == null || !smiles.contains(".") || (!smiles.contains("+") && !smiles.contains("-"))) {
            return false;
        }
        if (mix.getMoles(smiles) <= Mixture.EPSILON_MOLES) return false;
        double water = mix.getMoles(Mixture.WATER_SMILES);
        if (water >= 0.05) return false; // 水相存在时普通无机盐大部分溶解
        SolProfile p = resolveProfile(smiles);
        if (p == null) return false;
        double aprotic = 0.0, protic = 0.0, nonpolar = 0.0;
        double tempK = mix.getTemperatureK();
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String s = e.getKey();
            double m = e.getValue();
            if (m <= Mixture.EPSILON_MOLES || s.equals(smiles)) continue;
            if (!isLiquidSolventAt(s, tempK, mix.getPressurePa())) continue;
            if (POLAR_PROTIC_SOLVENTS.contains(s)) protic += m;
            else if (POLAR_APROTIC_SOLVENTS.contains(s)) aprotic += m;
            else if (NONPOLAR_SOLVENTS.contains(s)) nonpolar += m;
        }
        double capacity = protic * p.protic() + aprotic * p.aprotic() + nonpolar * p.nonpolar();
        return (aprotic + protic + nonpolar) >= 0.05 && capacity <= Math.max(0.01, mix.getMoles(smiles) * 0.05);
    }

    /** 判断某组分是否属于典型水及常规有机溶剂均难溶的固相沉淀/单质 */
    public static boolean isUniversallyInsoluble(String smiles) {
        return smiles != null && UNIVERSALLY_INSOLUBLE.contains(smiles);
    }

    /** 判断该组分在给定温度下本身（纯态）是否为固态 */
    public static boolean isIntrinsicallySolid(String smiles, double tempK) {
        if (AQUEOUS_ACID_OR_GAS_MEDIA.contains(smiles) && tempK >= 263.15) {
            return false;
        }
        if (NEAR_ROOM_TEMP_LIQUIDS.contains(smiles) && tempK >= 293.15) {
            return false;
        }
        return ChemDatabase.getInstance().getCompound(smiles)
                .map(c -> c.meltingPointK() > tempK)
                .orElse(false);
    }

    /** 推导任意化合物的四档溶剂溶解度档案（显式精细表 -> 离子盐规律 -> 极性/氢键相似相溶通用推导） */
    private static SolProfile resolveProfile(String smiles) {
        if (UNIVERSALLY_INSOLUBLE.contains(smiles)) {
            return new SolProfile(0.0, 0.0, 0.0, 0.0);
        }
        SolProfile explicit = EXPLICIT_PROFILES.get(smiles);
        if (explicit != null) return explicit;

        // 通用有机金属（格氏试剂 RMgX、有机锂 RLi、芳基/炔基/烯醇锂、溴化镁/锂醇盐中间体）：与乙醚/THF 配位易溶
        boolean isOrganometallic = (smiles.contains("[Mg]") && (smiles.contains("C") || smiles.contains("c")))
                || (smiles.contains("[Li]") && (smiles.contains("C") || smiles.contains("c")))
                || (smiles.contains("[Mg+2]") && smiles.contains("[O-]") && (smiles.contains("C") || smiles.contains("c")))
                || (smiles.contains("[Li+]") && smiles.contains("[O-]") && (smiles.contains("C") || smiles.contains("c")));
        if (isOrganometallic) {
            return new SolProfile(0.0, 0.0, 2.40, 2.00);
        }

        // 所有离子盐（含 '.' 且含金属阳离子或铵根）：一般溶于水，极少溶于醇，几乎不溶于丙酮与非极性有机溶剂
        boolean hasCarbon = smiles.contains("C") || smiles.contains("c");
        boolean isIonicSalt = smiles.contains(".")
                || smiles.contains("[Na+]") || smiles.contains("[K+]") || smiles.contains("[Li+]")
                || smiles.contains("[Ca+2]") || smiles.contains("[Mg+2]") || smiles.contains("[NH4+]")
                || smiles.contains("[Ag+]") || smiles.contains("[Cu+2]");
        if (isIonicSalt) {
            // 亲脂大型季铵 / 季鏻 / 吡啶鎓有机盐：可溶于醇、丙酮、DCM/THF 等极性有机溶剂
            boolean isOnium = smiles.contains("[P+]") || smiles.contains("[N+]") || smiles.contains("[n+]");
            if (hasCarbon && isOnium && (smiles.contains("[P+]") || countCarbonAtoms(smiles) >= 8)) {
                return new SolProfile(0.03, 0.16, 0.18, 0.02);
            }
            // 未知银盐（除硝酸银/氟化银外）与未知钙/钡/铅碳酸盐、硫酸盐、草酸盐保守难溶
            boolean insolAg = smiles.contains("[Ag+]") && !smiles.contains("[O-][N+](=O)[O-]") && !smiles.contains("[F-]");
            boolean insolEarth = (smiles.contains("[Ca+2]") || smiles.contains("[Ba+2]") || smiles.contains("[Pb+2]"))
                    && (smiles.contains("O=C([O-])[O-]") || smiles.contains("S(=O)(=O)([O-])[O-]") || smiles.contains("O=C([O-])C(=O)[O-]"));
            if (insolAg || insolEarth) {
                return new SolProfile(0.0, 0.0, 0.0, 0.0);
            }
            boolean commonSolubleCation = smiles.contains("[Na+]") || smiles.contains("[K+]")
                    || smiles.contains("[Li+]") || smiles.contains("[NH4+]")
                    || smiles.contains("[O-][N+](=O)[O-]") || smiles.contains("[Cl-]")
                    || smiles.contains("[Br-]") || smiles.contains("[I-]");
            if (commonSolubleCation) {
                WaterTempCurve curve = (!hasCarbon && !smiles.contains("O=[N+]([O-])[O-]"))
                        ? WaterTempCurve.FLAT : WaterTempCurve.NORMAL;
                return new SolProfile(0.18, 0.01, 0.0, 0.0, curve);
            }
            return new SolProfile(0.02, 0.0, 0.0, 0.0);
        }

        // 非碳无机分子（如单质、无机氧化物/卤化物等未在显式表内的）：含氧酸/硼酸/卤化物微溶，单质/金属氧化物保守不溶
        if (!hasCarbon) {
            boolean likelySolubleInorg = smiles.contains("O=") || smiles.contains("Cl") || smiles.contains("Br")
                    || smiles.contains("I") || smiles.contains("F") || smiles.contains("OB");
            boolean isMetalOxideOrElem = smiles.startsWith("[") && (smiles.contains("O-2") || !smiles.contains("."));
            if (isMetalOxideOrElem && !likelySolubleInorg) {
                return new SolProfile(0.0, 0.0, 0.0, 0.0);
            }
            return likelySolubleInorg ? new SolProfile(0.04, 0.0, 0.0, 0.0) : new SolProfile(0.0, 0.0, 0.0, 0.0);
        }

        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
        double logP = infoOpt.map(CompoundInfo::logP).orElse(1.2);
        double mpC = infoOpt.map(c -> c.meltingPointK() - 273.15).orElse(100.0);
        // 晶格熔点惩罚（模拟 Yalkowsky 方程）：高熔点刚性稠环固体室温易析晶、升温可重结晶溶解
        double mpPenalty = (mpC > 130.0) ? Math.max(0.12, Math.exp(-0.012 * (mpC - 130.0))) : 1.0;

        // 中性硝基芳烃（含芳环硝基且无酚羟基/羧基/磺酸基）：典型疏水固体，不溶于水、易溶于丙酮与芳烃
        boolean hasNitro = smiles.contains("[N+](=O)[O-]") || smiles.contains("[O-][N+](=O)");
        boolean hasHydrophilicAcidOrPhenol = smiles.contains("C(=O)O") || smiles.contains("O=C(O)")
                || smiles.contains("S(=O)(=O)O") || smiles.contains("c1ccc(O)") || smiles.contains("c(O)");
        if (hasNitro && smiles.contains("c") && !hasHydrophilicAcidOrPhenol) {
            return scaleProfile(new SolProfile(0.0, 0.015, 0.24, 0.18), mpPenalty);
        }

        // 统计羟基/氨基极性氢键基团数量（越多越像多醇/糖类，越难溶于丙酮与非极性溶剂）
        int polarHBondGroups = countSubstring(smiles, "O") + countSubstring(smiles, "N");

        if (logP <= -0.8) {
            // 极强亲水有机固体（类似多元醇/强极性小分子）：易溶水、可溶醇，不溶于丙酮与非极性溶剂
            return scaleProfile(new SolProfile(0.18, 0.05, 0.0, 0.0), mpPenalty);
        }
        if (logP <= 0.4) {
            // 较强极性有机固体（如短链酰胺、二元醇、酸酐）：可溶水与醇、中溶丙酮，极难溶非极性
            double aprotic = (polarHBondGroups >= 4 && mpC > 180.0) ? 0.0 : 0.14;
            return scaleProfile(new SolProfile(0.10, 0.22, aprotic, 0.01), mpPenalty);
        }
        if (logP <= 1.65) {
            // 中等极性芳酸/酚/酰胺（如苯甲酸、乙酰苯胺类）：冷水微溶（热水重结晶），易溶醇与丙酮，中低溶非极性
            double water = (mpC > 220.0) ? 0.001 : 0.008;
            return scaleProfile(new SolProfile(water, 0.20, 0.22, 0.08), mpPenalty);
        }
        if (logP <= 2.6) {
            // 疏水有机固体（硝基芳烃、酯、酮、杂环等）：几乎不溶于水，易溶于丙酮与非极性有机溶剂
            return scaleProfile(new SolProfile(0.0, 0.08, 0.28, 0.24), mpPenalty);
        }
        // 强亲脂芳烃/联苯/多环固体（萘、联苯、二苯乙烯等）：不溶水，冷醇低溶，易溶于非极性/中等极性有机溶剂
        return scaleProfile(new SolProfile(0.0, 0.04, 0.22, 0.32), mpPenalty);
    }

    private static SolProfile scaleProfile(SolProfile p, double factor) {
        if (factor >= 0.999) return p;
        return new SolProfile(p.water() * factor, p.protic() * factor, p.aprotic() * factor, p.nonpolar() * factor, p.waterCurve());
    }

    private static int countCarbonAtoms(String smiles) {
        int c = 0;
        for (int i = 0; i < smiles.length(); i++) {
            char ch = smiles.charAt(i);
            if (ch == 'c') c++;
            else if (ch == 'C' && (i + 1 >= smiles.length() || (smiles.charAt(i + 1) != 'l' && smiles.charAt(i + 1) != 'a' && smiles.charAt(i + 1) != 'u' && smiles.charAt(i + 1) != 'r' && smiles.charAt(i + 1) != 'o'))) c++;
        }
        return c;
    }

    private static int countSubstring(String s, String sub) {
        int c = 0, idx = 0;
        while ((idx = s.indexOf(sub, idx)) >= 0) {
            c++;
            idx += sub.length();
        }
        return c;
    }

    /** 判断某组分在当前温度与压强下是否为真正的液态溶剂（严格排除固态晶体、离子盐、永久气体及气化组分） */
    private static boolean isLiquidSolventAt(String smi, double tempK, double pressurePa) {
        if (smi == null || smi.isBlank() || PERMANENT_GASES.contains(smi)) return false;
        if (isIntrinsicallySolid(smi, tempK)) return false;
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smi);
        if (infoOpt.isPresent()) {
            CompoundInfo info = infoOpt.get();
            if (info.isIonicSalt()) return false;
            // 仅对常温本身为液态的强酸/过氧化氢/肼跳过沸点拦截；HCl/HBr/HI/NH3/甲醛/甲胺等气体溶质须走真实沸点判定（无水常温下不作为液态溶剂，低温液氨如 -50°C 可作液态溶剂）
            if (!LIQUID_ACID_OR_BASE_MEDIA.contains(smi)) {
                double effBp = ChemPhysics.effectiveBoilingPointK(info.boilingPointK(), pressurePa);
                if (effBp < tempK - 5.0) return false;
            }
        }
        return true;
    }

    /** 轻量检查混合物中是否存在液态溶剂（供 tickDissolution 高频调用，零对象列表分配） */
    public static boolean hasLiquidSolvent(Mixture mix) {
        if (mix == null || mix.isEmpty()) return false;
        double tempK = mix.getTemperatureK();
        double pressurePa = mix.getPressurePa();
        double total = 0.0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            String smi = e.getKey();
            if (!isLiquidSolventAt(smi, tempK, pressurePa)) continue;
            if (AQUEOUS_GAS_SOLUTES.contains(smi) && mix.getMoles(Mixture.WATER_SMILES) > 0.02) continue;
            total += mol;
            if (total > 0.01) return true;
        }
        return false;
    }

    /** 供 ReactorPhaseModel 复用的 4 档溶剂摩尔统计 */
    static double[] measureSolventBucketsForPhase(Mixture mix, double tempK) {
        return measureSolventBuckets(mix, tempK);
    }

    /** 按 4 档溶剂分别统计液相溶剂摩尔数：[water, protic, aprotic, nonpolar] */
    private static double[] measureSolventBuckets(Mixture mix, double tempK) {
        double water = 0.0, protic = 0.0, aprotic = 0.0, nonpolar = 0.0;
        double pressurePa = mix.getPressurePa();
        double rawWater = mix.getMoles(Mixture.WATER_SMILES);
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            if (!isLiquidSolventAt(smi, tempK, pressurePa)) continue;
            // 水溶液中的 HCl/HBr/HI/NH3/甲醛属于溶质而非有机溶剂
            if (AQUEOUS_GAS_SOLUTES.contains(smi) && rawWater > 0.02) continue;
            if ("O".equals(smi)) {
                water += mol;
            } else if (POLAR_PROTIC_SOLVENTS.contains(smi)) {
                protic += mol;
            } else if (POLAR_APROTIC_SOLVENTS.contains(smi)) {
                aprotic += mol;
            } else if (NONPOLAR_SOLVENTS.contains(smi)) {
                nonpolar += mol;
            } else {
                // 其他未归类液态有机物按 logP 归入相应极性档
                double lp = ChemDatabase.getInstance().getCompound(smi).map(CompoundInfo::logP).orElse(1.0);
                if (lp < 0.2) protic += mol;
                else if (lp < 1.8) aprotic += mol;
                else nonpolar += mol;
            }
        }
        return new double[]{water, protic, aprotic, nonpolar};
    }

    /** 计算某固态组分在当前四档混合溶剂与温度下的最大热力学可溶摩尔数 */
    public static double maxThermodynamicDissolvedMoles(String smiles, double[] solventBuckets, double tempK) {
        SolProfile prof = resolveProfile(smiles);
        double rawTempC = tempK - 273.15;

        // 连续平滑的常规升温增溶曲线（25°C = 1.0；0°C ≈ 0.30；80°C ≈ 4.8；100°C ≈ 7.0）
        double normalTempFactor = (rawTempC >= 25.0)
                ? Math.min(12.0, 1.0 + Math.pow((rawTempC - 25.0) / 28.0, 1.45) * 1.45)
                : Math.max(0.10, Math.exp((rawTempC - 25.0) * 0.048));
        double waterTempFactor = switch (prof.waterCurve()) {
            case NORMAL -> normalTempFactor;
            case FLAT -> Math.max(0.65, Math.min(1.65, 1.0 + (rawTempC - 25.0) * 0.0045));
            case INVERSE -> Math.max(0.30, Math.min(1.40, 1.0 - (rawTempC - 25.0) * 0.008));
        };

        double cap = 0.0;
        if (solventBuckets[0] > Mixture.EPSILON_MOLES && prof.water() > 0.0) {
            cap += solventBuckets[0] * prof.water() * waterTempFactor;
        }
        if (solventBuckets[1] > Mixture.EPSILON_MOLES && prof.protic() > 0.0) {
            cap += solventBuckets[1] * prof.protic() * normalTempFactor;
        }
        if (solventBuckets[2] > Mixture.EPSILON_MOLES && prof.aprotic() > 0.0) {
            cap += solventBuckets[2] * prof.aprotic() * normalTempFactor;
        }
        if (solventBuckets[3] > Mixture.EPSILON_MOLES && prof.nonpolar() > 0.0) {
            cap += solventBuckets[3] * prof.nonpolar() * normalTempFactor;
        }
        return cap;
    }

    /**
     * 综合评估容器内全部组分的溶解相态。
     * @param mix 容器混合物
     * @param dissolutionProgress 机械溶解进度 [0.0, 1.0]
     */
    public static MixturePhaseSummary analyze(Mixture mix, double dissolutionProgress) {
        return analyzeInternal(mix, dissolutionProgress, null);
    }

    /** 支持按物种独立溶解度进度评估全部组分的溶解相态 */
    public static MixturePhaseSummary analyze(Mixture mix, Map<String, Double> speciesDissolution) {
        return analyzeInternal(mix, 1.0, speciesDissolution);
    }

    private static MixturePhaseSummary analyzeInternal(
            Mixture mix,
            double fallbackProgress,
            @javax.annotation.Nullable Map<String, Double> speciesDissolution
    ) {
        if (mix == null || mix.isEmpty()) {
            return new MixturePhaseSummary(List.of(), 0.0, 0.0, 0.0, 0.0, 0xEAECEF);
        }
        double tempK = mix.getTemperatureK();
        double[] buckets = measureSolventBuckets(mix, tempK);
        double totalSolvent = buckets[0] + buckets[1] + buckets[2] + buckets[3];
        double defaultProg = Math.max(0.15, Math.min(1.0, fallbackProgress));

        List<SpeciesPhase> list = new ArrayList<>();
        double totalSolid = 0.0;
        double undissolvedSolid = 0.0;
        double rSum = 0.0, gSum = 0.0, bSum = 0.0, wSum = 0.0;

        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smi);
            String nameZh = infoOpt.map(CompoundInfo::nameZh).orElse(smi);
            int rgb = infoOpt.map(CompoundInfo::colorRgb).orElse(0xEAECEF);

            if (!isIntrinsicallySolid(smi, tempK)) {
                list.add(new SpeciesPhase(smi, nameZh, PhaseState.LIQUID_OR_GAS, mol, mol, 0.0));
                continue;
            }

            totalSolid += mol;
            if (totalSolvent <= 0.01) {
                undissolvedSolid += mol;
                list.add(new SpeciesPhase(smi, nameZh, PhaseState.DRY_SOLID, mol, 0.0, mol));
                rSum += ((rgb >> 16) & 0xFF) * mol;
                gSum += ((rgb >> 8) & 0xFF) * mol;
                bSum += (rgb & 0xFF) * mol;
                wSum += mol;
                continue;
            }

            double maxCap = maxThermodynamicDissolvedMoles(smi, buckets, tempK);
            if (maxCap <= 0.002) {
                undissolvedSolid += mol;
                list.add(new SpeciesPhase(smi, nameZh, PhaseState.INSOLUBLE, mol, 0.0, mol));
                rSum += ((rgb >> 16) & 0xFF) * mol;
                gSum += ((rgb >> 8) & 0xFF) * mol;
                bSum += (rgb & 0xFF) * mol;
                wSum += mol;
                continue;
            }

            double eqDissolved = Math.min(mol, maxCap);
            double effProgress = speciesDissolution != null
                    ? Math.max(0.15, Math.min(1.0, speciesDissolution.getOrDefault(smi, 1.0)))
                    : defaultProg;
            double actualDissolved = eqDissolved * effProgress;
            double rem = Math.max(0.0, mol - actualDissolved);

            PhaseState st;
            if (rem <= 0.004) {
                st = PhaseState.DISSOLVED;
                actualDissolved = mol;
                rem = 0.0;
            } else if (effProgress < 0.99 && maxCap >= mol * 0.98) {
                st = PhaseState.DISSOLVING;
            } else {
                st = PhaseState.SATURATED;
            }

            undissolvedSolid += rem;
            if (rem > 0.004) {
                rSum += ((rgb >> 16) & 0xFF) * rem;
                gSum += ((rgb >> 8) & 0xFF) * rem;
                bSum += (rgb & 0xFF) * rem;
                wSum += rem;
            }
            list.add(new SpeciesPhase(smi, nameZh, st, mol, actualDissolved, rem));
        }

        int precipRgb = wSum > 0
                ? (((int) (rSum / wSum) & 0xFF) << 16) | (((int) (gSum / wSum) & 0xFF) << 8) | ((int) (bSum / wSum) & 0xFF)
                : 0xEAECEF;
        return new MixturePhaseSummary(list, totalSolid, undissolvedSolid, buckets[0], totalSolvent, precipRgb);
    }

    /** 针对抽滤装置：判断当前泥浆中该物种实际有多少摩尔处于“未溶解固态（应留在滤饼）” */
    public static double getUndissolvedSolidMolesForFiltration(Mixture slurry, String smiles, double tempK) {
        double mol = slurry.getMoles(smiles);
        if (mol <= Mixture.EPSILON_MOLES) return 0.0;
        if (!isIntrinsicallySolid(smiles, tempK)) return 0.0;

        double[] buckets = measureSolventBuckets(slurry, tempK);
        if (buckets[0] + buckets[1] + buckets[2] + buckets[3] <= 0.01) return mol;
        double maxCap = maxThermodynamicDissolvedMoles(smiles, buckets, tempK);
        return Math.max(0.0, mol - maxCap);
    }
}
