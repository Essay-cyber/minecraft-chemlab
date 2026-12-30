package com.yourmod.chemlab.core.live;

import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Atom;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 纯 Java 通用有机合成机理规则引擎（零外部依赖、单 JAR 开箱即用）：
 * 基于分子图官能团识别与断键/成键重组，把库里从未配对过的任意有机底物实时推演出新产物 SMILES。
 */
public final class PureJavaOrganicEngine {
    public record PredictedReaction(
            String name,
            Map<String, Double> reactants,
            Map<String, Double> products,
            @Nullable String catalyst,
            boolean waterSensitive,
            double minTempK,
            double maxTempK,
            double baseRate,
            double yieldRatio,
            double enthalpyKj,
            boolean releasesGas,
            String source,
            Map<String, String> productHintNames
    ) {}

    private static final String WATER = "O";
    private static final String HCL = "Cl";
    private static final String HBR = "Br";
    private static final String HI = "I";
    private static final String AMMONIA = "N";
    private static final String NAOH = "[Na+].[OH-]";
    private static final String KOH = "[K+].[OH-]";
    private static final String LIOH = "[Li+].[OH-]";
    private static final String NAHCO3 = "O=C([O-])O.[Na+]";
    private static final String SOCL2 = "O=S(Cl)Cl";
    private static final String OXALYL_CL = "O=C(Cl)C(=O)Cl";
    private static final String SO2 = "O=S=O";
    private static final String CO = "[C-]#[O+]";
    private static final String CO2 = "O=C=O";
    private static final String NACN = "[C-]#N.[Na+]";
    private static final String KCN = "[C-]#N.[K+]";
    private static final String NABH4 = "[BH4-].[Na+]";
    private static final String LIALH4 = "[AlH4-].[Li+]";
    private static final String H2 = "[H][H]";
    private static final String KMNO4 = "[K+].[O]=[Mn](=[O])(=[O])[O-]";
    private static final String CRO3 = "[O]=[Cr](=[O])=[O]";
    private static final String NH2OH = "NO";

    private static String baseMetalSymbol(String baseSmiles) {
        if (KOH.equals(baseSmiles)) return "K";
        if (LIOH.equals(baseSmiles)) return "Li";
        return "Na";
    }

    private PureJavaOrganicEngine() {}

    public static Optional<PredictedReaction> predict(
            Set<String> presentSmiles,
            Set<String> catalysts,
            double tempK,
            boolean hasWater
    ) {
        if (presentSmiles == null || presentSmiles.isEmpty()) return Optional.empty();

        // 解析每个在场化合物的分子图
        Map<String, MolGraph> graphs = new LinkedHashMap<>();
        for (String s : presentSmiles) {
            if (s == null || s.isBlank() || s.length() > 140) continue;
            MolGraph g = PureJavaSmilesLayout.parseSmiles(s);
            if (g != null && g.atoms.size() <= 70) {
                graphs.put(s, g);
            }
        }

        PredictedReaction extra = flaskRules(graphs,tempK,hasWater);
        if (extra != null) return Optional.of(extra);

        boolean hasStrongAcid = AcidCatalysisRules.isSatisfied("acid:general", presentSmiles, catalysts);
        boolean hasEsterAcid = AcidCatalysisRules.isSatisfied("acid:fischer_esterification", presentSmiles, catalysts);
        boolean hasHydrolysisAcid = AcidCatalysisRules.isSatisfied("acid:hydrolysis", presentSmiles, catalysts);
        String baseSmiles = presentSmiles.contains(NAOH) ? NAOH
                : (presentSmiles.contains(KOH) ? KOH
                : (presentSmiles.contains(LIOH) ? LIOH : null));
        boolean hasStrongBase = baseSmiles != null;
        boolean hasMildBase = AcidCatalysisRules.isSatisfied("base:mild", presentSmiles, catalysts);
        boolean hasPdCross = AcidCatalysisRules.isSatisfied("cat:pd_cross", presentSmiles, catalysts);
        boolean hasPdC = AcidCatalysisRules.isSatisfied("cat:pd", presentSmiles, catalysts);

        // 0. 盐态游离化最高优先（胺盐碱化游离、醇盐/酚盐游离、酰氯遇水水解）
        if ((baseSmiles != null || presentSmiles.contains(NAHCO3)) && tempK >= 263.15 && tempK <= 380.15) {
            Optional<PredictedReaction> r = tryAmineSaltFreeing(graphs, baseSmiles);
            if (r.isPresent()) return r;
        }
        if ((hasWater || presentSmiles.contains(HCL) || presentSmiles.contains(HBR)) && tempK >= 253.15 && tempK <= 380.15) {
            Optional<PredictedReaction> r = tryAlkoxideOrPhenoxideFreeing(graphs, presentSmiles);
            if (r.isPresent()) return r;
        }
        if (hasWater && tempK >= 263.15 && tempK <= 380.15) {
            Optional<PredictedReaction> r = tryAcylChlorideHydrolysis(graphs);
            if (r.isPresent()) return r;
        }

        // 1. 酰氯 + 伯/仲胺/氨 -> 酰胺 + HCl（室温即极快，严格无水）
        if (!hasWater && tempK >= 253.15 && tempK <= 390.15) {
            Optional<PredictedReaction> r = tryAcylChlorideAmidation(graphs);
            if (r.isPresent()) return r;
            if (presentSmiles.contains(AMMONIA)) {
                Optional<PredictedReaction> r2 = tryAcylChlorideAmmonia(graphs);
                if (r2.isPresent()) return r2;
            }
        }

        // 2. 酰氯 + 醇/酚 -> 酯 + HCl（严格无水）
        if (!hasWater && tempK >= 273.15 && tempK <= 390.15) {
            Optional<PredictedReaction> r = tryAcylChlorideEsterification(graphs);
            if (r.isPresent()) return r;
        }

        // 2B. 开链酸酐 + 伯/仲胺 -> 酰胺 + 羧酸（优先于酚酯化，支持对氨基苯酚选择性 N-乙酰化）
        if (tempK >= 273.15 && tempK <= 400.15) {
            Optional<PredictedReaction> r = tryAnhydrideAmidation(graphs);
            if (r.isPresent()) return r;
        }
        // 2C. 开链酸酐 + 醇/酚 -> 酯 + 羧酸
        if (tempK >= 293.15 && tempK <= 420.15) {
            Optional<PredictedReaction> r = tryAnhydrideEsterification(graphs);
            if (r.isPresent()) return r;
        }

        // 3. 羧酸 + SOCl2 / 草酰氯 -> 酰氯（需无水）
        if (!hasWater && (graphs.containsKey(SOCL2) || graphs.containsKey(OXALYL_CL)) && tempK >= 273.15 && tempK <= 400.15) {
            Optional<PredictedReaction> r = tryAcidToAcylChloride(graphs, tempK);
            if (r.isPresent()) return r;
        }

        // 4. 通用 Suzuki-Miyaura 偶联：芳基溴/碘 + 芳基硼酸 -> 联芳烃
        if (hasPdCross && (hasMildBase || hasStrongBase) && tempK >= 333.15 && tempK <= 430.15) {
            Optional<PredictedReaction> r = trySuzukiCoupling(graphs);
            if (r.isPresent()) return r;
        }

        // 5. 通用 Fischer 酯化：任意羧酸 + 任意醇（酸催化）-> 酯 + H2O
        if (hasEsterAcid && tempK >= 333.15 && tempK <= 430.15) {
            Optional<PredictedReaction> r = tryFischerEsterification(graphs);
            if (r.isPresent()) return r;
        }

        // 6. 通用酯碱水解（皂化）：任意酯 + NaOH/KOH/LiOH -> 羧酸盐 + 醇
        if (baseSmiles != null && tempK >= 303.15 && tempK <= 430.15) {
            Optional<PredictedReaction> r = tryEsterSaponification(graphs, baseSmiles);
            if (r.isPresent()) return r;
        }

        // 7. 通用羧酸中和成盐：任意羧酸 + NaOH/KOH/LiOH / NaHCO3
        if ((baseSmiles != null || presentSmiles.contains(NAHCO3)) && tempK >= 273.15 && tempK <= 390.15) {
            Optional<PredictedReaction> r = tryAcidNeutralization(graphs, baseSmiles);
            if (r.isPresent()) return r;
        }

        // 8. 通用羧酸盐酸化游离：任意羧酸钠/钾/锂盐 + 强酸
        if (hasStrongAcid && tempK >= 273.15 && tempK <= 390.15) {
            Optional<PredictedReaction> r = tryCarboxylateAcidification(graphs, presentSmiles);
            if (r.isPresent()) return r;
        }

        // 8B. 通用一锅 Williamson 醚化：酚/醇 + 卤代烷 + 强碱 -> 醚 + MX + H2O
        if (baseSmiles != null && tempK >= 303.15 && tempK <= 420.15) {
            Optional<PredictedReaction> r = tryOnePotWilliamsonEther(graphs, baseSmiles);
            if (r.isPresent()) return r;
        }

        // 8C. 通用伯/仲胺与卤代烷 SN2 烷基化制胺
        if (tempK >= 293.15 && tempK <= 415.15) {
            Optional<PredictedReaction> r = tryAmineAlkylation(graphs);
            if (r.isPresent()) return r;
        }

        // 9. 通用卤代烷氰化：R-Br/Cl/I + NaCN/KCN -> R-CN + MX
        if ((presentSmiles.contains(NACN) || presentSmiles.contains(KCN)) && tempK >= 313.15 && tempK <= 430.15) {
            Optional<PredictedReaction> r = tryHalideCyanation(graphs, presentSmiles.contains(NACN) ? NACN : KCN);
            if (r.isPresent()) return r;
        }

        // 10. 通用卤代烷 SN2 水解：R-Br/Cl/I + NaOH/KOH/LiOH -> R-OH + MX
        if (baseSmiles != null && tempK >= 323.15 && tempK <= 410.15) {
            Optional<PredictedReaction> r = tryHalideHydrolysis(graphs, baseSmiles);
            if (r.isPresent()) return r;
        }

        // 11. 通用醛/酮氢化还原：R-CHO / R2C=O + NaBH4 / LiAlH4 -> 醇
        if ((presentSmiles.contains(NABH4) || (!hasWater && presentSmiles.contains(LIALH4)))
                && tempK >= 273.15 && tempK <= 360.15) {
            String reductant = presentSmiles.contains(NABH4) ? NABH4 : LIALH4;
            Optional<PredictedReaction> r = tryCarbonylReduction(graphs, reductant);
            if (r.isPresent()) return r;
        }

        // 12. 通用氧化（KMnO4 / CrO3）：伯醇/醛 -> 羧酸，仲醇 -> 酮
        if ((presentSmiles.contains(KMNO4) || presentSmiles.contains(CRO3))
                && tempK >= 293.15 && tempK <= 400.15) {
            String ox = presentSmiles.contains(KMNO4) ? KMNO4 : CRO3;
            Optional<PredictedReaction> r = tryAlcoholOrAldehydeOxidation(graphs, ox);
            if (r.isPresent()) return r;
        }

        // 13. 催化加氢族（Pd/C 或 Raney Ni）：硝基 -> 芳胺、烯烃 -> 烷烃、腈 -> 伯胺
        if (presentSmiles.contains(H2) && hasPdC && tempK >= 293.15 && tempK <= 420.15) {
            Optional<PredictedReaction> r = tryNitroHydrogenation(graphs);
            if (r.isPresent()) return r;
            Optional<PredictedReaction> r2 = tryAlkeneHydrogenation(graphs);
            if (r2.isPresent()) return r2;
            Optional<PredictedReaction> r3 = tryNitrileHydrogenation(graphs);
            if (r3.isPresent()) return r3;
        }

        // 13B. 通用腈酸催化彻底水解成羧酸：R-CN + 2 H2O + HCl -> R-COOH + NH4Cl
        if (hasWater && presentSmiles.contains(HCL) && tempK >= 353.15 && tempK <= 435.15) {
            Optional<PredictedReaction> r = tryNitrileHydrolysis(graphs);
            if (r.isPresent()) return r;
        }

        // 13C. 通用酰胺酸/碱水解
        if (((hasWater && hasHydrolysisAcid) || baseSmiles != null) && tempK >= 353.15 && tempK <= 455.15) {
            Optional<PredictedReaction> r = tryAmideHydrolysis(graphs, baseSmiles, hasWater && hasHydrolysisAcid);
            if (r.isPresent()) return r;
        }

        // 14. 通用芳香醛 Cannizzaro 歧化：2 Ar-CHO + MOH -> Ar-CH2OH + Ar-COOM
        if (baseSmiles != null && tempK >= 313.15 && tempK <= 400.15) {
            Optional<PredictedReaction> r = tryCannizzaro(graphs, baseSmiles);
            if (r.isPresent()) return r;
        }

        // 15. 通用醛/酮与羟胺缩合成肟 / 与伯胺缩合成亚胺 (Schiff 碱)
        if (presentSmiles.contains(NH2OH) && tempK >= 293.15 && tempK <= 380.15) {
            Optional<PredictedReaction> r = tryOximeFormation(graphs);
            if (r.isPresent()) return r;
        }
        if (tempK >= 293.15 && tempK <= 390.15) {
            Optional<PredictedReaction> r = tryImineFormation(graphs);
            if (r.isPresent()) return r;
        }

        return Optional.empty();
    }

    // ==================== 官能团识别与分子图拼接 ====================

