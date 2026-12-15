package com.saoui.level;

import com.saoui.config.SaoConfig;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** Scales hostile monsters and bosses according to SAO level rules (MC 1.20.1). */
public final class MobScaling {
    private MobScaling() {}

    public static final UUID MOB_HP_ID = UUID.nameUUIDFromBytes("saoui:mob_scale_hp".getBytes(StandardCharsets.UTF_8));
    public static final UUID MOB_ARMOR_ID = UUID.nameUUIDFromBytes("saoui:mob_scale_armor".getBytes(StandardCharsets.UTF_8));
    public static final UUID MOB_DAMAGE_ID = UUID.nameUUIDFromBytes("saoui:mob_scale_damage".getBytes(StandardCharsets.UTF_8));

    public static final double SPAWN_SAFE_RADIUS = 128.0;
    public static final int SPAWN_ZONE_MAX_LEVEL = 10;
    private static final double MOB_SPAWN_RANGE_SQ = 128.0 * 128.0;

    public static double hpMultiplier(int saoLevel) {
        int clamped = SaoLevelLogic.clampLevel(saoLevel);
        return (clamped - 1) * 0.05;
    }

    public static double damageMultiplier(int saoLevel) {
        int clamped = SaoLevelLogic.clampLevel(saoLevel);
        return Math.min((clamped - 1) * 0.035, 3.0);
    }

    public static double armorBonus(int saoLevel) {
        int clamped = SaoLevelLogic.clampLevel(saoLevel);
        return Math.min((clamped - 1) * 0.20, 16.0);
    }

    public static int readClientLevel(LivingEntity mob) {
        EntityAttributeInstance inst = mob.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (inst == null) return 1;
        EntityAttributeModifier mod = inst.getModifier(MOB_HP_ID);
        if (mod == null) return 1;
        return SaoLevelLogic.clampLevel(1 + (int) Math.round(mod.getValue() / 0.05));
    }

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

        return highestPlayerLevelInSpawnRange(world, mob);
    }

    public static int getMobLevelForLoot(ServerWorld world, LivingEntity mob) {
        if (SaoEntities.isBoss(mob)) {
            return highestPlayerLevelInWorld(world);
        }
        int assigned = ((SaoMobLevelHolder) mob).saoui$getMobLevel();
        if (assigned > 0) {
            return SaoLevelLogic.clampLevel(assigned);
        }
        EntityAttributeInstance hpInst = mob.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hpInst != null) {
            EntityAttributeModifier mod = hpInst.getModifier(MOB_HP_ID);
            if (mod != null) {
                return SaoLevelLogic.clampLevel(1 + (int) Math.round(mod.getValue() / 0.05));
            }
        }
        return resolveLevel(world, mob);
    }

    public static void applyToMob(ServerWorld world, LivingEntity mob) {
        if (!SaoEntities.isScalableMob(mob) || !mob.isAlive()) return;
        EntityAttributeInstance hpInst = mob.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hpInst == null) return;

        SaoConfig cfg = SaoConfig.get();
        if (!cfg.enableSaoLevelSystem || !cfg.enableMobScaling) {
            if (hpInst.getModifier(MOB_HP_ID) == null) return;
            float oldMax = Math.max(1f, mob.getMaxHealth());
            float frac = MathHelper.clamp(mob.getHealth() / oldMax, 0f, 1f);
            applyModifier(mob, EntityAttributes.GENERIC_MAX_HEALTH, MOB_HP_ID, "mob_scale_hp", 0.0, EntityAttributeModifier.Operation.MULTIPLY_BASE);
            applyModifier(mob, EntityAttributes.GENERIC_ARMOR, MOB_ARMOR_ID, "mob_scale_armor", 0.0, EntityAttributeModifier.Operation.ADDITION);
            applyModifier(mob, EntityAttributes.GENERIC_ATTACK_DAMAGE, MOB_DAMAGE_ID, "mob_scale_damage", 0.0, EntityAttributeModifier.Operation.MULTIPLY_BASE);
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
        } else if (existing != null && Math.abs(existing.getValue() - hpMult) < 1e-6) {
            return;
        }

        float oldMax = Math.max(1f, mob.getMaxHealth());
        float frac = MathHelper.clamp(mob.getHealth() / oldMax, 0f, 1f);

        applyModifier(mob, EntityAttributes.GENERIC_MAX_HEALTH, MOB_HP_ID, "mob_scale_hp", hpMult, EntityAttributeModifier.Operation.MULTIPLY_BASE);
        applyModifier(mob, EntityAttributes.GENERIC_ARMOR, MOB_ARMOR_ID, "mob_scale_armor", armorBonus(level), EntityAttributeModifier.Operation.ADDITION);
        applyModifier(mob, EntityAttributes.GENERIC_ATTACK_DAMAGE, MOB_DAMAGE_ID, "mob_scale_damage", damageMultiplier(level), EntityAttributeModifier.Operation.MULTIPLY_BASE);

        if (mob.isAlive()) {
            float newMax = mob.getMaxHealth();
            mob.setHealth(MathHelper.clamp(frac * newMax, 1f, newMax));
        }
    }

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

    private static void applyModifier(LivingEntity mob, EntityAttribute attr,
                                      UUID id, String name, double value, EntityAttributeModifier.Operation op) {
        EntityAttributeInstance inst = mob.getAttributeInstance(attr);
        if (inst == null) return;
        inst.removeModifier(id);
        if (value > 0.0) {
            inst.addPersistentModifier(new EntityAttributeModifier(id, name, value, op));
        }
    }
}
