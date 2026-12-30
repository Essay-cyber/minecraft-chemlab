package com.yourmod.chemlab.core.model;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;

/**
 * 真实有机化学酸/碱/介质催化判定引擎：
 * 取代抽象的 "H+" 质子催化剂，要求玩家向烧瓶倒入具体酸试剂（浓硫酸、浓盐酸、高氯酸、三氟甲磺酸、对甲苯磺酸、浓磷酸等），
 * 并严格按具体有机反应机理判定该酸是否具备对应催化能力。
 */
public final class AcidCatalysisRules {
    public static final String H2SO4 = "O=S(=O)(O)O";                 // 浓硫酸
    public static final String HCL = "Cl";                            // 氯化氢 / 浓盐酸
    public static final String HBR = "Br";                            // 溴化氢 / 氢溴酸
    public static final String HCLO4 = "[O-][Cl+3]([O-])([O-])O";      // 高氯酸 (RDKit Canonical SMILES)
    public static final String HCLO4_ALT = "O=Cl(=O)(=O)O";           // 高氯酸兼容写法
    public static final String TFOH = "O=S(=O)(O)C(F)(F)F";           // 三氟甲磺酸 (TfOH)
    public static final String TSOH = "Cc1ccc(S(=O)(=O)O)cc1";        // 对甲苯磺酸 (TsOH)
    public static final String H3PO4 = "O=P(O)(O)O";                  // 浓磷酸
    public static final String HBF4 = "F[B-](F)(F)F.[H+]";            // 氟硼酸 (HBF4 超强酸)
    public static final String TFA = "O=C(O)C(F)(F)F";                // 三氟乙酸 (TFA)
    public static final String P4O10 = "O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3"; // 十氧化四磷 (P4O10 / 俗称五氧化二磷)
    public static final String NAOH = "[Na+].[OH-]";                  // 氢氧化钠
    public static final String KOH = "[K+].[OH-]";                    // 氢氧化钾
    public static final String LIOH = "[Li+].[OH-]";                  // 氢氧化锂
    public static final String NAH = "[Na+].[H-]";                    // 氢化钠
    public static final String NAH_ALT = "[H-].[Na+]";                // 氢化钠 RDKit 规范写法
    public static final String KH = "[H-].[K+]";                      // 氢化钾 (离子型非亲核超强碱)
    public static final String KH_ALT = "[K+].[H-]";                  // 氢化钾兼容写法
    public static final String LIH = "[H-].[Li+]";                    // 氢化锂 (离子型非亲核碱)
    public static final String LIH_ALT = "[Li+].[H-]";                // 氢化锂兼容写法
    public static final String CAH2 = "[Ca+2].[H-].[H-]";             // 氢化钙 (离子型碱 / 强干燥剂)
    public static final String NANH2 = "[NH2-].[Na+]";                // 氨基钠 (NaNH2)
    public static final String NA2O = "[Na+].[Na+].[O-2]";            // 氧化钠
    public static final String CAO = "[Ca+2].[O-2]";                  // 氧化钙 / 生石灰
    public static final String CAOH2 = "[Ca+2].[OH-].[OH-]";          // 氢氧化钙 / 熟石灰
    public static final String MGO = "[Mg+2].[O-2]";                  // 氧化镁
    public static final String CACO3 = "[Ca+2].O=C([O-])[O-]";        // 碳酸钙
    public static final String NAHCO3 = "O=C([O-])O.[Na+]";           // 碳酸氢钠
    public static final String NAOET = "CC[O-].[Na+]";                // 乙醇钠
    public static final String NAOME = "C[O-].[Na+]";                 // 甲醇钠
    public static final String K2CO3 = "O=C([O-])[O-].[K+].[K+]";     // 碳酸钾
    public static final String NA2CO3 = "O=C([O-])[O-].[Na+].[Na+]";  // 碳酸钠
    public static final String ALCL3_REAGENT = "Cl[Al](Cl)Cl";        // 无水三氯化铝试剂
    public static final String ALCL3_CAN = "[Cl][Al]([Cl])[Cl]";      // 无水三氯化铝 RDKit 规范写法
    public static final String FECL3_REAGENT = "Cl[Fe](Cl)Cl";        // 无水三氯化铁试剂
    public static final String FECL3_CAN = "[Cl][Fe]([Cl])[Cl]";      // 无水三氯化铁 RDKit 规范写法
    public static final String ZNCL2_REAGENT = "Cl[Zn]Cl";            // 无水氯化锌试剂
    public static final String ZNCL2_CAN = "[Cl][Zn][Cl]";            // 无水氯化锌 RDKit 规范写法
    public static final String BF3_REAGENT = "FB(F)F";                // 三氟化硼
    public static final String BF3_OET2_REAGENT = "CC[O+](CC)[B-](F)(F)F"; // 三氟化硼乙醚络合物
    public static final String BCL3_REAGENT = "ClB(Cl)Cl";            // 三氯化硼
    public static final String BBR3_REAGENT = "BrB(Br)Br";            // 三溴化硼
    public static final String BI3_REAGENT = "IB(I)I";                // 三碘化硼
    public static final String ET3N = "CCN(CC)CC";                    // 三乙胺
    public static final String DIPEA = "CCN(C(C)C)C(C)C";             // N,N-二异丙基乙胺 (DIPEA / Hünig 非亲核碱)
    public static final String PYRIDINE = "c1ccncc1";                 // 吡啶
    public static final String IMIDAZOLE = "c1c[nH]cn1";              // 咪唑 (TBSCl 硅醚保护经典碱催化剂)
    public static final String PIPERIDINE = "C1CCNCC1";               // 哌啶 (Knoevenagel/烯胺催化剂)
    public static final String PYRROLIDINE = "C1CCNC1";               // 吡咯烷
    public static final String MORPHOLINE = "C1COCCN1";               // 吗啉
    public static final String DMAP = "CN(C)c1ccncc1";                // DMAP (4-二甲氨基吡啶酰化催化剂)
    public static final String THF = "C1CCOC1";                       // 四氢呋喃
    public static final String KOTBU = "CC(C)(C)[O-].[K+]";           // 叔丁醇钾 (KOtBu)
    public static final String DBU = "C1CCC2=NCCCN2CC1";              // DBU 有机强碱
    public static final String NBULI = "[Li][CH2]CCC";                // 正丁基锂 (n-BuLi)
    public static final String TBULI = "[Li][C](C)(C)C";              // 叔丁基锂 (t-BuLi / 大位阻非亲核超强碱)
    public static final String SBULI = "[Li][CH](C)CC";               // 仲丁基锂 (s-BuLi)
    public static final String MELI = "[Li][CH3]";                    // 甲基锂 (MeLi)
    public static final String PHLI = "[Li][c]1ccccc1";               // 苯基锂 (PhLi)
    public static final String LDA = "CC(C)[N-]C(C)C.[Li+]";          // 二异丙基氨基锂 (LDA)
    public static final String LIHMDS = "C[Si](C)(C)[N-][Si](C)(C)C.[Li+]"; // 双(三甲基硅基)氨基锂 (LiHMDS)
    public static final String NAHMDS = "C[Si](C)(C)[N-][Si](C)(C)C.[Na+]"; // 双(三甲基硅基)氨基钠 (NaHMDS)
    public static final String KHMDS = "C[Si](C)(C)[N-][Si](C)(C)C.[K+]";   // 双(三甲基硅基)氨基钾 (KHMDS)
    public static final String AIBN = "CC(C)(C#N)N=NC(C)(C)C#N";      // 偶氮二异丁腈 (自由基引发剂)
    public static final String BPO = "O=C(OOC(=O)c1ccccc1)c1ccccc1";  // 过氧化苯甲酰 (自由基引发剂)
    public static final String H2O2 = "OO";                           // 过氧化氢 (自由基引发剂)

