package com.saoui.config;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Client-to-server packet sent by server admins (OP / host) to update server-side SAO gameplay settings. */
public record SaoConfigUpdatePayload(
        boolean enableSaoLevelSystem,
        boolean enableDeathLevelPenalty,
        boolean enableMobScaling,
        boolean enableLootScaling,
        boolean enablePkCursor,
        boolean enableLastAttackBonus,
        boolean enableSwordSkill
) {
    public static final Identifier ID = new Identifier("saoui", "config_update_c2s");

    public PacketByteBuf toBuf() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(enableSaoLevelSystem);
        buf.writeBoolean(enableDeathLevelPenalty);
        buf.writeBoolean(enableMobScaling);
        buf.writeBoolean(enableLootScaling);
        buf.writeBoolean(enablePkCursor);
        buf.writeBoolean(enableLastAttackBonus);
        buf.writeBoolean(enableSwordSkill);
        return buf;
    }

    public static SaoConfigUpdatePayload fromBuf(PacketByteBuf buf) {
        return new SaoConfigUpdatePayload(
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                !buf.isReadable() || buf.readBoolean()
        );
    }
}
