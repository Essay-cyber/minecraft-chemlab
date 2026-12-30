package com.yourmod.chemlab.item.tooltip;

import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.world.inventory.tooltip.TooltipComponent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 2D 有机分子键线式悬浮预览数据组件（双端安全，不含客户端依赖）。
 * 支持单一化合物大图展示，以及混合试剂最多 3 种主要组分并排微缩展示。
 */
public record MoleculeTooltipComponent(List<Entry> entries, int hiddenCount) implements TooltipComponent {

    public record Entry(String smiles, double moles, double moleFraction) {}

    public static MoleculeTooltipComponent single(String smiles, double moles) {
        return new MoleculeTooltipComponent(List.of(new Entry(smiles, moles, 1.0)), 0);
    }

    public static MoleculeTooltipComponent fromMixture(Mixture mixture, int maxEntries) {
        if (mixture == null || mixture.isEmpty()) {
            return new MoleculeTooltipComponent(List.of(), 0);
        }
        double total = Math.max(mixture.getTotalMoles(), Mixture.EPSILON_MOLES);
        List<Map.Entry<String, Double>> sorted = new ArrayList<>(mixture.getMolesView().entrySet());
        sorted.sort(Comparator.comparingDouble((Map.Entry<String, Double> e) -> e.getValue()).reversed());

        int limit = Math.min(Math.max(1, maxEntries), sorted.size());
        List<Entry> list = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            Map.Entry<String, Double> e = sorted.get(i);
            list.add(new Entry(e.getKey(), e.getValue(), e.getValue() / total));
        }
        int hidden = Math.max(0, sorted.size() - limit);
        return new MoleculeTooltipComponent(list, hidden);
    }

    public boolean isEmpty() {
        return entries == null || entries.isEmpty();
    }
}
