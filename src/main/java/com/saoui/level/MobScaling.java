package com.saoui.level;

import com.saoui.config.SaoConfig;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;

import java.util.List;

/**
 * Scales hostile monsters and bosses (Max Health, Armor, Attack Damage) according to SAO level rules:
 * - Bosses (Ender Dragon, Wither, Warden, Elder Guardian, etc.): always match the highest SAO level player in the world.
 * - Overworld regular monsters within 128 blocks of world spawn: capped at LV 1..10 (locked at spawn).
 * - Overworld regular monsters outside 128 blocks of world spawn: randomized at spawn (locked),
 *   with higher-level monsters becoming more likely as the highest player within spawn range (128 blocks) levels up.
 * - Nether & End regular monsters: exempt from Overworld spawn cap / randomization; scale to highest player in range.
 */
public final class MobScaling {
    private MobScaling() {}

    public static final Identifier MOB_HP_ID = Identifier.of("saoui", "mob_scale_hp");
    public static final Identifier MOB_ARMOR_ID = Identifier.of("saoui", "mob_scale_armor");
    public static final Identifier MOB_DAMAGE_ID = Identifier.of("saoui", "mob_scale_damage");

    public static final double SPAWN_SAFE_RADIUS = 128.0;
    public static final int SPAWN_ZONE_MAX_LEVEL = 10;
    private static final double MOB_SPAWN_RANGE_SQ = 128.0 * 128.0;

    /** +5% base max health per SAO level above LV 1 (1-to-1 unique across LV 1..100). */
    public static double hpMultiplier(int saoLevel) {
        int clamped = SaoLevelLogic.clampLevel(saoLevel);
        return (clamped - 1) * 0.05;
    }

    /** +3.5% base attack damage per SAO level above LV 1 (up to +300%, i.e., 4x base attack). */
    public static double damageMultiplier(int saoLevel) {
        int clamped = SaoLevelLogic.clampLevel(saoLevel);
        return Math.min((clamped - 1) * 0.035, 3.0);
    }

    /** +0.20 flat armor per SAO level above LV 1 (up to +16.0 armor). */
    public static double armorBonus(int saoLevel) {
        int clamped = SaoLevelLogic.clampLevel(saoLevel);
        return Math.min((clamped - 1) * 0.20, 16.0);
    }

    /** Client-safe helper decoding a mob's synced SAO level from its MAX_HEALTH attribute modifier. */
    public static int readClientLevel(LivingEntity mob) {
        EntityAttributeInstance inst = mob.getAttributeInstance(EntityAttributes.MAX_HEALTH);
        if (inst == null) return 1;
        EntityAttributeModifier mod = inst.getModifier(MOB_HP_ID);
        if (mod == null) return 1;
        return SaoLevelLogic.clampLevel(1 + (int) Math.round(mod.value() / 0.05));
    }

    /** Highest SAO level among all online non-spectator players in the server/world. */
    public static int highestPlayerLevelInWorld(ServerWorld world) {
        List<ServerPlayerEntity> all = world.getServer().getPlayerManager().getPlayerList();
        int highest = 1;
        for (ServerPlayerEntity p : all) {
            if (p.isSpectator()) continue;
            int lvl = ((SaoLevelHolder) p).saoui$getLevel();
            if (lvl > highest) highest = lvl;
        }
        return SaoLevelLogic.clampLevel(highest);
    }

    /** Highest SAO level among non-spectator players within 128 blocks of {@code mob} (fallback: dimension/world highest). */
    public static int highestPlayerLevelInSpawnRange(ServerWorld world, LivingEntity mob) {
        List<ServerPlayerEntity> players = world.getPlayers();
        int highestNearby = 0;
        int highestInDim = 0;
        for (ServerPlayerEntity p : players) {
            if (p.isSpectator()) continue;
            int lvl = ((SaoLevelHolder) p).saoui$getLevel();
            if (lvl > highestInDim) highestInDim = lvl;
            if (p.squaredDistanceTo(mob) <= MOB_SPAWN_RANGE_SQ && lvl > highestNearby) {
                highestNearby = lvl;
            }
        }
        if (highestNearby > 0) return SaoLevelLogic.clampLevel(highestNearby);
        if (highestInDim > 0) return SaoLevelLogic.clampLevel(highestInDim);
        return highestPlayerLevelInWorld(world);
    }

