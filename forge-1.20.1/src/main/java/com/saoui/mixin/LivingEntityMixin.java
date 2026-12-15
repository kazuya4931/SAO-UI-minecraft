package com.saoui.mixin;

import com.saoui.config.SaoConfig;
import com.saoui.level.SaoEntities;
import com.saoui.level.SaoLootScaling;
import com.saoui.level.SaoMobLevelHolder;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * 1. Persists rolled SAO mob levels in NBT ({@code saoui_mob_level}) for Overworld regular monsters.
 * 2. Suppresses vanilla white death smoke particles when SAO polygon shatter is enabled.
 * 3. Wraps loot drop consumer in {@code dropLoot} to apply SAO level drop count bonuses.
 * (Damage scaling and PK cursor triggers are handled natively via Forge LivingHurtEvent / LivingDamageEvent.)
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
