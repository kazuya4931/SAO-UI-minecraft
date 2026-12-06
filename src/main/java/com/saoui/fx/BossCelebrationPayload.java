package com.saoui.fx;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Server-to-client packet announcing a defeated celebration Boss and its hologram anchor. */
public record BossCelebrationPayload(
        int entityId,
        double bossX, double bossY, double bossZ,
        float boxW, float boxH,
        double celX, double celY, double celZ,
        boolean isDragon
) {
    public static final Identifier ID = new Identifier("saoui", "boss_celebration");

    public PacketByteBuf toBuf() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(entityId);
        buf.writeDouble(bossX);
        buf.writeDouble(bossY);
        buf.writeDouble(bossZ);
        buf.writeFloat(boxW);
        buf.writeFloat(boxH);
        buf.writeDouble(celX);
        buf.writeDouble(celY);
        buf.writeDouble(celZ);
        buf.writeBoolean(isDragon);
        return buf;
    }

    public static BossCelebrationPayload fromBuf(PacketByteBuf buf) {
        return new BossCelebrationPayload(
                buf.readInt(),
                buf.readDouble(), buf.readDouble(), buf.readDouble(),
                buf.readFloat(), buf.readFloat(),
                buf.readDouble(), buf.readDouble(), buf.readDouble(),
                buf.readBoolean()
        );
    }
}
