package com.saoui.level;

import com.saoui.combat.SaoSwordSkill;
import com.saoui.config.SaoConfig;
import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.config.SaoConfigUpdatePayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Core formulas, player stat scaling, death penalty, and client syncing for the SAO level system (MC 1.20.1). */
public final class SaoLevelLogic {
    private SaoLevelLogic() {}

    public static final int MAX_LEVEL = 100;

    public static final UUID MAX_HEALTH_MODIFIER_ID = UUID.nameUUIDFromBytes("saoui:sao_level_max_health".getBytes(StandardCharsets.UTF_8));
    public static final UUID ATTACK_DAMAGE_MODIFIER_ID = UUID.nameUUIDFromBytes("saoui:sao_level_attack_damage".getBytes(StandardCharsets.UTF_8));
    public static final UUID ARMOR_MODIFIER_ID = UUID.nameUUIDFromBytes("saoui:sao_level_armor".getBytes(StandardCharsets.UTF_8));
    public static final UUID ARMOR_TOUGHNESS_MODIFIER_ID = UUID.nameUUIDFromBytes("saoui:sao_level_armor_toughness".getBytes(StandardCharsets.UTF_8));

    public static final double HP_PER_LEVEL = 1.0;
    public static final double MAX_BONUS_HP = 200.0;

    public static final double ATTACK_PER_LEVEL = 0.25;
    public static final double MAX_BONUS_ATTACK = 50.0;

    public static final double ARMOR_PER_LEVEL = 0.25;
    public static final double MAX_BONUS_ARMOR = 20.0;

    public static final double TOUGHNESS_PER_LEVEL = 0.10;
    public static final double MAX_BONUS_TOUGHNESS = 12.0;

    public static int xpForNextLevel(int level) {
        if (level >= MAX_LEVEL) return 0;
        int n = Math.max(0, level - 1);
        return 25 + 12 * n + (int) Math.round(1.35 * n * n);
    }

    public static int clampLevel(int level) {
        return MathHelper.clamp(level, 1, MAX_LEVEL);
    }

