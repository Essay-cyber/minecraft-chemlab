package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.VacuumFiltrationBlockEntity;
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

public record VacuumFiltrationControlPacket(BlockPos pos, Action action) {
    public enum Action {
        COLLECT_CAKE,
        COLLECT_FILTRATE,
        CLEAR_ALL
    }

    public static void encode(VacuumFiltrationControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
    }

    public static VacuumFiltrationControlPacket decode(FriendlyByteBuf buf) {
        return new VacuumFiltrationControlPacket(buf.readBlockPos(), buf.readEnum(Action.class));
    }

    public static void handle(VacuumFiltrationControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64.0) return;
            if (!(player.level().getBlockEntity(msg.pos) instanceof VacuumFiltrationBlockEntity be)) return;

            switch (msg.action) {
                case COLLECT_CAKE -> {
                    if (!be.hasFilterCake()) return;
                    if (!consumeEmptyBottleIfSurvival(player)) return;
                    Mixture cake = be.takeFilterCake();
                    if (!cake.isEmpty()) {
                        ItemStack stack = ReagentBottleItem.createFromMixture(cake);
                        if (!player.getInventory().add(stack)) player.drop(stack, false);
                        player.displayClientMessage(Component.literal("[抽滤装置] 已刮取固态滤饼装瓶").withStyle(ChatFormatting.GREEN), true);
                    }
                }
                case COLLECT_FILTRATE -> {
                    if (!be.hasFiltrate()) return;
                    if (!consumeEmptyBottleIfSurvival(player)) return;
                    Mixture fil = be.takeFiltrate();
                    if (!fil.isEmpty()) {
                        ItemStack stack = ReagentBottleItem.createFromMixture(fil);
                        if (!player.getInventory().add(stack)) player.drop(stack, false);
                        player.displayClientMessage(Component.literal("[抽滤装置] 已倒出下方母液装瓶").withStyle(ChatFormatting.GREEN), true);
                    }
                }
                case CLEAR_ALL -> {
                    be.clearAll();
                    player.displayClientMessage(Component.literal("[抽滤装置] 已清洗并清空漏斗与抽滤瓶").withStyle(ChatFormatting.GRAY), true);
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
        player.displayClientMessage(Component.literal("[抽滤装置] 背包内需要一个空试剂瓶才能装瓶取出").withStyle(ChatFormatting.RED), true);
        return false;
    }
}
