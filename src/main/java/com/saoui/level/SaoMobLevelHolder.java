package com.saoui.level;

/** Duck interface on {@code LivingEntity} to persist a rolled SAO mob level in NBT. */
public interface SaoMobLevelHolder {
    /** Returns the persisted mob SAO level (> 0), or 0 if not yet assigned. */
    int saoui$getMobLevel();

    void saoui$setMobLevel(int level);
}
