package com.saoui.mixin;

import com.saoui.combat.SaoSwordSkill;
import com.saoui.config.SaoConfig;
import com.saoui.level.MobScaling;
import com.saoui.level.SaoCursorLogic;
import com.saoui.level.SaoEntities;
import com.saoui.level.SaoLevelHolder;
import com.saoui.level.SaoLevelLogic;
import com.saoui.level.SaoLootScaling;
import com.saoui.level.SaoMobLevelHolder;
import com.saoui.party.SaoPartyManager;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;

/**
 * 1. Persists rolled SAO mob levels in NBT ({@code saoui_mob_level}) for Overworld regular monsters.
 * 2. Applies the player's SAO level attack bonus to ranged weapons without double-applying to melee.
 * 3. Scales indirect/ranged monster attacks and non-attribute boss attacks according to their SAO level.
 * 4. Suppresses vanilla white death smoke particles when SAO polygon shatter is enabled.
 * 5. Wraps loot drop consumer in {@code dropLoot} to apply SAO level drop count bonuses.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin implements SaoMobLevelHolder {
    @Unique
    private int saoui$mobLevel = 0;

    @Override
    public int saoui$getMobLevel() {
        return saoui$mobLevel;
    }

    @Override
    public void saoui$setMobLevel(int level) {
        this.saoui$mobLevel = Math.max(0, level);
    }

    @Inject(method = "writeCustomDataToNbt", at = @At("TAIL"))
    private void saoui$writeMobLevel(NbtCompound nbt, CallbackInfo ci) {
        if (this.saoui$mobLevel > 0) {
            nbt.putInt("saoui_mob_level", this.saoui$mobLevel);
        }
    }

    @Inject(method = "readCustomDataFromNbt", at = @At("TAIL"))
    private void saoui$readMobLevel(NbtCompound nbt, CallbackInfo ci) {
        if (nbt.contains("saoui_mob_level")) {
            this.saoui$mobLevel = Math.max(0, nbt.getInt("saoui_mob_level"));
        }
    }

    @ModifyVariable(
            method = "damage(Lnet/minecraft/entity/damage/DamageSource;F)Z",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private float saoui$scaleDamage(float amount, DamageSource source) {
        if (amount <= 0f) return amount;
        LivingEntity self = (LivingEntity) (Object) this;
        if (!(self.getWorld() instanceof ServerWorld world)) return amount;

        boolean isDirect = source.getSource() == source.getAttacker();

        // SAO Sword Skill charged melee attack (x1.25 damage, stacks with vanilla critical hit)
        if (isDirect
                && source.isOf(DamageTypes.PLAYER_ATTACK)
                && source.getAttacker() instanceof ServerPlayerEntity player) {
            float mult = SaoSwordSkill.consumeMeleeMultiplier(player, self);
            return mult != 1.0f ? (amount * mult) : amount;
        }

        // Player ranged weapon bonus (bow, crossbow, fireworks, thrown trident, etc.)
        if (!isDirect
                && source.getSource() instanceof ProjectileEntity
                && source.getAttacker() instanceof ServerPlayerEntity player) {
            if (!SaoConfig.get().enableSaoLevelSystem) return amount;
            int lvl = ((SaoLevelHolder) player).saoui$getLevel();
            double bonus = SaoLevelLogic.bonusAttackDamage(lvl);
            if (bonus > 0.0) {
                double chargeFactor = Math.min(1.0, amount / 6.0);
                return (float) (amount + bonus * chargeFactor);
            }
            return amount;
        }

        // Monster / boss indirect or non-attribute damage scaling
        if (source.getAttacker() instanceof LivingEntity attacker && SaoEntities.isScalableMob(attacker)) {
            SaoConfig cfg = SaoConfig.get();
            if (!cfg.enableSaoLevelSystem || !cfg.enableMobScaling) return amount;
            if (!isDirect || attacker.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE) == null) {
                int lvl = MobScaling.resolveLevel(world, attacker);
                double mult = MobScaling.damageMultiplier(lvl);
                if (mult > 0.0) {
                    return (float) (amount * (1.0 + mult));
                }
            }
        }
        return amount;
    }

    /** Player attacks another Green non-teammate player -> Orange cursor for 5 in-game days. */
    @Inject(method = "damage(Lnet/minecraft/entity/damage/DamageSource;F)Z", at = @At("RETURN"))
    private void saoui$afterDamage(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue() || amount <= 0f || !SaoConfig.get().enablePkCursor) return;
        LivingEntity self = (LivingEntity) (Object) this;
        if (self instanceof ServerPlayerEntity victim
                && source.getAttacker() instanceof ServerPlayerEntity attacker
                && !attacker.getUuid().equals(victim.getUuid())) {
            if (SaoPartyManager.areTeammates(attacker.getUuid(), victim.getUuid())) return;
            int victimStatus = ((SaoLevelHolder) victim).saoui$getPkStatus();
            if (victimStatus != SaoCursorLogic.STATUS_GREEN) return;
            SaoCursorLogic.onPlayerAttackedPlayer(attacker.getServer(), attacker);
        }
    }

    /** Suppress vanilla white death smoke (POOF) particles when SAO polygon shatter is enabled. */
    @Inject(method = "handleStatus", at = @At("HEAD"), cancellable = true)
    private void saoui$cancelDeathSmoke(byte status, CallbackInfo ci) {
        if (status == EntityStatuses.ADD_DEATH_PARTICLES && SaoConfig.get().enableShatterEffect) {
            ci.cancel();
        }
    }

    /** Wraps the loot drop consumer in {@code dropLoot} to apply SAO level drop count bonuses. */
    @ModifyArg(
            method = "dropLoot",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/loot/LootTable;generateLoot(Lnet/minecraft/loot/context/LootContextParameterSet;JLjava/util/function/Consumer;)V"
            ),
            index = 2
    )
    private Consumer<ItemStack> saoui$wrapLootDropConsumer(Consumer<ItemStack> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SaoEntities.isScalableMob(self) || !(self.getWorld() instanceof ServerWorld world)) {
            return original;
        }
        return stack -> {
            SaoLootScaling.boostDropStack(world, self, stack);
            original.accept(stack);
        };
    }
}