    public static double bonusMaxHealth(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * HP_PER_LEVEL, MAX_BONUS_HP);
    }

    public static double bonusAttackDamage(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * ATTACK_PER_LEVEL, MAX_BONUS_ATTACK);
    }

    public static double bonusArmor(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * ARMOR_PER_LEVEL, MAX_BONUS_ARMOR);
    }

    public static double bonusArmorToughness(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * TOUGHNESS_PER_LEVEL, MAX_BONUS_TOUGHNESS);
    }

    public static int computeDeathPenaltyLevel(int oldLevel) {
        int clamped = clampLevel(oldLevel);
        if (clamped <= 1) return 1;
        int loss = Math.max(1, Math.round(clamped * 0.25f));
        return Math.max(1, clamped - loss);
    }

    public static void applyPlayerStats(ServerPlayerEntity player, int level) {
        if (!SaoConfig.get().enableSaoLevelSystem) {
            applyAdditiveModifier(player, EntityAttributes.GENERIC_MAX_HEALTH, MAX_HEALTH_MODIFIER_ID, "sao_level_max_health", 0.0);
            applyAdditiveModifier(player, EntityAttributes.GENERIC_ATTACK_DAMAGE, ATTACK_DAMAGE_MODIFIER_ID, "sao_level_attack_damage", 0.0);
            applyAdditiveModifier(player, EntityAttributes.GENERIC_ARMOR, ARMOR_MODIFIER_ID, "sao_level_armor", 0.0);
            applyAdditiveModifier(player, EntityAttributes.GENERIC_ARMOR_TOUGHNESS, ARMOR_TOUGHNESS_MODIFIER_ID, "sao_level_armor_toughness", 0.0);
            if (player.getHealth() > player.getMaxHealth()) {
                player.setHealth(player.getMaxHealth());
            }
            return;
        }
        int clamped = clampLevel(level);
        applyAdditiveModifier(player, EntityAttributes.GENERIC_MAX_HEALTH, MAX_HEALTH_MODIFIER_ID, "sao_level_max_health", bonusMaxHealth(clamped));
        applyAdditiveModifier(player, EntityAttributes.GENERIC_ATTACK_DAMAGE, ATTACK_DAMAGE_MODIFIER_ID, "sao_level_attack_damage", bonusAttackDamage(clamped));
        applyAdditiveModifier(player, EntityAttributes.GENERIC_ARMOR, ARMOR_MODIFIER_ID, "sao_level_armor", bonusArmor(clamped));
        applyAdditiveModifier(player, EntityAttributes.GENERIC_ARMOR_TOUGHNESS, ARMOR_TOUGHNESS_MODIFIER_ID, "sao_level_armor_toughness", bonusArmorToughness(clamped));

        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void applyAdditiveModifier(ServerPlayerEntity player, EntityAttribute attr,
                                              UUID id, String name, double value) {
        EntityAttributeInstance inst = player.getAttributeInstance(attr);
        if (inst == null) return;
        inst.removeModifier(id);
        if (value > 0.0) {
            inst.addPersistentModifier(new EntityAttributeModifier(
                    id, name, value, EntityAttributeModifier.Operation.ADDITION));
        }
    }

    /** Returns true if {@code player} is an admin (OP level >= 2) or the singleplayer/LAN world host. */
    public static boolean canEditServerConfig(MinecraftServer server, ServerPlayerEntity player) {
        if (player == null) return false;
        if (player.hasPermissionLevel(2)) return true;
        return server != null && !server.isDedicated() && server.isHost(player.getGameProfile());
    }

    /** Handles a client request to update server-side SAO settings, strictly enforcing admin permission. */
    public static void handleServerConfigUpdate(MinecraftServer server, ServerPlayerEntity player,
                                                SaoConfigUpdatePayload payload) {
        if (server == null || player == null || payload == null) return;
        if (!canEditServerConfig(server, player)) {
            player.sendMessage(Text.translatable("saoui.settings.msg.no_permission"), false);
            syncConfig(player);
            return;
        }
        SaoConfig cfg = SaoConfig.get();
        cfg.enableSaoLevelSystem = payload.enableSaoLevelSystem();
        cfg.enableDeathLevelPenalty = payload.enableDeathLevelPenalty();
        cfg.enableMobScaling = payload.enableMobScaling();
        cfg.enableLootScaling = payload.enableLootScaling();
        cfg.enablePkCursor = payload.enablePkCursor();
        cfg.enableLastAttackBonus = payload.enableLastAttackBonus();
        cfg.enableSwordSkill = payload.enableSwordSkill();
        SaoConfig.save();
        applyConfigToServer(server);
    }

    public static void syncConfig(ServerPlayerEntity player) {
        if (player.networkHandler == null) return;
        if (!ServerPlayNetworking.canSend(player, SaoConfigSyncPayload.ID)) return;
        SaoConfig cfg = SaoConfig.get();
        boolean canEdit = canEditServerConfig(player.getServer(), player);
        ServerPlayNetworking.send(player, SaoConfigSyncPayload.ID, new SaoConfigSyncPayload(
                cfg.enableSaoLevelSystem,
                cfg.enableDeathLevelPenalty,
                cfg.enableMobScaling,
                cfg.enableLootScaling,
                cfg.enablePkCursor,
                cfg.enableLastAttackBonus,
                cfg.partyFriendlyFireProtection,
                cfg.partyXpShare,
                canEdit,
                cfg.enableSwordSkill
        ).toBuf());
    }

    public static void applyConfigToServer(MinecraftServer server) {
        if (!SaoConfig.get().enableSwordSkill) {
            SaoSwordSkill.clearAllAndBroadcast(server);
        }
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            SaoLevelHolder holder = (SaoLevelHolder) p;
            applyPlayerStats(p, holder.saoui$getLevel());
            syncConfig(p);
            sync(p);
        }
        for (ServerWorld sw : server.getWorlds()) {
            MobScaling.refreshWorld(sw);
        }
    }

    public static void sync(ServerPlayerEntity player) {
        if (player.networkHandler == null) return;
        if (!ServerPlayNetworking.canSend(player, SaoLevelPayload.ID)) return;
        SaoLevelHolder holder = (SaoLevelHolder) player;
        ServerPlayNetworking.send(player, SaoLevelPayload.ID,
                new SaoLevelPayload(holder.saoui$getLevel(), holder.saoui$getXp()).toBuf());
    }
}