    /** 费歇尔酯化可用酸（浓硫酸、TfOH、TsOH、无水/浓盐酸、高氯酸、氟硼酸） */
    private static final Set<String> FISCHER_ACIDS = Set.of(H2SO4, TFOH, TSOH, HCL, HCLO4, HCLO4_ALT, HBF4);

    /** 酚羟基/醇乙酰化可用非亲核强酸/中强酸（浓硫酸、浓磷酸、TfOH、TsOH、高氯酸、氟硼酸） */
    private static final Set<String> ACYLATION_ACIDS = Set.of(H2SO4, H3PO4, TFOH, TSOH, HCLO4, HCLO4_ALT, HBF4);

    /** 芳烃混酸硝化专用强脱水/超强酸（浓硫酸、TfOH、高氯酸、氟硼酸；严格排除盐酸/氢溴酸/磷酸） */
    private static final Set<String> NITRATION_ACIDS = Set.of(H2SO4, TFOH, HCLO4, HCLO4_ALT, HBF4);

    /** 醇分子内高温脱水制烯烃专用非亲核脱水酸（浓硫酸、浓磷酸、十氧化四磷、TfOH、TsOH；排除 HCl/HBr 卤代副反应与易爆 HClO4） */
    private static final Set<String> DEHYDRATION_ACIDS = Set.of(H2SO4, H3PO4, P4O10, TFOH, TSOH);

    /** 醇卤代脱水促进酸（浓硫酸、浓磷酸、TfOH、TsOH） */
    private static final Set<String> SUBSTITUTION_ACIDS = Set.of(H2SO4, H3PO4, TFOH, TSOH);

    /** 烯烃/炔烃水合用非亲核强酸（浓硫酸、浓磷酸、TfOH、高氯酸、氟硼酸） */
    private static final Set<String> HYDRATION_ACIDS = Set.of(H2SO4, H3PO4, TFOH, HCLO4, HCLO4_ALT, HBF4);

    /** 腈/酯/酰胺酸性水解用强酸（硫酸、盐酸、磷酸、TfOH、TsOH、高氯酸、氟硼酸、三氟乙酸） */
    private static final Set<String> HYDROLYSIS_ACIDS = Set.of(H2SO4, HCL, H3PO4, TFOH, TSOH, HCLO4, HCLO4_ALT, HBF4, TFA);

    /** 兼容外部库通用质子酸标签 "H+" 与通用强酸氧化/重排介质 */
    private static final Set<String> GENERAL_STRONG_ACIDS = Set.of(H2SO4, HCL, HBR, HCLO4, HCLO4_ALT, TFOH, TSOH, H3PO4, HBF4, TFA);

