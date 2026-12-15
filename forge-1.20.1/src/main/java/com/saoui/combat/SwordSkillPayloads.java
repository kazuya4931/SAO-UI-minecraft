package com.saoui.combat;

import net.minecraft.network.PacketByteBuf;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Forge SimpleChannel network payloads for syncing the SAO Sword Skill weapon charge glow. */
public final class SwordSkillPayloads {
    private SwordSkillPayloads() {}

    public static final int ACTION_START_CHARGE = 0;
    public static final int ACTION_ACTIVATE = 1;
    public static final int ACTION_CLEAR = 2;

    public record SwordSkillC2SPayload(int action, int colorRgb) {
        public void write(PacketByteBuf buf) {
            buf.writeVarInt(action);
            buf.writeInt(colorRgb & 0xFFFFFF);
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
        public void write(PacketByteBuf buf) {
            buf.writeVarInt(states.size());
            for (Map.Entry<UUID, Integer> en : states.entrySet()) {
                buf.writeUuid(en.getKey());
                buf.writeInt(en.getValue() & 0xFFFFFF);
            }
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
