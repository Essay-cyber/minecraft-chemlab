package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.LabInfoBoardBlockEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record LabInfoBoardPacket(
        BlockPos pos,
        String labName,
        String labCategory,
        int riskGrade,
        String leaderName,
        String phone,
        String emergencyPhone,
        String notes,
        int extinguishMask,
        int[] hazardSlots
) {
    public static void encode(LabInfoBoardPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeUtf(msg.labName, 36);
        buf.writeUtf(msg.labCategory, 24);
        buf.writeVarInt(msg.riskGrade);
        buf.writeUtf(msg.leaderName, 24);
        buf.writeUtf(msg.phone, 24);
        buf.writeUtf(msg.emergencyPhone, 40);
        buf.writeUtf(msg.notes, 64);
        buf.writeVarInt(msg.extinguishMask);
        for (int i = 0; i < 4; i++) {
            buf.writeVarInt(i < msg.hazardSlots.length ? msg.hazardSlots[i] : -1);
        }
    }

    public static LabInfoBoardPacket decode(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        String labName = buf.readUtf(36);
        String labCategory = buf.readUtf(24);
        int riskGrade = buf.readVarInt();
        String leaderName = buf.readUtf(24);
        String phone = buf.readUtf(24);
        String emergencyPhone = buf.readUtf(40);
        String notes = buf.readUtf(64);
        int extinguishMask = buf.readVarInt();
        int[] slots = new int[4];
        for (int i = 0; i < 4; i++) {
            slots[i] = buf.readVarInt();
        }
        return new LabInfoBoardPacket(pos, labName, labCategory, riskGrade,
                leaderName, phone, emergencyPhone, notes, extinguishMask, slots);
    }

    public static void handle(LabInfoBoardPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64.0) return;
            if (player.level().getBlockEntity(msg.pos) instanceof LabInfoBoardBlockEntity be) {
                be.applyUpdate(msg.labName, msg.labCategory, msg.riskGrade,
                        msg.leaderName, msg.phone, msg.emergencyPhone,
                        msg.notes, msg.extinguishMask, msg.hazardSlots);
                player.displayClientMessage(
                        Component.literal("[实验室安全信息卡] 已保存并更新上墙内容").withStyle(ChatFormatting.GREEN),
                        true
                );
            }
        });
        ctx.setPacketHandled(true);
    }
}
