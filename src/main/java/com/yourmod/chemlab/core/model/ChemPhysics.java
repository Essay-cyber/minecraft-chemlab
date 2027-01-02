package com.yourmod.chemlab.core.model;

import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Atom;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.Bond;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * 热力学与相平衡物理计算引擎：
 * 1. 克劳修斯-克拉佩龙减压沸点换算（循环水真空泵减压蒸馏）
 * 2. 水溶液溶质（HCl/HBr/HI/NH3/甲醛/低碳胺）真实水合/恒沸等效沸点校正
 * 3. 拉乌尔定律多组分混合液真实泡点（含乙醇-水、甲苯/苯-水共沸修正，消除微量低沸物锁死整瓶温度）
 * 4. 乙醇-水 95.6 wt% 共沸组成限制
 * 5. 液-液萃取真实 logD（pKa/酸碱电离 + 萃取相比 + 离子盐严格留水相）
 */
public final class ChemPhysics {
    private static final double TROUTON_FACTOR = 10.6; // ΔH_vap / (R * T_bp0) ≈ 10.6
    private static final double ETHANOL_WATER_AZEOTROPE_K = 351.35; // 78.2°C
    private static final double ETHANOL_WATER_AZEO_H2O_PER_ETOH = 0.118; // 89.4 mol% EtOH / 10.6 mol% H2O ≈ 95.6 wt%
    private static final double TOLUENE_WATER_AZEOTROPE_K = 357.25; // 84.1°C
    private static final double BENZENE_WATER_AZEOTROPE_K = 342.45; // 69.3°C

    private static final int BIT_ACID = 1;
    private static final int BIT_PHENOL = 2;
    private static final int BIT_AMINE = 4;
    private static final Map<String, Integer> IONIZABLE_GROUP_CACHE = new ConcurrentHashMap<>();

    private ChemPhysics() {}

    /**
     * 计算指定压强 pressurePa 下的等效沸点（开尔文 K）。
     * 支持 100 Pa 高真空（含旋片油泵 200 Pa 极限档）至 5.0 MPa 高压反应釜范围。
     */
    public static double effectiveBoilingPointK(double normalBpK, double pressurePa) {
        double clampedP = Math.max(100.0, Math.min(pressurePa, 5_000_000.0));
        if (Math.abs(clampedP - Mixture.ATM_PRESSURE_PA) < 500.0) {
            return normalBpK;
        }
        double lnRatio = Math.log(clampedP / Mixture.ATM_PRESSURE_PA);
        double denom = 1.0 - (lnRatio / TROUTON_FACTOR);
        if (denom <= 0.25) denom = 0.25;
        return Math.max(120.0, normalBpK / denom);
    }

    /**
     * 计算物种在当前混合溶液中的真实等效沸点（含水合恒沸校正与减压换算）：
     * - 浓盐酸/氢溴酸/氢碘酸在水中形成最高恒沸溶液（108.6°C / 124.3°C / 127.0°C），不会在室温下当场沸腾逸出
     * - 氨水、福尔马林与低碳胺水溶液按水/溶质摩尔比平滑抬升沸点
     */
    public static double effectiveSolutionBoilingPointK(String smiles, double pureNormalBpK, @Nullable Mixture mix, double pressurePa) {
        double bpK = pureNormalBpK;
        if (mix != null && GasChemistryHelper.isAqueousBottleSolute(smiles)) {
            double waterMol = mix.getMoles(Mixture.WATER_SMILES);
            if (waterMol > 1e-4) {
                double solMol = Math.max(Mixture.EPSILON_MOLES, mix.getMoles(smiles));
                double r = waterMol / solMol; // 水/溶质摩尔比
                double targetAzeoK = switch (smiles) {
                    case "Cl" -> 381.75; // HCl-H2O 108.6°C 最高恒沸物
                    case "Br" -> 397.45; // HBr-H2O 124.3°C 最高恒沸物
                    case "I" -> 400.15;  // HI-H2O 127.0°C 最高恒沸物
                    case "C=O" -> 369.15; // 福尔马林 ~96°C
                    default -> 328.15;   // 氨水 / 甲胺 / 二甲胺 / 乙胺水溶液 ~55°C
                };
                double fullRatio = switch (smiles) {
                    case "Cl" -> 3.0;
                    case "Br", "I" -> 2.5;
                    default -> 1.5;
                };
                if (r >= fullRatio) {
                    bpK = Math.max(bpK, targetAzeoK);
                } else if (r >= 0.3) {
                    double frac = (r - 0.3) / (fullRatio - 0.3);
                    double startK = Math.max(bpK, 305.0);
                    bpK = Math.max(bpK, startK + frac * (targetAzeoK - startK));
                }
            }
        }
        return effectiveBoilingPointK(bpK, pressurePa);
    }