    /** 查找羧基 [C](=O)[OH]：返回 [carbonylC, ohO] */
    @Nullable
    private static int[] findCarboxylicAcid(MolGraph g) {
        if (g.atoms.size() < 3) return null;
        for (int c = 0; c < g.atoms.size(); c++) {
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol) || ca.aromatic) continue;
            int dblO = -1;
            int ohO = -1;
            int carbonNb = -1;
            for (Bond b : g.bondsOf(c)) {
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("O".equals(na.symbol) && b.order == 2 && g.bondsOf(nb).size() == 1) {
                    dblO = nb;
                } else if ("O".equals(na.symbol) && b.order == 1 && g.bondsOf(nb).size() == 1 && na.charge == 0) {
                    ohO = nb;
                } else if ("C".equals(na.symbol)) {
                    carbonNb = nb;
                }
            }
            if (dblO >= 0 && ohO >= 0 && (carbonNb >= 0 || g.atoms.size() == 3)) {
                return new int[]{c, ohO};
            }
        }
        return null;
    }

    /** 查找酰氯 [C](=O)Cl：返回 [carbonylC, clAtom] */
    @Nullable
    private static int[] findAcylChloride(MolGraph g) {
        for (int c = 0; c < g.atoms.size(); c++) {
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol) || ca.aromatic) continue;
            int dblO = -1, cl = -1, cNb = -1;
            for (Bond b : g.bondsOf(c)) {
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("O".equals(na.symbol) && b.order == 2) dblO = nb;
                else if ("Cl".equals(na.symbol) && b.order == 1) cl = nb;
                else if ("C".equals(na.symbol)) cNb = nb;
            }
            if (dblO >= 0 && cl >= 0 && cNb >= 0) return new int[]{c, cl};
        }
        return null;
    }

    /** 查找醇/酚羟基（排除羧酸中的 -OH）：返回 [oAtom, attachedC] */
    @Nullable
    private static int[] findAlcoholOrPhenol(MolGraph g, boolean allowPhenol) {
        if (g.atoms.size() < 2) return null;
        for (int o = 0; o < g.atoms.size(); o++) {
            Atom oa = g.atoms.get(o);
            if (!"O".equals(oa.symbol) || oa.charge != 0) continue;
            List<Bond> bs = g.bondsOf(o);
            if (bs.size() != 1 || bs.get(0).order != 1) continue;
            int c = bs.get(0).other(o);
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol)) continue;
            if (!allowPhenol && ca.aromatic) continue;
            // 排除羧酸/半缩醛等羰基碳
            boolean hasDblO = false;
            for (Bond cb : g.bondsOf(c)) {
                int nb = cb.other(c);
                if (nb != o && "O".equals(g.atoms.get(nb).symbol) && cb.order == 2) hasDblO = true;
            }
            if (!hasDblO) return new int[]{o, c};
        }
        return null;
    }

    /** 查找伯/仲胺：返回 nAtom（排除酰胺氮与硝基氮） */
    private static int findPrimaryOrSecondaryAmine(MolGraph g) {
        for (int n = 0; n < g.atoms.size(); n++) {
            Atom na = g.atoms.get(n);
            if (!"N".equals(na.symbol) || na.aromatic || na.charge != 0) continue;
            if (g.implicitHydrogens(n) < 1) continue;
            boolean hasC = false;
            boolean isAmide = false;
            for (Bond b : g.bondsOf(n)) {
                if (b.order != 1) { isAmide = true; break; }
                int nb = b.other(n);
                Atom nba = g.atoms.get(nb);
                if ("C".equals(nba.symbol)) {
                    hasC = true;
                    for (Bond cb : g.bondsOf(nb)) {
                        int cnb = cb.other(nb);
                        if ("O".equals(g.atoms.get(cnb).symbol) && cb.order == 2) isAmide = true;
                    }
                }
            }
            if (hasC && !isAmide) return n;
        }
        return -1;
    }

    /** 查找酯基 R-C(=O)-O-R'（排除酸酐、氨基甲酸酯/Boc 与碳酸酯）：返回 [carbonylC, alkoxyO, alkylC] */
    @Nullable
    private static int[] findEster(MolGraph g) {
        for (int c = 0; c < g.atoms.size(); c++) {
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol) || ca.aromatic) continue;
            int dblO = -1, esterO = -1, singleOCount = 0;
            boolean hasBadHetero = false;
            for (Bond b : g.bondsOf(c)) {
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("O".equals(na.symbol) && b.order == 2 && g.bondsOf(nb).size() == 1) dblO = nb;
                else if ("O".equals(na.symbol) && b.order == 1 && g.bondsOf(nb).size() == 2) {
                    esterO = nb;
                    singleOCount++;
                } else if ("C".equals(na.symbol) && b.order == 1) {
                    // 正常碳侧链
                } else {
                    hasBadHetero = true; // 排除氨基甲酸酯 (连 N)、酰氯等
                }
            }
            if (dblO >= 0 && esterO >= 0 && singleOCount == 1 && !hasBadHetero) {
                for (int nb : g.neighborsOf(esterO)) {
                    if (nb != c && "C".equals(g.atoms.get(nb).symbol)) {
                        // 排除酸酐（另一侧也是 C=O）
                        boolean otherIsAcyl = false;
                        for (Bond ob : g.bondsOf(nb)) {
                            if (ob.order == 2 && "O".equals(g.atoms.get(ob.other(nb)).symbol)) otherIsAcyl = true;
                        }
                        if (!otherIsAcyl) return new int[]{c, esterO, nb};
                    }
                }
            }
        }
        return null;
    }

    /** 查找芳基溴/碘：返回 [arylC, halAtom] */
    @Nullable
    private static int[] findArylHalide(MolGraph g) {
        for (int i = 0; i < g.atoms.size(); i++) {
            Atom a = g.atoms.get(i);
            if (!("Br".equals(a.symbol) || "I".equals(a.symbol))) continue;
            List<Bond> bs = g.bondsOf(i);
            if (bs.size() != 1) continue;
            int c = bs.get(0).other(i);
            if ("C".equals(g.atoms.get(c).symbol) && g.atoms.get(c).aromatic) {
                return new int[]{c, i};
            }
        }
        return null;
    }

    /** 查找芳基硼酸 Ar-B(OH)2：返回 [arylC, bAtom, o1, o2] */
    @Nullable
    private static int[] findArylBoronicAcid(MolGraph g) {
        for (int b = 0; b < g.atoms.size(); b++) {
            if (!"B".equals(g.atoms.get(b).symbol)) continue;
            int arylC = -1;
            List<Integer> ohs = new ArrayList<>();
            for (int nb : g.neighborsOf(b)) {
                Atom na = g.atoms.get(nb);
                if ("C".equals(na.symbol) && na.aromatic) arylC = nb;
                else if ("O".equals(na.symbol) && g.bondsOf(nb).size() == 1) ohs.add(nb);
            }
            if (arylC >= 0 && ohs.size() == 2) {
                return new int[]{arylC, b, ohs.get(0), ohs.get(1)};
            }
        }
        return null;
    }

    /** 仅限 SN2 的甲基/伯/仲卤代烷 R-Cl/Br/I（严格排除叔卤代烷 cNeighbors >= 3） */
    @Nullable
    private static int[] findSn2AlkylHalide(MolGraph g) {
        int[] hal = findAlkylHalide(g);
        if (hal == null) return null;
        int c = hal[0];
        if (g.implicitHydrogens(c) == 0) return null;
        int cNeighbors = 0;
        for (int nb : g.neighborsOf(c)) {
            if ("C".equals(g.atoms.get(nb).symbol)) cNeighbors++;
        }
        return cNeighbors >= 3 ? null : hal;
    }

    /** 查找脂肪族卤代烷 R-Cl/Br/I：返回 [alkylC, halAtom] */
    @Nullable
    private static int[] findAlkylHalide(MolGraph g) {
        if (g.atoms.size() < 2) return null;
        for (int h = 0; h < g.atoms.size(); h++) {
            Atom ha = g.atoms.get(h);
            if (!("Cl".equals(ha.symbol) || "Br".equals(ha.symbol) || "I".equals(ha.symbol))) continue;
            List<Bond> bs = g.bondsOf(h);
            if (bs.size() != 1) continue;
            int c = bs.get(0).other(h);
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol) || ca.aromatic) continue;
            // 排除酰氯/烯基卤/多卤甲烷
            boolean bad = false;
            int halOnC = 0;
            for (Bond cb : g.bondsOf(c)) {
                if (cb.order > 1) { bad = true; break; }
                String s = g.atoms.get(cb.other(c)).symbol;
                if ("Cl".equals(s) || "Br".equals(s) || "I".equals(s)) halOnC++;
            }
            if (!bad && halOnC == 1) return new int[]{c, h};
        }
        return null;
    }

    /** 查找醛或酮：返回 [carbonylC, dblO, isAldehyde(1/0)] */
    @Nullable
    private static int[] findAldehydeOrKetone(MolGraph g) {
        for (int c = 0; c < g.atoms.size(); c++) {
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol) || ca.aromatic) continue;
            int dblO = -1;
            int cNeighbors = 0;
            boolean hasOtherHetero = false;
            for (Bond b : g.bondsOf(c)) {
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("O".equals(na.symbol) && b.order == 2) dblO = nb;
                else if ("C".equals(na.symbol) && b.order == 1) cNeighbors++;
                else hasOtherHetero = true;
            }
            if (dblO >= 0 && !hasOtherHetero && (cNeighbors == 1 || cNeighbors == 2)) {
                return new int[]{c, dblO, cNeighbors == 1 ? 1 : 0};
            }
        }
        return null;
    }

    /** 合并两个分子图，各自删除指定离去原子并在 (anchorA, anchorB) 之间建立指定键级的化学键 */
    private static String fuseGraphs(MolGraph gA, Set<Integer> dropA, int anchorA,
                                     MolGraph gB, Set<Integer> dropB, int anchorB) {
        return fuseGraphsWithOrder(gA, dropA, anchorA, gB, dropB, anchorB, 1);
    }

    private static String fuseGraphsWithOrder(MolGraph gA, Set<Integer> dropA, int anchorA,
                                              MolGraph gB, Set<Integer> dropB, int anchorB, int bondOrder) {
        MolGraph out = new MolGraph();
        Map<Integer, Integer> mapA = new HashMap<>();
        for (int i = 0; i < gA.atoms.size(); i++) {
            if (dropA.contains(i)) continue;
            int id = out.atoms.size();
            mapA.put(i, id);
            out.atoms.add(gA.atoms.get(i).copy(id));
        }
        for (Bond b : gA.bonds) {
            Integer u = mapA.get(b.a), v = mapA.get(b.b);
            if (u != null && v != null) out.addBond(u, v, b.order);
        }

        Map<Integer, Integer> mapB = new HashMap<>();
        for (int i = 0; i < gB.atoms.size(); i++) {
            if (dropB.contains(i)) continue;
            int id = out.atoms.size();
            mapB.put(i, id);
            out.atoms.add(gB.atoms.get(i).copy(id));
        }
        for (Bond b : gB.bonds) {
            Integer u = mapB.get(b.a), v = mapB.get(b.b);
            if (u != null && v != null) out.addBond(u, v, b.order);
        }

        Integer na = mapA.get(anchorA);
        Integer nb = mapB.get(anchorB);
        if (na != null && nb != null) {
            out.addBond(na, nb, bondOrder);
        }
        return PureJavaSmilesLayout.toSmiles(out);
    }

    /** 查找开链酸酐 R-C(=O)-O-C(=O)-R'：返回 [acylC1, bridgeO, acylC2] */
    @Nullable
    private static int[] findOpenAnhydride(MolGraph g) {
        for (int o = 0; o < g.atoms.size(); o++) {
            Atom oa = g.atoms.get(o);
            if (!"O".equals(oa.symbol) || oa.charge != 0) continue;
            List<Bond> bs = g.bondsOf(o);
            if (bs.size() != 2 || bs.get(0).order != 1 || bs.get(1).order != 1) continue;
            int c1 = bs.get(0).other(o), c2 = bs.get(1).other(o);
            if (!isCarbonylCarbon(g, c1) || !isCarbonylCarbon(g, c2)) continue;
            MolGraph copy = g.copy();
            copy.removeBond(c1, o);
            if (bfsComponent(copy, c1).contains(o)) continue; // 排除环状酸酐
            return new int[]{c1, o, c2};
        }
        return null;
    }

    private static boolean isCarbonylCarbon(MolGraph g, int c) {
        Atom ca = g.atoms.get(c);
        if (!"C".equals(ca.symbol) || ca.aromatic) return false;
        for (Bond b : g.bondsOf(c)) {
            if (b.order == 2 && "O".equals(g.atoms.get(b.other(c)).symbol)) return true;
        }
        return false;
    }

    /** 查找有机腈 R-C#N：返回 [nitrileC, nitrileN] */
    @Nullable
    private static int[] findNitrile(MolGraph g) {
        for (int c = 0; c < g.atoms.size(); c++) {
            Atom ca = g.atoms.get(c);
            if (!"C".equals(ca.symbol) || ca.aromatic || ca.charge != 0) continue;
            int nAtom = -1;
            boolean hasOrganicC = false;
            for (Bond b : g.bondsOf(c)) {
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if ("N".equals(na.symbol) && b.order == 3 && na.charge == 0 && g.bondsOf(nb).size() == 1) {
                    nAtom = nb;
                } else if ("C".equals(na.symbol) && b.order == 1) {
                    hasOrganicC = true;
                }
            }
            if (nAtom >= 0 && hasOrganicC) return new int[]{c, nAtom};
        }
        return null;
    }

    /** 查找非芳香普通酰胺 R-C(=O)-NR'2（严格排除内酰胺、氨基甲酸酯/Boc、脲与酰亚胺）：返回 [carbonylC, nAtom] */
    @Nullable
    private static int[] findOpenAmide(MolGraph g) {
        for (int c = 0; c < g.atoms.size(); c++) {
            if (!isCarbonylCarbon(g, c)) continue;
            int nAtom = -1;
            int nCount = 0;
            boolean hasSingleO = false;
            boolean hasOtherBad = false;
            for (Bond b : g.bondsOf(c)) {
                int nb = b.other(c);
                Atom na = g.atoms.get(nb);
                if (b.order == 2 && "O".equals(na.symbol)) continue;
                if (b.order == 1 && "N".equals(na.symbol) && !na.aromatic && na.charge == 0) {
                    nCount++;
                    nAtom = nb;
                } else if (b.order == 1 && "O".equals(na.symbol)) {
                    hasSingleO = true; // 氨基甲酸酯 / Boc
                } else if (b.order == 1 && "C".equals(na.symbol)) {
                    // 正常碳侧链
                } else {
                    hasOtherBad = true;
                }
            }
            if (nCount != 1 || hasSingleO || hasOtherBad || nAtom < 0) continue;
            // 排除酰亚胺（N 还连着另一个 C=O）
            boolean isImide = false;
            for (int nb : g.neighborsOf(nAtom)) {
                if (nb != c && isCarbonylCarbon(g, nb)) {
                    isImide = true;
                    break;
                }
            }
            if (isImide) continue;
            MolGraph copy = g.copy();
            copy.removeBond(c, nAtom);
            if (bfsComponent(copy, c).contains(nAtom)) continue;
            return new int[]{c, nAtom};
        }
        return null;
    }

    // ==================== 15 类具体通用反应实现 ====================

    private static Optional<PredictedReaction> tryFischerEsterification(Map<String, MolGraph> graphs) {
        for (var eAcid : graphs.entrySet()) {
            int[] acid = findCarboxylicAcid(eAcid.getValue());
            if (acid == null) continue;
            for (var eAlc : graphs.entrySet()) {
                if (eAlc.getKey().equals(eAcid.getKey())) continue;
                int[] alc = findAlcoholOrPhenol(eAlc.getValue(), false);
                if (alc == null) continue;
                String ester = fuseGraphs(eAcid.getValue(), Set.of(acid[1]), acid[0],
                        eAlc.getValue(), Set.of(), alc[0]);
                if (ester.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用 Fischer 酯化反应 (实时推演)",
                        Map.of(eAcid.getKey(), 1.0, eAlc.getKey(), 1.0),
                        Map.of(ester, 1.0, WATER, 1.0),
                        "acid:fischer_esterification", false, 333.15, 430.15, 0.04, 0.85, -15.0, false,
                        "live_java", Map.of()
                ));
            }
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryAcylChlorideEsterification(Map<String, MolGraph> graphs) {
        for (var eAcyl : graphs.entrySet()) {
            int[] acyl = findAcylChloride(eAcyl.getValue());
            if (acyl == null) continue;
            for (var eAlc : graphs.entrySet()) {
                if (eAlc.getKey().equals(eAcyl.getKey())) continue;
                int[] alc = findAlcoholOrPhenol(eAlc.getValue(), true);
                if (alc == null) continue;
                String ester = fuseGraphs(eAcyl.getValue(), Set.of(acyl[1]), acyl[0],
                        eAlc.getValue(), Set.of(), alc[0]);
                if (ester.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用酰氯醇解成酯反应 (实时推演)",
                        Map.of(eAcyl.getKey(), 1.0, eAlc.getKey(), 1.0),
                        Map.of(ester, 1.0, HCL, 1.0),
                        null, true, 273.15, 390.15, 0.09, 0.94, -55.0, true,
                        "live_java", Map.of()
                ));
            }
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryAcylChlorideAmidation(Map<String, MolGraph> graphs) {
        for (var eAcyl : graphs.entrySet()) {
            int[] acyl = findAcylChloride(eAcyl.getValue());
            if (acyl == null) continue;
            for (var eAm : graphs.entrySet()) {
                if (eAm.getKey().equals(eAcyl.getKey())) continue;
                int nAtom = findPrimaryOrSecondaryAmine(eAm.getValue());
                if (nAtom < 0) continue;
                String amide = fuseGraphs(eAcyl.getValue(), Set.of(acyl[1]), acyl[0],
                        eAm.getValue(), Set.of(), nAtom);
                if (amide.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用酰氯氨解成酰胺反应 (实时推演)",
                        Map.of(eAcyl.getKey(), 1.0, eAm.getKey(), 1.0),
                        Map.of(amide, 1.0, HCL, 1.0),
                        null, true, 268.15, 390.15, 0.11, 0.95, -65.0, true,
                        "live_java", Map.of(amide, "合成酰胺")
                ));
            }
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryAcidToAcylChloride(Map<String, MolGraph> graphs, double tempK) {
        boolean useOxalyl = graphs.containsKey(OXALYL_CL);
        boolean useSocl2 = graphs.containsKey(SOCL2) && tempK >= 313.15;
        if (!useOxalyl && !useSocl2) return Optional.empty();
        for (var eAcid : graphs.entrySet()) {
            if (eAcid.getKey().contains(".")) continue;
            int[] acid = findCarboxylicAcid(eAcid.getValue());
            if (acid == null) continue;
            MolGraph copy = eAcid.getValue().copy();
            copy.atoms.get(acid[1]).symbol = "Cl";
            String acylCl = PureJavaSmilesLayout.toSmiles(copy);
            if (useOxalyl) {
                return Optional.of(new PredictedReaction(
                        "通用羧酸草酰氯温和酰氯化 (实时推演)",
                        Map.of(eAcid.getKey(), 1.0, OXALYL_CL, 1.0),
                        Map.of(acylCl, 1.0, CO, 1.0, CO2, 1.0, HCL, 1.0),
                        null, true, 273.15, 363.15, 0.082, 0.94, -46.0, true,
                        "live_java", Map.of()
                ));
            }
            return Optional.of(new PredictedReaction(
                    "通用羧酸氯化制酰氯反应 (实时推演)",
                    Map.of(eAcid.getKey(), 1.0, SOCL2, 1.0),
                    Map.of(acylCl, 1.0, SO2, 1.0, HCL, 1.0),
                    null, true, 313.15, 400.15, 0.06, 0.90, -28.0, true,
                    "live_java", Map.of()
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> trySuzukiCoupling(Map<String, MolGraph> graphs) {
        for (var eHal : graphs.entrySet()) {
            int[] hal = findArylHalide(eHal.getValue());
            if (hal == null) continue;
            for (var eBor : graphs.entrySet()) {
                if (eBor.getKey().equals(eHal.getKey())) continue;
                int[] bor = findArylBoronicAcid(eBor.getValue());
                if (bor == null) continue;
                String biaryl = fuseGraphs(
                        eHal.getValue(), Set.of(hal[1]), hal[0],
                        eBor.getValue(), Set.of(bor[1], bor[2], bor[3]), bor[0]
                );
                if (biaryl.isBlank()) continue;
                String base = null;
                for (String k:List.of(KOH,NAOH,"O=C([O-])[O-].[K+].[K+]","O=C([O-])[O-].[Na+].[Na+]",NAHCO3))
                    if (graphs.containsKey(k)) { base=k; break; }
                if (base==null) continue;
                String metal=base.contains("[K+]")?"[K+]":"[Na+]";
                String salt="["+eHal.getValue().atoms.get(hal[1]).symbol+"-]."+metal;
                boolean carbonate=base.startsWith("O=C");
                Map<String,Double> products=new LinkedHashMap<>(Map.of(biaryl,1.,salt,1.));
                if (carbonate && !base.equals(NAHCO3)) {
                    products.put("O=B[O-]."+metal,1.);
                    products.put(WATER,1.);
                } else products.put("OB(O)O",1.);
                if (carbonate) products.put(CO2,1.);
                return Optional.of(new PredictedReaction(
                        "通用 Suzuki-Miyaura 交叉偶联 (实时推演)",
                        Map.of(eHal.getKey(),1.,eBor.getKey(),1.,base,1.), products,
                        "cat:pd_cross", false, 333.15, 430.15, 0.045, 0.88, -45.0, carbonate,
                        "live_java", Map.of(biaryl, "联芳烃偶联产物")
                ));
            }
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryEsterSaponification(Map<String, MolGraph> graphs, String baseSmiles) {
        for (var eEst : graphs.entrySet()) {
            int[] est = findEster(eEst.getValue());
            if (est == null) continue;
            MolGraph g = eEst.getValue().copy();
            g.removeBond(est[0], est[1]);
            // BFS 分离酰基片段和烷氧基片段
            Set<Integer> acylComp = bfsComponent(g, est[0]);
            Set<Integer> alcComp = bfsComponent(g, est[1]);
            if (acylComp.contains(est[1])) continue; // 内酯暂交由 RDKit 引擎处理
            MolGraph saltG = g.subgraph(acylComp);
            int mappedC = findMappedId(acylComp, est[0]);
            int negO = saltG.addAtom("O", false, -1, 0, true);
            saltG.addBond(mappedC, negO, 1);
            saltG.addAtom(baseMetalSymbol(baseSmiles), false, 1, 0, true);
            MolGraph alcG = g.subgraph(alcComp);
            String saltSm = PureJavaSmilesLayout.toSmiles(saltG);
            String alcSm = PureJavaSmilesLayout.toSmiles(alcG);
            return Optional.of(new PredictedReaction(
                    "通用酯碱催化皂化水解 (实时推演)",
                    Map.of(eEst.getKey(), 1.0, baseSmiles, 1.0),
                    Map.of(saltSm, 1.0, alcSm, 1.0),
                    null, false, 303.15, 430.15, 0.055, 0.92, -32.0, false,
                    "live_java", Map.of(saltSm, "羧酸盐", alcSm, "水解醇产物")
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryAcidNeutralization(Map<String, MolGraph> graphs, @Nullable String baseSmiles) {
        boolean useBicarb = (baseSmiles == null);
        String base = useBicarb ? NAHCO3 : baseSmiles;
        String cation = useBicarb ? "Na" : baseMetalSymbol(base);
        for (var eAcid : graphs.entrySet()) {
            if (eAcid.getKey().contains(".")) continue;
            int[] acid = findCarboxylicAcid(eAcid.getValue());
            if (acid == null) continue;
            MolGraph copy = eAcid.getValue().copy();
            Atom oh = copy.atoms.get(acid[1]);
            oh.charge = -1;
            oh.explicitH = 0;
            oh.bracketed = true;
            copy.addAtom(cation, false, 1, 0, true);
            String saltSm = PureJavaSmilesLayout.toSmiles(copy);
            Map<String, Double> prods = new LinkedHashMap<>();
            prods.put(saltSm, 1.0);
            prods.put(WATER, 1.0);
            if (useBicarb) prods.put(CO2, 1.0);
            return Optional.of(new PredictedReaction(
                    "通用羧酸酸碱中和成盐 (实时推演)",
                    Map.of(eAcid.getKey(), 1.0, base, 1.0),
                    prods,
                    null, false, 273.15, 390.15, 0.14, 0.98, -52.0, useBicarb,
                    "live_java", Map.of(saltSm, "羧酸盐")
            ));
        }
        return Optional.empty();
    }

    private static final String SILVER = "[Ag+].[O-][N+](=O)[O-]";
    private record Base(String reagent, String acid, String metal) {}
    private static final List<Base> BASES = List.of(
            new Base("[Li][C](C)(C)C", "CC(C)C", "Li"),
            new Base("[Li][CH2]CCC", "CCCC", "Li"),
            new Base("[Li][CH](C)CC", "CCCC", "Li"),
            new Base("[Li][CH3]", "C", "Li"),
            new Base("CC(C)[N-]C(C)C.[Li+]", "CC(C)NC(C)C", "Li"),
            new Base("C[Si](C)(C)[N-][Si](C)(C)C.[Li+]", "C[Si](C)(C)N[Si](C)(C)C", "Li"),
            new Base("C[Si](C)(C)[N-][Si](C)(C)C.[Na+]", "C[Si](C)(C)N[Si](C)(C)C", "Na"),
            new Base("C[Si](C)(C)[N-][Si](C)(C)C.[K+]", "C[Si](C)(C)N[Si](C)(C)C", "K"),
            new Base("[Na+].[H-]", H2, "Na"),
            new Base("[H-].[K+]", H2, "K"),
            new Base("[K+].[H-]", H2, "K"),
            new Base("[H-].[Li+]", H2, "Li"),
            new Base("[NH2-].[Na+]", "N", "Na"),
            new Base("CC(C)(C)[O-].[K+]", "CC(C)(C)O", "K"));

    private static PredictedReaction rule(String name, Map<String,Double> in, Map<String,Double> out,
                                          String main, String hint, boolean dry, double low, double high) {
        return rule(name, in, out, main, hint, dry, low, high, -45.0);
    }

    private static PredictedReaction rule(String name, Map<String,Double> in, Map<String,Double> out,
                                          String main, String hint, boolean dry, double low, double high, double enthalpyKj) {
        return new PredictedReaction(name, in, out, null, dry, low, high, .12, 1, enthalpyKj,
                out.containsKey(H2), "live_java", Map.of(main,hint));
    }

    private static String without(MolGraph g, int id) {
        Set<Integer> keep = new HashSet<>();
        for (Atom a : g.atoms) if (a.id != id) keep.add(a.id);
        return PureJavaSmilesLayout.toSmiles(g.subgraph(keep));
    }

    // Match only the isolated counterion, never a covalently bound halogen.
    private static Atom counterion(MolGraph g, Set<String> elements, int charge) {
        for (Atom a : g.atoms)
            if (elements.contains(a.symbol) && a.charge == charge && g.bondsOf(a.id).isEmpty()) return a;
        return null;
    }

    private static PredictedReaction flaskRules(Map<String,MolGraph> graphs, double t, boolean wet) {
        Set<String> keys = graphs.keySet();
        // 0. Ziegler-Hafner 薁 (Azulene) 合成两步离线兜底：N-甲基吡啶鎓 + 环戊二烯盐 -> 富烯多烯胺 -> 高温 10π 电环化制薁
        if (!wet && !keys.contains(WATER)) {
            if (keys.contains("CNC=CC=CC=C1C=CC=C1") && t >= 423.15 && t <= 553.15) {
                return rule("Ziegler-Hafner 薁合成 Step 2：10π 电环化脱甲胺制薁",
                        Map.of("CNC=CC=CC=C1C=CC=C1", 1.),
                        Map.of("c1ccc2cccc-2cc1", 1., "CN", 1.),
                        "c1ccc2cccc-2cc1", "薁 (Azulene)", true, 423.15, 553.15);
            }
            if (keys.contains("C[n+]1ccccc1.[I-]") && t >= 263.15 && t <= 533.15) {
                for (String mSym : List.of("Na", "K", "Li")) {
                    String cpSalt = "[" + mSym + "+].c1cc[cH-]c1";
                    if (keys.contains(cpSalt)) {
                        return rule("Ziegler-Hafner 薁合成 Step 1：吡啶鎓亲核开环制富烯多烯胺",
                                Map.of("C[n+]1ccccc1.[I-]", 1., cpSalt, 1.),
                                Map.of("CNC=CC=CC=C1C=CC=C1", 1., "[I-].[" + mSym + "+]", 1.),
                                "CNC=CC=CC=C1C=CC=C1", "富烯多烯胺中间体", true, 263.15, 533.15);
                    }
                }
            }
        }
        // 0a. 卡宾离线兜底：重氮甲烷定量甲酯化羧酸 / 卤仿 α-消除制二卤卡宾 / 卡宾烯烃环丙烷化
        if (keys.contains("C=[N+]=[N-]") && t >= 263 && t <= 325) {
            for (var e : graphs.entrySet()) {
                int[] acid = findCarboxylicAcid(e.getValue());
                if (acid == null) continue;
                MolGraph prod = e.getValue().copy();
                int oh = acid[1];
                int me = prod.addAtom("C", false, 0, -1, false);
                prod.addBond(oh, me, 1);
                String ester = PureJavaSmilesLayout.toSmiles(prod);
                return rule("重氮甲烷定量甲酯化", Map.of(e.getKey(), 1., "C=[N+]=[N-]", 1.),
                        Map.of(ester, 1., "N#N", 1.), ester, "羧酸甲酯", false, 243, 313, -165.0);
            }
        }
        if (t >= 195 && t <= 328) {
            // 0a-1. 显式卡宾 (:CCl2 / :CBr2 / :CH2) 与任意烯烃 [2+1] 环加成制环丙烷（离线兜底）
            String explicitCarbene = keys.contains("Cl[C]Cl") ? "Cl[C]Cl"
                    : (keys.contains("Br[C]Br") ? "Br[C]Br" : (keys.contains("[CH2]") ? "[CH2]" : null));
            if (explicitCarbene != null) {
                PredictedReaction cyc = tryCarbeneAlkeneCyclopropanation(graphs, explicitCarbene, null, null, null, null);
                if (cyc != null) return cyc;
            }
            // 0a-2. 卤仿 + 强碱 (NaOH/KOH/KOtBu/NaH/KH/LDA/t-BuLi) + 烯烃 一锅低温环丙烷化（离线兜底）
            if (keys.contains("ClC(Cl)Cl") || keys.contains("BrC(Br)Br")) {
                String halo = keys.contains("ClC(Cl)Cl") ? "ClC(Cl)Cl" : "BrC(Br)Br";
                String hal = halo.startsWith("Cl") ? "Cl" : "Br";
                String carbene = hal + "[C]" + hal;
                Base matchedBase = null;
                boolean alkali = false;
                if (keys.contains(NAOH)) {
                    matchedBase = new Base(NAOH, WATER, "Na");
                    alkali = true;
                } else if (keys.contains(KOH)) {
                    matchedBase = new Base(KOH, WATER, "K");
                    alkali = true;
                } else if (!wet) {
                    for (Base base : BASES) {
                        if (keys.contains(base.reagent)) { matchedBase = base; break; }
                    }
                }
                if (matchedBase != null) {
                    String salt = "[" + hal + "-].[" + matchedBase.metal + "+]";
                    PredictedReaction onePot = tryCarbeneAlkeneCyclopropanation(
                            graphs, carbene, halo, matchedBase.reagent, matchedBase.acid, salt);
                    if (onePot != null) return onePot;
                    double dh = alkali ? -102.0
                            : (matchedBase.reagent.contains("[Li][C") ? -150.0
                            : (matchedBase.reagent.contains("[H-]") ? -140.0 : -112.0));
                    return rule("卤仿强碱 α-消除生成二卤卡宾", Map.of(halo, 1., matchedBase.reagent, 1.),
                            Map.of(carbene, 1., matchedBase.acid, 1., salt, 1.), carbene, "二卤卡宾", !alkali, 195.15, 328.15, dh);
                }
            }
        }
        // 0a-3. 1,1-二氯/二溴环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯（离线纯 Java 兜底）
        if (!wet && t >= 178 && t <= 289) {
            PredictedReaction skat = trySkattebolAlleneRearrangement(graphs, keys);
            if (skat != null) return skat;
        }
        // 0b. 碳负离子离线兜底：碳负离子遇水淬灭 / SN2 伯卤代烷烷基化
        for (var entry : graphs.entrySet()) {
            String s = entry.getKey();
            MolGraph g = entry.getValue();
            if (!s.contains(".") || s.chars().filter(ch -> ch == '.').count() != 1) continue;
            Atom metal = counterion(g, Set.of("Na", "Li", "K"), 1);
            if (metal == null) continue;
            Atom negC = null;
            for (Atom a : g.atoms) {
                if ("C".equals(a.symbol) && a.charge == -1 && !a.aromatic) {
                    boolean isCyanideOrIsonitrile = g.neighborsOf(a.id).stream()
                            .anyMatch(nb -> "N".equals(g.atoms.get(nb).symbol) && g.findBond(a.id, nb).order == 3);
                    if (!isCyanideOrIsonitrile) { negC = a; break; }
                }
            }
            if (negC == null) continue;
            if (keys.contains(WATER) && t >= 188 && t <= 383) {
                MolGraph protonated = g.copy();
                Atom cAtom = protonated.atoms.get(negC.id);
                int curH = Math.max(0, cAtom.explicitH);
                cAtom.charge = 0;
                cAtom.explicitH = curH + 1;
                cAtom.bracketed = false;
                String neutral = without(protonated, metal.id);
                return rule("碳负离子遇水质子化淬灭", Map.of(s, 1., WATER, 1.),
                        Map.of(neutral, 1., "[" + metal.symbol + "+].[OH-]", 1.), neutral, "母体有机物", false, 188, 383, -145.0);
            }
            if (!wet && !keys.contains(WATER) && t >= 195 && t <= 373) {
                for (var other : graphs.entrySet()) {
                    String rx = other.getKey();
                    if (rx.equals(s) || rx.contains(".")) continue;
                    int[] site = findAlkylHalide(other.getValue());
                    if (site == null) continue;
                    int cIdx = site[0], hIdx = site[1];
                    if (other.getValue().implicitHydrogens(cIdx) < 2) continue; // 仅甲基/伯卤代烷 SN2
                    MolGraph carbanion = g.copy();
                    Atom cAtom = carbanion.atoms.get(negC.id);
                    cAtom.charge = 0;
                    cAtom.bracketed = false;
                    cAtom.explicitH = -1;
                    String coupled = fuseGraphs(carbanion, Set.of(metal.id), negC.id, other.getValue(), Set.of(hIdx), cIdx);
                    String salt = "[" + other.getValue().atoms.get(hIdx).symbol + "-].[" + metal.symbol + "+]";
                    return rule("碳负离子 SN2 亲核烷基化", Map.of(s, 1., rx, 1.),
                            Map.of(coupled, 1., salt, 1.), coupled, "烷基化产物", true, 195, 373);
                }
            }
        }
        // 0c. 活泼金属 (Na / K / Li) 与环戊二烯、醇/酚、端炔直接反应放 H2↑ 制金属盐/碳负离子盐
        if (!wet && !keys.contains(WATER) && t >= 243 && t <= 393) {
            for (String mSym : List.of("Na", "K", "Li")) {
                String mSmiles = "[" + mSym + "]";
                if (!keys.contains(mSmiles)) continue;
                if (keys.contains("C1=CCC=C1")) {
                    String cpSalt = "[" + mSym + "+].c1cc[cH-]c1";
                    return rule("环戊二烯与活泼金属反应制环戊二烯负离子盐",
                            Map.of("C1=CCC=C1", 2., mSmiles, 2.),
                            Map.of(cpSalt, 2., H2, 1.), cpSalt, "环戊二烯负离子盐", true, 243, 393, -155.0);
                }
                for (var entry : graphs.entrySet()) {
                    String s = entry.getKey();
                    if (s.contains(".")) continue;
                    MolGraph g = entry.getValue();
                    int[] alc = findAlcoholOrPhenol(g, true);
                    if (alc != null) {
                        MolGraph salt = g.copy();
                        Atom o = salt.atoms.get(alc[0]);
                        o.charge = -1; o.explicitH = 0; o.bracketed = true;
                        String prod = PureJavaSmilesLayout.toSmiles(salt) + ".[" + mSym + "+]";
                        return rule("醇/酚与活泼金属反应制醇盐/酚盐",
                                Map.of(s, 2., mSmiles, 2.),
                                Map.of(prod, 2., H2, 1.), prod, "醇盐/酚盐", true, 243, 393, -180.0);
                    }
                    if (!"Li".equals(mSym)) {
                        for (Atom a : g.atoms) {
                            if (!"C".equals(a.symbol) || a.charge != 0 || g.implicitHydrogens(a.id) != 1) continue;
                            boolean isTermAlkyne = g.bondsOf(a.id).size() == 1 && g.bondsOf(a.id).get(0).order == 3
                                    && "C".equals(g.atoms.get(g.bondsOf(a.id).get(0).other(a.id)).symbol);
                            if (!isTermAlkyne) continue;
                            MolGraph salt = g.copy();
                            Atom cNeg = salt.atoms.get(a.id);
                            cNeg.charge = -1; cNeg.explicitH = 0; cNeg.bracketed = true;
                            String prod = PureJavaSmilesLayout.toSmiles(salt) + ".[" + mSym + "+]";
                            return rule("端炔与活泼金属反应制炔基碳负离子盐",
                                    Map.of(s, 2., mSmiles, 2.),
                                    Map.of(prod, 2., H2, 1.), prod, "炔基碳负离子盐", true, 263, 393, -145.0);
                        }
                    }
                }
            }
        }
        // 0d. 端炔强碱去质子化生成炔基碳负离子盐（按 pKa 严格限定超强碱）
        if (!wet && !keys.contains(WATER) && t >= 178 && t <= 363) {
            for (var entry : graphs.entrySet()) {
                String s = entry.getKey();
                if (s.contains(".")) continue;
                MolGraph g = entry.getValue();
                for (Atom a : g.atoms) {
                    if (!"C".equals(a.symbol) || a.charge != 0 || g.implicitHydrogens(a.id) != 1) continue;
                    boolean isTermAlkyne = g.bondsOf(a.id).size() == 1 && g.bondsOf(a.id).get(0).order == 3
                            && "C".equals(g.atoms.get(g.bondsOf(a.id).get(0).other(a.id)).symbol);
                    if (!isTermAlkyne) continue;
                    for (Base base : BASES) {
                        if (!keys.contains(base.reagent)) continue;
                        if (base.reagent.equals("CC(C)(C)[O-].[K+]") || base.reagent.equals("[H-].[Li+]")) continue;
                        MolGraph salt = g.copy();
                        Atom cNeg = salt.atoms.get(a.id);
                        cNeg.charge = -1; cNeg.explicitH = 0; cNeg.bracketed = true;
                        String prod = PureJavaSmilesLayout.toSmiles(salt) + ".[" + base.metal + "+]";
                        return rule("端炔强碱去质子化制炔基碳负离子盐", Map.of(s, 1., base.reagent, 1.),
                                Map.of(prod, 1., base.acid, 1.), prod, "炔基碳负离子盐", true, 178, 363);
                    }
                }
            }
        }
        if (keys.contains(HCL) && t>=268 && t<=390) {
            for (String ion : List.of("[Na+]","[K+]","[Li+]")) {
                for (String salt : List.of("O=N[O-]."+ion, ion+".[O-]N=O")) {
                    if (keys.contains(salt)) return rule("亚硝酸盐酸化", Map.of(salt,1.,HCL,1.),
                            Map.of("O=NO",1.,"[Cl-]."+ion,1.),"O=NO","亚硝酸",false,268,390);
                }
            }
        }
        String nitrous = keys.contains("O=NO") ? "O=NO" : keys.contains("ON=O") ? "ON=O" : null;
        for (var entry : graphs.entrySet()) {
            String s = entry.getKey();
            MolGraph g = entry.getValue();
            if (s.contains(".")) {
                if (s.chars().filter(ch -> ch == '.').count() != 1) continue;
                Atom metal = counterion(g,Set.of("Na","Li","K"),1);
                if (metal != null && keys.contains(WATER) && t>=180 && t<=420) {
                    for (Atom a : g.atoms) {
                        boolean al=a.symbol.equals("Al") && metal.symbol.equals("Li");
                        if ((al || (a.symbol.equals("B") && metal.symbol.equals("Na")))
                                && a.charge==-1 && a.explicitH==3 && g.bondsOf(a.id).size()==1) {
                            Atom oxygen=g.atoms.get(g.neighborsOf(a.id).get(0));
                            if (!oxygen.symbol.equals("O") || g.bondsOf(oxygen.id).size()!=2) continue;
                            Set<Integer> keep=new HashSet<>();
                            for (Atom node:g.atoms) if (node!=a && node!=metal) keep.add(node.id);
                            String alcohol=PureJavaSmilesLayout.toSmiles(g.subgraph(keep));
                            var out=al?Map.of(alcohol,1.,H2,3.,"[Li+].[OH-]",1.,"[OH][Al]([OH])[OH]",1.)
                                    :Map.of(alcohol,1.,H2,3.,"O[B-](O)(O)O.[Na+]",1.);
                            return rule("烷氧基中间体水解淬灭",Map.of(s,1.,WATER,4.),out,alcohol,"还原醇",false,180,420, al ? -215.0 : -165.0);
                        }
                        if (!a.symbol.equals("O") || a.charge!=-1 || g.bondsOf(a.id).size()!=1) continue;
                        int c = g.neighborsOf(a.id).get(0);
                        if (!g.atoms.get(c).symbol.equals("C") || g.atoms.get(c).aromatic
                                || g.bondsOf(c).stream().anyMatch(b -> b.order!=1)) continue;
                        MolGraph free = g.copy();
                        neutralize(free.atoms.get(a.id));
                        String alcohol = without(free,metal.id);
                        return rule("醇盐水解淬灭",Map.of(s,1.,WATER,1.),
                                Map.of(alcohol,1.,"["+metal.symbol+"+].[OH-]",1.),alcohol,"醇",false,180,420, -64.0);
                    }
                }
                Atom x = counterion(g,Set.of("Cl","Br","I"),-1);
                if (wet || keys.contains(WATER) || x==null || t<180 || t>335) continue;
                for (Atom p : g.atoms) {
                    if (!p.symbol.equals("P") || p.charge!=1 || g.bondsOf(p.id).size()!=4) continue;
                    // Prefer a carbonyl-adjacent, allylic or benzylic alpha carbon.
                    int best=-1, score=-1;
                    for (int c : g.neighborsOf(p.id)) {
                        Atom a=g.atoms.get(c);
                        if (!a.symbol.equals("C") || a.aromatic || g.implicitHydrogens(c)<1) continue;
                        int rank=g.implicitHydrogens(c);
                        for (int nb : g.neighborsOf(c)) if (nb!=p.id && g.bondsOf(nb).stream().anyMatch(b->b.order>1)) rank+=10;
                        if (rank>score) { score=rank; best=c; }
                    }
                    if (best<0) continue;
                    for (Base base : BASES) if (keys.contains(base.reagent)) {
                        MolGraph product=g.copy();
                        neutralize(product.atoms.get(p.id));
                        neutralize(product.atoms.get(best));
                        product.findBond(p.id,best).order=2;
                        String yl=without(product,x.id);
                        String salt="["+x.symbol+"-].["+base.metal+"+]";
                        return rule("季鏻盐脱质子生成磷叶立德",Map.of(s,1.,base.reagent,1.),
                                Map.of(yl,1.,salt,1.,base.acid,1.),yl,"磷叶立德",true,180,335, -105.0);
                    }
                }
                continue;
            }
            if (nitrous!=null && keys.contains(HCL) && t>=265 && t<=293.15) {
                for (Atom a : g.atoms) {
                    if (!a.symbol.equals("N") || a.charge!=0 || g.implicitHydrogens(a.id)!=2
                            || g.bondsOf(a.id).size()!=1) continue;
                    Atom ar=g.atoms.get(g.neighborsOf(a.id).get(0));
                    if (!ar.aromatic || !ar.symbol.equals("C")) continue;
                    MolGraph dia=g.copy();
                    Atom n=dia.atoms.get(a.id);
                    n.charge=1; n.bracketed=true; n.explicitH=0;
                    dia.addBond(n.id,dia.addAtom("N",false,0,-1,false),3);
                    String product=s.equals("Nc1ccccc1") ? "N#[N+]c1ccccc1.[Cl-]" : PureJavaSmilesLayout.toSmiles(dia)+".[Cl-]";
                    return rule("芳胺重氮化",Map.of(s,1.,nitrous,1.,HCL,1.),Map.of(product,1.,WATER,2.),
                            product,null,false,265,293.15, -102.0);
                }
            }
        }
        for (var entry : graphs.entrySet()) {
            String s=entry.getKey();
            MolGraph g=entry.getValue();
            if (s.contains(".") || s.contains("@") || s.contains("/") || s.contains("\\")) continue;
            int[] site=findAlkylHalide(g);
            if (site==null) continue;
            int c=site[0], h=site[1];
            if (g.neighborsOf(c).stream().anyMatch(i->i!=h && !g.atoms.get(i).symbol.equals("C"))) continue;
            String anion="["+g.atoms.get(h).symbol+"-]";
            if (keys.contains(SILVER) && t>=273 && t<=380) {
                boolean water=keys.contains(WATER);
                if (!water && (wet || g.implicitHydrogens(c)==0)) continue;
                MolGraph nu=PureJavaSmilesLayout.parseSmiles(water?"O":"O[N+](=O)[O-]");
                String out=fuseGraphs(g,Set.of(h),c,nu,Set.of(),0);
                String ag="[Ag+]."+anion;
                return rule("硝酸银亲核取代沉淀",water?Map.of(s,1.,SILVER,1.,WATER,1.):Map.of(s,1.,SILVER,1.),
                        water?Map.of(out,1.,ag,1.,"O=[N+]([O-])O",1.):Map.of(out,1.,ag,1.),
                        out,water?"醇":"硝酸酯",!water,273,380);
            }
            if (g.implicitHydrogens(c)==0 || t<240 || t>385) continue;
            for (var other : graphs.entrySet()) {
                String reagent=other.getKey();
                if (s.equals(reagent) || reagent.contains(".")) continue;
                MolGraph nu=other.getValue();
                for (Atom a : nu.atoms) {
                    if (a.charge!=0 || a.aromatic && a.explicitH>0) continue;
                    boolean py=a.symbol.equals("N") && a.aromatic && nu.bondsOf(a.id).size()==2 && t>=273;
                    boolean ph=a.symbol.equals("P") && !a.aromatic && nu.bondsOf(a.id).size()==3
                            && nu.bondsOf(a.id).stream().allMatch(b->b.order==1 && nu.atoms.get(b.other(a.id)).symbol.equals("C"));
                    if (!py && !ph) continue;
                    MolGraph charged=nu.copy();
                    charged.atoms.get(a.id).charge=1;
                    charged.atoms.get(a.id).bracketed=true;
                    String out=fuseGraphs(g,Set.of(h),c,charged,Set.of(),a.id)+"."+anion;
                    return rule(py?"吡啶型氮 N-烷基化":"叔膦季鏻盐生成",Map.of(s,1.,reagent,1.),
                            Map.of(out,1.),out,py?"吡啶鎓盐":"季鏻盐",false,py?273:240,385);
                }
            }
        }
        return null;
    }

    private static void neutralize(Atom a) {
        a.charge=0; a.explicitH=-1; a.bracketed=false;
    }


    private static Optional<PredictedReaction> tryCarboxylateAcidification(Map<String, MolGraph> graphs, Set<String> present) {
        String acidReagent = present.contains(HCL) ? HCL
                : (present.contains("O=S(=O)(O)O") ? "O=S(=O)(O)O"
                : (present.contains(HBR) ? HBR
                : (present.contains("O=[N+]([O-])O") ? "O=[N+]([O-])O" : null)));
        if (acidReagent == null) return Optional.empty();
        for (var eSalt : graphs.entrySet()) {
            MolGraph g = eSalt.getValue();
            int negO = -1, metal = -1;
            for (int i = 0; i < g.atoms.size(); i++) {
                Atom a = g.atoms.get(i);
                if ("O".equals(a.symbol) && a.charge == -1 && g.bondsOf(i).size() == 1) {
                    int nb = g.bondsOf(i).get(0).other(i);
                    if (!"C".equals(g.atoms.get(nb).symbol) || g.neighborsOf(nb).stream()
                            .filter(j -> g.atoms.get(j).symbol.equals("O")).count()!=2) continue;
                    for (Bond b : g.bondsOf(nb)) {
                        if (b.order == 2 && "O".equals(g.atoms.get(b.other(nb)).symbol)) {
                            negO = i;
                        }
                    }
                }
                if (("Na".equals(a.symbol) || "K".equals(a.symbol) || "Li".equals(a.symbol)) && a.charge == 1) metal = i;
            }
            if (negO < 0 || metal < 0 || eSalt.getKey().chars().filter(ch->ch=='.').count()!=1) continue;
            String ion = "["+g.atoms.get(metal).symbol+"+]";
            Set<Integer> keep = new HashSet<>();
            for (int i = 0; i < g.atoms.size(); i++) if (i != metal) keep.add(i);
            MolGraph freeAcid = g.subgraph(keep);
            int mappedO = findMappedId(keep, negO);
            Atom oa = freeAcid.atoms.get(mappedO);
            oa.charge = 0;
            oa.explicitH = -1;
            oa.bracketed = false;
            String acidSm = PureJavaSmilesLayout.toSmiles(freeAcid);
            double count = "O=S(=O)(O)O".equals(acidReagent) ? 2.0 : 1.0;
            String saltBy = switch (acidReagent) {
                case HCL -> "[Cl-]."+ion;
                case HBR -> "[Br-]."+ion;
                case "O=[N+]([O-])O" -> "[O-][N+](=O)[O-]."+ion;
                default -> ion+"."+ion+".[O-]S(=O)(=O)[O-]";
            };
            return Optional.of(new PredictedReaction(
                    "通用羧酸盐酸化析出游离酸 (实时推演)",
                    Map.of(eSalt.getKey(), count, acidReagent, 1.0),
                    Map.of(acidSm, count, saltBy, 1.0),
                    null, false, 273.15, 390.15, 0.14, 0.96, -24.0, false,
                    "live_java", Map.of(acidSm, "游离羧酸")
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryHalideCyanation(Map<String, MolGraph> graphs, String cyanideSmiles) {
        String metal = KCN.equals(cyanideSmiles) ? "K" : "Na";
        for (var eHal : graphs.entrySet()) {
            int[] hal = findSn2AlkylHalide(eHal.getValue());
            if (hal == null) continue;
            String halSym = eHal.getValue().atoms.get(hal[1]).symbol;
            Set<Integer> keep = new HashSet<>();
            for (int i = 0; i < eHal.getValue().atoms.size(); i++) if (i != hal[1]) keep.add(i);
            MolGraph nit = eHal.getValue().subgraph(keep);
            int mc = findMappedId(keep, hal[0]);
            int cnC = nit.addAtom("C", false, 0, -1, false);
            int cnN = nit.addAtom("N", false, 0, -1, false);
            nit.addBond(mc, cnC, 1);
            nit.addBond(cnC, cnN, 3);
            String nitSm = PureJavaSmilesLayout.toSmiles(nit);
            String saltBy = "[" + halSym + "-].[" + metal + "+]";
            return Optional.of(new PredictedReaction(
                    "通用卤代烷 Kolbe 氰化增碳 (实时推演)",
                    Map.of(eHal.getKey(), 1.0, cyanideSmiles, 1.0),
                    Map.of(nitSm, 1.0, saltBy, 1.0),
                    null, false, 313.15, 430.15, 0.055, 0.88, -38.0, false,
                    "live_java", Map.of(nitSm, "合成有机腈")
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryHalideHydrolysis(Map<String, MolGraph> graphs, String baseSmiles) {
        String metal = baseMetalSymbol(baseSmiles);
        for (var eHal : graphs.entrySet()) {
            int[] hal = findSn2AlkylHalide(eHal.getValue());
            if (hal == null) continue;
            String halSym = eHal.getValue().atoms.get(hal[1]).symbol;
            MolGraph alc = eHal.getValue().copy();
            alc.atoms.get(hal[1]).symbol = "O";
            String alcSm = PureJavaSmilesLayout.toSmiles(alc);
            String saltBy = "[" + halSym + "-].[" + metal + "+]";
            return Optional.of(new PredictedReaction(
                    "通用卤代烷 SN2 亲核水解成醇 (实时推演)",
                    Map.of(eHal.getKey(), 1.0, baseSmiles, 1.0),
                    Map.of(alcSm, 1.0, saltBy, 1.0),
                    null, false, 323.15, 410.15, 0.05, 0.86, -26.0, false,
                    "live_java", Map.of(alcSm, "水解醇产物")
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryCarbonylReduction(Map<String, MolGraph> graphs, String reductant) {
        for (var e : graphs.entrySet()) {
            int[] carb = findAldehydeOrKetone(e.getValue());
            if (carb == null) continue;
            MolGraph alc = e.getValue().copy();
            Bond co = alc.findBond(carb[0], carb[1]);
            if (co != null) co.order = 1;
            boolean aluminium=LIALH4.equals(reductant);
            if (!aluminium && graphs.containsKey(WATER)) {
                String alcohol=PureJavaSmilesLayout.toSmiles(alc);
                return Optional.of(rule("通用硼氢化钠还原（水解总式）",
                        Map.of(e.getKey(),1.,NABH4,.25,WATER,1.),
                        Map.of(alcohol,1.,"O[B-](O)(O)O.[Na+]",.25),alcohol,"还原醇",false,273.15,360.15));
            }
            int center=alc.addAtom(aluminium?"Al":"B",false,-1,3,true);
            alc.addBond(carb[1],center,1);
            String adduct=PureJavaSmilesLayout.toSmiles(alc)+(aluminium?".[Li+]":".[Na+]");
            return Optional.of(rule("通用醛酮还原 · 生成烷氧基中间体",Map.of(e.getKey(),1.,reductant,1.),
                    Map.of(adduct,1.),adduct,aluminium?"烷氧基三氢铝酸锂":"烷氧基三氢硼酸钠",true,273.15,360.15));
        }
        return Optional.empty();
    }

    private static final String SULFURIC="O=S(=O)(O)O";
    private static PredictedReaction oxidation(String substrate,String product,String ox,int electrons,boolean alcohol) {
        boolean perm=KMNO4.equals(ox);
        double amount=electrons/(perm?5.:3.);
        double acid=1.5*amount;
        String sulfate="O=S(=O)([O-])[O-].";
        Map<String,Double> out=new LinkedHashMap<>(Map.of(product,1.,WATER,acid+(alcohol?1.:0.)));
        if (perm) {
            out.put(sulfate+"[Mn+2]",amount);
            out.put(sulfate+"[K+].[K+]",amount/2);
        } else out.put(sulfate.repeat(3)+"[Cr+3].[Cr+3]",amount/2);
        boolean ketone=alcohol && electrons==2;
        return new PredictedReaction(ketone?"通用仲醇氧化成酮":"通用酸性氧化成羧酸",
                Map.of(substrate,1.,ox,amount,SULFURIC,acid),out,null,false,293.15,400.15,
                .055,.88,-68,false,"live_java",Map.of(product,ketone?"氧化酮产物":"氧化羧酸产物"));
    }

    private static Optional<PredictedReaction> tryAlcoholOrAldehydeOxidation(Map<String, MolGraph> graphs, String ox) {
        if (!graphs.containsKey(SULFURIC)) {
            // 中性/微碱性高锰酸钾氧化（无硫酸时生成 MnO2 + KOH，精确配平）
            if (!KMNO4.equals(ox)) return Optional.empty();
            for (var e : graphs.entrySet()) {
                int[] carb = findAldehydeOrKetone(e.getValue());
                if (carb != null && carb[2] == 1 && graphs.containsKey(WATER)) {
                    MolGraph acid = e.getValue().copy();
                    int oh = acid.addAtom("O", false, 0, -1, false);
                    acid.addBond(carb[0], oh, 1);
                    String acidSm = PureJavaSmilesLayout.toSmiles(acid);
                    return Optional.of(new PredictedReaction(
                            "通用醛中性 KMnO4 氧化成羧酸 (实时推演)",
                            Map.of(e.getKey(), 3.0, KMNO4, 2.0, WATER, 1.0),
                            Map.of(acidSm, 3.0, "O=[Mn]=O", 2.0, KOH, 2.0),
                            null, false, 293.15, 400.15, 0.055, 0.89, -72.0, false,
                            "live_java", Map.of(acidSm, "氧化羧酸产物")
                    ));
                }
            }
            for (var e : graphs.entrySet()) {
                int[] alc = findAlcoholOrPhenol(e.getValue(), false);
                if (alc == null) continue;
                MolGraph g = e.getValue();
                int cH = g.implicitHydrogens(alc[1]);
                if (cH <= 0) continue;
                MolGraph prod = g.copy();
                Bond co = prod.findBond(alc[0], alc[1]);
                if (co != null) co.order = 2;
                if (cH >= 2) {
                    int oh = prod.addAtom("O", false, 0, -1, false);
                    prod.addBond(alc[1], oh, 1);
                    String prodSm = PureJavaSmilesLayout.toSmiles(prod);
                    return Optional.of(new PredictedReaction(
                            "通用伯醇中性 KMnO4 氧化成羧酸 (实时推演)",
                            Map.of(e.getKey(), 3.0, KMNO4, 4.0),
                            Map.of(prodSm, 3.0, "O=[Mn]=O", 4.0, KOH, 4.0, WATER, 1.0),
                            null, false, 293.15, 400.15, 0.052, 0.86, -80.0, false,
                            "live_java", Map.of(prodSm, "氧化羧酸产物")
                    ));
                } else {
                    String prodSm = PureJavaSmilesLayout.toSmiles(prod);
                    return Optional.of(new PredictedReaction(
                            "通用仲醇中性 KMnO4 氧化成酮 (实时推演)",
                            Map.of(e.getKey(), 3.0, KMNO4, 2.0),
                            Map.of(prodSm, 3.0, "O=[Mn]=O", 2.0, KOH, 2.0, WATER, 2.0),
                            null, false, 293.15, 400.15, 0.054, 0.88, -62.0, false,
                            "live_java", Map.of(prodSm, "氧化酮产物")
                    ));
                }
            }
            return Optional.empty();
        }
        // 先试醛 -> 羧酸
        for (var e : graphs.entrySet()) {
            int[] carb = findAldehydeOrKetone(e.getValue());
            if (carb != null && carb[2] == 1) {
                MolGraph acid = e.getValue().copy();
                int oh = acid.addAtom("O", false, 0, -1, false);
                acid.addBond(carb[0], oh, 1);
                String acidSm = PureJavaSmilesLayout.toSmiles(acid);
                return Optional.of(oxidation(e.getKey(),acidSm,ox,2,false));
            }
        }
        // 再试醇 -> 酮 / 羧酸
        for (var e : graphs.entrySet()) {
            int[] alc = findAlcoholOrPhenol(e.getValue(), false);
            if (alc == null) continue;
            MolGraph g = e.getValue();
            int cH = g.implicitHydrogens(alc[1]);
            if (cH <= 0) continue; // 叔醇不可氧化
            MolGraph prod = g.copy();
            Bond co = prod.findBond(alc[0], alc[1]);
            if (co != null) co.order = 2;
            if (cH >= 2) {
                int oh = prod.addAtom("O", false, 0, -1, false);
                prod.addBond(alc[1], oh, 1);
            }
            String prodSm = PureJavaSmilesLayout.toSmiles(prod);
            return Optional.of(oxidation(e.getKey(),prodSm,ox,cH>=2?4:2,true));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryNitroHydrogenation(Map<String, MolGraph> graphs) {
        for (var e : graphs.entrySet()) {
            MolGraph g = e.getValue();
            int nitroN = -1;
            List<Integer> nitroOs = new ArrayList<>();
            for (int i = 0; i < g.atoms.size(); i++) {
                Atom a = g.atoms.get(i);
                if (!"N".equals(a.symbol) || a.charge != 1) continue;
                List<Integer> os = new ArrayList<>();
                boolean attachedAryl = false;
                for (int nb : g.neighborsOf(i)) {
                    Atom na = g.atoms.get(nb);
                    if ("O".equals(na.symbol) && g.bondsOf(nb).size() == 1) os.add(nb);
                    else if ("C".equals(na.symbol) && na.aromatic) attachedAryl = true;
                }
                if (attachedAryl && os.size() == 2) {
                    nitroN = i;
                    nitroOs = os;
                    break;
                }
            }
            if (nitroN < 0) continue;
            Set<Integer> keep = new HashSet<>();
            for (int i = 0; i < g.atoms.size(); i++) if (!nitroOs.contains(i)) keep.add(i);
            MolGraph amine = g.subgraph(keep);
            int mn = findMappedId(keep, nitroN);
            Atom na = amine.atoms.get(mn);
            na.charge = 0;
            na.explicitH = -1;
            na.bracketed = false;
            String amineSm = PureJavaSmilesLayout.toSmiles(amine);
            return Optional.of(new PredictedReaction(
                    "通用芳基硝基催化加氢还原 (实时推演)",
                    Map.of(e.getKey(), 1.0, H2, 3.0),
                    Map.of(amineSm, 1.0, WATER, 2.0),
                    "cat:pd", false, 293.15, 390.15, 0.07, 0.94, -140.0, false,
                    "live_java", Map.of(amineSm, "芳香胺产物")
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryCannizzaro(Map<String, MolGraph> graphs, String baseSmiles) {
        for (var e : graphs.entrySet()) {
            MolGraph g = e.getValue();
            int[] carb = findAldehydeOrKetone(g);
            if (carb == null || carb[2] != 1) continue;
            // 必须是无 α-H 的芳香醛（羰基碳连接芳香碳）
            boolean attachedAryl = false;
            for (int nb : g.neighborsOf(carb[0])) {
                if ("C".equals(g.atoms.get(nb).symbol) && g.atoms.get(nb).aromatic) attachedAryl = true;
            }
            if (!attachedAryl) continue;

            MolGraph alc = g.copy();
            Bond co = alc.findBond(carb[0], carb[1]);
            if (co != null) co.order = 1;
            String alcSm = PureJavaSmilesLayout.toSmiles(alc);

            MolGraph salt = g.copy();
            int negO = salt.addAtom("O", false, -1, 0, true);
            salt.addBond(carb[0], negO, 1);
            salt.addAtom(baseMetalSymbol(baseSmiles), false, 1, 0, true);
            String saltSm = PureJavaSmilesLayout.toSmiles(salt);

            return Optional.of(new PredictedReaction(
                    "通用芳香醛 Cannizzaro 歧化反应 (实时推演)",
                    Map.of(e.getKey(), 2.0, baseSmiles, 1.0),
                    Map.of(alcSm, 1.0, saltSm, 1.0),
                    null, false, 313.15, 400.15, 0.045, 0.90, -40.0, false,
                    "live_java", Map.of(alcSm, "芳甲醇产物", saltSm, "芳甲酸盐")
            ));
        }
        return Optional.empty();
    }

    private static Optional<PredictedReaction> tryOximeFormation(Map<String, MolGraph> graphs) {
        for (var e : graphs.entrySet()) {
            int[] carb = findAldehydeOrKetone(e.getValue());
            if (carb == null) continue;
            MolGraph oxime = e.getValue().copy();
            oxime.atoms.get(carb[1]).symbol = "N";
            int oh = oxime.addAtom("O", false, 0, -1, false);
            oxime.addBond(carb[1], oh, 1);
            String oxSm = PureJavaSmilesLayout.toSmiles(oxime);
            return Optional.of(new PredictedReaction(
                    "通用醛酮与羟胺缩合成肟 (实时推演)",
                    Map.of(e.getKey(), 1.0, NH2OH, 1.0),
                    Map.of(oxSm, 1.0, WATER, 1.0),
                    null, false, 293.15, 380.15, 0.06, 0.91, -22.0, false,
                    "live_java", Map.of(oxSm, "有机肟产物")
            ));
        }
        return Optional.empty();
    }

    // ==================== P2 长线合成纯 Java 离线扩展规则 ====================

    /** 胺盐（Cl-/Br-/I-）碱化游离成游离胺 */
    private static Optional<PredictedReaction> tryAmineSaltFreeing(Map<String, MolGraph> graphs, @Nullable String baseSmiles) {
        boolean useBicarb = (baseSmiles == null);
        String base = useBicarb ? NAHCO3 : baseSmiles;
        String metal = useBicarb ? "Na" : baseMetalSymbol(base);
        for (var eSalt : graphs.entrySet()) {
            if (eSalt.getKey().chars().filter(ch -> ch == '.').count() != 1) continue;
            MolGraph g = eSalt.getValue();
            int posN = -1, halIdx = -1;
            boolean hasC = false;
            for (int i = 0; i < g.atoms.size(); i++) {
                Atom a = g.atoms.get(i);
                if ("C".equals(a.symbol)) hasC = true;
                if ("N".equals(a.symbol) && a.charge == 1 && (a.explicitH >= 1 || g.implicitHydrogens(i) >= 1)) {
                    // 排除硝基或重氮盐
                    boolean hasDblOrTriple = false;
                    for (Bond b : g.bondsOf(i)) if (b.order >= 2 && !a.aromatic) hasDblOrTriple = true;
                    if (!hasDblOrTriple) posN = i;
                }
                if (("Cl".equals(a.symbol) || "Br".equals(a.symbol) || "I".equals(a.symbol))
                        && a.charge == -1 && g.bondsOf(i).isEmpty()) {
                    halIdx = i;
                }
            }
            if (!hasC || posN < 0 || halIdx < 0) continue;
            String halSym = g.atoms.get(halIdx).symbol;
            Set<Integer> keep = new HashSet<>();
            for (int i = 0; i < g.atoms.size(); i++) if (i != halIdx) keep.add(i);
            MolGraph free = g.subgraph(keep);
            int mn = findMappedId(keep, posN);
            neutralize(free.atoms.get(mn));
            String freeSm = PureJavaSmilesLayout.toSmiles(free);
            if (freeSm.isBlank()) continue;
            String saltBy = "[" + halSym + "-].[" + metal + "+]";
            Map<String, Double> prods = new LinkedHashMap<>();
            prods.put(freeSm, 1.0);
            prods.put(saltBy, 1.0);
            prods.put(WATER, 1.0);
            if (useBicarb) prods.put(CO2, 1.0);
            return Optional.of(new PredictedReaction(
                    "通用胺盐碱化游离成游离胺 (实时推演)",
                    Map.of(eSalt.getKey(), 1.0, base, 1.0),
                    prods,
                    null, false, 263.15, 380.15, 0.14, 0.99, -48.0, useBicarb,
                    "live_java", Map.of(freeSm, "游离胺产物")
            ));
        }
        return Optional.empty();
    }

    /** 醇盐 / 酚盐遇水或强酸游离回醇/酚 */
    private static Optional<PredictedReaction> tryAlkoxideOrPhenoxideFreeing(Map<String, MolGraph> graphs, Set<String> present) {
        String acid = present.contains(HCL) ? HCL : (present.contains(HBR) ? HBR : null);
        for (var eSalt : graphs.entrySet()) {
            if (eSalt.getKey().chars().filter(ch -> ch == '.').count() != 1) continue;
            MolGraph g = eSalt.getValue();
            int negO = -1, metal = -1;
            boolean isAryl = false;
            for (int i = 0; i < g.atoms.size(); i++) {
                Atom a = g.atoms.get(i);
                if ("O".equals(a.symbol) && a.charge == -1 && g.bondsOf(i).size() == 1) {
                    int nb = g.bondsOf(i).get(0).other(i);
                    Atom nba = g.atoms.get(nb);
                    if (!"C".equals(nba.symbol)) continue;
                    // 排除羧酸盐（C=O）
                    if (isCarbonylCarbon(g, nb)) continue;
                    negO = i;
                    isAryl = nba.aromatic;
                }
                if (("Na".equals(a.symbol) || "K".equals(a.symbol) || "Li".equals(a.symbol)) && a.charge == 1 && g.bondsOf(i).isEmpty()) {
                    metal = i;
                }
            }
            if (negO < 0 || metal < 0) continue;
            String mSym = g.atoms.get(metal).symbol;
            // 酚盐优先用酸游离；醇盐可用水或酸游离
            String reagent = acid != null ? acid : (!isAryl && present.contains(WATER) ? WATER : null);
            if (reagent == null) continue;
            Set<Integer> keep = new HashSet<>();
            for (int i = 0; i < g.atoms.size(); i++) if (i != metal) keep.add(i);
            MolGraph free = g.subgraph(keep);
            neutralize(free.atoms.get(findMappedId(keep, negO)));
            String freeSm = PureJavaSmilesLayout.toSmiles(free);
            if (freeSm.isBlank()) continue;
            String by = WATER.equals(reagent)
                    ? "[" + mSym + "+].[OH-]"
                    : "[" + reagent + "-].[" + mSym + "+]";
            return Optional.of(new PredictedReaction(
                    isAryl ? "通用酚盐酸化游离成酚 (实时推演)" : "通用醇盐水解/酸化游离成醇 (实时推演)",
                    Map.of(eSalt.getKey(), 1.0, reagent, 1.0),
                    Map.of(freeSm, 1.0, by, 1.0),
                    null, false, 253.15, 380.15, 0.14, 0.98, -46.0, false,
                    "live_java", Map.of(freeSm, isAryl ? "游离酚产物" : "游离醇产物")
            ));
        }
        return Optional.empty();
    }

    /** 酰氯遇水剧烈水解回羧酸 */
    private static Optional<PredictedReaction> tryAcylChlorideHydrolysis(Map<String, MolGraph> graphs) {
        for (var eAcyl : graphs.entrySet()) {
            int[] acyl = findAcylChloride(eAcyl.getValue());
            if (acyl == null) continue;
            MolGraph acid = eAcyl.getValue().copy();
            acid.atoms.get(acyl[1]).symbol = "O";
            String acidSm = PureJavaSmilesLayout.toSmiles(acid);
            if (acidSm.isBlank()) continue;
            return Optional.of(new PredictedReaction(
                    "通用酰氯遇水水解回羧酸 (实时推演)",
                    Map.of(eAcyl.getKey(), 1.0, WATER, 1.0),
                    Map.of(acidSm, 1.0, HCL, 1.0),
                    null, false, 263.15, 380.15, 0.14, 0.98, -76.0, true,
                    "live_java", Map.of(acidSm, "水解羧酸")
            ));
        }
        return Optional.empty();
    }

    /** 酰氯与氨氨解制伯酰胺 */
    private static Optional<PredictedReaction> tryAcylChlorideAmmonia(Map<String, MolGraph> graphs) {
        for (var eAcyl : graphs.entrySet()) {
            int[] acyl = findAcylChloride(eAcyl.getValue());
            if (acyl == null) continue;
            MolGraph amide = eAcyl.getValue().copy();
            amide.atoms.get(acyl[1]).symbol = "N";
            String amideSm = PureJavaSmilesLayout.toSmiles(amide);
            if (amideSm.isBlank()) continue;
            return Optional.of(new PredictedReaction(
                    "通用酰氯氨解制伯酰胺 (实时推演)",
                    Map.of(eAcyl.getKey(), 1.0, AMMONIA, 1.0),
                    Map.of(amideSm, 1.0, HCL, 1.0),
                    null, true, 253.15, 370.15, 0.12, 0.96, -70.0, true,
                    "live_java", Map.of(amideSm, "合成伯酰胺")
            ));
        }
        return Optional.empty();
    }

    /** 开链酸酐 + 伯/仲胺 -> 酰胺 + 羧酸（优先于酚酯化，支持选择性 N-酰化） */
    private static Optional<PredictedReaction> tryAnhydrideAmidation(Map<String, MolGraph> graphs) {
        for (var eAnh : graphs.entrySet()) {
            int[] anh = findOpenAnhydride(eAnh.getValue());
            if (anh == null) continue;
            MolGraph g = eAnh.getValue().copy();
            g.removeBond(anh[0], anh[1]);
            Set<Integer> acylComp = bfsComponent(g, anh[0]);
            Set<Integer> acidComp = bfsComponent(g, anh[1]);
            MolGraph acylG = g.subgraph(acylComp);
            int mappedC = findMappedId(acylComp, anh[0]);
            String acidSm = PureJavaSmilesLayout.toSmiles(g.subgraph(acidComp));
            if (acidSm.isBlank()) continue;
            for (var eAm : graphs.entrySet()) {
                if (eAm.getKey().equals(eAnh.getKey())) continue;
                int nAtom = findPrimaryOrSecondaryAmine(eAm.getValue());
                if (nAtom < 0) continue;
                String amide = fuseGraphs(acylG, Set.of(), mappedC, eAm.getValue(), Set.of(), nAtom);
                if (amide.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用开链酸酐选择性氨解成酰胺 (实时推演)",
                        Map.of(eAnh.getKey(), 1.0, eAm.getKey(), 1.0),
                        Map.of(amide, 1.0, acidSm, 1.0),
                        null, false, 273.15, 400.15, 0.095, 0.95, -58.0, false,
                        "live_java", Map.of(amide, "合成酰胺", acidSm, "副产羧酸")
                ));
            }
        }
        return Optional.empty();
    }

    /** 开链酸酐 + 醇/酚 -> 酯 + 羧酸 */
    private static Optional<PredictedReaction> tryAnhydrideEsterification(Map<String, MolGraph> graphs) {
        for (var eAnh : graphs.entrySet()) {
            int[] anh = findOpenAnhydride(eAnh.getValue());
            if (anh == null) continue;
            MolGraph g = eAnh.getValue().copy();
            g.removeBond(anh[0], anh[1]);
            Set<Integer> acylComp = bfsComponent(g, anh[0]);
            Set<Integer> acidComp = bfsComponent(g, anh[1]);
            MolGraph acylG = g.subgraph(acylComp);
            int mappedC = findMappedId(acylComp, anh[0]);
            String acidSm = PureJavaSmilesLayout.toSmiles(g.subgraph(acidComp));
            if (acidSm.isBlank()) continue;
            for (var eAlc : graphs.entrySet()) {
                if (eAlc.getKey().equals(eAnh.getKey())) continue;
                int[] alc = findAlcoholOrPhenol(eAlc.getValue(), true);
                if (alc == null) continue;
                String ester = fuseGraphs(acylG, Set.of(), mappedC, eAlc.getValue(), Set.of(), alc[0]);
                if (ester.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用开链酸酐醇解/酚解成酯 (实时推演)",
                        Map.of(eAnh.getKey(), 1.0, eAlc.getKey(), 1.0),
                        Map.of(ester, 1.0, acidSm, 1.0),
                        null, false, 293.15, 420.15, 0.065, 0.91, -38.0, false,
                        "live_java", Map.of(acidSm, "副产羧酸")
                ));
            }
        }
        return Optional.empty();
    }

    /** 酚/醇 + 卤代烷 + 强碱一锅 Williamson 醚化 */
    private static Optional<PredictedReaction> tryOnePotWilliamsonEther(Map<String, MolGraph> graphs, String baseSmiles) {
        String metal = baseMetalSymbol(baseSmiles);
        for (var eAlc : graphs.entrySet()) {
            int[] alc = findAlcoholOrPhenol(eAlc.getValue(), true);
            if (alc == null) continue;
            for (var eHal : graphs.entrySet()) {
                if (eHal.getKey().equals(eAlc.getKey())) continue;
                int[] hal = findSn2AlkylHalide(eHal.getValue());
                if (hal == null) continue;
                String halSym = eHal.getValue().atoms.get(hal[1]).symbol;
                String ether = fuseGraphs(eAlc.getValue(), Set.of(), alc[0],
                        eHal.getValue(), Set.of(hal[1]), hal[0]);
                if (ether.isBlank()) continue;
                String saltBy = "[" + halSym + "-].[" + metal + "+]";
                return Optional.of(new PredictedReaction(
                        "通用一锅 Williamson 醚化合成醚 (实时推演)",
                        Map.of(eAlc.getKey(), 1.0, eHal.getKey(), 1.0, baseSmiles, 1.0),
                        Map.of(ether, 1.0, saltBy, 1.0, WATER, 1.0),
                        null, false, 303.15, 420.15, 0.064, 0.90, -64.0, false,
                        "live_java", Map.of(ether, "合成有机醚")
                ));
            }
        }
        return Optional.empty();
    }

    /** 伯/仲胺与卤代烷 SN2 烷基化 */
    private static Optional<PredictedReaction> tryAmineAlkylation(Map<String, MolGraph> graphs) {
        for (var eHal : graphs.entrySet()) {
            int[] hal = findSn2AlkylHalide(eHal.getValue());
            if (hal == null) continue;
            String halSym = eHal.getValue().atoms.get(hal[1]).symbol;
            for (var eAm : graphs.entrySet()) {
                if (eAm.getKey().equals(eHal.getKey())) continue;
                int nAtom = findPrimaryOrSecondaryAmine(eAm.getValue());
                if (nAtom < 0) continue;
                String prod = fuseGraphs(eHal.getValue(), Set.of(hal[1]), hal[0],
                        eAm.getValue(), Set.of(), nAtom);
                if (prod.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用卤代烷与胺 SN2 亲核烷基化 (实时推演)",
                        Map.of(eHal.getKey(), 1.0, eAm.getKey(), 1.0),
                        Map.of(prod, 1.0, halSym, 1.0),
                        null, false, 293.15, 415.15, 0.065, 0.90, -50.0, false,
                        "live_java", Map.of(prod, "烷基化胺产物")
                ));
            }
        }
        return Optional.empty();
    }

    /** 离线 Doering-Moore-Skattebøl：1,1-二氯/二溴环丙烷 + 有机锂 -> 开环重排制丙二烯 */
    @Nullable
    private static PredictedReaction trySkattebolAlleneRearrangement(Map<String, MolGraph> graphs, Set<String> keys) {
        String rli = null;
        String label = null;
        double rliCoeff = 1.0;
        String rxCl = null, rxBr = null;
        boolean gas = false;
        double dh = -110.0;
        if (keys.contains("[Li][C](C)(C)C")) {
            rli = "[Li][C](C)(C)C"; label = "t-BuLi"; rliCoeff = 2.0; gas = true; dh = -155.0;
        } else if (keys.contains("[Li][CH3]")) {
            rli = "[Li][CH3]"; label = "MeLi"; rxCl = "CCl"; rxBr = "CBr"; gas = true; dh = -110.0;
        } else if (keys.contains("[Li][CH2]CCC")) {
            rli = "[Li][CH2]CCC"; label = "n-BuLi"; rxCl = "CCCCCl"; rxBr = "CCCCBr"; dh = -108.0;
        } else if (keys.contains("[Li][CH](C)CC")) {
            rli = "[Li][CH](C)CC"; label = "s-BuLi"; rxCl = "CCC(C)Cl"; rxBr = "CCC(C)Br"; dh = -108.0;
        } else if (keys.contains("[Li][c]1ccccc1")) {
            rli = "[Li][c]1ccccc1"; label = "PhLi"; rxCl = "Clc1ccccc1"; rxBr = "Brc1ccccc1"; dh = -104.0;
        }
        if (rli == null) return null;

        for (var e : graphs.entrySet()) {
            String subSmi = e.getKey();
            MolGraph g = e.getValue();
            if (g.atoms.size() < 5) continue;
            // 寻找 3 元碳环上的偕二卤碳 c3 及另外两个环碳 c1, c2
            for (int c3 = 0; c3 < g.atoms.size(); c3++) {
                if (!"C".equals(g.atoms.get(c3).symbol)) continue;
                List<Integer> halNeighbors = new ArrayList<>();
                List<Integer> cNeighbors = new ArrayList<>();
                for (int nb : g.neighborsOf(c3)) {
                    String sym = g.atoms.get(nb).symbol;
                    if ("Cl".equals(sym) || "Br".equals(sym)) halNeighbors.add(nb);
                    else if ("C".equals(sym)) cNeighbors.add(nb);
                }
                if (halNeighbors.size() != 2 || cNeighbors.size() != 2) continue;
                String hal = g.atoms.get(halNeighbors.get(0)).symbol;
                if (!hal.equals(g.atoms.get(halNeighbors.get(1)).symbol)) continue;
                int c1 = cNeighbors.get(0);
                int c2 = cNeighbors.get(1);
                PureJavaSmilesLayout.Bond ringEdge = g.findBond(c1, c2);
                if (ringEdge == null || ringEdge.order != 1) continue;
                PureJavaSmilesLayout.Bond b1 = g.findBond(c3, c1);
                PureJavaSmilesLayout.Bond b2 = g.findBond(c3, c2);
                if (b1 == null || b2 == null || b1.order != 1 || b2.order != 1) continue;

                // 构造开环后的丙二烯分子图：移除两个卤素，断开 c1-c2，c1=c3=c2
                String alleneSmi;
                if ("ClC1(Cl)CC1".equals(subSmi) || "BrC1(Br)CC1".equals(subSmi)) {
                    alleneSmi = "C=C=C";
                } else {
                    MolGraph copy = g.copy();
                    copy.removeBond(c1, c2);
                    copy.findBond(c3, c1).order = 2;
                    copy.findBond(c3, c2).order = 2;
                    Set<Integer> keep = new HashSet<>();
                    for (int i = 0; i < copy.atoms.size(); i++) {
                        if (!halNeighbors.contains(i)) keep.add(i);
                    }
                    alleneSmi = PureJavaSmilesLayout.toSmiles(copy.subgraph(keep));
                }
                String lix = "[" + hal + "-].[Li+]";
                Map<String, Double> reacts = Map.of(subSmi, 1.0, rli, rliCoeff);
                Map<String, Double> prods = new LinkedHashMap<>();
                prods.put(alleneSmi, 1.0);
                if (rliCoeff == 2.0) {
                    prods.put(lix, 2.0);
                    prods.put("C=C(C)C", 1.0);
                    prods.put("CC(C)C", 1.0);
                } else {
                    prods.put(lix, 1.0);
                    prods.put("Cl".equals(hal) ? rxCl : rxBr, 1.0);
                }
                if (!LiveBalance.balanced(reacts, prods)) continue;
                String nameZh = "C=C=C".equals(alleneSmi) ? "丙二烯 (Allene)" : "丙二烯衍生物";
                Map<String, String> hints = Map.of(alleneSmi, nameZh);
                return new PredictedReaction(
                        "通用 1,1-二" + ("Cl".equals(hal) ? "氯" : "溴") + "环丙烷 Doering-Moore-Skattebøl 开环重排制丙二烯 (" + label + " / 离线推演)",
                        reacts, prods, null, true, 178.15, 288.15, 0.072, 0.90,
                        "Br".equals(hal) ? dh - 6.0 : dh, gas, "live_java", hints
                );
            }
        }
        return null;
    }

    /** 离线通用卡宾（显式 :CCl2/:CBr2/:CH2 或卤仿+强碱一锅法）与任意烯烃 [2+1] 环加成制环丙烷 */
    @Nullable
    private static PredictedReaction tryCarbeneAlkeneCyclopropanation(
            Map<String, MolGraph> graphs,
            String carbeneSmiles,
            @Nullable String haloformSmiles,
            @Nullable String baseReagent,
            @Nullable String baseAcid,
            @Nullable String saltByproduct
    ) {
        for (var e : graphs.entrySet()) {
            String alkeneSmiles = e.getKey();
            if (alkeneSmiles.equals(carbeneSmiles) || alkeneSmiles.equals(haloformSmiles) || alkeneSmiles.equals(baseReagent)) continue;
            MolGraph g = e.getValue();
            Bond target = null;
            for (Bond b : g.bonds) {
                if (b.order == 2) {
                    Atom a1 = g.atoms.get(b.a), a2 = g.atoms.get(b.b);
                    if ("C".equals(a1.symbol) && "C".equals(a2.symbol) && !a1.aromatic && !a2.aromatic
                            && !isCarbonylCarbon(g, b.a) && !isCarbonylCarbon(g, b.b)) {
                        target = b;
                        break;
                    }
                }
            }
            if (target == null) continue;
            MolGraph prod = g.copy();
            Bond sb = prod.findBond(target.a, target.b);
            if (sb == null) continue;
            sb.order = 1;
            int bridgeC = prod.addAtom("C", false, 0, -1, false);
            prod.addBond(target.a, bridgeC, 1);
            prod.addBond(target.b, bridgeC, 1);
            if ("Cl[C]Cl".equals(carbeneSmiles)) {
                int x1 = prod.addAtom("Cl", false, 0, -1, false);
                int x2 = prod.addAtom("Cl", false, 0, -1, false);
                prod.addBond(bridgeC, x1, 1);
                prod.addBond(bridgeC, x2, 1);
            } else if ("Br[C]Br".equals(carbeneSmiles)) {
                int x1 = prod.addAtom("Br", false, 0, -1, false);
                int x2 = prod.addAtom("Br", false, 0, -1, false);
                prod.addBond(bridgeC, x1, 1);
                prod.addBond(bridgeC, x2, 1);
            }
            String prodSmiles;
            if ("C=C".equals(alkeneSmiles)) {
                prodSmiles = "Cl[C]Cl".equals(carbeneSmiles) ? "ClC1(Cl)CC1"
                        : ("Br[C]Br".equals(carbeneSmiles) ? "BrC1(Br)CC1" : "C1CC1");
            } else {
                prodSmiles = PureJavaSmilesLayout.toSmiles(prod);
            }
            if (prodSmiles.isBlank()) continue;
            String hint = "Cl[C]Cl".equals(carbeneSmiles) ? "1,1-二氯环丙烷衍生物"
                    : ("Br[C]Br".equals(carbeneSmiles) ? "1,1-二溴环丙烷衍生物" : "环丙烷衍生物");
            if (haloformSmiles != null && baseReagent != null && baseAcid != null && saltByproduct != null) {
                boolean dry = !NAOH.equals(baseReagent) && !KOH.equals(baseReagent);
                double dh = dry ? -220.0 : -210.0;
                String rxnName = "ClC(Cl)Cl".equals(haloformSmiles)
                        ? "通用烯烃卤仿/强碱二氯卡宾一锅环丙烷化 (离线推演)"
                        : "通用烯烃卤仿/强碱二溴卡宾一锅环丙烷化 (离线推演)";
                return rule(rxnName,
                        Map.of(alkeneSmiles, 1.0, haloformSmiles, 1.0, baseReagent, 1.0),
                        Map.of(prodSmiles, 1.0, baseAcid, 1.0, saltByproduct, 1.0),
                        prodSmiles, hint, dry, 195.15, 328.15, dh);
            }
            double dh = "[CH2]".equals(carbeneSmiles) ? -182.0 : ("Br[C]Br".equals(carbeneSmiles) ? -158.0 : -162.0);
            String rxnName = "Cl[C]Cl".equals(carbeneSmiles)
                    ? "通用烯烃与二氯卡宾 (:CCl2) [2+1] 环加成 (离线推演)"
                    : ("Br[C]Br".equals(carbeneSmiles)
                    ? "通用烯烃与二溴卡宾 (:CBr2) [2+1] 环加成 (离线推演)"
                    : "通用烯烃与亚甲基卡宾 (:CH2) [2+1] 环加成 (离线推演)");
            return rule(rxnName,
                    Map.of(alkeneSmiles, 1.0, carbeneSmiles, 1.0),
                    Map.of(prodSmiles, 1.0),
                    prodSmiles, hint, false, 195.15, 328.15, dh);
        }
        return null;
    }

    /** 烯烃 Pd/C 或 Raney Ni 催化加氢 */
    private static Optional<PredictedReaction> tryAlkeneHydrogenation(Map<String, MolGraph> graphs) {
        for (var e : graphs.entrySet()) {
            MolGraph g = e.getValue();
            Bond target = null;
            for (Bond b : g.bonds) {
                if (b.order == 2) {
                    Atom a1 = g.atoms.get(b.a), a2 = g.atoms.get(b.b);
                    if ("C".equals(a1.symbol) && "C".equals(a2.symbol) && !a1.aromatic && !a2.aromatic
                            && !isCarbonylCarbon(g, b.a) && !isCarbonylCarbon(g, b.b)) {
                        target = b;
                        break;
                    }
                }
            }
            if (target == null) continue;
            MolGraph sat = g.copy();
            Bond sb = sat.findBond(target.a, target.b);
            if (sb != null) sb.order = 1;
            String satSm = PureJavaSmilesLayout.toSmiles(sat);
            if (satSm.isBlank()) continue;
            return Optional.of(new PredictedReaction(
                    "通用烯烃催化加氢还原 (实时推演)",
                    Map.of(e.getKey(), 1.0, H2, 1.0),
                    Map.of(satSm, 1.0),
                    "cat:pd", false, 283.15, 390.15, 0.082, 0.96, -120.0, false,
                    "live_java", Map.of(satSm, "加氢饱和产物")
            ));
        }
        return Optional.empty();
    }

    /** 腈类催化加氢制伯胺 */
    private static Optional<PredictedReaction> tryNitrileHydrogenation(Map<String, MolGraph> graphs) {
        for (var e : graphs.entrySet()) {
            int[] nit = findNitrile(e.getValue());
            if (nit == null) continue;
            MolGraph amine = e.getValue().copy();
            Bond cn = amine.findBond(nit[0], nit[1]);
            if (cn != null) cn.order = 1;
            String amineSm = PureJavaSmilesLayout.toSmiles(amine);
            if (amineSm.isBlank()) continue;
            return Optional.of(new PredictedReaction(
                    "通用有机腈催化加氢制伯胺 (实时推演)",
                    Map.of(e.getKey(), 1.0, H2, 2.0),
                    Map.of(amineSm, 1.0),
                    "cat:pd", false, 303.15, 420.15, 0.058, 0.90, -124.0, false,
                    "live_java", Map.of(amineSm, "伯胺产物")
            ));
        }
        return Optional.empty();
    }

    /** 腈类强酸彻底水解成羧酸 */
    private static Optional<PredictedReaction> tryNitrileHydrolysis(Map<String, MolGraph> graphs) {
        for (var e : graphs.entrySet()) {
            int[] nit = findNitrile(e.getValue());
            if (nit == null) continue;
            Set<Integer> keep = new HashSet<>();
            for (int i = 0; i < e.getValue().atoms.size(); i++) if (i != nit[1]) keep.add(i);
            MolGraph acid = e.getValue().subgraph(keep);
            int mc = findMappedId(keep, nit[0]);
            int o1 = acid.addAtom("O", false, 0, -1, false);
            int o2 = acid.addAtom("O", false, 0, -1, false);
            acid.addBond(mc, o1, 2);
            acid.addBond(mc, o2, 1);
            String acidSm = PureJavaSmilesLayout.toSmiles(acid);
            if (acidSm.isBlank()) continue;
            return Optional.of(new PredictedReaction(
                    "通用有机腈强酸催化彻底水解成羧酸 (实时推演)",
                    Map.of(e.getKey(), 1.0, WATER, 2.0, HCL, 1.0),
                    Map.of(acidSm, 1.0, "[Cl-].[NH4+]", 1.0),
                    null, false, 353.15, 435.15, 0.048, 0.89, -68.0, false,
                    "live_java", Map.of(acidSm, "水解羧酸")
            ));
        }
        return Optional.empty();
    }

    /** 酰胺酸/碱催化水解 */
    private static Optional<PredictedReaction> tryAmideHydrolysis(Map<String, MolGraph> graphs, @Nullable String baseSmiles, boolean canAcid) {
        for (var eAm : graphs.entrySet()) {
            int[] am = findOpenAmide(eAm.getValue());
            if (am == null) continue;
            MolGraph g = eAm.getValue().copy();
            g.removeBond(am[0], am[1]);
            Set<Integer> acylComp = bfsComponent(g, am[0]);
            Set<Integer> amineComp = bfsComponent(g, am[1]);
            MolGraph acylG = g.subgraph(acylComp);
            int mc = findMappedId(acylComp, am[0]);
            String amineSm = PureJavaSmilesLayout.toSmiles(g.subgraph(amineComp));
            if (amineSm.isBlank()) continue;
            if (baseSmiles != null) {
                int negO = acylG.addAtom("O", false, -1, 0, true);
                acylG.addBond(mc, negO, 1);
                acylG.addAtom(baseMetalSymbol(baseSmiles), false, 1, 0, true);
                String saltSm = PureJavaSmilesLayout.toSmiles(acylG);
                if (saltSm.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用酰胺碱催化水解成羧酸盐与胺 (实时推演)",
                        Map.of(eAm.getKey(), 1.0, baseSmiles, 1.0),
                        Map.of(saltSm, 1.0, amineSm, 1.0),
                        null, false, 353.15, 455.15, 0.036, 0.88, -28.0, AMMONIA.equals(amineSm),
                        "live_java", Map.of(saltSm, "羧酸盐", amineSm, "游离胺产物")
                ));
            }
            if (canAcid) {
                int oh = acylG.addAtom("O", false, 0, -1, false);
                acylG.addBond(mc, oh, 1);
                String acidSm = PureJavaSmilesLayout.toSmiles(acylG);
                if (acidSm.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用酰胺酸催化水解成羧酸与胺 (实时推演)",
                        Map.of(eAm.getKey(), 1.0, WATER, 1.0),
                        Map.of(acidSm, 1.0, amineSm, 1.0),
                        "acid:hydrolysis", false, 363.15, 455.15, 0.032, 0.86, -16.0, false,
                        "live_java", Map.of(acidSm, "水解羧酸", amineSm, "游离胺产物")
                ));
            }
        }
        return Optional.empty();
    }

    /** 醛/酮与伯胺缩合制亚胺 (Schiff 碱) */
    private static Optional<PredictedReaction> tryImineFormation(Map<String, MolGraph> graphs) {
        for (var eCarb : graphs.entrySet()) {
            int[] carb = findAldehydeOrKetone(eCarb.getValue());
            if (carb == null) continue;
            for (var eAm : graphs.entrySet()) {
                if (eAm.getKey().equals(eCarb.getKey())) continue;
                int nAtom = findPrimaryOrSecondaryAmine(eAm.getValue());
                if (nAtom < 0 || eAm.getValue().implicitHydrogens(nAtom) < 2) continue; // 必须伯胺
                String imine = fuseGraphsWithOrder(eCarb.getValue(), Set.of(carb[1]), carb[0],
                        eAm.getValue(), Set.of(), nAtom, 2);
                if (imine.isBlank()) continue;
                return Optional.of(new PredictedReaction(
                        "通用醛酮与伯胺缩合成亚胺 Schiff 碱 (实时推演)",
                        Map.of(eCarb.getKey(), 1.0, eAm.getKey(), 1.0),
                        Map.of(imine, 1.0, WATER, 1.0),
                        null, false, 293.15, 390.15, 0.058, 0.90, -24.0, false,
                        "live_java", Map.of(imine, "亚胺 Schiff 碱")
                ));
            }
        }
        return Optional.empty();
    }

    private static Set<Integer> bfsComponent(MolGraph g, int start) {
        Set<Integer> vis = new HashSet<>();
        Deque<Integer> q = new ArrayDeque<>();
        vis.add(start);
        q.add(start);
        while (!q.isEmpty()) {
            int u = q.poll();
            for (int v : g.neighborsOf(u)) {
                if (vis.add(v)) q.add(v);
            }
        }
        return vis;
    }

    private static int findMappedId(Set<Integer> keep, int targetOldId) {
        List<Integer> sorted = new ArrayList<>(keep);
        Collections.sort(sorted);
        return sorted.indexOf(targetOldId);
    }
}
