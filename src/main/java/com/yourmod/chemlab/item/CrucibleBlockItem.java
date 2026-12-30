package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import javax.annotation.Nullable;
import java.util.List;

/** 陶瓷坩埚物品（支持携带样品与温度状态，便于坩埚钳在马弗炉与干燥器之间安全转移） */
public class CrucibleBlockItem extends BlockItem {
    public CrucibleBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    public static Mixture getMixture(ItemStack stack) {
        Mixture mix = new Mixture();
        CompoundTag tag = stack.getTagElement("BlockEntityTag");
        if (tag != null && tag.contains("Contents")) {
            mix.loadFromTag(tag.getCompound("Contents"));
        }
        return mix;
    }

    public static double getTempC(ItemStack stack) {
        CompoundTag tag = stack.getTagElement("BlockEntityTag");
        return (tag != null && tag.contains("TempC")) ? tag.getDouble("TempC") : 25.0;
    }

    public static boolean isCalcined(ItemStack stack) {
        CompoundTag tag = stack.getTagElement("BlockEntityTag");
        return tag != null && tag.getBoolean("Calcined");
    }

    public static ItemStack createWithData(Block block, Mixture mix, double tempC, boolean calcined) {
        ItemStack stack = new ItemStack(block);
        CompoundTag bet = stack.getOrCreateTagElement("BlockEntityTag");
        if (mix != null && !mix.isEmpty()) {
            bet.put("Contents", mix.saveToTag());
        }
        bet.putDouble("TempC", tempC);
        bet.putBoolean("Calcined", calcined);
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        Mixture mix = getMixture(stack);
        double t = getTempC(stack);
        tooltip.add(Component.literal(String.format("温度: %.0f°C%s", t, t >= 70 ? "  [灼热! 需用坩埚钳]" : ""))
                .withStyle(t >= 70 ? ChatFormatting.RED : ChatFormatting.GRAY));
        if (mix.isEmpty()) {
            tooltip.add(Component.literal("空陶瓷坩埚：耐 1200°C 高温，可放马弗炉煅烧后移入干燥器冷却").withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.literal(String.format("样品: %.2f mol%s", mix.getTotalMoles(),
                    isCalcined(stack) ? "  [已高温煅烧]" : "")).withStyle(ChatFormatting.AQUA));
        }
    }
}
