package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.SeparatoryFunnelBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 分液漏斗 UI 控制包（振荡分层、放液、倒液、拔玻璃塞）
 */
public record SeparatoryFunnelControlPacket(BlockPos pos, Action action) {
    public enum Action {
        SHAKE_AND_SEPARATE,
        DRAIN_LOWER_PHASE,
        POUR_UPPER_PHASE,
        REMOVE_STOPPER,
        CLEAR_ALL
    }

    public static void encode(SeparatoryFunnelControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
    }

    public static SeparatoryFunnelControlPacket decode(FriendlyByteBuf buf) {
        return new SeparatoryFunnelControlPacket(buf.readBlockPos(), buf.readEnum(Action.class));
    }

    public static void handle(SeparatoryFunnelControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 64.0) return;

            if (!(player.level().getBlockEntity(msg.pos) instanceof SeparatoryFunnelBlockEntity funnel)) return;

            switch (msg.action) {
                case SHAKE_AND_SEPARATE -> funnel.shakeAndSeparate();
                case DRAIN_LOWER_PHASE -> {
                    if (funnel.getLowerPhase().isEmpty()) return;
                    if (!consumeEmptyBottleIfSurvival(player)) return;
                    Mixture out = funnel.drainLowerPhase();
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(out));
                    player.displayClientMessage(
                            Component.literal(String.format("[分液漏斗] 已放出下层液 (%.2f mol)", out.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                }
                case POUR_UPPER_PHASE -> {
                    if (funnel.getUpperPhase().isEmpty()) return;
                    if (!consumeEmptyBottleIfSurvival(player)) return;
                    Mixture out = funnel.pourUpperPhase();
                    giveOrDrop(player, ReagentBottleItem.createFromMixture(out));
                    player.displayClientMessage(
                            Component.literal(String.format("[分液漏斗] 已倒出上层液 (%.2f mol)", out.getTotalMoles()))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                }
                case REMOVE_STOPPER -> {
                    if (funnel.isHasStopper()) {
                        funnel.setHasStopper(false);
                        giveOrDrop(player, new ItemStack(ModItems.GLASS_STOPPER.get()));
                    }
                }
                case CLEAR_ALL -> funnel.clearAll();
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
        player.displayClientMessage(Component.literal("[分液漏斗] 背包内需要一个空试剂瓶才能接液").withStyle(ChatFormatting.RED), true);
        return false;
    }

    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!player.getInventory().add(stack)) player.drop(stack, false);
    }
}
