package com.saoui.fx;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleTextureSheet;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.world.ClientWorld;

/**
 * A genuine Minecraft {@link Particle} representing the initial luminous burst flash when a mob or boss shatters.
 * Managed by {@link net.minecraft.client.particle.ParticleManager} and batch-rendered as a smooth
 * camera-facing radial 3D glow disc with depth testing so blocks properly occlude it.
 */
public final class ShatterFlashParticle extends Particle {
    final float radius;
    final boolean boss;

    public ShatterFlashParticle(ClientWorld world, double x, double y, double z, float radius, int maxAge, boolean boss) {
        super(world, x, y, z);
        this.radius = radius;
        this.maxAge = maxAge;
        this.boss = boss;
        this.collidesWithWorld = false;
        this.gravityStrength = 0f;
    }

    @Override
    public void tick() {
        this.prevPosX = this.x;
        this.prevPosY = this.y;
        this.prevPosZ = this.z;
        if (this.age++ >= this.maxAge) {
            this.markDead();
        }
    }

    @Override
    public void buildGeometry(VertexConsumer vertexConsumer, Camera camera, float tickDelta) {
        // Rendered in a single world-space batched pass from RenderLevelStageEvent.Stage.AFTER_PARTICLES via ShatterEffect.renderWorldParticles.
    }

    @Override
    public ParticleTextureSheet getType() {
        return ParticleTextureSheet.NO_RENDER;
    }

    double curX() { return this.x; }
    double curY() { return this.y; }
    double curZ() { return this.z; }
    int curAge() { return this.age; }
    int lifeTicks() { return this.maxAge; }
}
