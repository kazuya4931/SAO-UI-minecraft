package com.saoui.menu;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Network payloads synchronizing each player's open SAO holographic menu state
 * so other players in multiplayer can see the live 3D curved menu floating around them.
 */
public final class MenuStatePayloads {
    private MenuStatePayloads() {}

    public static final MenuSnapshot CLOSED = new MenuSnapshot(false, -1, 0, 0, 0, 0, 0, 0, 0f);

    public record MenuSnapshot(
            boolean open,
            int activeCat,
            int subDepth,
            int selectedNode,
            int dialogKind,
            int l2Rows,
            int l3Rows,
            int l4Rows,
            float yaw
    ) {
        public MenuSnapshot sanitized() {
            if (!open) return CLOSED;
            float cleanYaw = Float.isFinite(yaw) ? MathHelper.wrapDegrees(yaw) : 0f;
            return new MenuSnapshot(
                    true,
                    MathHelper.clamp(activeCat, -1, 4),
                    MathHelper.clamp(subDepth, 0, 3),
                    MathHelper.clamp(selectedNode, 0, 9),
                    MathHelper.clamp(dialogKind, 0, 2),
                    MathHelper.clamp(l2Rows, 0, 8),
                    MathHelper.clamp(l3Rows, 0, 8),
                    MathHelper.clamp(l4Rows, 0, 8),
                    cleanYaw
            );
        }

        public boolean sameVisualState(MenuSnapshot other) {
            if (other == null) return false;
            if (open != other.open) return false;
            if (!open) return true;
            return activeCat == other.activeCat
                    && subDepth == other.subDepth
                    && selectedNode == other.selectedNode
                    && dialogKind == other.dialogKind
                    && l2Rows == other.l2Rows
                    && l3Rows == other.l3Rows
                    && l4Rows == other.l4Rows
                    && Math.abs(MathHelper.subtractAngles(yaw, other.yaw)) < 3.0f;
        }
    }

    private static void writeSnapshot(RegistryByteBuf buf, MenuSnapshot s) {
        buf.writeBoolean(s.open);
        if (!s.open) return;
        buf.writeByte(s.activeCat);
        buf.writeByte(s.subDepth);
        buf.writeByte(s.selectedNode);
        buf.writeByte(s.dialogKind);
        buf.writeByte(s.l2Rows);
        buf.writeByte(s.l3Rows);
        buf.writeByte(s.l4Rows);
        buf.writeFloat(s.yaw);
    }

    private static MenuSnapshot readSnapshot(RegistryByteBuf buf) {
        boolean open = buf.readBoolean();
        if (!open) return CLOSED;
        int activeCat = buf.readByte();
        int subDepth = buf.readByte();
        int selectedNode = buf.readByte();
        int dialogKind = buf.readByte();
        int l2Rows = buf.readByte();
        int l3Rows = buf.readByte();
        int l4Rows = buf.readByte();
        float yaw = buf.readFloat();
        return new MenuSnapshot(true, activeCat, subDepth, selectedNode, dialogKind, l2Rows, l3Rows, l4Rows, yaw).sanitized();
    }

    /** C2S: Client reports its own SAO menu hologram open/updated/closed state. */
    public record MenuStateC2SPayload(MenuSnapshot state) implements CustomPayload {
        public static final CustomPayload.Id<MenuStateC2SPayload> ID =
                new CustomPayload.Id<>(Identifier.of("saoui", "menu_state_c2s"));

        public static final PacketCodec<RegistryByteBuf, MenuStateC2SPayload> CODEC = PacketCodec.ofStatic(
                (buf, payload) -> writeSnapshot(buf, payload.state != null ? payload.state : CLOSED),
                buf -> new MenuStateC2SPayload(readSnapshot(buf))
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** S2C: Server broadcasts one or more players' SAO menu hologram states to clients. */
    public record MenuStateS2CPayload(Map<UUID, MenuSnapshot> states) implements CustomPayload {
        public static final CustomPayload.Id<MenuStateS2CPayload> ID =
                new CustomPayload.Id<>(Identifier.of("saoui", "menu_state_s2c"));

        public static final PacketCodec<RegistryByteBuf, MenuStateS2CPayload> CODEC = PacketCodec.ofStatic(
                (buf, payload) -> {
                    buf.writeVarInt(payload.states.size());
                    for (Map.Entry<UUID, MenuSnapshot> en : payload.states.entrySet()) {
                        buf.writeUuid(en.getKey());
                        writeSnapshot(buf, en.getValue() != null ? en.getValue() : CLOSED);
                    }
                },
                buf -> {
                    int size = Math.min(buf.readVarInt(), 256);
                    Map<UUID, MenuSnapshot> map = new HashMap<>(size);
                    for (int i = 0; i < size; i++) {
                        UUID id = buf.readUuid();
                        MenuSnapshot snap = readSnapshot(buf);
                        map.put(id, snap);
                    }
                    return new MenuStateS2CPayload(map);
                }
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }
}
