package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.RotaryEvaporatorBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record RotaryEvaporatorControlPacket(BlockPos pos, Action action, double value) {
    public enum Action {
        TOGGLE_POWER,
        ADJUST_BATH_TEMP,
        CYCLE_RPM,
        COLLECT_CONCENTRATE,
        COLLECT_SOLVENT,
        CLEAR_ALL
    }

    public static void encode(RotaryEvaporatorControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeDouble(msg.value);
    }

    public static RotaryEvaporatorControlPacket decode(FriendlyByteBuf buf) {
        return new RotaryEvaporatorControlPacket(buf.readBlockPos(), buf.readEnum(Action.class), buf.readDouble());
    }

    public static void handle(RotaryEvaporatorControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64.0) return;
            if (!(player.level().getBlockEntity(msg.pos) instanceof RotaryEvaporatorBlockEntity be)) return;

            switch (msg.action) {
                case TOGGLE_POWER -> be.setPowerOn(!be.isPowerOn());
                case ADJUST_BATH_TEMP -> {
                    if (Double.isFinite(msg.value)) {
                        be.adjustBathTargetTempC(msg.value);
                    }
                }
                case CYCLE_RPM -> be.cycleRpm();
                case COLLECT_CONCENTRATE -> {
                    if (!be.hasEvapContent()) return;
                    if (!consumeEmptyBottleIfSurvival(player)) return;
                    Mixture conc = be.takeEvapMixture();
                    if (!conc.isEmpty()) {
                        ItemStack stack = ReagentBottleItem.createFromMixture(conc);
                        if (!player.getInventory().add(stack)) player.drop(stack, false);
                        player.displayClientMessage(Component.literal("[旋转蒸发仪] 已装瓶取出蒸发瓶浓缩产物").withStyle(ChatFormatting.GREEN), true);
                    }
                }
                case COLLECT_SOLVENT -> {
                    if (!be.hasReceivingContent()) return;
                    if (!consumeEmptyBottleIfSurvival(player)) return;
                    Mixture solv = be.takeReceivingMixture();
                    if (!solv.isEmpty()) {
                        ItemStack stack = ReagentBottleItem.createFromMixture(solv);
                        if (!player.getInventory().add(stack)) player.drop(stack, false);
                        player.displayClientMessage(Component.literal("[旋转蒸发仪] 已装瓶收集接收瓶回收溶剂").withStyle(ChatFormatting.GREEN), true);
                    }
                }
                case CLEAR_ALL -> {
                    be.clearAll();
                    player.displayClientMessage(Component.literal("[旋转蒸发仪] 已清空蒸发瓶与接收瓶").withStyle(ChatFormatting.GRAY), true);
                }
            }
        });
        ctx.setPacketHandled(true);
    }

    private static boolean consumeEmptyBottleIfSurvival(ServerPlayer player) {
        if (player.getAbilities().instabuild) return true;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() instanceof ReagentBottleItem && ReagentBottleItem.readMixture(stack).isEmpty()) {
                stack.shrink(1);
                return true;
            }
        }
        player.displayClientMessage(Component.literal("[旋转蒸发仪] 背包内需要一个空试剂瓶才能装瓶取出").withStyle(ChatFormatting.RED), true);
        return false;
    }
}
