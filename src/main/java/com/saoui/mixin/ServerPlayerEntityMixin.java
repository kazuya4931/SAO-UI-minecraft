package com.saoui.mixin;

import com.saoui.config.SaoConfig;
import com.saoui.level.SaoCursorLogic;
import com.saoui.level.SaoLevelHolder;
import com.saoui.level.SaoLevelLogic;
import com.saoui.party.SaoPartyManager;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Persists and updates the independent SAO level (LV 1..100) and PK cursor status
 * (Green / Orange / Red + remaining 5-day ticks) on {@link ServerPlayerEntity}.
 */
@Mixin(ServerPlayerEntity.class)
public abstract class ServerPlayerEntityMixin implements SaoLevelHolder {
    @Unique
    private int saoui$level = 1;

    @Unique
    private int saoui$xp = 0;

    @Unique
    private int saoui$pkStatus = SaoCursorLogic.STATUS_GREEN;

    @Unique
    private int saoui$pkTicks = 0;

    @Override
    public int saoui$getLevel() {
        return saoui$level;
    }

    @Override
    public int saoui$getXp() {
        return saoui$xp;
    }

    @Override
    public void saoui$setLevelAndXp(int level, int xp) {
        this.saoui$level = SaoLevelLogic.clampLevel(level);
        this.saoui$xp = this.saoui$level >= SaoLevelLogic.MAX_LEVEL ? 0 : Math.max(0, xp);
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        SaoLevelLogic.applyPlayerStats(self, this.saoui$level);
    }

    @Override
    public int saoui$getPkStatus() {
        return saoui$pkStatus;
    }

    @Override
    public int saoui$getPkTicks() {
        return saoui$pkTicks;
    }

    @Override
    public void saoui$setPkState(int status, int remainingTicks) {
        if (status <= SaoCursorLogic.STATUS_GREEN || remainingTicks <= 0) {
            this.saoui$pkStatus = SaoCursorLogic.STATUS_GREEN;
            this.saoui$pkTicks = 0;
        } else {
            this.saoui$pkStatus = Math.min(status, SaoCursorLogic.STATUS_RED);
            this.saoui$pkTicks = remainingTicks;
        }
    }

    @Override
    public void saoui$addXp(int amount) {
        if (amount <= 0) return;
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (this.saoui$level >= SaoLevelLogic.MAX_LEVEL) {
            this.saoui$level = SaoLevelLogic.MAX_LEVEL;
            this.saoui$xp = 0;
            return;
        }
        this.saoui$xp += amount;
        int prevLevel = this.saoui$level;
        while (this.saoui$level < SaoLevelLogic.MAX_LEVEL) {
            int need = SaoLevelLogic.xpForNextLevel(this.saoui$level);
            if (need <= 0 || this.saoui$xp < need) break;
            this.saoui$xp -= need;
            this.saoui$level++;
        }
        if (this.saoui$level >= SaoLevelLogic.MAX_LEVEL) {
            this.saoui$level = SaoLevelLogic.MAX_LEVEL;
            this.saoui$xp = 0;
        }
        if (this.saoui$level != prevLevel) {
            float oldMax = self.getMaxHealth();
            SaoLevelLogic.applyPlayerStats(self, this.saoui$level);
            float gained = self.getMaxHealth() - oldMax;
            if (gained > 0f && self.isAlive()) {
                self.setHealth(Math.min(self.getMaxHealth(), self.getHealth() + gained));
            }
        }
        SaoLevelLogic.sync(self);
    }

    @Inject(method = "addExperience", at = @At("HEAD"))
    private void saoui$onAddExperience(int experience, CallbackInfo ci) {
        if (experience > 0 && SaoConfig.get().enableSaoLevelSystem) {
            saoui$addXp(experience);
            SaoPartyManager.shareSaoXp((ServerPlayerEntity) (Object) this, experience);
        }
    }

    @Inject(method = "writeCustomDataToNbt", at = @At("TAIL"))
    private void saoui$writeNbt(NbtCompound nbt, CallbackInfo ci) {
        nbt.putInt("saoui_level", this.saoui$level);
        nbt.putInt("saoui_xp", this.saoui$xp);
        nbt.putInt("saoui_pk_status", this.saoui$pkStatus);
        nbt.putInt("saoui_pk_ticks", this.saoui$pkTicks);
    }

    @Inject(method = "readCustomDataFromNbt", at = @At("TAIL"))
    private void saoui$readNbt(NbtCompound nbt, CallbackInfo ci) {
        if (nbt.contains("saoui_level")) {
            this.saoui$level = SaoLevelLogic.clampLevel(nbt.getInt("saoui_level"));
            this.saoui$xp = this.saoui$level >= SaoLevelLogic.MAX_LEVEL ? 0 : Math.max(0, nbt.getInt("saoui_xp"));
        } else {
            this.saoui$level = 1;
            this.saoui$xp = 0;
        }
        if (nbt.contains("saoui_pk_status")) {
            saoui$setPkState(nbt.getInt("saoui_pk_status"), nbt.getInt("saoui_pk_ticks"));
        } else {
            this.saoui$pkStatus = SaoCursorLogic.STATUS_GREEN;
            this.saoui$pkTicks = 0;
        }
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        SaoLevelLogic.applyPlayerStats(self, this.saoui$level);
    }

    @Inject(method = "copyFrom", at = @At("TAIL"))
    private void saoui$copyFrom(ServerPlayerEntity oldPlayer, boolean alive, CallbackInfo ci) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        SaoLevelHolder oldHolder = (SaoLevelHolder) oldPlayer;
        int oldLevel = SaoLevelLogic.clampLevel(oldHolder.saoui$getLevel());
        int oldXp = Math.max(0, oldHolder.saoui$getXp());

        // Preserve PK cursor status and remaining 5-day timer across respawn & dimension travel
        saoui$setPkState(oldHolder.saoui$getPkStatus(), oldHolder.saoui$getPkTicks());

        if (alive || !SaoConfig.get().enableSaoLevelSystem || !SaoConfig.get().enableDeathLevelPenalty) {
            this.saoui$level = oldLevel;
            this.saoui$xp = this.saoui$level >= SaoLevelLogic.MAX_LEVEL ? 0 : oldXp;
            SaoLevelLogic.applyPlayerStats(self, this.saoui$level);
            self.setHealth(alive ? Math.min(oldPlayer.getHealth(), self.getMaxHealth()) : self.getMaxHealth());
        } else {
            int newLevel = SaoLevelLogic.computeDeathPenaltyLevel(oldLevel);
            this.saoui$level = newLevel;
            this.saoui$xp = 0;
            SaoLevelLogic.applyPlayerStats(self, this.saoui$level);
            self.setHealth(self.getMaxHealth());
        }
    }
}
