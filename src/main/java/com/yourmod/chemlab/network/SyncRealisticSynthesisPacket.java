package com.yourmod.chemlab.network;

import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务端 -> 客户端同步「真实合成」开关状态、半表征进度与已解锁分子列表。
 */
public record SyncRealisticSynthesisPacket(
        boolean enabled,
        List<String> nmrScanned,
        List<String> irScanned,
        List<String> unlocked
) {
    private static final int MAX_ENTRIES = 10000;
    private static final int MAX_SMILES_LEN = 2048;

    public static void encode(SyncRealisticSynthesisPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.enabled);
        writeList(buf, msg.nmrScanned);
        writeList(buf, msg.irScanned);
        writeList(buf, msg.unlocked);
    }

    public static SyncRealisticSynthesisPacket decode(FriendlyByteBuf buf) {
        boolean enabled = buf.readBoolean();
        List<String> nmr = readList(buf);
        List<String> ir = readList(buf);
        List<String> unlocked = readList(buf);
        return new SyncRealisticSynthesisPacket(enabled, nmr, ir, unlocked);
    }

    private static void writeList(FriendlyByteBuf buf, List<String> list) {
        int count = list == null ? 0 : Math.min(MAX_ENTRIES, list.size());
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            String s = list.get(i);
            buf.writeUtf(s == null ? "" : s, MAX_SMILES_LEN);
        }
    }

    private static List<String> readList(FriendlyByteBuf buf) {
        int count = Math.max(0, Math.min(MAX_ENTRIES, buf.readVarInt()));
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String s = buf.readUtf(MAX_SMILES_LEN);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    public static void handle(SyncRealisticSynthesisPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> RealisticSynthesisManager.applyClientSync(
                msg.enabled, msg.nmrScanned, msg.irScanned, msg.unlocked
        ));
        ctx.setPacketHandled(true);
    }
}
