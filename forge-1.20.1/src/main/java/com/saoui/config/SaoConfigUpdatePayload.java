package com.saoui.config;

import net.minecraft.network.PacketByteBuf;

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
    public void write(PacketByteBuf buf) {
        buf.writeBoolean(enableSaoLevelSystem);
        buf.writeBoolean(enableDeathLevelPenalty);
        buf.writeBoolean(enableMobScaling);
        buf.writeBoolean(enableLootScaling);
        buf.writeBoolean(enablePkCursor);
        buf.writeBoolean(enableLastAttackBonus);
        buf.writeBoolean(enableSwordSkill);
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
