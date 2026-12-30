package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.entity.DryIceAcetoneBathBlockEntity;
import com.yourmod.chemlab.block.entity.IceBathBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntity;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * 干冰 (固态二氧化碳 CO2(s), 升华点 -78.5°C)：
 * 1. 右键「丙酮-干冰浴锅」：补充 50% 干冰冷媒并立即深冷至 -78°C
 * 2. 右键「冰水浴 / 低温冷却浴」：直接切换至 -78°C 干冰-丙酮浴模式
 * 3. 右键任意反应烧瓶/三颈瓶/玻璃容器：投入 1.0 mol 固态无水 CO2（瓶温瞬间骤降 15°C），
 *    可直接用于有机锂 (PhLi / RLi) 与格氏试剂 (RMgBr) 的经典干冰羧化制羧酸反应！
 */
public class DryIceItem extends Item {
    public DryIceItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean doesSneakBypassUse(ItemStack stack, LevelReader level, BlockPos pos, Player player) {
        return true;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        BlockEntity be = level.getBlockEntity(pos);

        // 1. 投入丙酮-干冰浴锅（让方块 use 统一处理也可，此处兜底确保直接右键即生效）
        if (be instanceof DryIceAcetoneBathBlockEntity bath) {
            if (!level.isClientSide) {
                bath.addDryIceCharge(50);
                if (!player.getAbilities().instabuild) ctx.getItemInHand().shrink(1);
                spawnColdFog(level, pos);
                player.displayClientMessage(Component.literal(String.format(
                        "[丙酮-干冰浴锅] 已投入干冰！当前 %s | 干冰余量 %d%%",
                        bath.getEffectiveLabel(), bath.getDryIcePercent()))
                        .withStyle(ChatFormatting.AQUA), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // 2. 投入普通冰水浴 -> 升级为 -78°C 干冰-丙酮浴
        if (be instanceof IceBathBlockEntity iceBath) {
            if (!level.isClientSide) {
                iceBath.setMode(IceBathBlockEntity.CryoMode.DRY_ICE_ACETONE);
                if (!player.getAbilities().instabuild) ctx.getItemInHand().shrink(1);
                spawnColdFog(level, pos);
                player.displayClientMessage(Component.literal(
                        "[低温冷却浴] 已投入干冰，切换为 干冰-丙酮浴 (-78°C)！")
                        .withStyle(ChatFormatting.AQUA), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // 3. 投入反应烧瓶 / 三颈烧瓶 / 烧杯等容器 -> 无水 CO2 羧化试剂 + 瞬间吸热降温
        if (be instanceof ReactionFlaskBlockEntity flask) {
            if (!level.isClientSide) {
                double newTempK = Math.max(195.15, flask.getMixture().getTemperatureK() - 15.0);
                flask.getMixture().setTemperatureK(newTempK);
                flask.addReagent("O=C=O", 1.0, 195.15);
                if (!player.getAbilities().instabuild) ctx.getItemInHand().shrink(1);
                spawnColdFog(level, pos);
                player.displayClientMessage(Component.literal(String.format(
                        "[干冰加料] 已投入 1.00 mol 无水 CO2(s)（升华吸热，瓶温 -> %.1f°C）",
                        newTempK - 273.15))
                        .withStyle(ChatFormatting.AQUA), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        return InteractionResult.PASS;
    }

    private static void spawnColdFog(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.45f, 1.75f);
        if (level instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.CLOUD,
                    pos.getX() + 0.5, pos.getY() + 0.55, pos.getZ() + 0.5,
                    10, 0.18, 0.08, 0.18, 0.02);
            sl.sendParticles(ParticleTypes.SNOWFLAKE,
                    pos.getX() + 0.5, pos.getY() + 0.62, pos.getZ() + 0.5,
                    6, 0.16, 0.10, 0.16, 0.015);
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("固态二氧化碳 CO2(s) | 升华点 -78.5°C").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("• 右键丙酮-干冰浴锅：补充干冰维持 -78°C 超低温").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("• 右键烧瓶：投入无水 CO2，用于有机锂/格氏试剂羧化制羧酸").withStyle(ChatFormatting.DARK_GREEN));
    }

    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        Mixture preview = new Mixture();
        preview.addSpecies("O=C=O", 1.0, 195.15);
        return Optional.of(MoleculeTooltipComponent.fromMixture(preview, 1));
    }
}
