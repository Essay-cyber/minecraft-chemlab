package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;

import java.util.function.Supplier;

/**
 * 电热套 UI 控制包（客户端 -> 服务端）
 */
public record HeatingMantleControlPacket(BlockPos pos, Action action, double value) {
    public enum Action {
        TOGGLE_POWER,
        SET_TARGET_TEMP_C,
        ADJUST_TARGET_TEMP_C,
        TOGGLE_STIRRING,
        CYCLE_STIR_RPM,
        OPEN_ABOVE_FLASK
    }

    public static void encode(HeatingMantleControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeDouble(msg.value);
    }

    public static HeatingMantleControlPacket decode(FriendlyByteBuf buf) {
        return new HeatingMantleControlPacket(
                buf.readBlockPos(),
                buf.readEnum(Action.class),
                buf.readDouble()
        );
    }

    public static void handle(HeatingMantleControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            if (!player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 64.0) return;

            if (!(player.level().getBlockEntity(msg.pos) instanceof HeatingMantleBlockEntity mantle)) return;

            switch (msg.action) {
                case TOGGLE_POWER -> mantle.setPowerOn(!mantle.isPowerOn());
                case SET_TARGET_TEMP_C -> mantle.setTargetTempC(msg.value);
                case ADJUST_TARGET_TEMP_C -> mantle.setTargetTempC(mantle.getTargetTempC() + msg.value);
                case TOGGLE_STIRRING -> mantle.setStirring(!mantle.isStirring());
                case CYCLE_STIR_RPM -> mantle.cycleStirRpm();
                case OPEN_ABOVE_FLASK -> {
                    BlockPos above = msg.pos.above();
                    if (player.level().getBlockEntity(above) instanceof ReactionFlaskBlockEntity flask) {
                        NetworkHooks.openScreen(player, flask, above);
                    }
                }
            }
        });
        ctx.setPacketHandled(true);
    }
}
