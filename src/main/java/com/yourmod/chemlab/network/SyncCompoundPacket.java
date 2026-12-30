package com.yourmod.chemlab.network;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务端 -> 客户端实时同步新推演/在线拉取的化合物信息（含 2D 键线式坐标 graph_2d）：
 * 保证单人/多人联机下，任何库里原本没有的新产物都能当场渲染 2D 键线式与物性。
 */
public record SyncCompoundPacket(CompoundInfo info) {

    public static void encode(SyncCompoundPacket msg, FriendlyByteBuf buf) {
        CompoundInfo c = msg.info;
        buf.writeUtf(c.smiles(), 2048);
        buf.writeUtf(c.nameZh() != null ? c.nameZh() : c.smiles(), 512);
        buf.writeUtf(c.formula() != null ? c.formula() : "", 256);
        buf.writeDouble(c.molarMass());
        buf.writeDouble(c.boilingPointK());
        buf.writeDouble(c.meltingPointK());
        buf.writeDouble(c.density());
        buf.writeDouble(c.logP());
        buf.writeBoolean(c.pKa() != null);
        if (c.pKa() != null) {
            buf.writeDouble(c.pKa());
        }
        buf.writeInt(c.colorRgb());
        buf.writeBoolean(c.graph2d() != null && !c.graph2d().isBlank());
        if (c.graph2d() != null && !c.graph2d().isBlank()) {
            buf.writeUtf(c.graph2d(), 65536);
        }
    }

    public static SyncCompoundPacket decode(FriendlyByteBuf buf) {
        String smiles = buf.readUtf(2048);
        String nameZh = buf.readUtf(512);
        String formula = buf.readUtf(256);
        double molarMass = buf.readDouble();
        double bpK = buf.readDouble();
        double mpK = buf.readDouble();
        double density = buf.readDouble();
        double logP = buf.readDouble();
        Double pKa = buf.readBoolean() ? buf.readDouble() : null;
        int colorRgb = buf.readInt();
        String graph2d = buf.readBoolean() ? buf.readUtf(65536) : null;
        return new SyncCompoundPacket(new CompoundInfo(
                smiles, nameZh, formula, molarMass, bpK, mpK, density, logP, pKa, colorRgb, graph2d
        ));
    }

    public static void handle(SyncCompoundPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> ChemDatabase.getInstance().putClientCompound(msg.info));
        ctx.setPacketHandled(true);
    }
}
