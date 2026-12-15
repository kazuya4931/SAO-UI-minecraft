package com.saoui.fx;

import net.minecraft.network.PacketByteBuf;

/** Server-to-client packet announcing a defeated celebration Boss and its hologram anchor. */
public record BossCelebrationPayload(
        int entityId,
        double bossX, double bossY, double bossZ,
        float boxW, float boxH,
        double celX, double celY, double celZ,
        boolean isDragon
) {
    public void write(PacketByteBuf buf) {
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
