package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 -> 服务端：三口猪头真空分馏接收器控制台操作包（切瓶 / 装瓶收取 / 清空）
 */
public record PigReceiverControlPacket(BlockPos pos, Action action, int slotIndex) {
    public enum Action {
        SELECT_SLOT,
        BOTTLE_SLOT,
        CLEAR_SLOT
    }

    public static void encode(PigReceiverControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeInt(msg.slotIndex);
    }

    public static PigReceiverControlPacket decode(FriendlyByteBuf buf) {
        return new PigReceiverControlPacket(buf.readBlockPos(), buf.readEnum(Action.class), buf.readInt());
    }

    public static void handle(PigReceiverControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ServerLevel level = player.serverLevel();
            if (!level.isLoaded(msg.pos) || player.distanceToSqr(msg.pos.getCenter()) > 64.0) return;
            if (!(level.getBlockEntity(msg.pos) instanceof PigReceiverBlockEntity be)) return;

            int slot = Math.max(0, Math.min(PigReceiverBlockEntity.SLOT_COUNT - 1, msg.slotIndex));
            switch (msg.action) {
                case SELECT_SLOT -> be.setActiveSlot(slot);
                case CLEAR_SLOT -> be.clearSlot(slot);
                case BOTTLE_SLOT -> {
                    if (be.getSlotMixture(slot).isEmpty()) return;
                    if (!player.getAbilities().instabuild && !consumeEmptyBottle(player)) {
                        player.displayClientMessage(Component.literal("[猪头接收器] 背包缺少空化学试剂瓶！").withStyle(ChatFormatting.YELLOW), true);
                        return;
                    }
                    Mixture ext = be.extractSlot(slot);
                    ItemStack bottle = ReagentBottleItem.createFromMixture(ext);
                    if (!player.getInventory().add(bottle)) {
                        player.drop(bottle, false);
                    }
                }
            }
        });
        ctx.setPacketHandled(true);
    }

    private static boolean consumeEmptyBottle(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (st.getItem() instanceof ReagentBottleItem && ReagentBottleItem.readMixture(st).isEmpty()) {
                st.shrink(1);
                return true;
            }
        }
        return false;
    }
}