    /**
     * 基于拉乌尔定律求解多组分可凝液态混合物的真实泡点（Bubble Point, K）：
     *   Σ x_i · exp(10.6 · (1 − T_bp,i / T)) = P_ext / P_atm
     * - 忽略固态晶体、离子盐及常温不凝永久气体（避免 0.001 mol 乙醚或 H2/N2/异丁烷锁死整瓶温度）
     * - 兼顾乙醇-水、甲苯-水、苯-水常见共沸压降
     */
    public static double computeMixtureBubblePointK(
            Mixture mix,
            double pressurePa,
            Predicate<String> isLiquidFilter,
            ToDoubleFunction<String> normalBpLookup
    ) {
        if (mix == null || mix.isEmpty()) return 1500.0;
        double containerTempK = mix.getTemperatureK();
        List<double[]> comps = new ArrayList<>(); // [moles, effBpAtAtmOrNormalBpK]
        double totalLiqMol = 0.0;

        for (String smiles : mix.getPresentSpecies()) {
            double mol = mix.getMoles(smiles);
            if (mol <= Mixture.EPSILON_MOLES) continue;
            if (!isLiquidFilter.test(smiles)) continue;
            double pureBp = normalBpLookup.applyAsDouble(smiles);
            double solNormalBp = effectiveSolutionBoilingPointK(smiles, pureBp, mix, Mixture.ATM_PRESSURE_PA);
            double effAtP = effectiveBoilingPointK(solNormalBp, pressurePa);
            // 容器接近室温或更高时，不凝永久气体（bp < 12°C）不应拉低液相泡点
            if (containerTempK >= 270.0 && GasChemistryHelper.isTapWaterNonCondensable(smiles, effAtP, mix)) {
                continue;
            }
            comps.add(new double[]{mol, solNormalBp});
            totalLiqMol += mol;
        }
        if (comps.isEmpty() || totalLiqMol <= Mixture.EPSILON_MOLES) {
            return 1500.0;
        }

        double pRatio = Math.max(0.0009, Math.min(50.0, pressurePa / Mixture.ATM_PRESSURE_PA));
        double lo = 120.0;
        double hi = 1200.0;
        for (int iter = 0; iter < 18; iter++) {
            double mid = 0.5 * (lo + hi);
            double sumP = 0.0;
            for (double[] c : comps) {
                double xi = c[0] / totalLiqMol;
                double tbp = Math.max(60.0, c[1]);
                double expArg = Math.max(-25.0, Math.min(20.0, TROUTON_FACTOR * (1.0 - tbp / mid)));
                sumP += xi * Math.exp(expArg);
            }
            if (sumP < pRatio) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double bubbleK = 0.5 * (lo + hi);

        // 常见最低共沸/非均相共沸修正
        double waterX = mix.getMoles(Mixture.WATER_SMILES) / totalLiqMol;
        if (waterX > 0.03) {
            if (mix.getMoles("CCO") / totalLiqMol > 0.03) {
                double azK = effectiveBoilingPointK(ETHANOL_WATER_AZEOTROPE_K, pressurePa);
                if (azK < bubbleK) bubbleK = azK;
            }
            if (mix.getMoles("c1ccccc1") / totalLiqMol > 0.03) {
                double azK = effectiveBoilingPointK(BENZENE_WATER_AZEOTROPE_K, pressurePa);
                if (azK < bubbleK) bubbleK = azK;
            } else if (mix.getMoles("Cc1ccccc1") / totalLiqMol > 0.03) {
                double azK = effectiveBoilingPointK(TOLUENE_WATER_AZEOTROPE_K, pressurePa);
                if (azK < bubbleK) bubbleK = azK;
            }
        }
        return bubbleK;
    }

    /**
     * 乙醇-水 95.6 wt% 共沸精馏组成限制：
     * 当液相同时存在乙醇 (CCO) 与水 (O) 且拟蒸出蒸汽中水占比低于共沸比时，
     * 自动按共沸比补携部分水一同蒸出，防止常规蒸馏/旋蒸直接得到 100% 无水乙醇。
     */
    public static void applyAzeotropeLimits(Map<String, Double> vaporTake, Mixture liquid) {
        if (vaporTake == null || liquid == null) return;
        double etohTake = vaporTake.getOrDefault("CCO", 0.0);
        double waterAvail = liquid.getMoles(Mixture.WATER_SMILES);
        if (etohTake <= Mixture.EPSILON_MOLES || waterAvail <= Mixture.EPSILON_MOLES) return;
        // 仅当体系存在不可忽略水分（≥0.005 mol）时触发共沸
        if (waterAvail < 0.005) return;
        double minWaterCoDistill = etohTake * ETHANOL_WATER_AZEO_H2O_PER_ETOH;
        double curWaterTake = vaporTake.getOrDefault(Mixture.WATER_SMILES, 0.0);
        if (curWaterTake < minWaterCoDistill) {
            vaporTake.put(Mixture.WATER_SMILES, Math.min(waterAvail, minWaterCoDistill));
        }
    }

    /**
     * 兼容旧版 2 参调用的有机相分配比例（按 1:1 体积比中性水相估算）。
     */
    public static double organicPhaseFraction(String smiles, double logP) {
        return organicPhaseFraction(smiles, logP, null, 1.0, 0.0, 0.0, 0.0);
    }

    /**
     * 根据化合物的 logP、pKa、两相体积比与水相酸碱当量计算进入有机相的真实分配比例（0.0 ~ 1.0）：
     * - 水 (O) 与所有带正负电荷离子盐严格留在水相 (0.0)，彻底消除 NaCl 混入正己烷
     * - 羧酸 (pKa <= 6.5 或含羧基) 遇弱碱 (NaHCO3) 或强碱 (NaOH/KOH/Na2CO3) 即电离转入水相
     * - 酚类 (pKa 7.0~11.5 或芳环连羟基) 仅遇强碱电离入水相，碳酸氢钠洗不走酚（经典分离规律）
     * - 有机胺遇酸性水相质子化转入水相
     * - 结合真实有机/水相体积比 R = V_org / V_aq: f_org = (K_D * R) / (1 + K_D * R)
     */
    public static double organicPhaseFraction(
            String smiles,
            double logP,
            @Nullable Double pKa,
            double phaseVolumeRatio,
            double aqStrongBaseEquiv,
            double aqWeakBaseEquiv,
            double aqAcidEquiv
    ) {
        if (smiles == null || smiles.isBlank() || Mixture.WATER_SMILES.equals(smiles)) return 0.0;
        // 二茂铁为中性亲脂有机金属夹心配合物，豁免离子盐拦截
        boolean isFerrocene = "[Fe+2].c1cc[cH-]c1.c1cc[cH-]c1".equals(smiles);
        // 一切离子盐与难溶无机沉淀/金属单质严格不进入有机相
        if (!isFerrocene && smiles.contains(".") && (smiles.contains("+") || smiles.contains("-"))) return 0.0;
        if (SolubilityHelper.isUniversallyInsoluble(smiles)) return 0.0;
        // 纯无机物（不含碳）仅放行非极性卤素单质/硫单质可萃取进有机相
        if (!smiles.contains("C") && !smiles.contains("c")) {
            boolean nonpolarInorg = smiles.equals("II") || smiles.equals("BrBr") || smiles.equals("ClCl")
                    || smiles.equals("[S]") || smiles.equals("S1SSSSSSS1");
            if (!nonpolarInorg) return 0.0;
        }
        // 单片段净电荷非零有机离子（如单独的酚氧负离子/羧酸根/重氮正离子/吡啶鎓）严格留水相
        if (!isFerrocene && (smiles.contains("+") || smiles.contains("-"))) {
            MolGraph mg = PureJavaSmilesLayout.parseSmiles(smiles);
            if (mg != null) {
                int netQ = 0;
                for (Atom a : mg.atoms) netQ += a.charge;
                if (netQ != 0) return 0.0;
            }
        }
        if (smiles.equals("[Na+].[OH-]") || smiles.equals("[K+].[OH-]") || smiles.equals("[Li+].[OH-]")
                || smiles.equals("O=S(=O)(O)O") || smiles.equals("Cl") || smiles.equals("Br") || smiles.equals("I")
                || smiles.equals("O=[N+]([O-])O") || smiles.equals("O=P(O)(O)O")
                || smiles.equals("[O-][Cl+3]([O-])([O-])O") || smiles.equals("O=S(=O)(O)C(F)(F)F")) {
            return 0.0;
        }

        double effLogD = logP;
        int fgMask = classifyIonizableFunctionalGroups(smiles);
        boolean isAcid = (fgMask & BIT_ACID) != 0 || (pKa != null && pKa <= 6.5);
        boolean isPhenol = !isAcid && ((fgMask & BIT_PHENOL) != 0 || (pKa != null && pKa > 6.5 && pKa <= 11.5));
        boolean isAmine = (fgMask & BIT_AMINE) != 0;

        if (isAcid && (aqStrongBaseEquiv > 0.02 || aqWeakBaseEquiv > 0.02)) {
            effLogD = logP - 3.6; // 羧酸成羧酸盐全入水相
        } else if (isPhenol && aqStrongBaseEquiv > 0.02) {
            effLogD = logP - 3.4; // 酚仅遇强碱成酚钠入水相
        } else if (isAmine && aqAcidEquiv > 0.02) {
            effLogD = logP - 3.6; // 有机胺遇酸成铵盐入水相
        }

        double kd = Math.pow(10.0, Math.max(-4.5, Math.min(4.5, effLogD - 0.10)));
        double r = Math.max(0.05, Math.min(20.0, phaseVolumeRatio));
        double kdr = kd * r;
        double frac = kdr / (1.0 + kdr);
        // 经典不互溶有机萃取溶剂本体保持合理有机相留存下限
        if ("CCOC(C)=O".equals(smiles)) {
            frac = Math.max(frac, 0.94);
        } else if ("CCCCO".equals(smiles)) {
            frac = Math.max(frac, 0.90);
        }
        return Math.max(0.001, Math.min(0.999, frac));
    }

    /**
     * 基于 SMILES 分子图精确识别可电离酸碱官能团（带线程安全缓存）：
     * - BIT_ACID：真羧酸 C(=O)-OH 或磺酸 S(=O)(=O)-OH（严格排除酯、酸酐、碳酸酯）
     * - BIT_PHENOL：芳香碳直连终端羟基 Ar-OH（严格排除苯甲醚/芳基醚）
     * - BIT_AMINE：非酰胺/非磺酰胺/非硝基/非腈的 sp3 胺，或吡啶型碱性芳香氮 =N-（严格排除吡咯/吲哚 [nH]）
     */
    private static int classifyIonizableFunctionalGroups(String smiles) {
        return IONIZABLE_GROUP_CACHE.computeIfAbsent(smiles, s -> {
            MolGraph g = PureJavaSmilesLayout.parseSmiles(s);
            if (g == null || g.atoms.isEmpty()) return 0;
            int mask = 0;
            for (Atom a : g.atoms) {
                int id = a.id;
                List<Bond> bs = g.bondsOf(id);
                // 1. 羧酸 C(=O)-OH 与磺酸 S(=O)(=O)-OH
                if ("C".equals(a.symbol) && !a.aromatic) {
                    boolean hasDblO = false;
                    boolean hasTermOh = false;
                    for (Bond b : bs) {
                        Atom nb = g.atoms.get(b.other(id));
                        if ("O".equals(nb.symbol) && b.order == 2) {
                            hasDblO = true;
                        } else if ("O".equals(nb.symbol) && b.order == 1 && isTerminalOh(g, nb.id)) {
                            hasTermOh = true;
                        }
                    }
                    if (hasDblO && hasTermOh) mask |= BIT_ACID;
                } else if ("S".equals(a.symbol)) {
                    int dblO = 0;
                    boolean hasTermOh = false;
                    for (Bond b : bs) {
                        Atom nb = g.atoms.get(b.other(id));
                        if ("O".equals(nb.symbol) && b.order == 2) dblO++;
                        else if ("O".equals(nb.symbol) && b.order == 1 && isTerminalOh(g, nb.id)) hasTermOh = true;
                    }
                    if (dblO >= 2 && hasTermOh) mask |= BIT_ACID;
                }

                // 2. 酚羟基 Ar-OH
                if ("O".equals(a.symbol) && isTerminalOh(g, id) && bs.size() == 1) {
                    Atom nb = g.atoms.get(bs.get(0).other(id));
                    if ("C".equals(nb.symbol) && nb.aromatic) {
                        mask |= BIT_PHENOL;
                    }
                }

                // 3. 碱性有机胺（sp3 胺或吡啶型 =N- 芳香氮）
                if ("N".equals(a.symbol) && a.charge == 0) {
                    if (a.aromatic) {
                        // 吡啶/喹啉/咪唑 =N-（无显式/隐式氢，双邻接），排除吡咯/吲哚 [nH]
                        if (g.implicitHydrogens(id) == 0 && bs.size() == 2) {
                            mask |= BIT_AMINE;
                        }
                    } else {
                        boolean allSingle = true;
                        boolean nonBasic = false;
                        for (Bond b : bs) {
                            if (b.order != 1) {
                                allSingle = false;
                                break;
                            }
                            Atom nb = g.atoms.get(b.other(id));
                            if ("O".equals(nb.symbol) || "N".equals(nb.symbol) || "S".equals(nb.symbol)) {
                                if ("O".equals(nb.symbol) || "N".equals(nb.symbol)) {
                                    // 排除羟胺/肼等非目标或亚硝基/偶氮，以及磺酰胺
                                    if ("N".equals(nb.symbol)) {
                                        for (Bond nbB : g.bondsOf(nb.id)) {
                                            if (nbB.other(nb.id) != id && nbB.order >= 2) nonBasic = true;
                                        }
                                    } else {
                                        nonBasic = true;
                                    }
                                } else {
                                    for (Bond nbB : g.bondsOf(nb.id)) {
                                        Atom nnb = g.atoms.get(nbB.other(nb.id));
                                        if ("O".equals(nnb.symbol) && nbB.order == 2) nonBasic = true;
                                    }
                                }
                            } else if ("C".equals(nb.symbol)) {
                                // 排除酰胺/脲/氨基甲酸酯 (-N-C=O)、硫代酰胺 (-N-C=S)、脒/腈相邻碳
                                for (Bond nbB : g.bondsOf(nb.id)) {
                                    if (nbB.other(nb.id) == id) continue;
                                    Atom nnb = g.atoms.get(nbB.other(nb.id));
                                    if (nbB.order == 2 && ("O".equals(nnb.symbol) || "S".equals(nnb.symbol))) {
                                        nonBasic = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (allSingle && !nonBasic) {
                            mask |= BIT_AMINE;
                        }
                    }
                }
            }
            return mask;
        });
    }

    private static boolean isTerminalOh(MolGraph g, int oId) {
        return g.bondsOf(oId).size() == 1 && g.implicitHydrogens(oId) >= 1;
    }
}
