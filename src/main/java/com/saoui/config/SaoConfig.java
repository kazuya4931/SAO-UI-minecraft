package com.saoui.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.MathHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persistent JSON configuration for SAO UI (saved at {@code config/sao-ui.json}).
 * Controls both server/gameplay systems (independent SAO level, mob/loot scaling, party XP share,
 * friendly fire protection, PK cursor, Boss Last Attack Bonus) and client visuals (HUD scale,
 * mount HUD, mob bars, shatter cap tuned for RTX 3060, and Boss celebration).
 */
public final class SaoConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("saoui");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("sao-ui.json");

    public static final int MIN_SHATTER_SHARDS = 200;
    public static final int MAX_SHATTER_SHARDS_LIMIT = 3000;
    public static final int DEFAULT_MAX_SHATTER_SHARDS = 1200;

    private static SaoConfig instance;

    // ---- Gameplay / Server settings ----
    public boolean enableSaoLevelSystem = true;
    public boolean enableDeathLevelPenalty = true;
    public boolean enableMobScaling = true;
    public boolean enableLootScaling = true;
    public boolean enablePkCursor = true;
    public boolean partyFriendlyFireProtection = true;
    public boolean partyXpShare = true;
    public double partyXpShareRange = 48.0;
    public boolean enableLastAttackBonus = true;
    public boolean enableSwordSkill = true;

    // ---- Client / Visual settings ----
    public boolean showMobBars = true;
    public boolean showMountHud = true;
    public boolean enableShatterEffect = true;
    public int maxShatterShards = DEFAULT_MAX_SHATTER_SHARDS;
    public boolean enableBossCelebration = true;
    public boolean showWorldMenuHologram = true;
    public boolean showWorldMenuHologramText = true;
    public boolean hologramFollowViewerLanguage = true;
    public float hudScale = 1.0f;

    public static synchronized SaoConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static synchronized void load() {
        SaoConfig loaded = null;
        if (Files.exists(CONFIG_PATH)) {
            try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                loaded = GSON.fromJson(reader, SaoConfig.class);
            } catch (Exception e) {
                LOGGER.warn("Failed to read sao-ui.json, using defaults", e);
            }
        }
        instance = loaded != null ? loaded : new SaoConfig();
        instance.sanitize();
        save();
    }

    public static synchronized void save() {
        if (instance == null) {
            instance = new SaoConfig();
        }
        instance.sanitize();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
                GSON.toJson(instance, writer);
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to save sao-ui.json", e);
        }
    }

    public void sanitize() {
        maxShatterShards = MathHelper.clamp(maxShatterShards, MIN_SHATTER_SHARDS, MAX_SHATTER_SHARDS_LIMIT);
        hudScale = MathHelper.clamp(hudScale, 0.7f, 1.3f);
        partyXpShareRange = MathHelper.clamp(partyXpShareRange, 8.0, 256.0);
    }

    /** Returns true when all gameplay RPG modifiers are disabled (UI-only mode). */
    public boolean isPureUiMode() {
        return !enableSaoLevelSystem;
    }

    /** Convenience toggle for Pure UI Mode (turns off SAO level/mob/loot gameplay changes while keeping the UI). */
    public void setPureUiMode(boolean pureUi) {
        if (pureUi) {
            enableSaoLevelSystem = false;
            enableMobScaling = false;
            enableLootScaling = false;
            enableDeathLevelPenalty = false;
        } else {
            enableSaoLevelSystem = true;
            enableMobScaling = true;
            enableLootScaling = true;
            enableDeathLevelPenalty = true;
        }
    }
}
