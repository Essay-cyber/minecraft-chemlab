package com.yourmod.chemlab.network;

import com.yourmod.chemlab.core.chemistry.RealisticSynthesisSavedData;
import com.yourmod.chemlab.core.retro.RetrosynthesisEngine;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.Set;
import java.util.function.Supplier;

/**
 * 客户端 -> 服务端：逆合成分析工作站请求包
 * action:
 *   0 = ANALYZE_SMILES（基于画板 SMILES 执行双层逆合成）
 *   1 = ANALYZE_QUERY（基于名称/SMILES 执行双层逆合成）
 *   2 = SEARCH_SUGGESTIONS（搜索框下拉联想）
 *   3 = LOAD_TO_CANVAS（解析名称/SMILES 并载入 2D 画板）
 */
public record RetrosynthesisRequestPacket(
        int requestId,
        int action,
        String input,
        int maxDepth,
        boolean allowUnlockedAsStart
) {
    public static final int ACTION_ANALYZE_SMILES = 0;
    public static final int ACTION_ANALYZE_QUERY = 1;
    public static final int ACTION_SEARCH_SUGGESTIONS = 2;
    public static final int ACTION_LOAD_TO_CANVAS = 3;

    public static void encode(RetrosynthesisRequestPacket msg, FriendlyByteBuf buf) {
        buf.writeInt(msg.requestId);
        buf.writeByte(msg.action);
        buf.writeUtf(msg.input != null ? msg.input : "", 2048);
        buf.writeByte(Math.max(1, Math.min(msg.maxDepth, 20)));
        buf.writeBoolean(msg.allowUnlockedAsStart);
    }

    public static RetrosynthesisRequestPacket decode(FriendlyByteBuf buf) {
        int requestId = buf.readInt();
        int action = buf.readByte();
        String input = buf.readUtf(2048);
        int maxDepth = buf.readByte();
        boolean allowUnlocked = buf.readBoolean();
        return new RetrosynthesisRequestPacket(requestId, action, input, maxDepth, allowUnlocked);
    }

    public static void handle(RetrosynthesisRequestPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer sender = ctx.getSender();
            if (sender == null || sender.getServer() == null) return;
            MinecraftServer server = sender.getServer();

            // 科研模式：仅读取已解锁集合作为可选起始原料，绝不写入任何解锁进度！
            Set<String> extraUnlocked = msg.allowUnlockedAsStart
                    ? RealisticSynthesisSavedData.get(server).getState().getUnlockedCopy()
                    : Set.of();

            if (msg.action == ACTION_SEARCH_SUGGESTIONS) {
                RetrosynthesisEngine.searchSuggestionsAsync(msg.input, list -> {
                    String json = RetrosynthesisModels.toJson(list);
                    server.execute(() -> {
                        if (!sender.hasDisconnected()) {
                            ModNetwork.sendToPlayer(sender, new RetrosynthesisResponsePacket(msg.requestId, msg.action, json));
                        }
                    });
                });
            } else if (msg.action == ACTION_LOAD_TO_CANVAS) {
                RetrosynthesisEngine.loadCanvasMoleculeAsync(msg.input, data -> {
                    String json = RetrosynthesisModels.toJson(data);
                    server.execute(() -> {
                        if (!sender.hasDisconnected()) {
                            ModNetwork.sendToPlayer(sender, new RetrosynthesisResponsePacket(msg.requestId, msg.action, json));
                        }
                    });
                });
            } else {
                boolean isSmiles = (msg.action == ACTION_ANALYZE_SMILES);
                RetrosynthesisEngine.analyzeAsync(msg.input, isSmiles, msg.maxDepth, extraUnlocked, result -> {
                    String json = RetrosynthesisModels.toJson(result);
                    server.execute(() -> {
                        if (!sender.hasDisconnected()) {
                            ModNetwork.sendToPlayer(sender, new RetrosynthesisResponsePacket(msg.requestId, msg.action, json));
                        }
                    });
                });
            }
        });
        ctx.setPacketHandled(true);
    }
}
