package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.model.StirBarShape;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 聚四氟乙烯（PTFE）磁力搅拌子独立物品，支持多种现实实验室构型
 */
public class StirBarItem extends Item {
    private final StirBarShape shape;

    public StirBarItem(StirBarShape shape, Properties properties) {
        super(properties);
        this.shape = shape;
    }

    public StirBarShape getShape() {
        return shape;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("材质: 耐腐蚀聚四氟乙烯 (PTFE)").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal(shape.getDescriptionZh()).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal(String.format("搅拌加速: %.2fx 反应速率 | 传热系数 %.0f%%",
                shape.getReactionRateMultiplier(), shape.getHeatTransferRate() * 100.0))
                .withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.literal("右键圆底烧瓶放入/替换，可在烧瓶界面中取出")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
