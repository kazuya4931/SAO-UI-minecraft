package com.saoui.fx;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleTextureSheet;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.world.ClientWorld;
import org.joml.Vector3f;

/**
 * A genuine Minecraft {@link Particle} representing a single tumbling 3D SAO crystal polygon shard.
 * Managed by {@link net.minecraft.client.particle.ParticleManager} (ticks only while unpaused,
 * clears on world change, counted in F3 particle stats) and batch-rendered in true 3D world space
 * during Forge's {@code RenderLevelStageEvent.Stage.AFTER_PARTICLES} with full depth testing against blocks and entities.
 */
public final class ShatterShardParticle extends Particle {
    final Vector3f a;
    final Vector3f b;
    final Vector3f c;
    final Vector3f axis;
    final float drag;
    final float driftY;
    final float spin;
    final float phase;
    final int brightColor;
    final int darkColor;
    final int glowColor;

    // Scratch sort key updated per frame during back-to-front translucent sorting
    double camSqDist;

    public ShatterShardParticle(
            ClientWorld world,
            double x, double y, double z,
            double vx, double vy, double vz,
            float drag, float driftY,
            Vector3f a, Vector3f b, Vector3f c,
            Vector3f axis, float spin, float phase,
            int maxAge,
            int brightColor, int darkColor, int glowColor
    ) {
        super(world, x, y, z);
        this.velocityX = vx;
        this.velocityY = vy;
        this.velocityZ = vz;
        this.drag = drag;
        this.driftY = driftY;
        this.a = a;
        this.b = b;
        this.c = c;
        this.axis = axis;
        this.spin = spin;
        this.phase = phase;
        this.maxAge = maxAge;
        this.brightColor = brightColor;
        this.darkColor = darkColor;
        this.glowColor = glowColor;
        this.collidesWithWorld = false;
        this.gravityStrength = 0f;
    }

    @Override
    public void tick() {
        this.prevPosX = this.x;
        this.prevPosY = this.y;
        this.prevPosZ = this.z;
        this.prevAngle = this.angle;
        if (this.age++ >= this.maxAge) {
            this.markDead();
            return;
        }
        this.x += this.velocityX;
        this.y += this.velocityY;
        this.z += this.velocityZ;
        this.velocityX *= this.drag;
        this.velocityY = this.velocityY * this.drag + this.driftY;
        this.velocityZ *= this.drag;
        this.angle += this.spin;
    }

    @Override
    public void buildGeometry(VertexConsumer vertexConsumer, Camera camera, float tickDelta) {
        // Rendered in a single world-space batched pass from RenderLevelStageEvent.Stage.AFTER_PARTICLES via ShatterEffect.renderWorldParticles.
    }

    @Override
    public ParticleTextureSheet getType() {
        return ParticleTextureSheet.NO_RENDER;
    }

    double prevX() { return this.prevPosX; }
    double prevY() { return this.prevPosY; }
    double prevZ() { return this.prevPosZ; }
    double curX() { return this.x; }
    double curY() { return this.y; }
    double curZ() { return this.z; }
    float prevSpinAngle() { return this.prevAngle; }
    float curSpinAngle() { return this.angle; }
    int curAge() { return this.age; }
    int lifeTicks() { return this.maxAge; }
}
