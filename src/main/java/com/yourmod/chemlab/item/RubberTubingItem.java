package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.entity.OilVacuumPumpBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumPumpBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumTrapBlockEntity;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModItems;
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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 实验室厚壁乳胶/硅胶胶皮管：
 * - 通真空：连接【循环水真空泵】 ↔ 【圆底/三颈烧瓶、布氏漏斗抽滤装置、旋转蒸发仪】
 * - 通冷凝水：连接【实验水槽 / 水源】 ↔ 【装配冷凝管的烧瓶、旋转蒸发仪】
 * - 正反点击顺序均可自动识别；潜行右键已连管仪器可拔管并回收胶皮管
 */
public class RubberTubingItem extends Item {
    private static final String TAG_LINK_POS = "LinkPos";
    private static final String TAG_LINK_DIM = "LinkDim";
    private static final String TAG_LINK_KIND = "LinkKind"; // VACUUM | COOLING | TARGET

    public RubberTubingItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown() && hasPendingStart(stack)) {
            if (!level.isClientSide) {
                clearPendingStart(stack);
                player.displayClientMessage(Component.literal("[胶皮管] 已取消当前连管起点").withStyle(ChatFormatting.GRAY), true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        // 支持直接右键原版静态水源方块（普通 useOn 会穿透流体）
        BlockHitResult fluidHit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY);
        if (fluidHit.getType() == HitResult.Type.BLOCK) {
            BlockPos waterPos = fluidHit.getBlockPos();
            if (ITubingTarget.isCoolingWaterSource(level, waterPos)) {
                InteractionResult res = handleInteract(level, player, stack, waterPos);
                if (res.consumesAction()) {
                    return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
                }
            }
        }
        return super.use(level, player, hand);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        ItemStack stack = ctx.getItemInHand();
        if (player == null) return InteractionResult.PASS;
        return handleInteract(level, player, stack, pos);
    }

    private InteractionResult handleInteract(Level level, Player player, ItemStack stack, BlockPos pos) {

        BlockEntity be = level.getBlockEntity(pos);
        boolean isVacSource = ITubingTarget.isVacuumSource(level, pos);
        boolean isWaterSource = ITubingTarget.isCoolingWaterSource(level, pos);
        boolean isTarget = be instanceof ITubingTarget;

        if (!isVacSource && !isWaterSource && !isTarget) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }

        // 潜行右键目标仪器：断开该仪器上的全部胶皮管并退还物品
        if (player.isShiftKeyDown() && isTarget) {
            ITubingTarget target = (ITubingTarget) be;
            int removed = target.disconnectAllTubing();
            clearPendingStart(stack);
            if (removed > 0) {
                if (!player.getAbilities().instabuild) {
                    ItemStack refund = new ItemStack(ModItems.RUBBER_TUBING.get(), removed);
                    if (!player.getInventory().add(refund)) {
                        player.drop(refund, false);
                    }
                }
                level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.7f, 1.2f);
                player.displayClientMessage(
                        Component.literal("[胶皮管] 已断开该仪器的 " + removed + " 根胶皮管并回收").withStyle(ChatFormatting.YELLOW),
                        true
                );
            } else {
                player.displayClientMessage(
                        Component.literal("[胶皮管] 该仪器当前未连接任何胶皮管").withStyle(ChatFormatting.GRAY),
                        true
                );
            }
            return InteractionResult.CONSUME;
        }

        String dimId = level.dimension().location().toString();
        if (!hasPendingStart(stack)) {
            if (be instanceof VacuumTrapBlockEntity) {
                setPendingStart(stack, pos, dimId, "TRAP");
                player.displayClientMessage(
                        Component.literal("[胶皮管] 已选定【深冷冷阱】，请右键循环水真空泵/旋片油泵（上游）或猪头接收器/烧瓶/旋蒸/Schlenk线（下游）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                playAttachSound(level, pos, 1.15f);
                return InteractionResult.CONSUME;
            }
            if (isVacSource) {
                setPendingStart(stack, pos, dimId, "VACUUM");
                String msg = (be instanceof OilVacuumPumpBlockEntity)
                        ? "[胶皮管] 已套上旋片油泵【高真空口】，请右键深冷冷阱/Schlenk双排管/烧瓶/旋蒸（≤8格）"
                        : "[胶皮管] 已套上循环水泵【真空口】（再右键本泵可切【循环水口】），请右键目标仪器（≤8格）";
                player.displayClientMessage(
                        Component.literal(msg)
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                playAttachSound(level, pos, 1.1f);
                return InteractionResult.CONSUME;
            }
            if (isWaterSource) {
                setPendingStart(stack, pos, dimId, "COOLING");
                player.displayClientMessage(
                        Component.literal("[胶皮管] 已接上冷凝水源，请右键烧瓶冷凝管或旋转蒸发仪（≤8格）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                playAttachSound(level, pos, 1.2f);
                return InteractionResult.CONSUME;
            }
            if (isTarget) {
                setPendingStart(stack, pos, dimId, "TARGET");
                player.displayClientMessage(
                        Component.literal("[胶皮管] 已选定仪器接口，请再右键循环水真空泵（真空/循环水）或实验水槽/水源（冷凝水）")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                playAttachSound(level, pos, 1.0f);
                return InteractionResult.CONSUME;
            }
            return InteractionResult.PASS;
        }

        // 已有起点：尝试配对连接
        CompoundTag tag = stack.getTag();
        BlockPos startPos = BlockPos.of(tag.getLong(TAG_LINK_POS));
        String startDim = tag.getString(TAG_LINK_DIM);
        String startKind = tag.getString(TAG_LINK_KIND);

        if (!dimId.equals(startDim)) {
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal("[胶皮管] 起点与终点不在同一维度，已重置").withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }
        if (startPos.equals(pos)) {
            // 仅循环水式多用真空泵自带循环冷却水口；旋片油泵二次点击直接取消选点
            if (be instanceof VacuumPumpBlockEntity && "VACUUM".equals(startKind)) {
                setPendingStart(stack, pos, dimId, "COOLING");
                player.displayClientMessage(
                        Component.literal("[胶皮管] 已切换至循环水泵【循环冷却水口】（再点取消），请右键烧瓶冷凝管或旋转蒸发仪")
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                playAttachSound(level, pos, 1.3f);
                return InteractionResult.CONSUME;
            }
            clearPendingStart(stack);
            player.displayClientMessage(Component.literal("[胶皮管] 已取消当前连管起点").withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }
        if (!ITubingTarget.isWithinRange(startPos, pos)) {
            clearPendingStart(stack);
            player.displayClientMessage(
                    Component.literal("[胶皮管] 两台仪器距离超过 8 格，胶皮管长度不足！").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResult.CONSUME;
        }

        // 冷阱串联特殊分支：循环水泵/旋片油泵 <-> 冷阱，或 冷阱 <-> 下游减压仪器
        if ("TRAP".equals(startKind)) {
            if ((be instanceof VacuumPumpBlockEntity || be instanceof OilVacuumPumpBlockEntity)
                    && level.getBlockEntity(startPos) instanceof VacuumTrapBlockEntity trap) {
                return connectVacuum(level, player, stack, pos, startPos, trap);
            }
            if (isTarget && !(be instanceof VacuumTrapBlockEntity)) {
                return connectVacuum(level, player, stack, startPos, pos, (ITubingTarget) be);
            }
        }
        if ("VACUUM".equals(startKind) && be instanceof VacuumTrapBlockEntity trap) {
            return connectVacuum(level, player, stack, startPos, pos, trap);
        }
        if ("TARGET".equals(startKind) && be instanceof VacuumTrapBlockEntity
                && level.getBlockEntity(startPos) instanceof ITubingTarget startTarget
                && !(startTarget instanceof VacuumTrapBlockEntity)) {
            return connectVacuum(level, player, stack, pos, startPos, startTarget);
        }

        // 情况 A：起点是真空泵（若为循环水真空泵且已接真空，第二根自动补接循环冷却水）
        if ("VACUUM".equals(startKind) && isTarget) {
            ITubingTarget target = (ITubingTarget) be;
            if (ITubingTarget.isCoolingWaterSource(level, startPos)
                    && startPos.equals(target.getVacuumPumpPos()) && target.acceptsCoolingWaterTubing()
                    && !startPos.equals(target.getCoolingWaterPos())) {
                return connectCooling(level, player, stack, startPos, pos, target);
            }
            return connectVacuum(level, player, stack, startPos, pos, target);
        }
        // 情况 B：起点是目标仪器，终点是真空泵（循环水真空泵已接真空时自动补接循环冷却水）
        if ("TARGET".equals(startKind) && isVacSource
                && level.getBlockEntity(startPos) instanceof ITubingTarget startTarget) {
            if (ITubingTarget.isCoolingWaterSource(level, pos)
                    && pos.equals(startTarget.getVacuumPumpPos()) && startTarget.acceptsCoolingWaterTubing()
                    && !pos.equals(startTarget.getCoolingWaterPos())) {
                return connectCooling(level, player, stack, pos, startPos, startTarget);
            }
            return connectVacuum(level, player, stack, pos, startPos, startTarget);
        }
        // 情况 C：起点是冷凝水源（含循环水泵的循环水口），终点是目标仪器
        if ("COOLING".equals(startKind) && isTarget) {
            return connectCooling(level, player, stack, startPos, pos, (ITubingTarget) be);
        }
        // 情况 D：起点是目标仪器，终点是冷凝水源
        if ("TARGET".equals(startKind) && isWaterSource
                && level.getBlockEntity(startPos) instanceof ITubingTarget startTarget) {
            return connectCooling(level, player, stack, pos, startPos, startTarget);
        }

        clearPendingStart(stack);
        player.displayClientMessage(
                Component.literal("[胶皮管] 接口不匹配：需将【真空泵/水槽】与【烧瓶/抽滤/旋蒸】配对连接").withStyle(ChatFormatting.YELLOW),
                true
        );
        return InteractionResult.CONSUME;
    }

    private InteractionResult connectVacuum(Level level, Player player, ItemStack stack,
                                            BlockPos pumpPos, BlockPos targetPos, ITubingTarget target) {
        clearPendingStart(stack);
        if (!target.acceptsVacuumTubing()) {
            player.displayClientMessage(Component.literal("[胶皮管] 该仪器不支持连接真空管路").withStyle(ChatFormatting.YELLOW), true);
            return InteractionResult.CONSUME;
        }
        if (!ITubingTarget.isVacuumSource(level, pumpPos)) {
            player.displayClientMessage(Component.literal("[胶皮管] 起点真空源已不存在").withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }
        if (target instanceof VacuumTrapBlockEntity && level.getBlockEntity(pumpPos) instanceof VacuumTrapBlockEntity) {
            player.displayClientMessage(Component.literal("[胶皮管] 无需将两个冷阱相互串联").withStyle(ChatFormatting.YELLOW), true);
            return InteractionResult.CONSUME;
        }
        BlockPos oldPump = target.getVacuumPumpPos();
        if (pumpPos.equals(oldPump)) {
            player.displayClientMessage(Component.literal("[胶皮管] 该仪器已连接到此真空源").withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }
        if (oldPump != null) {
            ITubingTarget.unlinkFromVacuumSource(level, oldPump, targetPos);
        }
        target.setVacuumPumpPos(pumpPos);
        ITubingTarget.linkToVacuumSource(level, pumpPos, targetPos);
        double outPa = ITubingTarget.getVacuumSourcePressurePa(level, pumpPos);
        target.onVacuumPumpUpdated(outPa);

        if (oldPump == null && !player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        playAttachSound(level, targetPos, 1.35f);
        boolean running = ITubingTarget.isVacuumSourceRunning(level, pumpPos);
        boolean viaTrap = level.getBlockEntity(pumpPos) instanceof VacuumTrapBlockEntity;
        String stateTip = running
                ? String.format(viaTrap ? "（经冷阱增效: %.1f kPa）" : "（真空泵运行中: %.1f kPa）", outPa / 1000.0)
                : (viaTrap ? "（请确保冷阱上游真空泵已连接并开机）" : "（开启真空泵电源即可抽真空）");
        player.displayClientMessage(
                Component.literal("[胶皮管] 真空管路连接成功 " + stateTip).withStyle(ChatFormatting.GREEN),
                true
        );
        return InteractionResult.CONSUME;
    }

    private InteractionResult connectCooling(Level level, Player player, ItemStack stack,
                                             BlockPos waterPos, BlockPos targetPos, ITubingTarget target) {
        clearPendingStart(stack);
        if (!target.acceptsCoolingWaterTubing()) {
            player.displayClientMessage(Component.literal("[胶皮管] 该仪器不需要通冷凝水").withStyle(ChatFormatting.YELLOW), true);
            return InteractionResult.CONSUME;
        }
        if (!ITubingTarget.isCoolingWaterSource(level, waterPos)) {
            player.displayClientMessage(Component.literal("[胶皮管] 起点水源已失效").withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }
        BlockPos oldWater = target.getCoolingWaterPos();
        if (waterPos.equals(oldWater)) {
            player.displayClientMessage(Component.literal("[胶皮管] 该仪器已连接到此冷凝水源").withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.CONSUME;
        }
        if (oldWater != null && level.getBlockEntity(oldWater) instanceof VacuumPumpBlockEntity oldPump) {
            oldPump.unlinkCoolingTarget(targetPos);
        }
        target.setCoolingWaterPos(waterPos);
        boolean isPumpCooling = false;
        boolean pumpRunning = false;
        if (level.getBlockEntity(waterPos) instanceof VacuumPumpBlockEntity pump) {
            pump.linkCoolingTarget(targetPos);
            isPumpCooling = true;
            pumpRunning = pump.isPowerOn();
            target.onCoolingWaterUpdated(pumpRunning);
        }
        if (oldWater == null && !player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        playAttachSound(level, targetPos, 1.45f);
        String msg = isPumpCooling
                ? (pumpRunning
                    ? "[胶皮管] 循环冷却水管路连接成功！（循环水真空泵运行中，冷却水已通流）"
                    : "[胶皮管] 循环冷却水管路连接成功！（开启循环水真空泵电源即可通流）")
                : "[胶皮管] 冷凝水循环管路连接成功！（冷却水已通流）";
        player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.AQUA), true);
        return InteractionResult.CONSUME;
    }

    private static void playAttachSound(Level level, BlockPos pos, float pitch) {
        level.playSound(null, pos, SoundEvents.SLIME_BLOCK_PLACE, SoundSource.BLOCKS, 0.45f, pitch);
    }

    private static boolean hasPendingStart(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(TAG_LINK_POS);
    }

    private static void setPendingStart(ItemStack stack, BlockPos pos, String dimId, String kind) {
        CompoundTag tag = stack.getOrCreateTag();
        tag.putLong(TAG_LINK_POS, pos.asLong());
        tag.putString(TAG_LINK_DIM, dimId);
        tag.putString(TAG_LINK_KIND, kind);
    }

    private static void clearPendingStart(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag != null) {
            tag.remove(TAG_LINK_POS);
            tag.remove(TAG_LINK_DIM);
            tag.remove(TAG_LINK_KIND);
            if (tag.isEmpty()) {
                stack.setTag(null);
            }
        }
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return hasPendingStart(stack) || super.isFoil(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("耐真空厚壁橡胶管 / 循环冷却水管（最大长度 8 格）").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("• 抽真空: 依次右键【循环水真空泵】与【烧瓶/抽滤装置/旋转蒸发仪】").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("• 通冷凝水: 连接【实验水槽/水源】或【循环水真空泵】↔【烧瓶冷凝管/旋蒸】").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("  (对循环水真空泵连点两次可切【循环水口】，或连第二根管自动补接)").withStyle(ChatFormatting.DARK_AQUA));
        tooltip.add(Component.literal("• 潜行右键已连管仪器可拔除并回收胶皮管").withStyle(ChatFormatting.DARK_GREEN));
        if (hasPendingStart(stack)) {
            CompoundTag tag = stack.getTag();
            BlockPos p = BlockPos.of(tag.getLong(TAG_LINK_POS));
            String k = switch (tag.getString(TAG_LINK_KIND)) {
                case "VACUUM" -> "真空源";
                case "COOLING" -> "冷凝水源";
                default -> "仪器接口";
            };
            tooltip.add(Component.literal(String.format("当前待连接起点 [%s]: (%d, %d, %d)", k, p.getX(), p.getY(), p.getZ()))
                    .withStyle(ChatFormatting.GOLD));
        }
    }
}
