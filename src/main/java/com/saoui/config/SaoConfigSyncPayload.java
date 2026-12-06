package com.saoui.config;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Server-to-client packet informing clients whether the server has the independent SAO level system
 * and mob level scaling enabled (so Pure UI Mode stays synchronized between server and client).
 */
public record SaoConfigSyncPayload(boolean levelSystemEnabled, boolean mobScalingEnabled) implements CustomPayload {
    public static final CustomPayload.Id<SaoConfigSyncPayload> ID =
            new CustomPayload.Id<>(Identifier.of("saoui", "config_sync"));

    public static final PacketCodec<ByteBuf, SaoConfigSyncPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.BOOLEAN, SaoConfigSyncPayload::levelSystemEnabled,
            PacketCodecs.BOOLEAN, SaoConfigSyncPayload::mobScalingEnabled,
            SaoConfigSyncPayload::new
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
