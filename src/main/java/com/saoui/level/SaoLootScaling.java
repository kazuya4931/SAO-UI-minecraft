package com.saoui.level;

import com.saoui.config.SaoConfig;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.loot.context.LootContext;
import net.minecraft.loot.context.LootContextParameters;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.MathHelper;

/**
 * Scales loot drops for hostile, neutral, and friendly mobs based on their SAO level:
 * - Drop count bonus: up to +5 extra items above vanilla for stackable drops (Looting still stacks on top).
 * - Drop chance bonus: smoothly boosts base drop chances up to a 55% ceiling
 *   (chances already > 55% are untouched; Looting enchantment bonus still applies on top).
 */
public final class SaoLootScaling {
    private SaoLootScaling() {}

    public static final int MAX_EXTRA_COUNT = 5;
    public static final float MAX_SAO_DROP_CHANCE = 0.55f;

    /**
     * Maximum extra drop count bonus for a mob of the given SAO level:
     * LV 1 -> +0, LV 2..20 -> +1, LV 21..40 -> +2, LV 41..60 -> +3, LV 61..80 -> +4, LV 81..100 -> +5.
     */
    public static int maxExtraDropCount(int mobLevel) {
        int clamped = SaoLevelLogic.clampLevel(mobLevel);
        if (clamped <= 1) return 0;
        return Math.min(MAX_EXTRA_COUNT, 1 + (clamped - 1) / 20);
    }

    /** Adds 0..maxExtraDropCount(level) to stackable loot drops, preserving vanilla & Looting counts. */
    public static void boostDropStack(ServerWorld world, LivingEntity mob, ItemStack stack) {
        SaoConfig cfg = SaoConfig.get();
        if (!cfg.enableSaoLevelSystem || !cfg.enableLootScaling) return;
        if (stack == null || stack.isEmpty()) return;
        int maxStack = stack.getMaxCount();
        if (maxStack <= 1) return;

        int level = MobScaling.getMobLevelForLoot(world, mob);
        int maxBonus = maxExtraDropCount(level);
        if (maxBonus <= 0) return;

        int extra = mob.getRandom().nextInt(maxBonus + 1);
        if (extra > 0) {
            stack.setCount(Math.min(maxStack, stack.getCount() + extra));
        }
    }

    public static boolean isMobLootContext(LootContext context) {
        if (!context.hasParameter(LootContextParameters.THIS_ENTITY)) return false;
        Entity entity = context.get(LootContextParameters.THIS_ENTITY);
        return entity instanceof LivingEntity le && SaoEntities.isScalableMob(le);
    }

    /**
     * Boosts {@code baseChance} toward {@link #MAX_SAO_DROP_CHANCE} (55%) according to the mob's SAO level,
     * leaving chances already >= 55% untouched, and adding {@code lootingDelta} on top so Looting remains effective.
     */
    public static float boostChance(LootContext context, float baseChance, float lootingDelta) {
        SaoConfig cfg = SaoConfig.get();
        if (!cfg.enableSaoLevelSystem || !cfg.enableLootScaling || !isMobLootContext(context)) {
            return MathHelper.clamp(baseChance + lootingDelta, 0f, 1f);
        }
        LivingEntity mob = (LivingEntity) context.get(LootContextParameters.THIS_ENTITY);
        int level = MobScaling.getMobLevelForLoot(context.getWorld(), mob);

        float saoBase = baseChance;
        if (level > 1 && baseChance < MAX_SAO_DROP_CHANCE) {
            float t = (level - 1) / (float) (SaoLevelLogic.MAX_LEVEL - 1);
            saoBase = baseChance + (MAX_SAO_DROP_CHANCE - baseChance) * t;
        }
        return MathHelper.clamp(saoBase + Math.max(0f, lootingDelta), 0f, 1f);
    }
}
