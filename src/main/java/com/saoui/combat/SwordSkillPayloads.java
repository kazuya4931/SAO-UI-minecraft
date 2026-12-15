package com.saoui.combat;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Network payloads for syncing the SAO Sword Skill weapon charge glow between client and server. */
public final class SwordSkillPayloads {
    private SwordSkillPayloads() {}

    public static final int ACTION_START_CHARGE = 0;
    public static final int ACTION_ACTIVATE = 1;
    public static final int ACTION_CLEAR = 2;

    public record SwordSkillC2SPayload(int action, int colorRgb) {
        public static final Identifier ID = new Identifier("saoui", "sword_skill_c2s");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(action);
            buf.writeInt(colorRgb & 0xFFFFFF);
            return buf;
        }

        public static SwordSkillC2SPayload fromBuf(PacketByteBuf buf) {
            int action = buf.readVarInt();
            int colorRgb = buf.readInt() & 0xFFFFFF;
            return new SwordSkillC2SPayload(action, colorRgb);
        }
    }

    /**
     * Broadcasts active Sword Skill weapon glow colors.
     * Map value {@code > 0} = glowing with that RGB color; {@code 0} = glow cleared.
     */
    public record SwordSkillS2CPayload(Map<UUID, Integer> states) {
        public static final Identifier ID = new Identifier("saoui", "sword_skill_s2c");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(states.size());
            for (Map.Entry<UUID, Integer> en : states.entrySet()) {
                buf.writeUuid(en.getKey());
                buf.writeInt(en.getValue() & 0xFFFFFF);
            }
            return buf;
        }

        public static SwordSkillS2CPayload fromBuf(PacketByteBuf buf) {
            int size = Math.max(0, Math.min(buf.readVarInt(), 512));
            Map<UUID, Integer> map = new HashMap<>(size);
            for (int i = 0; i < size; i++) {
                UUID id = buf.readUuid();
                int rgb = buf.readInt() & 0xFFFFFF;
                map.put(id, rgb);
            }
            return new SwordSkillS2CPayload(map);
        }
    }
}
