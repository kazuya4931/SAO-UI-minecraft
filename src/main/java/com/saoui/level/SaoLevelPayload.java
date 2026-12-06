package com.saoui.level;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Server-to-client packet synchronizing the player's independent SAO level and partial XP. */
public record SaoLevelPayload(int level, int xp) {
    public static final Identifier ID = new Identifier("saoui", "sao_level");

    public PacketByteBuf toBuf() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeVarInt(level);
        buf.writeVarInt(xp);
        return buf;
    }

    public static SaoLevelPayload fromBuf(PacketByteBuf buf) {
        return new SaoLevelPayload(buf.readVarInt(), buf.readVarInt());
    }
}
