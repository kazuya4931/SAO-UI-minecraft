package com.saoui.level;

import com.saoui.config.SaoConfig;
import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.config.SaoConfigUpdatePayload;
import com.saoui.hud.SaoBanner;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.MathHelper;

/** Client-side cache of the local player's synced SAO level, EXP, and server gameplay settings. */
public final class SaoLevelClient {
    private SaoLevelClient() {}

    private static int level = 1;
    private static int xp = 0;
    private static boolean synced = false;
    private static boolean configSynced = false;

    private static boolean serverLevelSystemEnabled = true;
    private static boolean serverDeathLevelPenalty = true;
    private static boolean serverMobScaling = true;
    private static boolean serverLootScaling = true;
    private static boolean serverPkCursor = true;
    private static boolean serverLastAttackBonus = true;
    private static boolean serverSwordSkill = true;
    private static boolean serverDefaultPartyFriendlyFire = true;
    private static boolean serverDefaultPartyXpShare = true;
    private static boolean serverCanEditConfig = false;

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

    public static void updateConfig(SaoConfigSyncPayload payload) {
        if (payload == null) return;
        configSynced = true;
        serverLevelSystemEnabled = payload.enableSaoLevelSystem();
        serverDeathLevelPenalty = payload.enableDeathLevelPenalty();
        serverMobScaling = payload.enableMobScaling();
        serverLootScaling = payload.enableLootScaling();
        serverPkCursor = payload.enablePkCursor();
        serverLastAttackBonus = payload.enableLastAttackBonus();
        serverSwordSkill = payload.enableSwordSkill();
        serverDefaultPartyFriendlyFire = payload.defaultPartyFriendlyFireProtection();
        serverDefaultPartyXpShare = payload.defaultPartyXpShare();
        serverCanEditConfig = payload.canEditServerConfig();
    }

    /** Used when changing local config without an integrated server sync packet. */
    public static void refreshLocalFallback() {
        if (!configSynced) {
            SaoConfig cfg = SaoConfig.get();
            serverLevelSystemEnabled = cfg.enableSaoLevelSystem;
            serverDeathLevelPenalty = cfg.enableDeathLevelPenalty;
            serverMobScaling = cfg.enableMobScaling;
            serverLootScaling = cfg.enableLootScaling;
            serverPkCursor = cfg.enablePkCursor;
            serverLastAttackBonus = cfg.enableLastAttackBonus;
            serverSwordSkill = cfg.enableSwordSkill;
            serverDefaultPartyFriendlyFire = cfg.partyFriendlyFireProtection;
            serverDefaultPartyXpShare = cfg.partyXpShare;
        }
    }

    public static void reset() {
        level = 1;
        xp = 0;
        synced = false;
        configSynced = false;
        serverCanEditConfig = false;
        SaoConfig cfg = SaoConfig.get();
        serverLevelSystemEnabled = cfg.enableSaoLevelSystem;
        serverDeathLevelPenalty = cfg.enableDeathLevelPenalty;
        serverMobScaling = cfg.enableMobScaling;
        serverLootScaling = cfg.enableLootScaling;
        serverPkCursor = cfg.enablePkCursor;
        serverLastAttackBonus = cfg.enableLastAttackBonus;
        serverSwordSkill = cfg.enableSwordSkill;
        serverDefaultPartyFriendlyFire = cfg.partyFriendlyFireProtection;
        serverDefaultPartyXpShare = cfg.partyXpShare;
        SaoBanner.clear();
    }

    /** Returns true if the local player is allowed to edit SAO server-side gameplay settings (admin/OP or SP host). */
    public static boolean canEditServerConfig(MinecraftClient client) {
        if (client == null) return false;
        if (client.isIntegratedServerRunning()) return true;
        if (client.player != null) {
            return client.player.hasPermissionLevel(2);
        }
        return configSynced && serverCanEditConfig;
    }

    /** Applies updated server-side settings from an admin client (directly in SP, or via C2S packet on MP). */
    public static void applyServerConfigChange(MinecraftClient client,
                                               boolean levelSys,
                                               boolean deathPenalty,
                                               boolean mobScaling,
                                               boolean lootScaling,
                                               boolean pkCursor,
                                               boolean lastAttack,
                                               boolean swordSkill) {
        if (!canEditServerConfig(client)) return;

        configSynced = true;
        serverLevelSystemEnabled = levelSys;
        serverDeathLevelPenalty = deathPenalty;
        serverMobScaling = mobScaling;
        serverLootScaling = lootScaling;
        serverPkCursor = pkCursor;
        serverLastAttackBonus = lastAttack;
        serverSwordSkill = swordSkill;

        if (client.isIntegratedServerRunning() && client.getServer() != null) {
            SaoConfig cfg = SaoConfig.get();
            cfg.enableSaoLevelSystem = levelSys;
            cfg.enableDeathLevelPenalty = deathPenalty;
            cfg.enableMobScaling = mobScaling;
            cfg.enableLootScaling = lootScaling;
            cfg.enablePkCursor = pkCursor;
            cfg.enableLastAttackBonus = lastAttack;
            cfg.enableSwordSkill = swordSkill;
            SaoConfig.save();
            MinecraftServer server = client.getServer();
            server.execute(() -> SaoLevelLogic.applyConfigToServer(server));
            return;
        }

        if (ClientPlayNetworking.canSend(SaoConfigUpdatePayload.ID)) {
            ClientPlayNetworking.send(SaoConfigUpdatePayload.ID, new SaoConfigUpdatePayload(
                    levelSys, deathPenalty, mobScaling, lootScaling, pkCursor, lastAttack, swordSkill
            ).toBuf());
        }
    }

    public static boolean isPureUiMode() {
        return !isLevelSystemEnabled();
    }

    public static boolean isLevelSystemEnabled() {
        return configSynced ? serverLevelSystemEnabled : SaoConfig.get().enableSaoLevelSystem;
    }

    public static boolean isDeathLevelPenaltyEnabled() {
        return configSynced ? serverDeathLevelPenalty : SaoConfig.get().enableDeathLevelPenalty;
    }

    public static boolean isMobScalingSettingEnabled() {
        return configSynced ? serverMobScaling : SaoConfig.get().enableMobScaling;
    }

    public static boolean isMobScalingEnabled() {
        return isLevelSystemEnabled() && isMobScalingSettingEnabled();
    }

    public static boolean isLootScalingEnabled() {
        return configSynced ? serverLootScaling : SaoConfig.get().enableLootScaling;
    }

    public static boolean isPkCursorEnabled() {
        return configSynced ? serverPkCursor : SaoConfig.get().enablePkCursor;
    }

    public static boolean isLastAttackBonusEnabled() {
        return configSynced ? serverLastAttackBonus : SaoConfig.get().enableLastAttackBonus;
    }

    public static boolean isSwordSkillEnabled() {
        return configSynced ? serverSwordSkill : SaoConfig.get().enableSwordSkill;
    }

    public static boolean isDefaultPartyFriendlyFireProtection() {
        return configSynced ? serverDefaultPartyFriendlyFire : SaoConfig.get().partyFriendlyFireProtection;
    }

    public static boolean isDefaultPartyXpShare() {
        return configSynced ? serverDefaultPartyXpShare : SaoConfig.get().partyXpShare;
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
