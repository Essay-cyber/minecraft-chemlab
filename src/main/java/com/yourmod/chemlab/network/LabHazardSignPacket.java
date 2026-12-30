package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.LabHazardSignBlockEntity;
import com.yourmod.chemlab.core.model.HazardSignType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record LabHazardSignPacket(BlockPos pos, String signId) {
    public static void encode(LabHazardSignPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeUtf(msg.signId, 32);
    }

    public static LabHazardSignPacket decode(FriendlyByteBuf buf) {
        return new LabHazardSignPacket(buf.readBlockPos(), buf.readUtf(32));
    }

    public static void handle(LabHazardSignPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64.0) return;
            if (player.level().getBlockEntity(msg.pos) instanceof LabHazardSignBlockEntity be) {
                HazardSignType type = HazardSignType.byId(msg.signId);
                be.setSignType(type);
                player.displayClientMessage(
                        Component.literal("[警示标志] 已更换为：" + type.getNameZh()).withStyle(ChatFormatting.YELLOW),
                        true
                );
            }
        });
        ctx.setPacketHandled(true);
    }
}