    /** 强碱催化（羟醛缩合、Wolff-Kishner、消除、康尼查罗、有机锂/离子型氢化物/氨基碱等） */
    private static final Set<String> STRONG_BASES = Set.of(
            NAOH, KOH, LIOH, NAH, NAH_ALT, KH, KH_ALT, LIH, LIH_ALT, CAH2, NANH2, NA2O, NAOET, NAOME, KOTBU, DBU,
            LDA, LIHMDS, NAHMDS, KHMDS,
            NBULI, TBULI, SBULI, MELI, PHLI
    );

    /** 大位阻非亲核超强碱与离子型氢化物（仅体现碱性：动力学烯醇化、拔活泼氢、E2 消除；绝不亲核加成/还原） */
    private static final Set<String> NON_NUCLEOPHILIC_BASES = Set.of(
            LDA, LIHMDS, NAHMDS, KHMDS, KOTBU, DBU, TBULI, NAH, NAH_ALT, KH, KH_ALT, LIH, LIH_ALT, CAH2
    );

    /** 温和碱/缚酸剂（与 Python chemlab_rdkit_server.py MILD_BASES 严格逐项对齐） */
    private static final Set<String> MILD_BASES = Set.of(
            NAOH, KOH, LIOH, NAOET, NAOME, KOTBU, CAO, CAOH2, MGO, CACO3, NAHCO3, K2CO3, NA2CO3,
            ET3N, DIPEA, PYRIDINE, IMIDAZOLE, PIPERIDINE, PYRROLIDINE, MORPHOLINE, DMAP, DBU
    );

    /** 贵金属与骨架镍催化加氢（Pd/C、Pd(PPh3)4、Raney Ni 均支持） */
    private static final Set<String> PD_HYDROGENATION = Set.of("Pd/C", "Pd(PPh3)4", "Raney Ni");

    /** 雷尼镍强力加氢/高压还原胺化/芳环氢化催化剂 */
    private static final Set<String> RANEY_NI_HYDROGENATION = Set.of("Raney Ni", "Pd/C");

    /** 过渡金属钯交叉偶联（Suzuki / Heck / Sonogashira / Buchwald-Hartwig） */
    private static final Set<String> PD_CROSS_COUPLING = Set.of("Pd(PPh3)4", "Pd(OAc)2", "PdCl2", "Pd/C");

    /** 遇水立即水解失活的无水强路易斯酸试剂（液相，含 BF3·OEt2） */
    private static final Set<String> WATER_SENSITIVE_LEWIS_REAGENTS = Set.of(
            ALCL3_REAGENT, ALCL3_CAN, FECL3_REAGENT, FECL3_CAN, "Br[Fe](Br)Br",
            BF3_REAGENT, BF3_OET2_REAGENT, BCL3_REAGENT, BBR3_REAGENT, BI3_REAGENT
    );

    /** 遇大量水失活的固相路易斯酸催化剂包（保留相对耐水的 ZnCl2） */
    private static final Set<String> WATER_SENSITIVE_SOLID_LEWIS = Set.of(
            "AlCl3", "FeCl3", "FeBr3", "BF3"
    );

    /** 芳烃卤代/Friedel-Crafts 路易斯酸催化剂（同时兼容催化剂包与无水金属/硼卤化物试剂） */
    private static final Set<String> LEWIS_FC_ACIDS = Set.of(
            "FeBr3", "FeCl3", "AlCl3", "BF3", "ZnCl2",
            ALCL3_REAGENT, ALCL3_CAN, FECL3_REAGENT, FECL3_CAN, "Br[Fe](Br)Br", ZNCL2_REAGENT, ZNCL2_CAN,
            BF3_REAGENT, BF3_OET2_REAGENT, BCL3_REAGENT, BBR3_REAGENT, BI3_REAGENT
    );

    /** 光化学照射标记（任意光化学灯 / 紫外灯 / 露天强日光） */
    private static final Set<String> PHOTOCHEM_ANY_LIGHT = Set.of("hv:light", "hv:lamp", "hv:uv", "hv:uvc", "hv:blue", "hv:sun");

    /** 专用紫外光化学照射（光化学反应灯 365nm/254nm 或 紫外灯） */
    private static final Set<String> PHOTOCHEM_UV_STRICT = Set.of("hv:uv", "hv:uvc");

    /** 自由基引发条件（紫外/可见光照射 OR AIBN / BPO / H2O2 自由基引发剂） */
    private static final Set<String> RADICAL_INITIATORS = Set.of("hv:light", "hv:lamp", "hv:uv", "hv:uvc", "hv:blue", AIBN, BPO, H2O2);

    /** 卡宾生成与重氮分解催化剂（铜粉 / 亚铜盐 / 醋酸钯 / 光化学照射） */
    private static final Set<String> CARBENE_CATALYSTS = Set.of(
            "[Cu]", "CuCl", "Cl[Cu]", "CuBr", "Br[Cu]", "CuCN", "N#C[Cu]", "Pd(OAc)2",
            "hv:light", "hv:lamp", "hv:uv", "hv:uvc", "hv:blue", "hv:sun"
    );

    private AcidCatalysisRules() {}

    /** 轻质非水溶共沸带水剂（供 Dean-Stark 分水器真实共沸除水判定） */
    private static final Set<String> LIGHT_AZEOTROPE_ENTRAINERS = Set.of(
            "Cc1ccccc1",      // 甲苯 (共沸 84°C)
            "c1ccccc1",       // 苯 (共沸 69°C)
            "Cc1ccc(C)cc1",   // 对二甲苯 (共沸 92°C)
            "C1CCCCC1",       // 环己烷 (共沸 69°C)
            "CCCCCC",         // 正己烷 (共沸 61°C)
            "CCCCCCC",        // 正庚烷 (共沸 79°C)
            "CCc1ccccc1"      // 乙苯 (共沸 92°C)
    );

