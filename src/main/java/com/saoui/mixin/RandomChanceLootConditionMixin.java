package com.saoui.mixin;

import com.saoui.level.SaoLootScaling;
import net.minecraft.loot.condition.RandomChanceLootCondition;
import net.minecraft.loot.context.LootContext;
import net.minecraft.loot.provider.number.LootNumberProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Boosts mob drop chance conditions toward 55% based on the mob's SAO level (chances > 55% untouched). */
@Mixin(RandomChanceLootCondition.class)
public abstract class RandomChanceLootConditionMixin {
    @Shadow
    @Final
    private LootNumberProvider chance;

    @Inject(method = "test(Lnet/minecraft/loot/context/LootContext;)Z", at = @At("HEAD"), cancellable = true)
    private void saoui$boostChance(LootContext context, CallbackInfoReturnable<Boolean> cir) {
        if (!SaoLootScaling.isMobLootContext(context)) return;
        float base = this.chance.nextFloat(context);
        float boosted = SaoLootScaling.boostChance(context, base, 0f);
        cir.setReturnValue(context.getRandom().nextFloat() < boosted);
    }
}
