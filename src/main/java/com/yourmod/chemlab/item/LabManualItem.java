package com.yourmod.chemlab.item;

import com.yourmod.chemlab.client.screen.LabManualScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import javax.annotation.Nullable;
import java.util.List;

/**
 * ChemLab 有机化学实验室操作手册物品：
 * 右键打开交互式仪器说明书（支持 8 大分类浏览、实时关键词检索与滚轮阅读）。
 */
public class LabManualItem extends Item {
    public LabManualItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            level.playLocalSound(player.getX(), player.getY(), player.getZ(),
                    SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.75f, 1.05f, false);
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> LabManualScreen::open);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("收录全模组实验仪器、管路连接、波谱分析与安全操作指南").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("• 8 大分类检索：入门 / 容器 / 温控 / 玻璃 / 分离 / 气路 / 分析 / 设施").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("• 右键翻阅操作手册（支持实时关键词搜索与滚轮浏览）").withStyle(ChatFormatting.GREEN));
    }
}
