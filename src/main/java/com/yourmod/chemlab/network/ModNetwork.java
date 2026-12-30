package com.yourmod.chemlab.network;

import com.yourmod.chemlab.ChemLabMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;

/**
 * 模组轻量网络通道：处理电热套与烧瓶 UI 的按钮控制与调试指令
 */
public final class ModNetwork {
    private static final String PROTOCOL_VERSION = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ChemLabMod.MOD_ID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    private static int nextId = 0;

    private ModNetwork() {}

    public static void register() {
        CHANNEL.registerMessage(
                nextId++,
                HeatingMantleControlPacket.class,
                HeatingMantleControlPacket::encode,
                HeatingMantleControlPacket::decode,
                HeatingMantleControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                ReactionFlaskControlPacket.class,
                ReactionFlaskControlPacket::encode,
                ReactionFlaskControlPacket::decode,
                ReactionFlaskControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                ThreeNeckFlaskControlPacket.class,
                ThreeNeckFlaskControlPacket::encode,
                ThreeNeckFlaskControlPacket::decode,
                ThreeNeckFlaskControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                SeparatoryFunnelControlPacket.class,
                SeparatoryFunnelControlPacket::encode,
                SeparatoryFunnelControlPacket::decode,
                SeparatoryFunnelControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                VacuumPumpControlPacket.class,
                VacuumPumpControlPacket::encode,
                VacuumPumpControlPacket::decode,
                VacuumPumpControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                VacuumFiltrationControlPacket.class,
                VacuumFiltrationControlPacket::encode,
                VacuumFiltrationControlPacket::decode,
                VacuumFiltrationControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                RotaryEvaporatorControlPacket.class,
                RotaryEvaporatorControlPacket::encode,
                RotaryEvaporatorControlPacket::decode,
                RotaryEvaporatorControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                LabHazardSignPacket.class,
                LabHazardSignPacket::encode,
                LabHazardSignPacket::decode,
                LabHazardSignPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                LabInfoBoardPacket.class,
                LabInfoBoardPacket::encode,
                LabInfoBoardPacket::decode,
                LabInfoBoardPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                SyncCompoundPacket.class,
                SyncCompoundPacket::encode,
                SyncCompoundPacket::decode,
                SyncCompoundPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
        CHANNEL.registerMessage(
                nextId++,
                PigReceiverControlPacket.class,
                PigReceiverControlPacket::encode,
                PigReceiverControlPacket::decode,
                PigReceiverControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                GasCylinderControlPacket.class,
                GasCylinderControlPacket::encode,
                GasCylinderControlPacket::decode,
                GasCylinderControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                GloveboxControlPacket.class,
                GloveboxControlPacket::encode,
                GloveboxControlPacket::decode,
                GloveboxControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                LabInstrumentControlPacket.class,
                LabInstrumentControlPacket::encode,
                LabInstrumentControlPacket::decode,
                LabInstrumentControlPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                SyncRealisticSynthesisPacket.class,
                SyncRealisticSynthesisPacket::encode,
                SyncRealisticSynthesisPacket::decode,
                SyncRealisticSynthesisPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
        CHANNEL.registerMessage(
                nextId++,
                RetrosynthesisRequestPacket.class,
                RetrosynthesisRequestPacket::encode,
                RetrosynthesisRequestPacket::decode,
                RetrosynthesisRequestPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        CHANNEL.registerMessage(
                nextId++,
                RetrosynthesisResponsePacket.class,
                RetrosynthesisResponsePacket::encode,
                RetrosynthesisResponsePacket::decode,
                RetrosynthesisResponsePacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
    }

    public static void sendToServer(Object packet) {
        CHANNEL.sendToServer(packet);
    }

    public static void sendToAll(Object packet) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), packet);
    }

    public static void sendToPlayer(ServerPlayer player, Object packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }
}
