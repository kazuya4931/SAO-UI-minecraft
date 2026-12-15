package com.saoui.party;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Network payloads for the SAO multiplayer party system (MC 1.20.1 PacketByteBuf channels). */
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
    public static final int ACTION_SET_FRIENDLY_FIRE = 8;
    public static final int ACTION_SET_XP_SHARE = 9;

    public static final UUID EMPTY_UUID = new UUID(0L, 0L);

    public record MemberInfo(UUID uuid, String name, float hp, float maxHp, int level) {}

    public record PartySyncPayload(
            boolean inParty,
            boolean isLeader,
            UUID leaderUuid,
            List<MemberInfo> members,
            boolean friendlyFireProtection,
            boolean xpShare
    ) {
        public static final Identifier ID = new Identifier("saoui", "party_sync");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeBoolean(inParty);
            buf.writeBoolean(isLeader);
            buf.writeUuid(leaderUuid != null ? leaderUuid : EMPTY_UUID);
            buf.writeVarInt(members.size());
            for (MemberInfo m : members) {
                buf.writeUuid(m.uuid);
                buf.writeString(m.name);
                buf.writeFloat(m.hp);
                buf.writeFloat(m.maxHp);
                buf.writeVarInt(m.level);
            }
            buf.writeBoolean(friendlyFireProtection);
            buf.writeBoolean(xpShare);
            return buf;
        }

        public static PartySyncPayload fromBuf(PacketByteBuf buf) {
            boolean inParty = buf.readBoolean();
            boolean isLeader = buf.readBoolean();
            UUID leaderUuid = buf.readUuid();
            int size = Math.max(0, buf.readVarInt());
            List<MemberInfo> list = new ArrayList<>(Math.min(size, 64));
            for (int i = 0; i < size; i++) {
                UUID uuid = buf.readUuid();
                String name = buf.readString();
                float hp = buf.readFloat();
                float maxHp = buf.readFloat();
                int level = buf.readVarInt();
                list.add(new MemberInfo(uuid, name, hp, maxHp, level));
            }
            boolean friendlyFire = !buf.isReadable() || buf.readBoolean();
            boolean xpShare = !buf.isReadable() || buf.readBoolean();
            return new PartySyncPayload(inParty, isLeader, leaderUuid, list, friendlyFire, xpShare);
        }
    }

    public record PartyInvitePayload(String inviterName) {
        public static final Identifier ID = new Identifier("saoui", "party_invite");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeString(inviterName);
            return buf;
        }

        public static PartyInvitePayload fromBuf(PacketByteBuf buf) {
            return new PartyInvitePayload(buf.readString());
        }
    }

    public record PartyActionPayload(int action, String targetName) {
        public static final Identifier ID = new Identifier("saoui", "party_action");

        public PacketByteBuf toBuf() {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(action);
            buf.writeString(targetName);
            return buf;
        }

        public static PartyActionPayload fromBuf(PacketByteBuf buf) {
            return new PartyActionPayload(buf.readVarInt(), buf.readString());
        }
    }
}
