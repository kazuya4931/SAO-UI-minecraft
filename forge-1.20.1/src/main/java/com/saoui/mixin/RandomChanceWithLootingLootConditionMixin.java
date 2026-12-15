package com.saoui.mixin;

import com.saoui.level.SaoLootScaling;
import net.minecraft.loot.condition.RandomChanceWithLootingLootCondition;
import net.minecraft.loot.context.LootContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Boosts mob drop chance conditions with Forge LootingLevelEvent support based on the mob's SAO level (MC 1.20.1). */
@Mixin(RandomChanceWithLootingLootCondition.class)
public abstract class RandomChanceWithLootingLootConditionMixin {
    @Shadow
    @Final
    private float chance;

    @Shadow
    @Final
    private float lootingMultiplier;

    @Inject(method = "test(Lnet/minecraft/loot/context/LootContext;)Z", at = @At("HEAD"), cancellable = true)
    private void saoui$boostLootingChance(LootContext context, CallbackInfoReturnable<Boolean> cir) {
        if (!SaoLootScaling.isMobLootContext(context)) return;
        int looting = context.getLootingModifier();
        float lootingDelta = Math.max(0f, looting * this.lootingMultiplier);
        float boosted = SaoLootScaling.boostChance(context, this.chance, lootingDelta);
        cir.setReturnValue(context.getRandom().nextFloat() < boosted);
    }
}
