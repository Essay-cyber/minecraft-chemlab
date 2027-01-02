package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 实验室玻璃试管 / 锥底离心管物品（0.1–10 mL 微量取样、小试显色、涡旋混匀、插放试管架）
 */
public class TestTubeItem extends Item {
    public static final String TAG_MIXTURE = "TubeMixture";
    public static final String TAG_MIXED = "VortexMixed";
    private final boolean centrifuge;

    public TestTubeItem(boolean centrifuge, Properties properties) {
        super(properties);
        this.centrifuge = centrifuge;
    }

    public boolean isCentrifuge() {
        return centrifuge;
    }

    public static Mixture getMixture(ItemStack stack) {
        Mixture mix = new Mixture();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(TAG_MIXTURE)) {
            mix.loadFromTag(tag.getCompound(TAG_MIXTURE));
        }
        return mix;
    }

    public static void setMixture(ItemStack stack, Mixture mix) {
        if (mix == null || mix.isEmpty()) {
            CompoundTag tag = stack.getTag();
            if (tag != null) {
                tag.remove(TAG_MIXTURE);
                tag.remove(TAG_MIXED);
            }
            return;
        }
        stack.getOrCreateTag().put(TAG_MIXTURE, mix.saveToTag());
    }

    public static boolean isMixed(ItemStack stack) {
        return stack.hasTag() && stack.getTag().getBoolean(TAG_MIXED);
    }

    public static void markMixed(ItemStack stack, boolean mixed) {
        stack.getOrCreateTag().putBoolean(TAG_MIXED, mixed);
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
                Mixture tubeMix = getMixture(stack);
                if (tubeMix.isEmpty()) {
                    // 从烧瓶/烧杯取 0.15 mol 微量样品
                    if (flask.getMixture().isEmpty()) {
                        player.displayClientMessage(Component.literal("目标容器为空，无法取样").withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.SUCCESS;
                    }
                    double nonGasMol = flask.getPhaseSnapshot().liquidMoles() + flask.getPhaseSnapshot().solidMoles();
                    if (nonGasMol <= Mixture.EPSILON_MOLES) {
                        player.displayClientMessage(Component.literal("容器内仅有气态组分，请用导气胶管连接空钢瓶收集气体").withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.SUCCESS;
                    }
                    double ratio = Math.min(1.0, 0.15 / Math.max(0.001, nonGasMol));
                    Mixture sample = flask.extractPourableNonGas(ratio);
                    ReagentBottleItem.stripStrictPureGases(sample);
                    if (sample.isEmpty()) {
                        player.displayClientMessage(Component.literal("仅含易逸散气体，无法用试管常压取样").withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.SUCCESS;
                    }
                    if (stack.getCount() == 1) {
                        setMixture(stack, sample);
                    } else {
                        stack.shrink(1);
                        ItemStack filled = new ItemStack(this);
                        setMixture(filled, sample);
                        if (!player.getInventory().add(filled)) player.drop(filled, false);
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.PLAYERS, 0.7f, 1.45f);
                    player.displayClientMessage(Component.literal("已用" + (centrifuge ? "离心管" : "试管")
                            + String.format("取样 %.2f mol", sample.getTotalMoles())).withStyle(ChatFormatting.AQUA), true);
                } else {
                    // 将试管内样品倒入烧瓶
                    flask.pourIn(tubeMix);
                    setMixture(stack, new Mixture());
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.PLAYERS, 0.7f, 1.35f);
                    player.displayClientMessage(Component.literal("已将样品倒入反应容器").withStyle(ChatFormatting.GREEN), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        Mixture mix = getMixture(stack);
        if (mix.isEmpty()) return Optional.empty();
        return Optional.of(MoleculeTooltipComponent.fromMixture(mix, 2));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        Mixture mix = getMixture(stack);
        if (mix.isEmpty()) {
            tooltip.add(Component.literal(centrifuge
                    ? "0.1–10 mL 带刻度锥底离心管：右键容器微量取样，支持涡旋振荡与试管架插放"
                    : "0.1–10 mL 硼硅玻璃试管：右键容器微量取样，可插放试管架或涡旋混匀").withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.literal(String.format("样品总量: %.2f mol%s",
                    mix.getTotalMoles(), isMixed(stack) ? "  [已涡旋混匀]" : "")).withStyle(ChatFormatting.AQUA));
            int shown = 0;
            for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
                if (shown++ >= 4) break;
                String rawName = ChemDatabase.getInstance().getCompound(e.getKey())
                        .map(CompoundInfo::nameZh).orElse(e.getKey());
                String name = RealisticSynthesisManager.displayName(level, e.getKey(), rawName);
                tooltip.add(Component.literal(String.format(" • %s: %.2f mol", name, e.getValue())).withStyle(ChatFormatting.WHITE));
            }
        }
    }
}
