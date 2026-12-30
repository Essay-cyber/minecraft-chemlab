package com.yourmod.chemlab.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 标准 24/40 磨砂玻璃塞：
 * - 右键圆底烧瓶：物理密封瓶口（防挥发 / 密闭加压反应）
 * - 右键三颈烧瓶：密封空闲侧口或中口（防漏气）
 * - 右键分液漏斗：塞上/取下顶部玻璃塞（振荡前需塞紧）
 */
public class GlassStopperItem extends Item {
    public GlassStopperItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("标准磨砂高硼硅玻璃塞 (24/40)").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("用法: 右键圆底烧瓶、三颈烧瓶或分液漏斗密封磨口").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("可防止低沸点溶剂漏气或构建密闭反应体系").withStyle(ChatFormatting.GREEN));
    }
}
