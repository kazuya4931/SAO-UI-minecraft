package com.saoui.level;

import net.minecraft.network.PacketByteBuf;

/** Server-to-client packet synchronizing the player's independent SAO level and partial XP. */
public record SaoLevelPayload(int level, int xp) {
    public void write(PacketByteBuf buf) {
        buf.writeVarInt(level);
        buf.writeVarInt(xp);
    }

    public static SaoLevelPayload fromBuf(PacketByteBuf buf) {
        return new SaoLevelPayload(buf.readVarInt(), buf.readVarInt());
    }
}
