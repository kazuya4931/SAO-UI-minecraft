package com.saoui.level;

/** Duck interface implemented by {@code ServerPlayerEntity} via mixin to store SAO level and PK cursor state. */
public interface SaoLevelHolder {
    int saoui$getLevel();

    int saoui$getXp();

    void saoui$setLevelAndXp(int level, int xp);

    void saoui$addXp(int amount);

    /** 0 = Green, 1 = Orange (attacked a player), 2 = Red (killed a player). */
    int saoui$getPkStatus();

    /** Remaining ticks before PK cursor resets back to Green (5 in-game days = 120,000 ticks). */
    int saoui$getPkTicks();

    void saoui$setPkState(int status, int remainingTicks);
}
