package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class GasCylinderControlPacket {
    public enum Action {
        TOGGLE_VALVE,
        CYCLE_FLOW,
        SET_GAS_PRESET,
        REFILL_CURRENT,
        CLEAR_GAS,
        DISCONNECT_ALL,
        TOGGLE_COLLECT_MODE
    }

    private final BlockPos pos;
    private final Action action;
    private final String gasSmiles;

    public GasCylinderControlPacket(BlockPos pos, Action action, String gasSmiles) {
        this.pos = pos;
        this.action = action;
        this.gasSmiles = gasSmiles == null ? "" : gasSmiles;
    }

    public static void encode(GasCylinderControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeUtf(msg.gasSmiles, 128);
    }

    public static GasCylinderControlPacket decode(FriendlyByteBuf buf) {
        return new GasCylinderControlPacket(
                buf.readBlockPos(),
                buf.readEnum(Action.class),
                buf.readUtf(128)
        );
    }

    public static void handle(GasCylinderControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            if (!player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 1.0, msg.pos.getZ() + 0.5) > 81.0) return;
            if (!(player.level().getBlockEntity(msg.pos) instanceof GasCylinderBlockEntity cylinder)) return;

            switch (msg.action) {
                case TOGGLE_VALVE -> cylinder.toggleValve();
                case CYCLE_FLOW -> cylinder.cycleFlowLevel();
                case SET_GAS_PRESET -> cylinder.fillGas(msg.gasSmiles, GasCylinderBlockEntity.DEFAULT_REFILL_MOL);
                case REFILL_CURRENT -> cylinder.refillCurrentGas();
                case CLEAR_GAS -> cylinder.clearGas();
                case TOGGLE_COLLECT_MODE -> cylinder.toggleCollectMode();
                case DISCONNECT_ALL -> {
                    int tubes = cylinder.disconnectAllTargets();
                    if (tubes > 0 && !player.getAbilities().instabuild) {
                        ItemStack ret = new ItemStack(ModItems.THICK_RUBBER_TUBING.get(), tubes);
                        if (!player.getInventory().add(ret)) {
                            player.drop(ret, false);
                        }
                    }
                }
            }
        });
        ctx.setPacketHandled(true);
    }
}
