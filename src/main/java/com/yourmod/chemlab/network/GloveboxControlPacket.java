package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class GloveboxControlPacket {
    public enum Action {
        TOGGLE_PURIFIER,
        FAST_PURGE,
        CYCLE_ANTECHAMBER,
        TOGGLE_LIGHT,
        VENT_TO_AIR
    }

    private final BlockPos pos;
    private final Action action;

    public GloveboxControlPacket(BlockPos pos, Action action) {
        this.pos = pos;
        this.action = action;
    }

    public static void encode(GloveboxControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
    }

    public static GloveboxControlPacket decode(FriendlyByteBuf buf) {
        return new GloveboxControlPacket(buf.readBlockPos(), buf.readEnum(Action.class));
    }

    public static void handle(GloveboxControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            if (!player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 1.5, msg.pos.getZ() + 0.5) > 169.0) return;
            if (!(player.level().getBlockEntity(msg.pos) instanceof GloveboxBlockEntity gb)) return;

            switch (msg.action) {
                case TOGGLE_PURIFIER -> gb.togglePurifier();
                case FAST_PURGE -> {
                    if (!gb.triggerFastPurge()) {
                        player.displayClientMessage(Component.literal(
                                "[手套箱] 置换失败：请先用厚壁导气橡胶管连接高纯氩气(Ar)或氮气(N2)钢瓶并打开主阀！"
                        ).withStyle(ChatFormatting.RED), true);
                    }
                }
                case CYCLE_ANTECHAMBER -> {
                    if (!gb.cycleAntechamber()) {
                        player.displayClientMessage(Component.literal(
                                "[手套箱] 过渡舱置换需连接运行中的惰性气体钢瓶 (Ar / N2)"
                        ).withStyle(ChatFormatting.YELLOW), true);
                    }
                }
                case TOGGLE_LIGHT -> gb.toggleLight();
                case VENT_TO_AIR -> gb.ventToAir();
            }
        });
        ctx.setPacketHandled(true);
    }
}
