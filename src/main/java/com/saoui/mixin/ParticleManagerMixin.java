package com.saoui.mixin;

import com.saoui.fx.ShatterEffect;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks Minecraft's {@link ParticleManager} to batch-render SAO 3D polygon shatter particles inside
 * the world particle pass (preserving depth occlusion, Fabulous graphics particle framebuffer target,
 * and visibility when HUD is hidden via F1) and clear tracked particles on world change.
 */
@Mixin(ParticleManager.class)
public abstract class ParticleManagerMixin {
    @Inject(
            method = "renderParticles",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/math/MatrixStack;pop()V")
    )
    private void saoui$renderShatterParticles(
            MatrixStack matrices,
            VertexConsumerProvider.Immediate vertexConsumers,
            LightmapTextureManager lightmapTextureManager,
            Camera camera,
            float tickDelta,
            CallbackInfo ci
    ) {
        ShatterEffect.renderWorldParticles(camera, tickDelta);
    }

    @Inject(method = "setWorld", at = @At("HEAD"))
    private void saoui$onSetWorld(@Nullable ClientWorld world, CallbackInfo ci) {
        ShatterEffect.clearParticles();
    }
}
