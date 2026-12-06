package com.saoui.party;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Network payloads for the SAO multiplayer party system. */
public final class PartyPayloads {
    private PartyPayloads() {}

    public static final int ACTION_CREATE = 0;
    public static final int ACTION_INVITE = 1;
    public static final int ACTION_ACCEPT = 2;
    public static final int ACTION_DECLINE = 3;
    public static final int ACTION_LEAVE = 4;
    public static final int ACTION_DISSOLVE = 5;
    public static final int ACTION_KICK = 6;
    public static final int ACTION_TRANSFER = 7;

    public static final UUID EMPTY_UUID = new UUID(0L, 0L);

    public record MemberInfo(UUID uuid, String name, float hp, float maxHp, int level) {}

    /** S2C: Full snapshot of the player's current party, leader UUID, and live teammate HP/level. */
    public record PartySyncPayload(boolean inParty, boolean isLeader, UUID leaderUuid, List<MemberInfo> members) implements CustomPayload {
        public static final CustomPayload.Id<PartySyncPayload> ID =
                new CustomPayload.Id<>(Identifier.of("saoui", "party_sync"));

        public static final PacketCodec<RegistryByteBuf, PartySyncPayload> CODEC = PacketCodec.ofStatic(
                (buf, payload) -> {
                    buf.writeBoolean(payload.inParty);
                    buf.writeBoolean(payload.isLeader);
                    buf.writeUuid(payload.leaderUuid != null ? payload.leaderUuid : EMPTY_UUID);
                    buf.writeVarInt(payload.members.size());
                    for (MemberInfo m : payload.members) {
                        buf.writeUuid(m.uuid);
                        buf.writeString(m.name);
                        buf.writeFloat(m.hp);
                        buf.writeFloat(m.maxHp);
                        buf.writeVarInt(m.level);
                    }
                },
                buf -> {
                    boolean inParty = buf.readBoolean();
                    boolean isLeader = buf.readBoolean();
                    UUID leaderUuid = buf.readUuid();
                    int size = buf.readVarInt();
                    List<MemberInfo> list = new ArrayList<>(Math.min(size, 16));
                    for (int i = 0; i < size; i++) {
                        UUID uuid = buf.readUuid();
                        String name = buf.readString();
                        float hp = buf.readFloat();
                        float maxHp = buf.readFloat();
                        int level = buf.readVarInt();
                        list.add(new MemberInfo(uuid, name, hp, maxHp, level));
                    }
                    return new PartySyncPayload(inParty, isLeader, leaderUuid, list);
                }
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** S2C: Pending party invite notification (empty inviterName clears any active invite). */
    public record PartyInvitePayload(String inviterName) implements CustomPayload {
        public static final CustomPayload.Id<PartyInvitePayload> ID =
                new CustomPayload.Id<>(Identifier.of("saoui", "party_invite"));

        public static final PacketCodec<RegistryByteBuf, PartyInvitePayload> CODEC = PacketCodec.ofStatic(
                (buf, payload) -> buf.writeString(payload.inviterName),
                buf -> new PartyInvitePayload(buf.readString())
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** C2S: Player-initiated party action from the SAO menu UI. */
    public record PartyActionPayload(int action, String targetName) implements CustomPayload {
        public static final CustomPayload.Id<PartyActionPayload> ID =
                new CustomPayload.Id<>(Identifier.of("saoui", "party_action"));

        public static final PacketCodec<RegistryByteBuf, PartyActionPayload> CODEC = PacketCodec.ofStatic(
                (buf, payload) -> {
                    buf.writeVarInt(payload.action);
                    buf.writeString(payload.targetName);
                },
                buf -> new PartyActionPayload(buf.readVarInt(), buf.readString())
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }
}