    /**
     * Rolls a random mob level in [1, maxLevel] whose distribution shifts toward higher levels
     * as {@code maxLevel} grows (higher player level => greater chance of spawning high-level mobs).
     */
    public static int rollRandomMobLevel(Random random, int maxLevel) {
        int cap = SaoLevelLogic.clampLevel(maxLevel);
        if (cap <= 1) return 1;
        double t = (cap - 1) / (double) (SaoLevelLogic.MAX_LEVEL - 1);
        double exp = MathHelper.lerp(t, 1.45, 0.50);
        double weighted = Math.pow(random.nextDouble(), exp);
        return MathHelper.clamp(1 + (int) Math.floor(weighted * cap), 1, cap);
    }

    private static boolean isNearOverworldSpawn(ServerWorld world, LivingEntity mob) {
        BlockPos spawn = world.getSpawnPos();
        double dx = mob.getX() - (spawn.getX() + 0.5);
        double dz = mob.getZ() - (spawn.getZ() + 0.5);
        return (dx * dx + dz * dz) <= SPAWN_SAFE_RADIUS * SPAWN_SAFE_RADIUS;
    }

    /**
     * Resolves the effective SAO level for {@code mob}:
     * - Bosses: highest SAO level player in the world (always dynamic).
     * - Overworld regular monsters: rolled & locked once on spawn/load (capped at LV 10 within 128 blocks of spawn).
     * - Nether / End / other dimensions: exempt from Overworld rule (b), uses highest player in spawn range.
     */
    public static int resolveLevel(ServerWorld world, LivingEntity mob) {
        if (SaoEntities.isBoss(mob)) {
            return highestPlayerLevelInWorld(world);
        }

        if (world.getRegistryKey() == World.OVERWORLD) {
            SaoMobLevelHolder holder = (SaoMobLevelHolder) mob;
            int assigned = holder.saoui$getMobLevel();
            if (assigned > 0) {
                return SaoLevelLogic.clampLevel(assigned);
            }
            int maxNearby = highestPlayerLevelInSpawnRange(world, mob);
            int cap = isNearOverworldSpawn(world, mob)
                    ? Math.min(SPAWN_ZONE_MAX_LEVEL, maxNearby)
                    : maxNearby;
            int rolled = rollRandomMobLevel(mob.getRandom(), cap);
            holder.saoui$setMobLevel(rolled);
            return rolled;
        }

        // Nether, End, and other non-Overworld dimensions are exempt from rule (b)
        return highestPlayerLevelInSpawnRange(world, mob);
    }

    /** Returns the mob's effective SAO level for loot calculation (safe to call during death). */
    public static int getMobLevelForLoot(ServerWorld world, LivingEntity mob) {
        if (SaoEntities.isBoss(mob)) {
            return highestPlayerLevelInWorld(world);
        }
        int assigned = ((SaoMobLevelHolder) mob).saoui$getMobLevel();
        if (assigned > 0) {
            return SaoLevelLogic.clampLevel(assigned);
        }
        EntityAttributeInstance hpInst = mob.getAttributeInstance(EntityAttributes.MAX_HEALTH);
        if (hpInst != null) {
            EntityAttributeModifier mod = hpInst.getModifier(MOB_HP_ID);
            if (mod != null) {
                return SaoLevelLogic.clampLevel(1 + (int) Math.round(mod.value() / 0.05));
            }
        }
        return resolveLevel(world, mob);
    }

