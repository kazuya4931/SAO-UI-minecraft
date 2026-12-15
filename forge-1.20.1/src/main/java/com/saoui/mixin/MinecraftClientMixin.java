package com.saoui.mixin;

import com.saoui.combat.SaoSwordSkillClient;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Consumes the SAO Sword Skill weapon charge immediately after any left-click attack swing. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Inject(method = "doAttack", at = @At("TAIL"))
    private void saoui$afterLeftClickAttack(CallbackInfoReturnable<Boolean> cir) {
        SaoSwordSkillClient.onLeftClickAttack();
    }
}
