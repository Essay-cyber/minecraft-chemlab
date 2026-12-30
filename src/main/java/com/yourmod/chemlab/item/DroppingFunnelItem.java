package com.yourmod.chemlab.item;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 恒压滴液漏斗（带侧支压力平衡管）：
 * - 右键圆底烧瓶装到顶口，或右键三颈烧瓶装配到左侧磨口
 * - 潜行 + 手持试剂瓶右键已装滴液漏斗的烧瓶，即可往漏斗储液腔加料
 * - 可在烧瓶界面调节缓慢滴加速率，平稳驾驭强放热/密闭反应
 */
public class DroppingFunnelItem extends Item {
    public DroppingFunnelItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean doesSneakBypassUse(ItemStack stack, LevelReader level, BlockPos pos, Player player) {
        return true;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("带压力平衡支管，适用于密闭/回流体系缓慢滴加").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("用法1: 右键圆底烧瓶（顶口）或三颈烧瓶（左口）装配").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("用法2: 潜行 + 试剂瓶右键烧瓶即可往漏斗储液腔加料").withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.literal("在烧瓶控制台可调 停/慢/中/快 四档滴速").withStyle(ChatFormatting.DARK_GRAY));
    }
}
