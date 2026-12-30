package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.VacuumPumpBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 循环水真空泵 UI 控制包
 */
public record VacuumPumpControlPacket(BlockPos pos, Action action, int value) {
    public enum Action {
        TOGGLE_POWER,
        SET_LEVEL
    }

    public static void encode(VacuumPumpControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeInt(msg.value);
    }

    public static VacuumPumpControlPacket decode(FriendlyByteBuf buf) {
        return new VacuumPumpControlPacket(buf.readBlockPos(), buf.readEnum(Action.class), buf.readInt());
    }

    public static void handle(VacuumPumpControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 64.0) return;

            if (!(player.level().getBlockEntity(msg.pos) instanceof VacuumPumpBlockEntity pump)) return;

            switch (msg.action) {
                case TOGGLE_POWER -> pump.setPowerOn(!pump.isPowerOn());
                case SET_LEVEL -> pump.setVacuumLevel(msg.value);
            }
        });
        ctx.setPacketHandled(true);
    }
}