    /** Applies or updates scaling modifiers on a hostile mob / boss while preserving its current HP fraction. */
    public static void applyToMob(ServerWorld world, LivingEntity mob) {
        if (!SaoEntities.isScalableMob(mob) || !mob.isAlive()) return;
        EntityAttributeInstance hpInst = mob.getAttributeInstance(EntityAttributes.MAX_HEALTH);
        if (hpInst == null) return;

        SaoConfig cfg = SaoConfig.get();
        if (!cfg.enableSaoLevelSystem || !cfg.enableMobScaling) {
            if (hpInst.getModifier(MOB_HP_ID) == null) return;
            float oldMax = Math.max(1f, mob.getMaxHealth());
            float frac = MathHelper.clamp(mob.getHealth() / oldMax, 0f, 1f);
            applyModifier(mob, EntityAttributes.MAX_HEALTH, MOB_HP_ID, 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE);
            applyModifier(mob, EntityAttributes.ARMOR, MOB_ARMOR_ID, 0.0, EntityAttributeModifier.Operation.ADD_VALUE);
            applyModifier(mob, EntityAttributes.ATTACK_DAMAGE, MOB_DAMAGE_ID, 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE);
            if (mob.isAlive()) {
                float newMax = mob.getMaxHealth();
                mob.setHealth(MathHelper.clamp(frac * newMax, 1f, newMax));
            }
            return;
        }

        int level = resolveLevel(world, mob);
        double hpMult = hpMultiplier(level);
        EntityAttributeModifier existing = hpInst.getModifier(MOB_HP_ID);

        if (hpMult <= 0.0) {
            if (existing == null) return;
        } else if (existing != null && Math.abs(existing.value() - hpMult) < 1e-6) {
            return;
        }

        float oldMax = Math.max(1f, mob.getMaxHealth());
        float frac = MathHelper.clamp(mob.getHealth() / oldMax, 0f, 1f);

        applyModifier(mob, EntityAttributes.MAX_HEALTH, MOB_HP_ID, hpMult, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        applyModifier(mob, EntityAttributes.ARMOR, MOB_ARMOR_ID, armorBonus(level), EntityAttributeModifier.Operation.ADD_VALUE);
        applyModifier(mob, EntityAttributes.ATTACK_DAMAGE, MOB_DAMAGE_ID, damageMultiplier(level), EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE);

        if (mob.isAlive()) {
            float newMax = mob.getMaxHealth();
            mob.setHealth(MathHelper.clamp(frac * newMax, 1f, newMax));
        }
    }

    /**
     * Periodically refreshes Bosses (always tracks world's highest player) and Nether/End mobs.
     * Overworld regular monsters keep their spawn-rolled level once assigned.
     */
    public static void refreshWorld(ServerWorld world) {
        if (world.getServer().getPlayerManager().getPlayerList().isEmpty()) return;
        SaoConfig cfg = SaoConfig.get();
        boolean scalingActive = cfg.enableSaoLevelSystem && cfg.enableMobScaling;
        boolean overworld = world.getRegistryKey() == World.OVERWORLD;
        for (Entity e : world.iterateEntities()) {
            if (!(e instanceof LivingEntity le) || !SaoEntities.isScalableMob(le)) continue;
            if (scalingActive && overworld && !SaoEntities.isBoss(le) && ((SaoMobLevelHolder) le).saoui$getMobLevel() > 0) {
                continue;
            }
            applyToMob(world, le);
        }
    }

    private static void applyModifier(LivingEntity mob, RegistryEntry<EntityAttribute> attr,
                                      Identifier id, double value, EntityAttributeModifier.Operation op) {
        EntityAttributeInstance inst = mob.getAttributeInstance(attr);
        if (inst == null) return;
        if (value > 0.0) {
            inst.overwritePersistentModifier(new EntityAttributeModifier(id, value, op));
        } else {
            inst.removeModifier(id);
        }
    }
}
