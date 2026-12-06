package com.saoui.fx;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Server-to-client packet announcing the Boss "Last Attack Bonus" recipient so clients
 * can display the SAO Last Attack Bonus banner.
 */
public record LastAttackPayload(String bossName, String playerName, int bonusXp) implements CustomPayload {
    public static final CustomPayload.Id<LastAttackPayload> ID =
            new CustomPayload.Id<>(Identifier.of("saoui", "last_attack_bonus"));

    public static final PacketCodec<ByteBuf, LastAttackPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.STRING, LastAttackPayload::bossName,
            PacketCodecs.STRING, LastAttackPayload::playerName,
            PacketCodecs.VAR_INT, LastAttackPayload::bonusXp,
            LastAttackPayload::new
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
