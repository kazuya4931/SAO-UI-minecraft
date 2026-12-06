package com.saoui.level;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** S2C payload synchronizing players' SAO cursor colors (Green / Orange / Red). */
public record PlayerCursorPayload(Map<UUID, Integer> statuses) implements CustomPayload {
    public static final CustomPayload.Id<PlayerCursorPayload> ID =
            new CustomPayload.Id<>(Identifier.of("saoui", "player_cursor"));

    public static final PacketCodec<RegistryByteBuf, PlayerCursorPayload> CODEC = PacketCodec.ofStatic(
            (buf, payload) -> {
                buf.writeVarInt(payload.statuses.size());
                for (Map.Entry<UUID, Integer> en : payload.statuses.entrySet()) {
                    buf.writeUuid(en.getKey());
                    buf.writeByte(en.getValue());
                }
            },
            buf -> {
                int size = buf.readVarInt();
                Map<UUID, Integer> map = new HashMap<>(Math.min(size, 64));
                for (int i = 0; i < size; i++) {
                    UUID uuid = buf.readUuid();
                    int status = buf.readByte();
                    map.put(uuid, status);
                }
                return new PlayerCursorPayload(map);
            }
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
