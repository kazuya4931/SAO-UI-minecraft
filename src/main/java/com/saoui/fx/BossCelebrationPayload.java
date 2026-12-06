package com.saoui.fx;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Server-to-client packet announcing a defeated celebration Boss, its world bounding box center/size
 * (for the SAO glowing grid, light beams, and 10s luminous shatter), and the celebration banner anchor.
 */
public record BossCelebrationPayload(
        int entityId,
        double bossX, double bossY, double bossZ,
        float boxW, float boxH,
        double celX, double celY, double celZ,
        boolean isDragon
) implements CustomPayload {
    public static final CustomPayload.Id<BossCelebrationPayload> ID =
            new CustomPayload.Id<>(Identifier.of("saoui", "boss_celebration"));

    public static final PacketCodec<ByteBuf, BossCelebrationPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeInt(p.entityId);
                buf.writeDouble(p.bossX);
                buf.writeDouble(p.bossY);
                buf.writeDouble(p.bossZ);
                buf.writeFloat(p.boxW);
                buf.writeFloat(p.boxH);
                buf.writeDouble(p.celX);
                buf.writeDouble(p.celY);
                buf.writeDouble(p.celZ);
                buf.writeBoolean(p.isDragon);
            },
            buf -> new BossCelebrationPayload(
                    buf.readInt(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(), buf.readFloat(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readBoolean()
            )
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
