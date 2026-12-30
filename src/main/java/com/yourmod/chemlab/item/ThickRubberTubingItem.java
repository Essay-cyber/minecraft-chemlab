package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.GasCylinderBlock;
import com.yourmod.chemlab.block.GloveboxPartBlock;
import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import com.yourmod.chemlab.block.entity.SchlenkLineBlockEntity;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 实验室厚壁高压导气橡胶管（专用导气管路）：
 * - 右键高压气体钢瓶（上下格均可）选定气源起点
 * - 再右键圆底烧瓶、三颈烧瓶或无水无氧手套箱任意部位即刻连通导气管路（最大距离 10 格）
 * - 潜行右键已连接导气管的仪器或钢瓶可快速拔管并返还物品
 */
public class ThickRubberTubingItem extends Item {
    private static final String TAG_START_POS = "GasStartPos";

    public ThickRubberTubingItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown() && hasPendingStart(stack)) {
            if (!level.isClientSide) {
                clearPendingStart(stack);
                player.displayClientMessage(Component.literal("[厚壁导气管] 已取消当前连管起点").withStyle(ChatFormatting.GRAY), true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        return super.use(level, player, hand);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        return handleInteract(level, ctx.getClickedPos(), player, ctx.getItemInHand());
    }

    private InteractionResult handleInteract(Level level, BlockPos clickedPos, Player player, ItemStack stack) {
        BlockState state = level.getBlockState(clickedPos);

        // 解析点击的钢瓶底部主控格或手套箱主控格
        BlockPos resolvedPos = clickedPos;
        if (state.getBlock() instanceof GasCylinderBlock) {
            resolvedPos = GasCylinderBlock.getBasePos(state, clickedPos);
        } else if (state.getBlock() instanceof GloveboxPartBlock) {
            GloveboxBlockEntity gb = GloveboxPartBlock.findMaster(level, clickedPos);
            if (gb != null) resolvedPos = gb.getBlockPos();
        }

        BlockEntity be = level.getBlockEntity(resolvedPos);
        boolean isCylinder = be instanceof GasCylinderBlockEntity;
        boolean isGasTarget = be instanceof ITubingTarget t && t.acceptsGasTubing();

        // 潜行右键：快速断开当前仪器的导气管（多路进气仪器逐根拔除最近连接的一路并返还）
        if (player.isShiftKeyDown()) {
            if (isGasTarget) {
                ITubingTarget target = (ITubingTarget) be;
                java.util.List<BlockPos> linked = target.getGasCylinderPositions();
                if (!linked.isEmpty()) {
                    BlockPos oldCyl = linked.get(linked.size() - 1);
                    if (level.getBlockEntity(oldCyl) instanceof GasCylinderBlockEntity cyl) {
                        cyl.unlinkTarget(resolvedPos);
                    }
                    target.removeGasCylinderPos(oldCyl);
                    clearPendingStart(stack);
                    if (!player.getAbilities().instabuild) {
                        ItemStack ret = new ItemStack(this, 1);
                        if (!player.getInventory().add(ret)) player.drop(ret, false);
                    }
                    level.playSound(null, resolvedPos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.7f, 0.9f);
                    int remain = target.getGasCylinderPositions().size();
                    String remMsg = remain > 0 ? ("（剩余 " + remain + " 路进气，继续潜行右键可再拔除）") : "";
                    player.displayClientMessage(Component.literal("[厚壁导气管] 已拔除 1 根导气管并收回" + remMsg)
                            .withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.CONSUME;
                }
            }
            if (isCylinder) {
                GasCylinderBlockEntity cyl = (GasCylinderBlockEntity) be;
                int removed = cyl.disconnectAllTargets();
                if (removed > 0) {
                    clearPendingStart(stack);
                    if (!player.getAbilities().instabuild) {
                        ItemStack ret = new ItemStack(this, removed);
                        if (!player.getInventory().add(ret)) player.drop(ret, false);
                    }
                    level.playSound(null, resolvedPos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.7f, 0.9f);
                    player.displayClientMessage(Component.literal("[厚壁导气管] 已断开钢瓶上 " + removed + " 根导气管").withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.CONSUME;
                }
            }
            if (hasPendingStart(stack)) {
                clearPendingStart(stack);
                player.displayClientMessage(Component.literal("[厚壁导气管] 已取消当前连管起点").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            return InteractionResult.PASS;
        }

        // 第一步：尚未选择起点
        if (!hasPendingStart(stack)) {
            if (isCylinder) {
                GasCylinderBlockEntity cyl = (GasCylinderBlockEntity) be;
                setPendingStart(stack, resolvedPos);
                playAttachSound(level, resolvedPos);
                String gasName = cyl.hasGas() ? GasChemistryHelper.getGasDisplayName(cyl.getGasSmiles()) : "空钢瓶";
                player.displayClientMessage(Component.literal(
                        "[厚壁导气管] 已接上气源 [" + gasName + "]，请右键圆底/三颈烧瓶或无水无氧手套箱完成导气连接"
                ).withStyle(ChatFormatting.GOLD), true);
                return InteractionResult.CONSUME;
            }
            if (isGasTarget) {
                setPendingStart(stack, resolvedPos);
                playAttachSound(level, resolvedPos);
                player.displayClientMessage(Component.literal(
                        "[厚壁导气管] 已接上仪器进气口，请再右键「高压气体钢瓶」完成导气连接"
                ).withStyle(ChatFormatting.GOLD), true);
                return InteractionResult.CONSUME;
            }
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 请右键「高压气体钢瓶」与「烧瓶 / 手套箱」建立高压导气管路"
            ).withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }

        // 第二步：已有起点，尝试配对连接
        BlockPos startPos = BlockPos.of(stack.getOrCreateTag().getLong(TAG_START_POS));
        if (startPos.equals(resolvedPos)) {
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal("[厚壁导气管] 已取消当前连管起点").withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }
        if (!ITubingTarget.isWithinGasRange(startPos, resolvedPos)) {
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 距离超过 " + ITubingTarget.MAX_GAS_TUBING_RANGE + " 格，请将气体钢瓶移近后重试！"
            ).withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }

        BlockEntity startBe = level.getBlockEntity(startPos);
        GasCylinderBlockEntity cyl = null;
        BlockPos cylPos = null;
        ITubingTarget target = null;
        BlockPos targetPos = null;

        if (startBe instanceof GasCylinderBlockEntity c && isGasTarget) {
            cyl = c;
            cylPos = startPos;
            target = (ITubingTarget) be;
            targetPos = resolvedPos;
        } else if (isCylinder && startBe instanceof ITubingTarget t && t.acceptsGasTubing()) {
            cyl = (GasCylinderBlockEntity) be;
            cylPos = resolvedPos;
            target = t;
            targetPos = startPos;
        }

        if (cyl == null || target == null) {
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 导气管两端必须分别连接「高压气体钢瓶」与「圆底/三颈烧瓶或无水无氧手套箱」"
            ).withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }

        java.util.List<BlockPos> existingCyls = target.getGasCylinderPositions();
        if (existingCyls.contains(cylPos)) {
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal("[厚壁导气管] 该钢瓶与该仪器已连通，无需重复接管").withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }

        int maxCyls = target.getMaxGasCylinders();
        boolean replacing = false;
        if (existingCyls.size() >= maxCyls) {
            if (maxCyls == 1) {
                // 单气口设备（如手套箱 / Schlenk 双排管）：便捷替换为新钢瓶
                replacing = true;
                BlockPos prevCyl = existingCyls.get(0);
                if (prevCyl != null && level.getBlockEntity(prevCyl) instanceof GasCylinderBlockEntity oldCyl) {
                    oldCyl.unlinkTarget(targetPos);
                }
                target.removeGasCylinderPos(prevCyl);
            } else {
                clearPendingStart(stack);
                player.displayClientMessage(Component.literal(
                        "[厚壁导气管] 该仪器多路进气口已满（最多同时连 " + maxCyls + " 个钢瓶，潜行右键可拔除多余管路）！"
                ).withStyle(ChatFormatting.RED), true);
                return InteractionResult.CONSUME;
            }
        }

        if (!cyl.linkTarget(targetPos)) {
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 该钢瓶分气口已满（最多同时接 " + GasCylinderBlockEntity.MAX_LINKED_TARGETS + " 路）！"
            ).withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }

        boolean autoCollect = false;
        if (!cyl.hasGas() && target instanceof com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity) {
            cyl.setCollectMode(true);
            cyl.setValveOpen(true);
            autoCollect = true;
        }
        target.addGasCylinderPos(cylPos);
        target.onGasSupplyUpdated(cyl.isActivelySupplying() ? cyl.getGasSmiles() : null, cyl.isActivelySupplying());
        clearPendingStart(stack);
        if (!replacing && !player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        playAttachSound(level, targetPos);

        String gasName = cyl.hasGas() ? GasChemistryHelper.getGasDisplayName(cyl.getGasSmiles()) : "空钢瓶";
        String targetLabel = (target instanceof GloveboxBlockEntity) ? "无水无氧手套箱"
                : (target instanceof SchlenkLineBlockEntity ? "Schlenk 双排管"
                : (target instanceof com.yourmod.chemlab.block.entity.AutoclaveBlockEntity ? "316L 高压反应釜" : "反应烧瓶"));
        String slotInfo = maxCyls > 1
                ? String.format("（已连 %d/%d 路钢瓶）", target.getGasCylinderPositions().size(), maxCyls)
                : "";
        if (autoCollect) {
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 已将空钢瓶自动设为「收气充装」模式 ← " + targetLabel + slotInfo + "（进气阀已开启，将自动收集生成的气体）"
            ).withStyle(ChatFormatting.AQUA), true);
        } else if (cyl.isCollectMode()) {
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 已连通收气钢瓶 [" + gasName + "] ← " + targetLabel + slotInfo
                            + (cyl.isActivelyCollecting() ? "，正在收集同种气态产物！" : "（记得开启进气阀开始收气）")
            ).withStyle(ChatFormatting.AQUA), true);
        } else {
            String extra = cyl.isActivelySupplying()
                    ? "，主阀已开启并开始供气！"
                    : "（记得开启钢瓶主阀开始导气）";
            player.displayClientMessage(Component.literal(
                    "[厚壁导气管] 已连通 [" + gasName + "] → " + targetLabel + slotInfo + extra
            ).withStyle(ChatFormatting.GREEN), true);
        }
        return InteractionResult.CONSUME;
    }

    private static void playAttachSound(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.SLIME_BLOCK_PLACE, SoundSource.BLOCKS, 0.65f, 0.85f);
    }

    public static boolean hasPendingStart(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(TAG_START_POS);
    }

    private static void setPendingStart(ItemStack stack, BlockPos pos) {
        stack.getOrCreateTag().putLong(TAG_START_POS, pos.asLong());
    }

    private static void clearPendingStart(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag != null) {
            tag.remove(TAG_START_POS);
            if (tag.isEmpty()) stack.setTag(null);
        }
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return hasPendingStart(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("高压加厚耐腐导气橡胶管（专用气体输送管路）").withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.literal("• 连接：高压气体钢瓶 ↔ 圆底/三颈烧瓶、Schlenk 双排管 或 无水无氧手套箱").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("• 惰性气(Ar/N2)可建无水无氧保护，反应气(H2/Cl2/CO2等)可鼓泡通入").withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.literal("• 空钢瓶接入反应釜/烧瓶时自动进入「收气充装」模式，收集生成的气体").withStyle(ChatFormatting.LIGHT_PURPLE));
        tooltip.add(Component.literal("• 潜行右键已连仪器可快速拔管并收回（最大距离 10 格）").withStyle(ChatFormatting.GRAY));
        if (hasPendingStart(stack)) {
            BlockPos p = BlockPos.of(stack.getOrCreateTag().getLong(TAG_START_POS));
            tooltip.add(Component.literal(String.format("已选起点: (%d, %d, %d) — 请点击另一端仪器",
                    p.getX(), p.getY(), p.getZ())).withStyle(ChatFormatting.YELLOW));
        }
    }
}
