package com.saoui.level;

import com.saoui.config.SaoConfig;
import com.saoui.hud.SaoBanner;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;

/** Client-side cache of the local player's synced SAO level, EXP, and server gameplay mode flags. */
public final class SaoLevelClient {
    private SaoLevelClient() {}

    private static int level = 1;
    private static int xp = 0;
    private static boolean synced = false;
    private static boolean configSynced = false;
    private static boolean serverLevelSystemEnabled = true;
    private static boolean serverMobScalingEnabled = true;

    public static void update(int newLevel, int newXp) {
        int clamped = SaoLevelLogic.clampLevel(newLevel);
        int clampedXp = clamped >= SaoLevelLogic.MAX_LEVEL ? 0 : Math.max(0, newXp);
        if (synced && isLevelSystemEnabled() && clamped != level) {
            SaoBanner.showLevelChange(level, clamped);
        }
        level = clamped;
        xp = clampedXp;
        synced = true;
    }

    public static void updateConfig(boolean levelSystemEnabled, boolean mobScalingEnabled) {
        configSynced = true;
        serverLevelSystemEnabled = levelSystemEnabled;
        serverMobScalingEnabled = mobScalingEnabled;
    }

    /** Used when changing local config without an integrated server sync packet. */
    public static void refreshLocalFallback() {
        if (!configSynced) {
            SaoConfig cfg = SaoConfig.get();
            serverLevelSystemEnabled = cfg.enableSaoLevelSystem;
            serverMobScalingEnabled = cfg.enableSaoLevelSystem && cfg.enableMobScaling;
        }
    }

    public static void reset() {
        level = 1;
        xp = 0;
        synced = false;
        configSynced = false;
        SaoConfig cfg = SaoConfig.get();
        serverLevelSystemEnabled = cfg.enableSaoLevelSystem;
        serverMobScalingEnabled = cfg.enableSaoLevelSystem && cfg.enableMobScaling;
        SaoBanner.clear();
    }

    public static boolean isLevelSystemEnabled() {
        return configSynced ? serverLevelSystemEnabled : SaoConfig.get().enableSaoLevelSystem;
    }

    public static boolean isMobScalingEnabled() {
        if (configSynced) return serverMobScalingEnabled;
        SaoConfig cfg = SaoConfig.get();
        return cfg.enableSaoLevelSystem && cfg.enableMobScaling;
    }

    public static int getDisplayLevel(PlayerEntity player) {
        return (synced && isLevelSystemEnabled()) ? level : player.experienceLevel;
    }

    public static int getXp() {
        return xp;
    }

    public static int getXpToNext() {
        return SaoLevelLogic.xpForNextLevel(level);
    }

    public static boolean isMaxLevel() {
        return synced && isLevelSystemEnabled() && level >= SaoLevelLogic.MAX_LEVEL;
    }

    /** 0..1 EXP progress toward next SAO level (1.0 when at MAX_LEVEL; falls back to vanilla bar if unsynced/Pure UI). */
    public static float getExpProgress(PlayerEntity player) {
        if (!synced || !isLevelSystemEnabled()) return MathHelper.clamp(player.experienceProgress, 0f, 1f);
        if (level >= SaoLevelLogic.MAX_LEVEL) return 1f;
        int need = SaoLevelLogic.xpForNextLevel(level);
        return need <= 0 ? 1f : MathHelper.clamp((float) xp / need, 0f, 1f);
    }

    public static boolean isSynced() {
        return synced && isLevelSystemEnabled();
    }
}
