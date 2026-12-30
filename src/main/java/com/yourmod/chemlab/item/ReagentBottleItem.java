package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 通用化学试剂瓶物品：
 * 所有有机物与溶剂共享这一个 Item，具体成分与摩尔数存在 NBT 的 "Mixture" 标签中
 */
public class ReagentBottleItem extends Item {
    public static final String TAG_MIXTURE = "Mixture";
    public static final String TAG_LABEL = "Label";

    public ReagentBottleItem(Properties properties) {
        super(properties);
    }

    /** 关键修复：允许玩家潜行手持试剂瓶直接触发方块的 use()（用于向滴液漏斗加料、50% 取样、水槽洗瓶、抽滤取滤液等） */
    @Override
    public boolean doesSneakBypassUse(ItemStack stack, LevelReader level, BlockPos pos, Player player) {
        return true;
    }

    public static ItemStack createWithSpecies(String canonicalSmiles, double moles, @Nullable String label) {
        Mixture mix = new Mixture();
        mix.addSpecies(canonicalSmiles, moles, Mixture.ROOM_TEMP_K);
        ItemStack stack = createFromMixture(mix);
        if (label != null && !label.isBlank()) {
            stack.getOrCreateTag().putString(TAG_LABEL, label);
        }
        return stack;
    }

    /** 创建多组分商业溶液试剂瓶（如正丁基锂正己烷溶液、叔丁基锂正戊烷溶液、LDA 四氢呋喃溶液等） */
    public static ItemStack createSolution(Map<String, Double> composition, @Nullable String label) {
        Mixture mix = new Mixture();
        for (Map.Entry<String, Double> e : composition.entrySet()) {
            if (e.getValue() > Mixture.EPSILON_MOLES) {
                mix.addSpecies(e.getKey(), e.getValue(), Mixture.ROOM_TEMP_K);
            }
        }
        ItemStack stack = createFromMixture(mix);
        if (label != null && !label.isBlank()) {
            stack.getOrCreateTag().putString(TAG_LABEL, label);
        }
        return stack;
    }

    public static ItemStack createFromMixture(Mixture mix) {
        ItemStack stack = new ItemStack(ModItems.REAGENT_BOTTLE.get());
        if (mix != null && !mix.isEmpty()) {
            // 最终安全防线：任何严格不可分离物种（卡宾、苯炔、亚硝酸、亚氯酸、次氯酸、碳酸、亚硫酸、锌类卡宾等）
            // 绝不可封装进玻璃试剂瓶保存，强制在装瓶瞬间按真实化学计量分解/二聚/歧化
            Mixture copy = new Mixture();
            copy.loadFromTag(mix.saveToTag());
            UnstableSpeciesHelper.IsolationReport rep = UnstableSpeciesHelper.decomposeNonIsolableForIsolation(copy);
            if (rep.decomposedAny()) {
                stripStrictPureGases(copy);
            }
            if (!copy.isEmpty()) {
                stack.getOrCreateTag().put(TAG_MIXTURE, copy.saveToTag());
            }
        }
        return stack;
    }

    /** 装瓶前显式净化不可分离物种（并返回给玩家看的中文提示报告） */
    public static UnstableSpeciesHelper.IsolationReport sanitizeForBottle(Mixture mix) {
        if (mix == null || mix.isEmpty()) return UnstableSpeciesHelper.IsolationReport.CLEAN;
        return UnstableSpeciesHelper.decomposeNonIsolableForIsolation(mix);
    }

    /**
     * 从待装入普通玻璃试剂瓶的混合物中剔除常温纯气体组分（如 H2/N2/Ar/O2/Cl2/CO2/乙烯等）。
     * 常温纯气体不可盛装在玻璃试剂瓶中，应使用高压气体钢瓶盛装。
     * @return 若存在被剔除的纯气体则返回 true
     */
    public static boolean stripStrictPureGases(Mixture mix) {
        if (mix == null || mix.isEmpty()) return false;
        boolean removedAny = false;
        for (String smi : List.copyOf(mix.getPresentSpecies())) {
            if (GasChemistryHelper.isStrictPureGas(smi)) {
                mix.consumeSpecies(smi, mix.getMoles(smi) + 1.0);
                removedAny = true;
            }
        }
        return removedAny;
    }

