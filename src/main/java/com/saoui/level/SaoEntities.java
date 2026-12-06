package com.saoui.level;

import net.minecraft.block.Blocks;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.mob.ElderGuardianEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.mob.WardenEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/** Common (server + client) entity classification helpers for bosses and scalable mobs. */
public final class SaoEntities {
    private SaoEntities() {}

    /**
     * Boss-tier monsters exempt from the 10-second HP bar auto-hide rule and Overworld spawn cap.
     * Uses unmodified base max health so scaled regular mobs never falsely become bosses.
     */
    public static boolean isBoss(LivingEntity le) {
        if (le instanceof EnderDragonEntity || le instanceof WitherEntity
                || le instanceof WardenEntity || le instanceof ElderGuardianEntity) {
            return true;
        }
        return le instanceof Monster && le.getAttributeBaseValue(EntityAttributes.GENERIC_MAX_HEALTH) >= 150.0;
    }

    /** Strictly the 4 vanilla Boss entities eligible for the 3D "Congratulations!!" celebration. */
    public static boolean isCelebrationBoss(LivingEntity le) {
        return le instanceof EnderDragonEntity || le instanceof WitherEntity
                || le instanceof WardenEntity || le instanceof ElderGuardianEntity;
    }

    /**
     * Resolves the 3D floating anchor above the End main island central bedrock pillar at (0, y, 0).
     * Falls back to the defeat position if the dragon was defeated outside the End dimension.
     */
    public static Vec3d findEndPillarAnchor(World world, double fallbackX, double fallbackY, double fallbackZ) {
        if (world != null && World.END.equals(world.getRegistryKey())) {
            int topY = Math.min(world.getTopY() - 1, 200);
            int minY = world.getBottomY();
            BlockPos.Mutable pos = new BlockPos.Mutable(0, topY, 0);
            for (int y = topY; y >= minY; y--) {
                pos.setY(y);
                if (world.getBlockState(pos).isOf(Blocks.BEDROCK)) {
                    return new Vec3d(0.5, y + 6.6, 0.5);
                }
            }
            return new Vec3d(0.5, 72.0, 0.5);
        }
        return new Vec3d(fallbackX, fallbackY + 5.5, fallbackZ);
    }

    /**
     * All living mobs (hostile, neutral, friendly/passive, and boss) that receive SAO level scaling
     * and level-scaled loot drops. Excludes players and armor stands.
     */
    public static boolean isScalableMob(LivingEntity le) {
        return le instanceof MobEntity;
    }
}
