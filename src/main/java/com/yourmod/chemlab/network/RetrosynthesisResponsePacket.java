package com.yourmod.chemlab.network;

import com.yourmod.chemlab.client.ClientScreenOpener;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 服务端 -> 客户端：逆合成分析工作站响应包（GZIP 压缩，规避 writeUtf 32767 字符上限）
 */
public record RetrosynthesisResponsePacket(
        int requestId,
        int action,
        String jsonPayload
) {
    private static final int MAX_COMPRESSED_BYTES = 512 * 1024;
    private static final int MAX_UNCOMPRESSED_BYTES = 4 * 1024 * 1024;

    public static void encode(RetrosynthesisResponsePacket msg, FriendlyByteBuf buf) {
        buf.writeInt(msg.requestId);
        buf.writeByte(msg.action);
        byte[] compressed = gzipCompress(msg.jsonPayload != null ? msg.jsonPayload : "{}");
        buf.writeByteArray(compressed);
    }

    public static RetrosynthesisResponsePacket decode(FriendlyByteBuf buf) {
        int requestId = buf.readInt();
        int action = buf.readByte();
        byte[] compressed = buf.readByteArray(MAX_COMPRESSED_BYTES);
        String json = gzipDecompress(compressed);
        return new RetrosynthesisResponsePacket(requestId, action, json);
    }

    public static void handle(RetrosynthesisResponsePacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                Dist.CLIENT,
                () -> () -> ClientScreenOpener.handleRetrosynthesisResponse(msg.requestId, msg.action, msg.jsonPayload)
        ));
        ctx.setPacketHandled(true);
    }

    public static byte[] gzipCompress(String text) {
        byte[] raw = text.getBytes(StandardCharsets.UTF_8);
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            gzip.write(raw);
            gzip.finish();
            return baos.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public static String gzipDecompress(byte[] compressed) {
        if (compressed == null || compressed.length == 0) return "{}";
        try (ByteArrayInputStream bais = new ByteArrayInputStream(compressed);
             GZIPInputStream gzip = new GZIPInputStream(bais);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int n;
            while ((n = gzip.read(buffer)) != -1) {
                total += n;
                if (total > MAX_UNCOMPRESSED_BYTES) {
                    return "{}";
                }
                baos.write(buffer, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "{}";
        }
    }
}
