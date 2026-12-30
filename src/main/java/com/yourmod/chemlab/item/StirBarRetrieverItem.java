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
 * PTFE 磁力搅拌子回收棒（取子棒）：
 * 手持右键圆底反应烧瓶，隔着液面直接磁吸取出瓶底的磁力搅拌子，无需倒出试剂或打开界面
 */
public class StirBarRetrieverItem extends Item {
    public StirBarRetrieverItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("前端内置强磁芯，外覆耐腐蚀 PTFE 套管").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("右键圆底反应烧瓶：直接吸出瓶底磁力搅拌子").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("无需倒液或打开烧瓶面板，可重复使用").withStyle(ChatFormatting.DARK_GRAY));
    }
}
