package com.saoui.fx;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Server-to-client packet announcing the Boss "Last Attack Bonus" recipient. */
public record LastAttackPayload(String bossName, String playerName, int bonusXp) {
    public static final Identifier ID = new Identifier("saoui", "last_attack_bonus");

    public PacketByteBuf toBuf() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(bossName);
        buf.writeString(playerName);
        buf.writeVarInt(bonusXp);
        return buf;
    }

    public static LastAttackPayload fromBuf(PacketByteBuf buf) {
        return new LastAttackPayload(buf.readString(), buf.readString(), buf.readVarInt());
    }
}
