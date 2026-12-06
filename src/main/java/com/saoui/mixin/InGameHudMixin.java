package com.saoui.mixin;

import com.saoui.fx.BossCelebration;
import com.saoui.fx.ShatterEffect;
import com.saoui.hud.MobBars;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hide vanilla hearts / armor / food / air and top-right status effect icons; render world-anchored overlays under HUD. */
@Mixin(InGameHud.class)
public abstract class InGameHudMixin {
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/hud/InGameHud;renderCrosshair(Lnet/minecraft/client/gui/DrawContext;)V"))
    private void saoui$renderWorldOverlay(DrawContext context, float tickDelta, CallbackInfo ci) {
        if (MinecraftClient.getInstance().options.hudHidden) return;
        ShatterEffect.render(context, tickDelta);
        MobBars.render(context, tickDelta);
        BossCelebration.render(context);
    }

    @Inject(method = "renderStatusBars", at = @At("HEAD"), cancellable = true)
    private void saoui$hideStatusBars(DrawContext context, CallbackInfo ci) {
        ci.cancel();
    }

    @Inject(method = "renderStatusEffectOverlay", at = @At("HEAD"), cancellable = true)
    private void saoui$hideStatusEffects(DrawContext context, CallbackInfo ci) {
        ci.cancel();
    }
}