    /** 溶液净酸碱当量快照（用于催化净酸碱判定与分液漏斗 pKa 电离分配） */
    public record AcidBaseBalance(double acidEquiv, double strongBaseEquiv, double weakBaseEquiv, double netAcidEquiv) {
        public boolean isNetAcidic() { return netAcidEquiv > 0.005; }
        public boolean isNetBasic() { return netAcidEquiv < -0.005; }
        public int stateBucket() {
            if (netAcidEquiv > 0.05) return 2;
            if (netAcidEquiv > 0.005) return 1;
            if (netAcidEquiv < -0.005) return -1;
            return 0;
        }
    }

    /** 核算混合物中自由酸/强碱/弱碱总当量与净酸度（净酸 = acidEquiv - strongBaseEquiv - weakBaseEquiv） */
    public static AcidBaseBalance computeAcidBaseBalance(@Nullable Mixture mix) {
        if (mix == null || mix.isEmpty()) return new AcidBaseBalance(0.0, 0.0, 0.0, 0.0);
        double acidEq = 0.0;
        double strongBaseEq = 0.0;
        double weakBaseEq = 0.0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String s = e.getKey();
            double m = e.getValue();
            if (m <= Mixture.EPSILON_MOLES) continue;
            switch (s) {
                case H2SO4 -> acidEq += m * 2.0;
                case H3PO4 -> acidEq += m * 1.5;
                case HCL, HBR, "I", "O=[N+]([O-])O", TFOH, TSOH, HCLO4, HCLO4_ALT, HBF4 -> acidEq += m;
                case TFA -> acidEq += m * 0.8;
                case NAOH, KOH, LIOH, NAH, NAH_ALT, KH, KH_ALT, LIH, LIH_ALT, NANH2, NAOET, NAOME, KOTBU, DBU,
                        LDA, LIHMDS, NAHMDS, KHMDS,
                        NBULI, TBULI, SBULI, MELI, PHLI -> strongBaseEq += m;
                case NA2O, CAH2 -> strongBaseEq += m * 2.0;
                case NA2CO3, K2CO3, CAOH2, CAO, MGO -> weakBaseEq += m * 2.0;
                case NAHCO3, ET3N, DIPEA, PYRIDINE, IMIDAZOLE, PIPERIDINE, PYRROLIDINE, MORPHOLINE, DMAP -> weakBaseEq += m;
                default -> {}
            }
        }
        return new AcidBaseBalance(acidEq, strongBaseEq, weakBaseEq, acidEq - strongBaseEq - weakBaseEq);
    }

    /** 是否为可用于 Dean-Stark 分水器的轻质共沸带水剂 */
    public static boolean isLightAzeotropeEntrainer(@Nullable String smiles) {
        return smiles != null && LIGHT_AZEOTROPE_ENTRAINERS.contains(smiles);
    }

    /** 酸碱催化标签快速分类 */
    public static boolean isAcidCatalystTag(@Nullable String requiredCatalyst) {
        return requiredCatalyst != null && (requiredCatalyst.startsWith("acid:") || "H+".equals(requiredCatalyst));
    }

    public static boolean isBaseCatalystTag(@Nullable String requiredCatalyst) {
        return requiredCatalyst != null && (requiredCatalyst.startsWith("base:") || "NaOH".equals(requiredCatalyst));
    }

    /**
     * 基于完整 Mixture 的真实催化判定：
     * 1. 排除微量（< 0.005 mol）伪催化永动；
     * 2. 强酸/强碱催化必须满足净酸碱方向一致（同瓶 1 mol H2SO4 + 2 mol NaOH 时两者均不满足！）；
     * 3. 混酸硝化与醇分子内脱水等强脱水催化额外校验水稀释比（水/脱水酸 <= 4.5，防止极稀酸水催化硝化或脱水）。
     */
    public static boolean isSatisfied(@Nullable String requiredCatalyst,
                                      @Nullable Mixture mixture,
                                      Set<String> catalysts) {
        if (requiredCatalyst == null || requiredCatalyst.isBlank()) {
            return true;
        }
        if (mixture == null) {
            return isSatisfied(requiredCatalyst, Set.of(), catalysts);
        }
        double waterMol = mixture.getMoles(Mixture.WATER_SMILES);
        boolean significantWater = waterMol > 0.15;
        boolean lewisTag = "cat:lewis_fc".equals(requiredCatalyst)
                || "AlCl3".equals(requiredCatalyst)
                || "FeCl3".equals(requiredCatalyst)
                || "FeBr3".equals(requiredCatalyst);
        // 水相路易斯酸过滤必须抢在 catalysts.contains 之前执行，防止固相 AlCl3/FeCl3/FeBr3/BF3 在水中仍催化傅克
        Set<String> effectiveCatalysts = catalysts;
        Set<String> effectivePresent = mixture.getPresentSpecies();
        if (significantWater && lewisTag) {
            java.util.Set<String> fCat = new java.util.HashSet<>(catalysts);
            fCat.removeAll(WATER_SENSITIVE_SOLID_LEWIS);
            fCat.removeAll(WATER_SENSITIVE_LEWIS_REAGENTS);
            effectiveCatalysts = fCat;
            java.util.Set<String> fPres = new java.util.HashSet<>(effectivePresent);
            fPres.removeAll(WATER_SENSITIVE_LEWIS_REAGENTS);
            effectivePresent = fPres;
        }
        // 固相催化剂精确匹配直接通过（经水敏过滤后）
        if (effectiveCatalysts.contains(requiredCatalyst)) {
            return true;
        }
        // 首先执行集合层面匹配
        if (!isSatisfied(requiredCatalyst, effectivePresent, effectiveCatalysts)) {
            return false;
        }
        // 非酸碱标签：必须校验对应具体液相试剂达到 0.005 mol 用量门槛（防止 0.0001 mol 穿透）
        if (!isAcidCatalystTag(requiredCatalyst) && !isBaseCatalystTag(requiredCatalyst)) {
            if ("cat:lewis_fc".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, LEWIS_FC_ACIDS, 0.005, significantWater);
            }
            if ("AlCl3".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("AlCl3", ALCL3_REAGENT, ALCL3_CAN), 0.005, significantWater);
            }
            if ("FeCl3".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("FeCl3", FECL3_REAGENT, FECL3_CAN), 0.005, significantWater);
            }
            if ("FeBr3".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("FeBr3", "FeCl3", FECL3_REAGENT, FECL3_CAN, "Br[Fe](Br)Br"), 0.005, significantWater);
            }
            if ("ZnCl2".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("ZnCl2", ZNCL2_REAGENT, ZNCL2_CAN), 0.005, false);
            }
            if ("cat:hv".equals(requiredCatalyst) || "cat:uv".equals(requiredCatalyst) || "hv".equals(requiredCatalyst)) {
                return hasAny(effectivePresent, effectiveCatalysts, PHOTOCHEM_ANY_LIGHT);
            }
            if ("cat:uv_strict".equals(requiredCatalyst)) {
                return hasAny(effectivePresent, effectiveCatalysts, PHOTOCHEM_UV_STRICT);
            }
            if ("cat:pd".equals(requiredCatalyst) || "Pd/C".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, PD_HYDROGENATION, 0.005, false);
            }
            if ("cat:raney_ni".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, RANEY_NI_HYDROGENATION, 0.005, false);
            }
            if ("Raney Ni".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("Raney Ni"), 0.005, false);
            }
            if ("cat:pd_cross".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, PD_CROSS_COUPLING, 0.005, false);
            }
            if ("cat:radical".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, RADICAL_INITIATORS, 0.005, false);
            }
            if ("cat:carbene".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, CARBENE_CATALYSTS, 0.005, false);
            }
            if ("CuCl".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("CuCl", "Cl[Cu]"), 0.005, false);
            }
            if ("CuBr".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("CuBr", "Br[Cu]"), 0.005, false);
            }
            if ("CuCN".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("CuCN", "N#C[Cu]"), 0.005, false);
            }
            if ("CuI".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("CuI", "I[Cu]"), 0.005, false);
            }
            if ("OsO4".equals(requiredCatalyst) || "O=[Os](=O)(=O)=O".equals(requiredCatalyst) || "[O]=[Os](=[O])(=[O])=[O]".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("OsO4", "O=[Os](=O)(=O)=O", "[O]=[Os](=[O])(=[O])=[O]"), 0.005, false);
            }
            if ("C1CCOC1".equals(requiredCatalyst) || "THF".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of(THF, "THF"), 0.005, false);
            }
            if ("[Na+].[O-]CC".equals(requiredCatalyst) || "CC[O-].[Na+]".equals(requiredCatalyst)) {
                return hasAnySignificant(mixture, effectiveCatalysts, Set.of("[Na+].[O-]CC", "CC[O-].[Na+]"), 0.005, false);
            }
            double amt = mixture.getMoles(requiredCatalyst);
            return amt >= 0.005;
        }

        // 严格核算净酸碱当量 + 具体对应催化物种必须达到 >= 0.005 mol 门槛（杜绝弱碱掩护微量强碱或酸掩护微量硫酸穿透）
        AcidBaseBalance bal = computeAcidBaseBalance(mixture);
        if (isAcidCatalystTag(requiredCatalyst)) {
            if ("acid:thioacetal".equals(requiredCatalyst)) {
                // 缩硫醛反应自身产水，允许 BF3·OEt2 在 waterMol <= 1.5 时继续催化，大宗水 (>1.5 mol) 同样失活
                boolean excludeWaterSens = waterMol > 1.5;
                boolean hasLewisCat = hasAnySignificant(mixture, effectiveCatalysts, LEWIS_FC_ACIDS, 0.005, excludeWaterSens);
                if (hasLewisCat && bal.netAcidEquiv() >= -0.05) {
                    return true;
                }
                return bal.isNetAcidic() && hasAnySignificant(mixture, effectiveCatalysts, GENERAL_STRONG_ACIDS, 0.005, false);
            }
            if ("acid:dehydration".equals(requiredCatalyst)) {
                double p4o10Mol = mixture.getMoles(P4O10);
                double acidMol = p4o10Mol * 4.0;
                for (String a : DEHYDRATION_ACIDS) {
                    if (!P4O10.equals(a)) {
                        acidMol += mixture.getMoles(a);
                    }
                }
                if (acidMol < 0.02) return false;
                if (waterMol > acidMol * 4.5) return false;
                if (p4o10Mol >= 0.02 && bal.netAcidEquiv() >= -0.05) {
                    return true;
                }
                return bal.isNetAcidic() && hasAnySignificant(mixture, effectiveCatalysts, DEHYDRATION_ACIDS, 0.005, false);
            }
            if (!bal.isNetAcidic()) return false;
            Set<String> specificAcids = switch (requiredCatalyst) {
                case "acid:fischer_esterification", "acid:esterification" -> FISCHER_ACIDS;
                case "acid:acylation" -> ACYLATION_ACIDS;
                case "acid:nitration" -> NITRATION_ACIDS;
                case "acid:substitution" -> SUBSTITUTION_ACIDS;
                case "acid:hydration" -> HYDRATION_ACIDS;
                case "acid:hydrolysis" -> HYDROLYSIS_ACIDS;
                default -> GENERAL_STRONG_ACIDS;
            };
            if (!hasAnySignificant(mixture, effectiveCatalysts, specificAcids, 0.005, false)) {
                return false;
            }
            // 强脱水酸（混酸硝化）严禁被大量水稀释后仍然催化
            if ("acid:nitration".equals(requiredCatalyst)) {
                double acidMol = 0.0;
                for (String a : NITRATION_ACIDS) {
                    acidMol += mixture.getMoles(a);
                }
                if (acidMol < 0.02) return false;
                if (waterMol > acidMol * 4.5) return false;
            }
            return true;
        }
        if (isBaseCatalystTag(requiredCatalyst)) {
            if ("base:strong".equals(requiredCatalyst) || "NaOH".equals(requiredCatalyst)) {
                if (bal.strongBaseEquiv() - bal.acidEquiv() <= 0.005) return false;
                Set<String> accepted = "NaOH".equals(requiredCatalyst) ? Set.of(NAOH, KOH) : STRONG_BASES;
                return hasAnySignificant(mixture, effectiveCatalysts, accepted, 0.005, false);
            }
            if ("base:non_nucleophilic".equals(requiredCatalyst)) {
                if (bal.strongBaseEquiv() - bal.acidEquiv() <= 0.005) return false;
                return hasAnySignificant(mixture, effectiveCatalysts, NON_NUCLEOPHILIC_BASES, 0.005, false);
            }
            return bal.isNetBasic() && hasAnySignificant(mixture, effectiveCatalysts, MILD_BASES, 0.005, false);
        }
        return true;
    }

    private static boolean hasAnySignificant(Mixture mixture, Set<String> catalysts,
                                             Set<String> accepted, double minMol, boolean excludeWaterSensitive) {
        for (String s : accepted) {
            if (catalysts.contains(s)) return true;
            if (excludeWaterSensitive && WATER_SENSITIVE_LEWIS_REAGENTS.contains(s)) continue;
            if (mixture.getMoles(s) >= minMol) return true;
        }
        return false;
    }

    /** 供缓存键使用：计算当前混合物中脱水酸（含 P4O10*4）是否满足水稀释门槛 */
    public static boolean isDehydrationAcidSufficient(@Nullable Mixture mixture) {
        if (mixture == null || mixture.isEmpty()) return false;
        double acidMol = mixture.getMoles(P4O10) * 4.0;
        for (String a : DEHYDRATION_ACIDS) {
            if (!P4O10.equals(a)) acidMol += mixture.getMoles(a);
        }
        return acidMol >= 0.02 && mixture.getMoles(Mixture.WATER_SMILES) <= acidMol * 4.5;
    }

    /** 供缓存键使用：计算当前混合物中硝化酸是否满足水稀释门槛 */
    public static boolean isNitrationAcidSufficient(@Nullable Mixture mixture) {
        if (mixture == null || mixture.isEmpty()) return false;
        double acidMol = 0.0;
        for (String a : NITRATION_ACIDS) {
            acidMol += mixture.getMoles(a);
        }
        return acidMol >= 0.02 && mixture.getMoles(Mixture.WATER_SMILES) <= acidMol * 4.5;
    }

    /** 供缓存键使用：计算当前混合物中是否存在有效路易斯酸 */
    public static boolean hasLewisAcidReagent(@Nullable Mixture mixture) {
        if (mixture == null || mixture.isEmpty()) return false;
        boolean significantWater = mixture.getMoles(Mixture.WATER_SMILES) > 0.15;
        return hasAnySignificant(mixture, Set.of(), LEWIS_FC_ACIDS, 0.005, significantWater);
    }

    /**
     * 判断烧瓶中当前存在的物质 (presentSmiles) 与固相催化剂 (catalysts) 是否满足指定反应的催化条件。
     */
    public static boolean isSatisfied(@Nullable String requiredCatalyst,
                                      Set<String> presentSmiles,
                                      Set<String> catalysts) {
        if (requiredCatalyst == null || requiredCatalyst.isBlank()) {
            return true;
        }
        // 1. 直接精确匹配（固相催化剂如 Pd/C、AlCl3、FeBr3，或直接指定的化合物 SMILES）
        if (catalysts.contains(requiredCatalyst) || presentSmiles.contains(requiredCatalyst)) {
            return true;
        }

        // 2. 按具体有机反应机理分级判定具体酸/碱/金属催化介质
        return switch (requiredCatalyst) {
            case "acid:fischer_esterification", "acid:esterification" -> hasAny(presentSmiles, catalysts, FISCHER_ACIDS);
            case "acid:acylation" -> hasAny(presentSmiles, catalysts, ACYLATION_ACIDS);
            case "acid:nitration" -> hasAny(presentSmiles, catalysts, NITRATION_ACIDS);
            case "acid:dehydration" -> hasAny(presentSmiles, catalysts, DEHYDRATION_ACIDS);
            case "acid:substitution" -> hasAny(presentSmiles, catalysts, SUBSTITUTION_ACIDS);
            case "acid:hydration" -> hasAny(presentSmiles, catalysts, HYDRATION_ACIDS);
            case "acid:hydrolysis" -> hasAny(presentSmiles, catalysts, HYDROLYSIS_ACIDS);
            case "acid:thioacetal" -> hasAny(presentSmiles, catalysts, GENERAL_STRONG_ACIDS)
                    || hasAny(presentSmiles, catalysts, LEWIS_FC_ACIDS);
            case "H+", "acid:general", "acid:strong" -> hasAny(presentSmiles, catalysts, GENERAL_STRONG_ACIDS);
            case "base:strong" -> hasAny(presentSmiles, catalysts, STRONG_BASES);
            case "base:non_nucleophilic" -> hasAny(presentSmiles, catalysts, NON_NUCLEOPHILIC_BASES);
            case "base:mild" -> hasAny(presentSmiles, catalysts, MILD_BASES);
            case "cat:pd" -> hasAny(presentSmiles, catalysts, PD_HYDROGENATION);
            case "cat:raney_ni" -> hasAny(presentSmiles, catalysts, RANEY_NI_HYDROGENATION);
            case "Raney Ni" -> catalysts.contains("Raney Ni") || presentSmiles.contains("Raney Ni");
            case "cat:pd_cross" -> hasAny(presentSmiles, catalysts, PD_CROSS_COUPLING);
            case "cat:lewis_fc" -> hasAny(presentSmiles, catalysts, LEWIS_FC_ACIDS);
            case "cat:hv", "cat:uv", "hv" -> hasAny(presentSmiles, catalysts, PHOTOCHEM_ANY_LIGHT);
            case "cat:uv_strict" -> hasAny(presentSmiles, catalysts, PHOTOCHEM_UV_STRICT);
            case "cat:radical" -> hasAny(presentSmiles, catalysts, RADICAL_INITIATORS);
            case "cat:carbene" -> hasAny(presentSmiles, catalysts, CARBENE_CATALYSTS);
            // 兼容传统字符串催化剂名与真实试剂瓶的等价映射
            case "NaOH" -> presentSmiles.contains(NAOH) || catalysts.contains(NAOH) || presentSmiles.contains(KOH);
            case "Pd/C" -> hasAny(presentSmiles, catalysts, PD_HYDROGENATION);
            case "AlCl3" -> presentSmiles.contains(ALCL3_REAGENT) || presentSmiles.contains(ALCL3_CAN) || catalysts.contains("AlCl3");
            case "FeCl3" -> presentSmiles.contains(FECL3_REAGENT) || presentSmiles.contains(FECL3_CAN) || catalysts.contains("FeCl3");
            case "FeBr3" -> catalysts.contains("FeBr3") || catalysts.contains("FeCl3")
                    || presentSmiles.contains(FECL3_REAGENT) || presentSmiles.contains(FECL3_CAN) || presentSmiles.contains("Br[Fe](Br)Br");
            case "ZnCl2" -> catalysts.contains("ZnCl2") || presentSmiles.contains(ZNCL2_REAGENT) || presentSmiles.contains(ZNCL2_CAN);
            case "CuCl" -> catalysts.contains("CuCl") || presentSmiles.contains("Cl[Cu]") || catalysts.contains("Cl[Cu]");
            case "CuBr" -> catalysts.contains("CuBr") || presentSmiles.contains("Br[Cu]") || catalysts.contains("Br[Cu]");
            case "CuCN" -> catalysts.contains("CuCN") || presentSmiles.contains("N#C[Cu]") || catalysts.contains("N#C[Cu]");
            case "CuI" -> catalysts.contains("CuI") || presentSmiles.contains("I[Cu]") || catalysts.contains("I[Cu]");
            case "OsO4", "O=[Os](=O)(=O)=O", "[O]=[Os](=[O])(=[O])=[O]" ->
                    catalysts.contains("OsO4") || catalysts.contains("O=[Os](=O)(=O)=O") || catalysts.contains("[O]=[Os](=[O])(=[O])=[O]")
                            || presentSmiles.contains("O=[Os](=O)(=O)=O") || presentSmiles.contains("[O]=[Os](=[O])(=[O])=[O]");
            case "C1CCOC1", "THF" -> presentSmiles.contains(THF) || catalysts.contains(THF);
            case "[Na+].[O-]CC", "CC[O-].[Na+]" -> presentSmiles.contains("CC[O-].[Na+]") || presentSmiles.contains("[Na+].[O-]CC")
                    || catalysts.contains("CC[O-].[Na+]") || catalysts.contains("[Na+].[O-]CC");
            default -> false;
        };
    }

    private static boolean hasAny(Set<String> presentSmiles, Set<String> catalysts, Set<String> accepted) {
        for (String s : accepted) {
            if (presentSmiles.contains(s) || catalysts.contains(s)) {
                return true;
            }
        }
        return false;
    }

    /** 将催化剂标签转换为玩家易懂的中文实验条件说明（用于 /chemlab search 与 recipe） */
    public static String describeCatalyst(@Nullable String catalyst) {
        if (catalyst == null || catalyst.isBlank()) return "无";
        return switch (catalyst) {
            case "acid:fischer_esterification", "acid:esterification" -> "强酸(H2SO4/TfOH/TsOH/HCl/HClO4)";
            case "acid:acylation" -> "非亲核酸(H2SO4/H3PO4/TfOH/TsOH/HClO4)";
            case "acid:nitration" -> "脱水强酸(H2SO4/TfOH/HClO4)";
            case "acid:dehydration" -> "脱水酸/脱水剂(H2SO4/H3PO4/P4O10/TfOH/TsOH)";
            case "O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3" -> "十氧化四磷(P4O10)";
            case "acid:substitution" -> "促脱水酸(H2SO4/H3PO4/TfOH/TsOH)";
            case "acid:hydration" -> "水合强酸(H2SO4/H3PO4/TfOH/HClO4)";
            case "acid:hydrolysis" -> "水解强酸(H2SO4/HCl/H3PO4/TfOH/TsOH)";
            case "acid:thioacetal" -> "强酸或路易斯酸(TfOH/TsOH/HCl/H2SO4/BF3·OEt2)";
            case "H+", "acid:general", "acid:strong" -> "任意强酸";
            case "base:strong" -> "强碱(NaOH/KOH/NaH/KH/CaH2/KOtBu/LDA/LiHMDS/DBU/NaOEt)";
            case "base:non_nucleophilic" -> "非亲核强碱/离子氢化物(LDA/LiHMDS/NaHMDS/KHMDS/t-BuLi/KOtBu/DBU/NaH/KH/CaH2)";
            case "base:mild" -> "碱(NaOH/KOH/CaO/Ca(OH)2/K2CO3/Et3N/DIPEA/吡啶/咪唑/DBU)";
            case "CC(C)(C)[O-].[K+]" -> "叔丁醇钾(KOtBu)";
            case "cat:pd" -> "加氢催化剂(Pd/C 或 Raney Ni)";
            case "cat:raney_ni" -> "雷尼镍/钯碳(Raney Ni 或 Pd/C)";
            case "Raney Ni" -> "雷尼镍催化剂(Raney Ni)";
            case "Lindlar" -> "林德拉催化剂(Lindlar 顺式半加氢)";
            case "cat:pd_cross" -> "钯偶联催化剂(Pd(PPh3)4 或 Pd/C)";
            case "cat:lewis_fc" -> "路易斯酸(AlCl3/FeCl3/FeBr3/ZnCl2/BF3/BCl3/BBr3/BI3)";
            case "cat:hv", "cat:uv", "hv" -> "光催化 hν (光化学反应灯/紫外灯/日光)";
            case "cat:uv_strict" -> "紫外光催化 (光化学反应灯 365nm/254nm)";
            case "cat:radical" -> "自由基引发 (光化学灯 hν 或 AIBN/BPO)";
            case "cat:carbene" -> "卡宾催化/引发 (铜粉/CuCl/CuBr/Pd(OAc)2 或 光化学灯 hν)";
            case "C1CCOC1", "THF" -> "无水四氢呋喃(THF)";
            case "c1ccncc1" -> "吡啶";
            case "CC[O-].[Na+]" -> "乙醇钠(NaOEt)";
            case "CC(=O)[O-].[Na+]" -> "乙酸钠(NaOAc)";
            case "[Ca+2].[O-2]" -> "氧化钙/生石灰(CaO)";
            case "O=[Mn]=O" -> "二氧化锰(MnO2)";
            case "Cl[Zn]Cl" -> "无水氯化锌(ZnCl2)";
            case "Grubbs II" -> "Grubbs 二代烯烃复分解催化剂";
            case "C1CN2CCN1CC2" -> "DABCO 有机碱催化剂";
            case "CC1(C)CCCC(C)(C)N1[O]" -> "TEMPO 催化自由基氧化剂";
            case "[O]=[Os](=[O])(=[O])=[O]", "O=[Os](=O)(=O)=O" -> "四氧化锇(OsO4 顺式双羟化)";
            case "CC(C)[O][Al]([O]C(C)C)[O]C(C)C", "CC(C)O[Al](OC(C)C)OC(C)C" -> "异丙醇铝(Al(OiPr)3)";
            case "CS(C)=O" -> "二甲基亚砜(DMSO)";
            case "O=C(O)C(F)(F)F" -> "三氟乙酸(TFA)";
            case "F[B-](F)(F)F.[H+]" -> "氟硼酸(HBF4)";
            case "[NH2-].[Na+]" -> "氨基钠(NaNH2)";
            case "BrP(Br)Br" -> "三溴化磷(PBr3 催化)";
            case "CCN(CC)CC" -> "三乙胺(Et3N)";
            case "N" -> "液氨(NH3)";
            case "FB(F)F" -> "三氟化硼(BF3)";
            case "CC[O+](CC)[B-](F)(F)F" -> "三氟化硼乙醚(BF3·OEt2)";
            case "ClB(Cl)Cl" -> "三氯化硼(BCl3)";
            case "BrB(Br)Br" -> "三溴化硼(BBr3)";
            case "IB(I)I" -> "三碘化硼(BI3)";
            default -> catalyst;
        };
    }
}
