package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity.SideAttachment;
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
 * 三颈烧瓶专属侧口与恒压滴液漏斗控制包（公共烧瓶操作复用 ReactionFlaskControlPacket）
 */
public record ThreeNeckFlaskControlPacket(BlockPos pos, Action action) {
    public enum Action {
        CYCLE_DRIP_RATE,
        REMOVE_LEFT_ATTACHMENT,
        REMOVE_RIGHT_ATTACHMENT,
        CLEAR_DROPPER
    }

    public static void encode(ThreeNeckFlaskControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
    }

    public static ThreeNeckFlaskControlPacket decode(FriendlyByteBuf buf) {
        return new ThreeNeckFlaskControlPacket(buf.readBlockPos(), buf.readEnum(Action.class));
    }

    public static void handle(ThreeNeckFlaskControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 64.0) return;

            if (!(player.level().getBlockEntity(msg.pos) instanceof ThreeNeckFlaskBlockEntity flask)) return;

            switch (msg.action) {
                case CYCLE_DRIP_RATE -> flask.cycleDripRateLevel();
                case REMOVE_LEFT_ATTACHMENT -> {
                    SideAttachment removed = flask.setLeftAttachment(SideAttachment.NONE);
                    if (removed.isPresent()) {
                        giveOrDrop(player, removed.toItemStack());
                        player.displayClientMessage(Component.literal("[三颈烧瓶] 已拆下左口 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW), true);
                    }
                }
                case REMOVE_RIGHT_ATTACHMENT -> {
                    SideAttachment removed = flask.setRightAttachment(SideAttachment.NONE);
                    if (removed.isPresent()) {
                        giveOrDrop(player, removed.toItemStack());
                        player.displayClientMessage(Component.literal("[三颈烧瓶] 已拆下右口 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW), true);
                    }
                }
                case CLEAR_DROPPER -> flask.clearDropper();
            }
        });
        ctx.setPacketHandled(true);
    }

    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!player.getInventory().add(stack)) player.drop(stack, false);
    }
}
