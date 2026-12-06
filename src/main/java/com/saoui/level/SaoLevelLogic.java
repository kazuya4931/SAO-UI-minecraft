package com.saoui.level;

import com.saoui.config.SaoConfig;
import com.saoui.config.SaoConfigSyncPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * Core formulas, player stat scaling (Max HP, Attack Damage, Armor, Armor Toughness),
 * death penalty, and client syncing for the independent SAO level system (LV 1..100).
 */
public final class SaoLevelLogic {
    private SaoLevelLogic() {}

    public static final int MAX_LEVEL = 100;

    public static final Identifier MAX_HEALTH_MODIFIER_ID = Identifier.of("saoui", "sao_level_max_health");
    public static final Identifier ATTACK_DAMAGE_MODIFIER_ID = Identifier.of("saoui", "sao_level_attack_damage");
    public static final Identifier ARMOR_MODIFIER_ID = Identifier.of("saoui", "sao_level_armor");
    public static final Identifier ARMOR_TOUGHNESS_MODIFIER_ID = Identifier.of("saoui", "sao_level_armor_toughness");

    public static final double HP_PER_LEVEL = 1.0;
    public static final double MAX_BONUS_HP = 200.0;

    public static final double ATTACK_PER_LEVEL = 0.25;
    public static final double MAX_BONUS_ATTACK = 50.0;

    public static final double ARMOR_PER_LEVEL = 0.25;
    public static final double MAX_BONUS_ARMOR = 20.0;

    public static final double TOUGHNESS_PER_LEVEL = 0.10;
    public static final double MAX_BONUS_TOUGHNESS = 12.0;

    /**
     * Challenging RPG XP curve required to advance from {@code level} to {@code level + 1}.
     * Significantly steeper than vanilla Minecraft (LV 1->2: 25 XP, LV 10->11: 242 XP,
     * LV 30->31: 1508 XP, LV 99->100: 14167 XP; ~497k total XP to reach LV 100).
     */
    public static int xpForNextLevel(int level) {
        if (level >= MAX_LEVEL) return 0;
        int n = Math.max(0, level - 1);
        return 25 + 12 * n + (int) Math.round(1.35 * n * n);
    }

    public static int clampLevel(int level) {
        return MathHelper.clamp(level, 1, MAX_LEVEL);
    }

    /** Gradual max health bonus: +1.0 max HP per level above LV 1 (at LV 100: +99 HP -> 119 max HP). */
    public static double bonusMaxHealth(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * HP_PER_LEVEL, MAX_BONUS_HP);
    }

    /** Gradual attack damage bonus: +0.25 per level above LV 1, stacking additively with held weapon/tool. */
    public static double bonusAttackDamage(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * ATTACK_PER_LEVEL, MAX_BONUS_ATTACK);
    }

    /** Gradual armor bonus: +0.25 per level above LV 1, stacking additively with equipped armor. */
    public static double bonusArmor(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * ARMOR_PER_LEVEL, MAX_BONUS_ARMOR);
    }

    /** Gradual armor toughness bonus: +0.10 per level above LV 1 so high-tier armor wearers still gain defense. */
    public static double bonusArmorToughness(int level) {
        return Math.min(Math.max(0, clampLevel(level) - 1) * TOUGHNESS_PER_LEVEL, MAX_BONUS_TOUGHNESS);
    }

    /** Death penalty: lose ~25% of current SAO level (at least 1 if above LV 1), never dropping below LV 1. */
    public static int computeDeathPenaltyLevel(int oldLevel) {
        int clamped = clampLevel(oldLevel);
        if (clamped <= 1) return 1;
        int loss = Math.max(1, Math.round(clamped * 0.25f));
        return Math.max(1, clamped - loss);
    }

    /** Applies or removes persistent SAO stat modifiers (Max HP, Attack Damage, Armor, Toughness) on the player. */
    public static void applyPlayerStats(ServerPlayerEntity player, int level) {
        if (!SaoConfig.get().enableSaoLevelSystem) {
            applyAdditiveModifier(player, EntityAttributes.MAX_HEALTH, MAX_HEALTH_MODIFIER_ID, 0.0);
            applyAdditiveModifier(player, EntityAttributes.ATTACK_DAMAGE, ATTACK_DAMAGE_MODIFIER_ID, 0.0);
            applyAdditiveModifier(player, EntityAttributes.ARMOR, ARMOR_MODIFIER_ID, 0.0);
            applyAdditiveModifier(player, EntityAttributes.ARMOR_TOUGHNESS, ARMOR_TOUGHNESS_MODIFIER_ID, 0.0);
            if (player.getHealth() > player.getMaxHealth()) {
                player.setHealth(player.getMaxHealth());
            }
            return;
        }
        int clamped = clampLevel(level);
        applyAdditiveModifier(player, EntityAttributes.MAX_HEALTH, MAX_HEALTH_MODIFIER_ID, bonusMaxHealth(clamped));
        applyAdditiveModifier(player, EntityAttributes.ATTACK_DAMAGE, ATTACK_DAMAGE_MODIFIER_ID, bonusAttackDamage(clamped));
        applyAdditiveModifier(player, EntityAttributes.ARMOR, ARMOR_MODIFIER_ID, bonusArmor(clamped));
        applyAdditiveModifier(player, EntityAttributes.ARMOR_TOUGHNESS, ARMOR_TOUGHNESS_MODIFIER_ID, bonusArmorToughness(clamped));

        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void applyAdditiveModifier(ServerPlayerEntity player, RegistryEntry<EntityAttribute> attr,
                                              Identifier id, double value) {
        EntityAttributeInstance inst = player.getAttributeInstance(attr);
        if (inst == null) return;
        if (value > 0.0) {
            inst.overwritePersistentModifier(new EntityAttributeModifier(
                    id, value, EntityAttributeModifier.Operation.ADD_VALUE));
        } else {
            inst.removeModifier(id);
        }
    }

    /** Syncs the server's active config flags (Pure UI Mode / Mob Scaling) to a client. */
    public static void syncConfig(ServerPlayerEntity player) {
        if (player.networkHandler == null) return;
        if (!ServerPlayNetworking.canSend(player, SaoConfigSyncPayload.ID)) return;
        SaoConfig cfg = SaoConfig.get();
        ServerPlayNetworking.send(player, new SaoConfigSyncPayload(
                cfg.enableSaoLevelSystem,
                cfg.enableSaoLevelSystem && cfg.enableMobScaling
        ));
    }

    /** Re-applies current config flags to all online players and loaded worlds (e.g. toggling Pure UI Mode live). */
    public static void applyConfigToServer(MinecraftServer server) {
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

    /** Syncs the player's SAO level and XP to their client if the client supports the payload. */
    public static void sync(ServerPlayerEntity player) {
        if (player.networkHandler == null) return;
        if (!ServerPlayNetworking.canSend(player, SaoLevelPayload.ID)) return;
        SaoLevelHolder holder = (SaoLevelHolder) player;
        ServerPlayNetworking.send(player, new SaoLevelPayload(holder.saoui$getLevel(), holder.saoui$getXp()));
    }
}
