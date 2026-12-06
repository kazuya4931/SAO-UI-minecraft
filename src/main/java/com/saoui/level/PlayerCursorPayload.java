package com.saoui.level;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** S2C payload synchronizing players' SAO cursor colors (Green / Orange / Red). */
public record PlayerCursorPayload(Map<UUID, Integer> statuses) {
    public static final Identifier ID = new Identifier("saoui", "player_cursor");

    public PacketByteBuf toBuf() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeVarInt(statuses.size());
        for (Map.Entry<UUID, Integer> en : statuses.entrySet()) {
            buf.writeUuid(en.getKey());
            buf.writeByte(en.getValue());
        }
        return buf;
    }

    public static PlayerCursorPayload fromBuf(PacketByteBuf buf) {
        int size = buf.readVarInt();
        Map<UUID, Integer> map = new HashMap<>(Math.min(size, 64));
        for (int i = 0; i < size; i++) {
            UUID uuid = buf.readUuid();
            int status = buf.readByte();
            map.put(uuid, status);
        }
        return new PlayerCursorPayload(map);
    }
}
