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
 * 105° 真空蒸馏接收管（牛角管 / 尾接管）：
 * - 右键安装在【蒸馏接收瓶】上，自动桥接相邻圆底/三颈烧瓶的直形冷凝管或蒸馏头
 * - 将蒸出并冷凝后的馏分直接导入接收瓶收集；侧面抽气支嘴还可接胶皮管做减压蒸馏
 */
public class ReceivingAdapterItem extends Item {
    public ReceivingAdapterItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("105° 标准磨口蒸馏尾接管（牛角管）").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("• 右键【蒸馏接收瓶】即可插装，自动对接相邻蒸馏烧瓶的冷凝出口").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("• 装配后，直形冷凝管/蒸馏头蒸出的馏分将自动滴入接收瓶收集").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("• 支持用胶皮管接在接收管抽气口上进行减压蒸馏").withStyle(ChatFormatting.DARK_GREEN));
    }
}