    public static Mixture readMixture(ItemStack stack) {
        Mixture mix = new Mixture();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(TAG_MIXTURE)) {
            mix.loadFromTag(tag.getCompound(TAG_MIXTURE));
        }
        return mix;
    }

    @Override
    public Component getName(ItemStack stack) {
        Mixture mix = readMixture(stack);
        if (!mix.isEmpty() && mix.getPresentSpecies().size() == 1) {
            String smi = mix.getPresentSpecies().iterator().next();
            if (RealisticSynthesisManager.isHidden(smi)) {
                return Component.literal("试剂瓶: " + RealisticSynthesisManager.unknownLabel(smi));
            }
        }
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(TAG_LABEL)) {
            String label = tag.getString(TAG_LABEL);
            boolean isSinglePlaceholder = !mix.isEmpty() && mix.getPresentSpecies().size() == 1
                    && com.yourmod.chemlab.core.live.ChineseIupacNamer.isPlaceholderName(label);
            if (!isSinglePlaceholder) {
                return Component.literal("试剂瓶: " + label);
            }
        }
        if (mix.isEmpty()) {
            return Component.translatable(getDescriptionId(stack));
        }
        if (mix.getPresentSpecies().size() == 1) {
            String smi = mix.getPresentSpecies().iterator().next();
            String name = ChemDatabase.getInstance().getCompound(smi)
                    .map(CompoundInfo::nameZh)
                    .orElse(smi);
            return Component.literal("试剂瓶: " + name);
        }
        return Component.literal("混合试剂瓶 (" + mix.getPresentSpecies().size() + " 种组分)");
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        Mixture mix = readMixture(stack);
        if (mix.isEmpty()) {
            tooltip.add(Component.literal("空瓶 — 潜行右键圆底烧瓶可取样").withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(Component.literal(String.format("温度: %.1f°C", mix.getTemperatureK() - 273.15))
                .withStyle(ChatFormatting.DARK_AQUA));
        boolean anyHidden = false;
        String firstHidden = null;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            String smi = e.getKey();
            if (RealisticSynthesisManager.isHidden(level, smi)) {
                anyHidden = true;
                if (firstHidden == null) firstHidden = smi;
                tooltip.add(Component.literal(String.format("• %s: %.3f mol",
                        RealisticSynthesisManager.unknownLabel(smi), e.getValue())).withStyle(ChatFormatting.GOLD));
                continue;
            }
            Optional<CompoundInfo> info = ChemDatabase.getInstance().getCompound(smi);
            String line = info
                    .map(c -> String.format("• %s (%s): %.3f mol", c.nameZh(), c.formula(), e.getValue()))
                    .orElseGet(() -> String.format("• %s: %.3f mol", smi, e.getValue()));
            tooltip.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
        }
        if (anyHidden) {
            tooltip.add(Component.literal("需纯品(杂质≤5%)测 NMR + FTIR 解锁 | "
                    + RealisticSynthesisManager.formatScanProgress(level, firstHidden))
                    .withStyle(ChatFormatting.YELLOW));
        }
        EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(mix, false);
        if (hazard.isHazardous()) {
            tooltip.add(Component.literal(hazard.shortWarningZh()).withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
        for (String smi : mix.getPresentSpecies()) {
            if (RealisticSynthesisManager.isHidden(level, smi)) continue;
            String warn = UnstableSpeciesHelper.tooltipWarningZh(smi);
            if (warn != null) {
                tooltip.add(Component.literal(warn).withStyle(ChatFormatting.GOLD));
                break;
            }
        }
        tooltip.add(Component.literal("右键烧瓶倒入内容物 | 潜行右键已装滴液漏斗的烧瓶可往漏斗加料").withStyle(ChatFormatting.DARK_GREEN));
    }

    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        Mixture mix = readMixture(stack);
        if (mix.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(MoleculeTooltipComponent.fromMixture(mix, 3));
    }
}
