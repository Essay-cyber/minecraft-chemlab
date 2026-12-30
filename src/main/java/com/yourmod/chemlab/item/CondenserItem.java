package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.model.CondenserType;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 实验室标准磨口玻璃冷凝管物品（直形 / 球形 / 蛇形）
 */
public class CondenserItem extends Item {
    private final CondenserType condenserType;

    public CondenserItem(CondenserType condenserType, Properties properties) {
        super(properties);
        this.condenserType = condenserType;
    }

    public CondenserType getCondenserType() {
        return condenserType;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("定位: " + condenserType.getRoleBadge()).withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.literal(condenserType.getDescriptionZh()).withStyle(ChatFormatting.AQUA));
        switch (condenserType) {
            case LIEBIG -> tooltip.add(Component.literal("用法: 可直接装到烧瓶，或串接到【蒸馏头 / 克莱森蒸馏头 / 刺形分馏柱】支臂组成完整蒸馏冷凝套组")
                    .withStyle(ChatFormatting.GREEN));
            case ALLIHN -> tooltip.add(Component.literal("用法: 装到烧瓶或【Dean-Stark 分水器】顶部进行常规加热回流（沸点 ≥ 50°C 溶剂零蒸干）")
                    .withStyle(ChatFormatting.GREEN));
            case GRAHAM -> tooltip.add(Component.literal("用法: 装到烧瓶或【Dean-Stark 分水器】顶部用于低沸点易挥发溶剂强效深冷回流")
                    .withStyle(ChatFormatting.GREEN));
            case DISTILLATION_HEAD -> tooltip.add(Component.literal("用法: 装到烧瓶顶部后，可继续手持【直型冷凝管】右键串接支臂并通冷凝水精密分馏")
                    .withStyle(ChatFormatting.GREEN));
            case CLAISEN_HEAD -> tooltip.add(Component.literal("用法: 装到烧瓶顶部后可继续串接【直型冷凝管】，专用于减压蒸馏防暴沸与高沸点馏分提纯")
                    .withStyle(ChatFormatting.GREEN));
            case VIGREUX -> tooltip.add(Component.literal("用法: 装到烧瓶顶部后可继续串接【直型冷凝管】，高理论塔板精准分离近沸点混合物")
                    .withStyle(ChatFormatting.GREEN));
            case DEAN_STARK -> tooltip.add(Component.literal("用法: 装到烧瓶并通冷凝水（顶部可再接球形/蛇形冷凝管），加热回流自动共沸分水")
                    .withStyle(ChatFormatting.GREEN));
            case DRYING_TUBE -> tooltip.add(Component.literal("用法: 装到烧瓶顶口隔绝空气潮气，保护对水敏感的敞口反应")
                    .withStyle(ChatFormatting.GREEN));
            case RUBBER_SEPTUM -> tooltip.add(Component.literal("用法: 气密密封瓶口，可用气密玻璃注射器直接穿刺加料或取样")
                    .withStyle(ChatFormatting.GREEN));
            case OVERHEAD_STIRRER -> tooltip.add(Component.literal("用法: 装到烧瓶顶口提供强力顶置机械搅拌，无需磁子即可大幅提速反应")
                    .withStyle(ChatFormatting.GREEN));
            case STOPPER -> tooltip.add(Component.literal("用法: 右键烧瓶或分液漏斗密封磨口")
                    .withStyle(ChatFormatting.GREEN));
            case NONE -> {}
        }
        tooltip.add(Component.literal("右键圆底烧瓶装配/替换，空手潜行右键或在界面中拆下")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
