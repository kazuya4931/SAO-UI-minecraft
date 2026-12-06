package com.saoui.mixin;

import com.saoui.level.SaoLootScaling;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.EnchantmentLevelBasedValue;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.loot.condition.RandomChanceWithEnchantedBonusLootCondition;
import net.minecraft.loot.context.LootContext;
import net.minecraft.loot.context.LootContextParameters;
import net.minecraft.registry.entry.RegistryEntry;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Boosts mob drop chance conditions with Looting support:
 * SAO level boosts the base drop chance up to 55% (untouched if already > 55%),
 * and the Looting enchantment bonus is preserved on top.
 */
@Mixin(RandomChanceWithEnchantedBonusLootCondition.class)
public abstract class RandomChanceWithEnchantedBonusLootConditionMixin {
    @Shadow
    @Final
    private float unenchantedChance;

    @Shadow
    @Final
    private EnchantmentLevelBasedValue enchantedChance;

    @Shadow
    @Final
    private RegistryEntry<Enchantment> enchantment;

    @Inject(method = "test(Lnet/minecraft/loot/context/LootContext;)Z", at = @At("HEAD"), cancellable = true)
    private void saoui$boostEnchantedChance(LootContext context, CallbackInfoReturnable<Boolean> cir) {
        if (!SaoLootScaling.isMobLootContext(context)) return;
        Entity attacker = context.get(LootContextParameters.ATTACKING_ENTITY);
        int enchLevel = attacker instanceof LivingEntity living
                ? EnchantmentHelper.getEquipmentLevel(this.enchantment, living)
                : 0;
        float lootingDelta = enchLevel > 0
                ? Math.max(0f, this.enchantedChance.getValue(enchLevel) - this.unenchantedChance)
                : 0f;
        float boosted = SaoLootScaling.boostChance(context, this.unenchantedChance, lootingDelta);
        cir.setReturnValue(context.getRandom().nextFloat() < boosted);
    }
}
