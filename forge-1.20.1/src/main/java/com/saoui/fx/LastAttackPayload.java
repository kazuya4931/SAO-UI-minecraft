package com.saoui.fx;

import net.minecraft.network.PacketByteBuf;

/** Server-to-client packet announcing the Boss "Last Attack Bonus" recipient. */
public record LastAttackPayload(String bossName, String playerName, int bonusXp) {
    public void write(PacketByteBuf buf) {
        buf.writeString(bossName);
        buf.writeString(playerName);
        buf.writeVarInt(bonusXp);
    }

    public static LastAttackPayload fromBuf(PacketByteBuf buf) {
        return new LastAttackPayload(buf.readString(), buf.readString(), buf.readVarInt());
    }
}
