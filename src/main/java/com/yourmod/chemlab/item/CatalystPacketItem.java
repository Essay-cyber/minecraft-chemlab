package com.yourmod.chemlab.item;

import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 催化剂包物品：右键圆底烧瓶投放催化剂（如 H+、Pd/C、AlCl3、FeBr3 等）
 */
public class CatalystPacketItem extends Item {
    public static final String TAG_CATALYST = "CatalystId";
    public static final String TAG_LABEL = "Label";

    public CatalystPacketItem(Properties properties) {
        super(properties);
    }

    public static ItemStack create(String catalystId, String label) {
        ItemStack stack = new ItemStack(ModItems.CATALYST_PACKET.get());
        CompoundTag tag = stack.getOrCreateTag();
        tag.putString(TAG_CATALYST, catalystId);
        tag.putString(TAG_LABEL, label);
        return stack;
    }

    @Nullable
    public static String getCatalystId(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(TAG_CATALYST) ? tag.getString(TAG_CATALYST) : null;
    }

    @Override
    public Component getName(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(TAG_LABEL)) {
            return Component.literal("催化剂: " + tag.getString(TAG_LABEL));
        }
        return Component.translatable(getDescriptionId(stack));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        String id = getCatalystId(stack);
        if (id != null) {
            tooltip.add(Component.literal("标识: " + id).withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.literal("右键圆底烧瓶投放催化剂").withStyle(ChatFormatting.DARK_GREEN));
        } else {
            tooltip.add(Component.literal("未配置催化剂标识").withStyle(ChatFormatting.GRAY));
        }
    }
}
