package com.saoui.config;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Server-to-client packet syncing all server-controlled SAO gameplay settings and admin edit status. */
public record SaoConfigSyncPayload(
        boolean enableSaoLevelSystem,
        boolean enableDeathLevelPenalty,
        boolean enableMobScaling,
        boolean enableLootScaling,
        boolean enablePkCursor,
        boolean enableLastAttackBonus,
        boolean defaultPartyFriendlyFireProtection,
        boolean defaultPartyXpShare,
        boolean canEditServerConfig,
        boolean enableSwordSkill
) {
    public static final Identifier ID = new Identifier("saoui", "config_sync");

    public PacketByteBuf toBuf() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(enableSaoLevelSystem);
        buf.writeBoolean(enableDeathLevelPenalty);
        buf.writeBoolean(enableMobScaling);
        buf.writeBoolean(enableLootScaling);
        buf.writeBoolean(enablePkCursor);
        buf.writeBoolean(enableLastAttackBonus);
        buf.writeBoolean(defaultPartyFriendlyFireProtection);
        buf.writeBoolean(defaultPartyXpShare);
        buf.writeBoolean(canEditServerConfig);
        buf.writeBoolean(enableSwordSkill);
        return buf;
    }

    public static SaoConfigSyncPayload fromBuf(PacketByteBuf buf) {
        boolean levelSys = buf.readBoolean();
        boolean deathPenalty = buf.isReadable() ? buf.readBoolean() : true;
        boolean mobScaling = buf.isReadable() ? buf.readBoolean() : true;
        boolean lootScaling = buf.isReadable() ? buf.readBoolean() : true;
        boolean pkCursor = buf.isReadable() ? buf.readBoolean() : true;
        boolean lastAttack = buf.isReadable() ? buf.readBoolean() : true;
        boolean defFf = buf.isReadable() ? buf.readBoolean() : true;
        boolean defXp = buf.isReadable() ? buf.readBoolean() : true;
        boolean canEdit = buf.isReadable() && buf.readBoolean();
        boolean swordSkill = !buf.isReadable() || buf.readBoolean();
        return new SaoConfigSyncPayload(
                levelSys, deathPenalty, mobScaling, lootScaling,
                pkCursor, lastAttack, defFf, defXp, canEdit, swordSkill
        );
    }
}
