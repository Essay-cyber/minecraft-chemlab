package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * 硅胶 GF254 TLC 薄层色谱板物品：
 * 1. 右键烧瓶/烧杯/锥形瓶毛细管点样（自动记录各组分，不消耗大量原料）
 * 2. 放入 TLC 展开缸展开（计算真实 Rf 值）
 * 3. 在紫外分析灯 (254/365 nm) 下查看荧光显色斑点图谱
 */
public class TlcPlateItem extends Item {
    public static final String TAG_SAMPLE = "TlcSample";
    public static final String TAG_DEVELOPED = "TlcDeveloped";
    public static final String TAG_ELUENT = "TlcEluent";

    public TlcPlateItem(Properties properties) {
        super(properties);
    }

    public static Mixture getSample(ItemStack stack) {
        Mixture m = new Mixture();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(TAG_SAMPLE)) {
            m.loadFromTag(tag.getCompound(TAG_SAMPLE));
        }
        return m;
    }

    public static void setSample(ItemStack stack, Mixture mix, boolean developed, int eluentLevel) {
        CompoundTag tag = stack.getOrCreateTag();
        tag.put(TAG_SAMPLE, mix.saveToTag());
        tag.putBoolean(TAG_DEVELOPED, developed);
        tag.putInt(TAG_ELUENT, eluentLevel);
    }

    public static boolean isDeveloped(ItemStack stack) {
        return stack.hasTag() && stack.getTag().getBoolean(TAG_DEVELOPED);
    }

    public static int getEluentLevel(ItemStack stack) {
        return stack.hasTag() ? stack.getTag().getInt(TAG_ELUENT) : 2;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        ItemStack stack = ctx.getItemInHand();

        if (level.getBlockEntity(pos) instanceof ReactionFlaskBlockEntity flask) {
            if (!level.isClientSide) {
                if (flask.getMixture().isEmpty()) {
                    player.displayClientMessage(Component.literal("[TLC 板] 目标容器为空，无法毛细管点样").withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.SUCCESS;
                }
                Mixture snapshot = flask.getMixture().copy();
                if (stack.getCount() == 1) {
                    setSample(stack, snapshot, false, 2);
                } else {
                    stack.shrink(1);
                    ItemStack spotted = new ItemStack(this);
                    setSample(spotted, snapshot, false, 2);
                    if (!player.getInventory().add(spotted)) player.drop(spotted, false);
                }
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.PLAYERS, 0.5f, 1.7f);
                player.displayClientMessage(Component.literal(String.format(
                        "[TLC 板] 毛细管点样完成 (%d 个组分)，请放入 TLC 展开缸进行爬板展开！",
                        snapshot.getPresentSpecies().size())).withStyle(ChatFormatting.AQUA), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        Mixture mix = getSample(stack);
        if (mix.isEmpty()) {
            tooltip.add(Component.literal("空白 GF254 硅胶薄层板：右键反应容器点样 -> 放入展开缸 -> 紫外灯显色").withStyle(ChatFormatting.GRAY));
            return;
        }
        boolean dev = isDeveloped(stack);
        int el = getEluentLevel(stack);
        tooltip.add(Component.literal(dev ? "状态: 已展开 (右键紫外分析灯查看高清荧光斑点图谱)" : "状态: 已点样待展开 (请放入 TLC 展开缸)")
                .withStyle(dev ? ChatFormatting.GREEN : ChatFormatting.GOLD));
        if (dev) {
            int shown = 0;
            for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
                if (shown++ >= 5) break;
                double rf = ChemAnalyticsHelper.computeTlcRf(e.getKey(), el);
                String rawName = ChemDatabase.getInstance().getCompound(e.getKey())
                        .map(CompoundInfo::nameZh).orElse(e.getKey());
                String name = RealisticSynthesisManager.displayName(level, e.getKey(), rawName);
                tooltip.add(Component.literal(String.format(" • %s: Rf = %.2f", name, rf)).withStyle(ChatFormatting.AQUA));
            }
        }
    }
}
