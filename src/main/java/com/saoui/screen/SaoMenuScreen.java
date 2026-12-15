package com.saoui.screen;

import com.saoui.config.SaoConfig;
import com.saoui.hud.HealthTracker;
import com.saoui.level.SaoLevelClient;
import com.saoui.level.SaoLevelLogic;
import com.saoui.menu.MenuStatePayloads;
import com.saoui.menu.MenuStatePayloads.MenuSnapshot;
import com.saoui.menu.MenuStatePayloads.RowEntry;
import com.saoui.party.PartyPayloads;
import com.saoui.party.PartyPayloads.MemberInfo;
import com.saoui.party.SaoPartyClient;
import com.saoui.render.SaoBar;
import com.saoui.render.SaoDraw;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.OpenToLanScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.StatsScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.advancement.AdvancementsScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.multiplayer.SocialInteractionsScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import com.google.common.collect.Multimap;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.realms.gui.screen.RealmsMainScreen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * SAO anime-style cascading menu & character status screen:
 * - Left white/grey player card featuring the iconic 10-node SAO orbital ring around the player model
 *   and a notched grey detail box displaying full Level / Health / Defense / Attack breakdowns
 * - Vertical column of 5 circular vector-icon category buttons
 * - Cascading submenus: Status (Level / Health / Defense / Attack / Statistics), Party (Create / Invite / Dissolve),
 *   Items, Settings / Open to LAN, and Logout
 * - Classic 3-band SAO Message dialog for Logout, Dissolve/Leave Party, and Party Invite accept/decline
 */
public class SaoMenuScreen extends Screen {
    /** Set to true to let the vanilla pause menu through once. */
    public static boolean bypass = false;

    private enum Icon {
        PLAYER, ITEMS, QUESTS, PARTY, SETTINGS, LOGOUT, PLUS, INVITE, CLOSE,
        STAT_LV, STAT_HP, STAT_DEF, STAT_ATK,
        EQ_MAINHAND, EQ_OFFHAND, EQ_BOOTS, EQ_LEGGINGS, EQ_CHESTPLATE, EQ_HELMET
    }

    private enum DialogKind { NONE, LOGOUT, DISSOLVE, LEAVE, INVITE, KICK, TRANSFER, RESET_CONFIG }

    private enum Cascade { NONE, STATUS, PARTY, SAO_CONFIG }

    private enum PartyPanelMode { NONE, INVITE, MEMBERS }

    private enum ConfigGroup { NONE, GAMEPLAY, VISUAL }

    private record SubItem(Text label, Icon icon, Runnable action, boolean danger, Cascade cascade) {}
    private record Category(Text label, Icon icon, List<SubItem> subs) {}
    private record PartyActionItem(Text label, Icon icon, Runnable action, boolean danger, boolean enabled, PartyPanelMode opensPanel) {}
    private record ConfigRowItem(Text label, Icon icon, Text valueText, boolean activeHighlight,
                                 boolean editable, Text lockedReason, Runnable onClick) {}

    private static final int[] SHARD_PRESETS = {400, 800, 1200, 1600, 2400};
    private static final float[] HUD_SCALE_PRESETS = {0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f};
    private static final UUID BASE_ATTACK_MODIFIER_UUID = UUID.fromString("CB3F55D3-645C-4F38-A497-9C13A33DB5CF");

    // 10-node SAO orbital ring (0=top, clockwise):
    // 0:Level, 1:Health, 2:Defense, 3:Attack, 4:Main Hand, 5:Off Hand, 6:Boots, 7:Leggings, 8:Chestplate, 9:Helmet
    private static final int RING_NODES = 10;
    private static final int INVITE_VISIBLE_ROWS = 8;
    private static final int MEMBERS_VISIBLE_ROWS = 8;

    private final List<Category> categories = new ArrayList<>();
    private long openMs;
    private long lastRenderMs;
    private long catOpenMs;
    private long sub2OpenMs;
    private long sub3OpenMs;
    private float currentOriginX = -1f;
    private int activeCat = -1;
    private int hoveredCat = -1;
    private int hoveredSub = -1;

    // 3rd-level Status panel state & active orbital node (0..3 stats, 4..9 equipment)
    private boolean statusMenuOpen = false;
    private int selectedNode = 0;
    private int hoveredStatusIdx = -1;

    // 3rd-level Party menu & 4th-level Invite / Members panel state
    private boolean partyMenuOpen = false;
    private int hoveredPartyIdx = -1;
    private PartyPanelMode partyPanelMode = PartyPanelMode.NONE;
    private int inviteScrollOffset = 0;
    private int membersScrollOffset = 0;
    private int hoveredInviteIdx = -1;
    private int hoveredMemberIdx = -1;
    private int hoveredMemberBtn = -1; // 0 = transfer leader, 1 = kick
    private String pendingActionTarget = "";

    // 3rd-level SAO UI Settings category & 4th-level setting items panel state
    private boolean saoConfigMenuOpen = false;
    private int hoveredConfigCatIdx = -1;
    private ConfigGroup configGroup = ConfigGroup.NONE;
    private int configScrollOffset = 0;
    private int hoveredConfigItemIdx = -1;

    // 3-band SAO modal dialog state
    private DialogKind dialog = DialogKind.NONE;
    private long dialogMs;
    private int dialogHover = -1;
    private boolean inviteBannerHover = false;

    private static final float R = 12f;
    private static final float SPACING = 29f;
    private static final float CARD_W = 118f;
    private static final float CARD_H = 192f;
    private static final float SUB_W = 92f;
    private static final float SUB_H = 22f;
    private static final float STATUS_W = 116f;
    private static final float SUB2_W = 86f;
    private static final float SUB3_W = 104f;
    private static final float MEMBERS_W = 128f;
    private static final float CONFIG_CAT_W = 110f;
    private static final float CONFIG_LIST_W = 148f;
    private static final int CONFIG_VISIBLE_ROWS = 8;

    // SAO Translucent Frosted Hologram palette matching the anime first-person UI
    private static final int GOLD_TOP = 0xEEF7BC2C;
    private static final int GOLD_BOT = 0xEEE2940C;
    private static final int GOLD_SOLID = 0xF0ECA618;
    private static final int PANEL_WHITE = 0xDCF5F7F9;
    private static final int PANEL_FOOTER = 0xD2DCE0E4;
    private static final int PANEL_MID_RECESS = 0xC8C8CCD0;
    private static final int SUB_BG = 0xD6EEF0F3;
    private static final int DIVIDER = 0x99A2A6AA;
    private static final int CARD_BORDER = 0x88FFFFFF;
    private static final int TEXT_DARK = 0xFF34383C;
    private static final int TEXT_MUTED = 0xFF5A5E62;
    private static final int TEXT_DISABLED = 0xFF969A9E;
    private static final int ICON_DARK = 0xFF484C50;

    public SaoMenuScreen() {
        super(Text.translatable("saoui.menu.title"));
    }

    @Override
    protected void init() {
        categories.clear();
        openMs = System.currentTimeMillis();
        lastRenderMs = openMs;
        catOpenMs = openMs;
        sub2OpenMs = openMs;
        sub3OpenMs = openMs;
        currentOriginX = width / 2f;
        activeCat = -1;
        hoveredCat = -1;
        hoveredSub = -1;
        statusMenuOpen = false;
        selectedNode = 0;
        hoveredStatusIdx = -1;
        partyMenuOpen = false;
        hoveredPartyIdx = -1;
        partyPanelMode = PartyPanelMode.NONE;
        inviteScrollOffset = 0;
        membersScrollOffset = 0;
        hoveredInviteIdx = -1;
        hoveredMemberIdx = -1;
        hoveredMemberBtn = -1;
        pendingActionTarget = "";
        saoConfigMenuOpen = false;
        hoveredConfigCatIdx = -1;
        configGroup = ConfigGroup.NONE;
        configScrollOffset = 0;
        hoveredConfigItemIdx = -1;
        dialog = DialogKind.NONE;
        assert client != null && client.player != null;

        // 0: Player (Click expands Player Card on left + Status/Items/Resume on right)
        List<SubItem> playerSubs = List.of(
                new SubItem(Text.translatable("saoui.menu.stats"), Icon.STAT_LV, () -> {
                    statusMenuOpen = !statusMenuOpen;
                    if (statusMenuOpen) sub2OpenMs = System.currentTimeMillis();
                }, false, Cascade.STATUS),
                new SubItem(Text.translatable("saoui.menu.items"), Icon.ITEMS,
                        () -> client.setScreen(new InventoryScreen(client.player)), false, Cascade.NONE),
                new SubItem(Text.translatable("saoui.menu.resume"), Icon.PLAYER, () -> client.setScreen(null), false, Cascade.NONE)
        );
        categories.add(new Category(Text.translatable("saoui.menu.cat.player"), Icon.PLAYER, playerSubs));

        // 1: Items (Inventory)
        List<SubItem> itemSubs = List.of(
                new SubItem(Text.translatable("saoui.menu.items"), Icon.ITEMS,
                        () -> client.setScreen(new InventoryScreen(client.player)), false, Cascade.NONE)
        );
        categories.add(new Category(Text.translatable("saoui.menu.items"), Icon.ITEMS, itemSubs));

        // 2: Party, Quests & Friends
        List<SubItem> socialSubs = new ArrayList<>();
        socialSubs.add(new SubItem(Text.translatable("saoui.menu.party"), Icon.PARTY, () -> {
            partyMenuOpen = !partyMenuOpen;
            if (partyMenuOpen) {
                sub2OpenMs = System.currentTimeMillis();
            } else {
                partyPanelMode = PartyPanelMode.NONE;
            }
        }, false, Cascade.PARTY));
        socialSubs.add(new SubItem(Text.translatable("saoui.menu.quests"), Icon.QUESTS,
                () -> client.setScreen(new AdvancementsScreen(client.player.networkHandler.getAdvancementHandler())), false, Cascade.NONE));
        if (!client.isIntegratedServerRunning() || (client.getServer() != null && client.getServer().isRemote())) {
            socialSubs.add(new SubItem(Text.translatable("saoui.menu.friends"), Icon.PLAYER,
                    () -> client.setScreen(new SocialInteractionsScreen()), false, Cascade.NONE));
        }
        categories.add(new Category(Text.translatable("saoui.menu.party"), Icon.PARTY, socialSubs));

        // 3: Settings, SAO UI Settings (cascading sliding menu), Open to LAN ("多人世界開放"), & System
        List<SubItem> settingSubs = new ArrayList<>();
        settingSubs.add(new SubItem(Text.translatable("saoui.menu.sao_settings"), Icon.STAT_LV, () -> {
            saoConfigMenuOpen = !saoConfigMenuOpen;
            if (saoConfigMenuOpen) {
                sub2OpenMs = System.currentTimeMillis();
            } else {
                configGroup = ConfigGroup.NONE;
            }
        }, false, Cascade.SAO_CONFIG));
        settingSubs.add(new SubItem(Text.translatable("saoui.menu.options"), Icon.SETTINGS,
                () -> client.setScreen(new OptionsScreen(this, client.options)), false, Cascade.NONE));
        if (client.isIntegratedServerRunning() && client.getServer() != null && !client.getServer().isRemote()) {
            settingSubs.add(new SubItem(Text.translatable("saoui.menu.lan"), Icon.PARTY,
                    () -> client.setScreen(new OpenToLanScreen(this)), false, Cascade.NONE));
        }
        settingSubs.add(new SubItem(Text.translatable("saoui.menu.vanilla"), Icon.SETTINGS, () -> {
            bypass = true;
            client.setScreen(new GameMenuScreen(true));
        }, false, Cascade.NONE));
        categories.add(new Category(Text.translatable("saoui.menu.options"), Icon.SETTINGS, settingSubs));

        // 4: Logout
        Runnable openLogout = () -> openDialog(DialogKind.LOGOUT);
        List<SubItem> logoutSubs = List.of(
                new SubItem(Text.translatable("saoui.menu.logout"), Icon.LOGOUT, openLogout, true, Cascade.NONE)
        );
        categories.add(new Category(Text.translatable("saoui.menu.logout"), Icon.LOGOUT, logoutSubs));

        // If player has a pending party invite when opening ESC, immediately show the SAO Accept/Decline dialog
        if (SaoPartyClient.hasPendingInvite()) {
            openDialog(DialogKind.INVITE);
        } else {
            play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f);
        }
    }

    /** Keep the live first-person 3D world completely clear (no blur / dark veil) behind the holographic SAO menu. */
    @Override
    public void renderBackground(DrawContext context) {
        // Intentionally empty to render directly in first-person view like the SAO anime
    }

    private void openDialog(DialogKind kind) {
        dialog = kind;
        dialogMs = System.currentTimeMillis();
        dialogHover = -1;
        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.6f);
    }

    private void play(net.minecraft.sound.SoundEvent ev, float pitch) {
        if (client != null) client.getSoundManager().play(PositionedSoundInstance.master(ev, pitch, 0.55f));
    }

    /** Computes ideal horizontal anchor for the category column so ALL currently expanded panels fit smoothly without clipping. */
    private float computeTargetOriginX() {
        float minX = -R;
        float maxX = R;
        if (activeCat >= 0 && activeCat < categories.size()) {
            if (activeCat == 0) {
                minX = -(R + 14f + CARD_W);
            }
            maxX = R + 12f + SUB_W;
            if (activeCat == 0 && statusMenuOpen) {
                maxX = R + 12f + SUB_W + 10f + STATUS_W;
            } else if (activeCat == 2 && partyMenuOpen) {
                maxX = R + 12f + SUB_W + 8f + SUB2_W;
                if (partyPanelMode == PartyPanelMode.INVITE) {
                    maxX += 8f + SUB3_W;
                } else if (partyPanelMode == PartyPanelMode.MEMBERS) {
                    maxX += 8f + MEMBERS_W;
                }
            } else if (activeCat == 3 && saoConfigMenuOpen) {
                maxX = R + 12f + SUB_W + 10f + CONFIG_CAT_W;
                if (configGroup != ConfigGroup.NONE) {
                    maxX += 10f + CONFIG_LIST_W;
                }
            }
        }
        float span = maxX - minX;
        float target = (width - span) / 2f - minX;
        // Always guarantee the rightmost newly expanded panel stays fully inside the viewport
        if (target + maxX > width - 8f) {
            target = width - 8f - maxX;
        }
        if (span <= width - 16f && target + minX < 8f) {
            target = 8f - minX;
        }
        return target;
    }

    private void updateViewportSlide(long now) {
        float target = computeTargetOriginX();
        if (currentOriginX < 0f) {
            currentOriginX = target;
            lastRenderMs = now;
            return;
        }
        float dt = MathHelper.clamp((now - lastRenderMs) / 1000f, 0.001f, 0.08f);
        lastRenderMs = now;
        float factor = 1f - (float) Math.exp(-dt * 14.0);
        currentOriginX = MathHelper.lerp(factor, currentOriginX, target);
        if (Math.abs(currentOriginX - target) < 0.2f) {
            currentOriginX = target;
        }
    }

    private float colX() {
        return currentOriginX < 0f ? width / 2f : currentOriginX;
    }

    private float colY(int i) {
        float total = (categories.size() - 1) * SPACING;
        return height / 2f - total / 2f + i * SPACING;
    }

    private float subX() {
        return colX() + R + 12f;
    }

    private float subStartY(int catIdx) {
        List<SubItem> subs = categories.get(catIdx).subs;
        float totalH = subs.size() * SUB_H;
        float cy = colY(catIdx);
        return MathHelper.clamp(cy - totalH / 2f, 16f, height - totalH - 16f);
    }

    private float statusPanelX() {
        return subX() + SUB_W + 10f;
    }

    private float statusPanelY() {
        int rows = 5;
        float totalH = rows * SUB_H;
        float cy = subStartY(0) + SUB_H / 2f;
        return MathHelper.clamp(cy - totalH / 2f, 18f, height - totalH - 18f);
    }

    private float sub2X() {
        return subX() + SUB_W + 8f;
    }

    private float sub2StartY(int count) {
        float partyRowCenterY = subStartY(2) + SUB_H / 2f;
        float totalH = count * SUB_H;
        return MathHelper.clamp(partyRowCenterY - totalH / 2f, 16f, height - totalH - 16f);
    }

    private float sub3X() {
        return sub2X() + SUB2_W + 8f;
    }

    private float sub3StartY(int inviteRowIdx, int partyCount, int playerCount) {
        float inviteRowCenterY = sub2StartY(partyCount) + inviteRowIdx * SUB_H + SUB_H / 2f;
        float totalH = Math.max(1, playerCount) * SUB_H;
        return MathHelper.clamp(inviteRowCenterY - totalH / 2f, 16f, height - totalH - 16f);
    }

    private float configCatX() {
        return subX() + SUB_W + 10f;
    }

    private float configCatY(int count) {
        float rowCenterY = subStartY(3) + SUB_H / 2f;
        float totalH = count * SUB_H;
        return MathHelper.clamp(rowCenterY - totalH / 2f, 16f, height - totalH - 16f);
    }

    private float configListX() {
        return configCatX() + CONFIG_CAT_W + 10f;
    }

    private float configListY(int parentRowIdx, int catCount, int visRows) {
        float parentCenterY = configCatY(catCount) + parentRowIdx * SUB_H + SUB_H / 2f;
        float totalH = Math.max(1, visRows) * SUB_H;
        return MathHelper.clamp(parentCenterY - totalH / 2f, 16f, height - totalH - 16f);
    }

    private boolean canEditServerSettings() {
        return SaoLevelClient.canEditServerConfig(client);
    }

    private boolean canEditPartySettings() {
        return SaoPartyClient.canEditPartySettings();
    }

    private void saveLocalVisualConfig() {
        SaoConfig.save();
    }

    private void applyServerConfigChange(boolean levelSys, boolean deathPenalty, boolean mobScaling,
                                         boolean lootScaling, boolean pkCursor, boolean lastAttack,
                                         boolean swordSkill) {
        SaoLevelClient.applyServerConfigChange(client, levelSys, deathPenalty, mobScaling, lootScaling, pkCursor, lastAttack, swordSkill);
    }

    private void resetConfigToDefaults() {
        SaoConfig fresh = new SaoConfig();
        SaoConfig cfg = SaoConfig.get();
        cfg.showMobBars = fresh.showMobBars;
        cfg.showMountHud = fresh.showMountHud;
        cfg.enableShatterEffect = fresh.enableShatterEffect;
        cfg.maxShatterShards = fresh.maxShatterShards;
        cfg.enableBossCelebration = fresh.enableBossCelebration;
        cfg.showWorldMenuHologram = fresh.showWorldMenuHologram;
        cfg.showWorldMenuHologramText = fresh.showWorldMenuHologramText;
        cfg.hologramFollowViewerLanguage = fresh.hologramFollowViewerLanguage;
        cfg.hudScale = fresh.hudScale;
        saveLocalVisualConfig();

        if (canEditServerSettings()) {
            applyServerConfigChange(
                    fresh.enableSaoLevelSystem,
                    fresh.enableDeathLevelPenalty,
                    fresh.enableMobScaling,
                    fresh.enableLootScaling,
                    fresh.enablePkCursor,
                    fresh.enableLastAttackBonus,
                    fresh.enableSwordSkill
            );
        }
        if (canEditPartySettings()) {
            SaoPartyClient.setFriendlyFireProtection(fresh.partyFriendlyFireProtection);
            SaoPartyClient.setXpShare(fresh.partyXpShare);
        }
    }

    private Text onOffText(boolean value) {
        return Text.translatable(value ? "saoui.settings.on" : "saoui.settings.off");
    }

    private String onOff(boolean value) {
        return onOffText(value).getString();
    }

    private static int hologramIconId(Icon icon) {
        if (icon == null) return MenuStatePayloads.ICON_SETTINGS;
        return switch (icon) {
            case PLAYER -> MenuStatePayloads.ICON_PLAYER;
            case ITEMS -> MenuStatePayloads.ICON_ITEMS;
            case PARTY -> MenuStatePayloads.ICON_PARTY;
            case SETTINGS -> MenuStatePayloads.ICON_SETTINGS;
            case LOGOUT -> MenuStatePayloads.ICON_LOGOUT;
            case STAT_LV -> MenuStatePayloads.ICON_STAT_LV;
            case STAT_HP -> MenuStatePayloads.ICON_STAT_HP;
            case STAT_DEF, EQ_OFFHAND, EQ_HELMET, EQ_CHESTPLATE, EQ_LEGGINGS, EQ_BOOTS -> MenuStatePayloads.ICON_STAT_DEF;
            case STAT_ATK -> MenuStatePayloads.ICON_STAT_ATK;
            case QUESTS -> MenuStatePayloads.ICON_QUESTS;
            case PLUS -> MenuStatePayloads.ICON_PLUS;
            case INVITE -> MenuStatePayloads.ICON_INVITE;
            case CLOSE -> MenuStatePayloads.ICON_CLOSE;
            case EQ_MAINHAND -> MenuStatePayloads.ICON_SWORD;
        };
    }

    private List<ConfigRowItem> buildConfigItems(ConfigGroup group) {
        SaoConfig cfg = SaoConfig.get();
        List<ConfigRowItem> list = new ArrayList<>();
        if (group == ConfigGroup.GAMEPLAY) {
            boolean canServer = canEditServerSettings();
            boolean canParty = canEditPartySettings();
            Text adminLock = Text.translatable("saoui.settings.locked.admin");
            Text leaderLock = Text.translatable("saoui.settings.locked.leader");

            boolean levelSys = SaoLevelClient.isLevelSystemEnabled();
            boolean deathPenalty = SaoLevelClient.isDeathLevelPenaltyEnabled();
            boolean mobScaling = SaoLevelClient.isMobScalingSettingEnabled();
            boolean lootScaling = SaoLevelClient.isLootScalingEnabled();
            boolean pkCursor = SaoLevelClient.isPkCursorEnabled();
            boolean lastAttack = SaoLevelClient.isLastAttackBonusEnabled();
            boolean swordSkill = SaoLevelClient.isSwordSkillEnabled();
            boolean partyFf = SaoPartyClient.isFriendlyFireProtection();
            boolean partyXp = SaoPartyClient.isXpShare();

            list.add(new ConfigRowItem(Text.translatable("saoui.settings.level_system"), Icon.STAT_LV,
                    onOffText(levelSys), levelSys, canServer, adminLock, () ->
                    applyServerConfigChange(!levelSys, deathPenalty, mobScaling, lootScaling, pkCursor, lastAttack, swordSkill)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.death_penalty"), Icon.STAT_HP,
                    onOffText(deathPenalty), deathPenalty, canServer, adminLock, () ->
                    applyServerConfigChange(levelSys, !deathPenalty, mobScaling, lootScaling, pkCursor, lastAttack, swordSkill)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.mob_scaling"), Icon.STAT_ATK,
                    onOffText(mobScaling), mobScaling, canServer, adminLock, () ->
                    applyServerConfigChange(levelSys, deathPenalty, !mobScaling, lootScaling, pkCursor, lastAttack, swordSkill)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.loot_scaling"), Icon.ITEMS,
                    onOffText(lootScaling), lootScaling, canServer, adminLock, () ->
                    applyServerConfigChange(levelSys, deathPenalty, mobScaling, !lootScaling, pkCursor, lastAttack, swordSkill)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.party_friendly_fire"), Icon.STAT_DEF,
                    onOffText(partyFf), partyFf, canParty, leaderLock, () ->
                    SaoPartyClient.setFriendlyFireProtection(!partyFf)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.party_xp_share"), Icon.PARTY,
                    onOffText(partyXp), partyXp, canParty, leaderLock, () ->
                    SaoPartyClient.setXpShare(!partyXp)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.pk_cursor"), Icon.PLAYER,
                    onOffText(pkCursor), pkCursor, canServer, adminLock, () ->
                    applyServerConfigChange(levelSys, deathPenalty, mobScaling, lootScaling, !pkCursor, lastAttack, swordSkill)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.last_attack"), Icon.EQ_MAINHAND,
                    onOffText(lastAttack), lastAttack, canServer, adminLock, () ->
                    applyServerConfigChange(levelSys, deathPenalty, mobScaling, lootScaling, pkCursor, !lastAttack, swordSkill)));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.sword_skill"), Icon.STAT_ATK,
                    onOffText(swordSkill), swordSkill, canServer, adminLock, () ->
                    applyServerConfigChange(levelSys, deathPenalty, mobScaling, lootScaling, pkCursor, lastAttack, !swordSkill)));
        } else if (group == ConfigGroup.VISUAL) {
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.mob_bars"), Icon.STAT_HP,
                    onOffText(cfg.showMobBars), cfg.showMobBars, true, null, () -> {
                cfg.showMobBars = !cfg.showMobBars;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.mount_hud"), Icon.STAT_DEF,
                    onOffText(cfg.showMountHud), cfg.showMountHud, true, null, () -> {
                cfg.showMountHud = !cfg.showMountHud;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.shatter_effect"), Icon.STAT_LV,
                    onOffText(cfg.enableShatterEffect), cfg.enableShatterEffect, true, null, () -> {
                cfg.enableShatterEffect = !cfg.enableShatterEffect;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.max_shards"), Icon.SETTINGS,
                    Text.literal(String.valueOf(cfg.maxShatterShards)), true, true, null, () -> {
                int next = SHARD_PRESETS[0];
                for (int p : SHARD_PRESETS) {
                    if (p > cfg.maxShatterShards) {
                        next = p;
                        break;
                    }
                }
                cfg.maxShatterShards = next;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.boss_celebration"), Icon.QUESTS,
                    onOffText(cfg.enableBossCelebration), cfg.enableBossCelebration, true, null, () -> {
                cfg.enableBossCelebration = !cfg.enableBossCelebration;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.world_menu_hologram"), Icon.PLAYER,
                    onOffText(cfg.showWorldMenuHologram), cfg.showWorldMenuHologram, true, null, () -> {
                cfg.showWorldMenuHologram = !cfg.showWorldMenuHologram;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.world_menu_hologram_text"), Icon.QUESTS,
                    onOffText(cfg.showWorldMenuHologramText), cfg.showWorldMenuHologramText, true, null, () -> {
                cfg.showWorldMenuHologramText = !cfg.showWorldMenuHologramText;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.hologram_viewer_lang"), Icon.PARTY,
                    Text.translatable(cfg.hologramFollowViewerLanguage
                            ? "saoui.settings.hologram_lang.viewer"
                            : "saoui.settings.hologram_lang.sender"),
                    cfg.hologramFollowViewerLanguage, true, null, () -> {
                cfg.hologramFollowViewerLanguage = !cfg.hologramFollowViewerLanguage;
                saveLocalVisualConfig();
            }));
            list.add(new ConfigRowItem(Text.translatable("saoui.settings.hud_scale"), Icon.SETTINGS,
                    Text.literal(Math.round(cfg.hudScale * 100f) + "%"), true, true, null, () -> {
                float next = HUD_SCALE_PRESETS[0];
                for (float p : HUD_SCALE_PRESETS) {
                    if (p > cfg.hudScale + 0.01f) {
                        next = p;
                        break;
                    }
                }
                cfg.hudScale = next;
                saveLocalVisualConfig();
            }));
        }
        return list;
    }

    // ---- Live player stat snapshot (handles synced + non-tracked ATTACK_DAMAGE accurately) ----
    private record PlayerStats(
            int level, int xp, int xpNext, boolean maxLevel,
            float hp, float maxHp, double baseHp, double saoHpBonus,
            double totalArmor, double gearArmor, double saoArmorBonus, double totalToughness,
            double totalAttack, double weaponAttack, double saoAttackBonus
    ) {}

    private PlayerStats readPlayerStats(PlayerEntity p) {
        int lv = SaoLevelClient.getDisplayLevel(p);
        boolean synced = SaoLevelClient.isSynced();
        int xp = SaoLevelClient.getXp();
        int xpNext = SaoLevelClient.getXpToNext();
        boolean maxLv = SaoLevelClient.isMaxLevel();

        double saoHp = synced ? SaoLevelLogic.bonusMaxHealth(lv) : 0.0;
        float hp = p.getHealth();
        float maxHp = Math.max(1f, p.getMaxHealth());
        double baseHp = Math.max(0.0, maxHp - saoHp);

        double saoArm = synced ? SaoLevelLogic.bonusArmor(lv) : 0.0;
        EntityAttributeInstance armInst = p.getAttributeInstance(EntityAttributes.GENERIC_ARMOR);
        double attrArm = p.getAttributeValue(EntityAttributes.GENERIC_ARMOR);
        boolean hasSaoArm = armInst != null && armInst.getModifier(SaoLevelLogic.ARMOR_MODIFIER_ID) != null;
        double totalArm = hasSaoArm ? attrArm : Math.min(30.0, attrArm + saoArm);
        double gearArm = hasSaoArm ? Math.max(0.0, attrArm - saoArm) : attrArm;

        double saoTough = synced ? SaoLevelLogic.bonusArmorToughness(lv) : 0.0;
        EntityAttributeInstance toughInst = p.getAttributeInstance(EntityAttributes.GENERIC_ARMOR_TOUGHNESS);
        double attrTough = p.getAttributeValue(EntityAttributes.GENERIC_ARMOR_TOUGHNESS);
        boolean hasSaoTough = toughInst != null && toughInst.getModifier(SaoLevelLogic.ARMOR_TOUGHNESS_MODIFIER_ID) != null;
        double totalTough = hasSaoTough ? attrTough : Math.min(20.0, attrTough + saoTough);

        double saoAtk = synced ? SaoLevelLogic.bonusAttackDamage(lv) : 0.0;
        EntityAttributeInstance atkInst = p.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        double attrAtk = p.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        boolean hasSaoAtk = atkInst != null && atkInst.getModifier(SaoLevelLogic.ATTACK_DAMAGE_MODIFIER_ID) != null;
        double totalAtk = hasSaoAtk ? attrAtk : (attrAtk + saoAtk);
        double weaponAtk = hasSaoAtk ? Math.max(0.0, attrAtk - saoAtk) : attrAtk;

        return new PlayerStats(lv, xp, xpNext, maxLv, hp, maxHp, baseHp, saoHp,
                totalArm, gearArm, saoArm, totalTough, totalAtk, weaponAtk, saoAtk);
    }

    private static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.01) return String.valueOf((int) Math.rint(v));
        if (Math.abs(v * 10.0 - Math.rint(v * 10.0)) < 0.05) return String.format(Locale.ROOT, "%.1f", v);
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private List<PartyActionItem> buildPartyActions() {
        List<PartyActionItem> list = new ArrayList<>();
        boolean inParty = SaoPartyClient.isInParty();
        boolean isLeader = SaoPartyClient.isLeader();

        if (SaoPartyClient.hasPendingInvite()) {
            list.add(new PartyActionItem(
                    Text.translatable("saoui.party.accept_invite"),
                    Icon.PLUS,
                    () -> openDialog(DialogKind.INVITE),
                    false, true, PartyPanelMode.NONE
            ));
        }

        if (inParty) {
            list.add(new PartyActionItem(
                    Text.translatable("saoui.party.members"),
                    Icon.PARTY,
                    () -> {
                        partyPanelMode = (partyPanelMode == PartyPanelMode.MEMBERS ? PartyPanelMode.NONE : PartyPanelMode.MEMBERS);
                        if (partyPanelMode == PartyPanelMode.MEMBERS) {
                            membersScrollOffset = 0;
                            sub3OpenMs = System.currentTimeMillis();
                        }
                    },
                    false, true, PartyPanelMode.MEMBERS
            ));
        }

        list.add(new PartyActionItem(
                Text.translatable("saoui.party.create"),
                Icon.PLUS,
                () -> {
                    SaoPartyClient.sendAction(PartyPayloads.ACTION_CREATE, "");
                    play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.9f);
                },
                false, !inParty, PartyPanelMode.NONE
        ));

        boolean canInvite = !inParty || isLeader;
        list.add(new PartyActionItem(
                Text.translatable("saoui.party.invite"),
                Icon.INVITE,
                () -> {
                    if (canInvite) {
                        partyPanelMode = (partyPanelMode == PartyPanelMode.INVITE ? PartyPanelMode.NONE : PartyPanelMode.INVITE);
                        if (partyPanelMode == PartyPanelMode.INVITE) sub3OpenMs = System.currentTimeMillis();
                    }
                },
                false, canInvite, PartyPanelMode.INVITE
        ));

        if (inParty && !isLeader) {
            list.add(new PartyActionItem(
                    Text.translatable("saoui.party.leave"),
                    Icon.CLOSE,
                    () -> openDialog(DialogKind.LEAVE),
                    true, true, PartyPanelMode.NONE
            ));
        } else {
            list.add(new PartyActionItem(
                    Text.translatable("saoui.party.dissolve"),
                    Icon.CLOSE,
                    () -> openDialog(DialogKind.DISSOLVE),
                    true, inParty, PartyPanelMode.NONE
            ));
        }
        return list;
    }

    private List<String> getInvitablePlayers() {
        List<String> names = new ArrayList<>();
        if (client == null || client.player == null || client.getNetworkHandler() == null) return names;
        UUID selfId = client.player.getUuid();
        for (PlayerListEntry entry : client.getNetworkHandler().getPlayerList()) {
            UUID id = entry.getProfile().getId();
            String name = entry.getProfile().getName();
            if (id == null || name == null || name.isEmpty()) continue;
            if (id.equals(selfId)) continue;
            if (SaoPartyClient.isMember(id)) continue;
            names.add(name);
        }
        names.sort(Comparator.comparing(String::toLowerCase));
        return names;
    }

    private float appear(int i) {
        float t = (System.currentTimeMillis() - openMs - i * 45L) / 210f;
        return MathHelper.clamp(t, 0f, 1f);
    }

    private float panelAnim(long startMs) {
        float t = (System.currentTimeMillis() - startMs) / 200f;
        return ease(MathHelper.clamp(t, 0f, 1f));
    }

    private static float ease(float t) {
        return 1f - (1f - t) * (1f - t) * (1f - t);
    }

    private float cardX(float anim) {
        return colX() - R - 14f - CARD_W + (1f - anim) * 18f;
    }

    private float cardY() {
        return height / 2f - CARD_H / 2f;
    }

    private static EquipmentSlot equipmentSlotForNode(int node) {
        return switch (node) {
            case 4 -> EquipmentSlot.MAINHAND;
            case 5 -> EquipmentSlot.OFFHAND;
            case 6 -> EquipmentSlot.FEET;
            case 7 -> EquipmentSlot.LEGS;
            case 8 -> EquipmentSlot.CHEST;
            case 9 -> EquipmentSlot.HEAD;
            default -> null;
        };
    }

    private static Icon iconForNode(int node) {
        return switch (node) {
            case 0 -> Icon.STAT_LV;
            case 1 -> Icon.STAT_HP;
            case 2 -> Icon.STAT_DEF;
            case 3 -> Icon.STAT_ATK;
            case 4 -> Icon.EQ_MAINHAND;
            case 5 -> Icon.EQ_OFFHAND;
            case 6 -> Icon.EQ_BOOTS;
            case 7 -> Icon.EQ_LEGGINGS;
            case 8 -> Icon.EQ_CHESTPLATE;
            case 9 -> Icon.EQ_HELMET;
            default -> Icon.STAT_LV;
        };
    }

    private static Text titleForNode(int node) {
        return switch (node) {
            case 0 -> Text.translatable("saoui.stat.level");
            case 1 -> Text.translatable("saoui.stat.health");
            case 2 -> Text.translatable("saoui.stat.defense");
            case 3 -> Text.translatable("saoui.stat.attack");
            case 4 -> Text.translatable("saoui.equip.mainhand");
            case 5 -> Text.translatable("saoui.equip.offhand");
            case 6 -> Text.translatable("saoui.equip.feet");
            case 7 -> Text.translatable("saoui.equip.legs");
            case 8 -> Text.translatable("saoui.equip.chest");
            case 9 -> Text.translatable("saoui.equip.head");
            default -> Text.translatable("saoui.stat.level");
        };
    }

    private String trimToWidth(String text, float maxWidth, float scale) {
        if (text == null || text.isEmpty()) return "";
        float scaledLimit = maxWidth / scale;
        if (textRenderer.getWidth(text) <= scaledLimit) return text;
        String ellipsis = "\u2026";
        float ellW = textRenderer.getWidth(ellipsis);
        String trimmed = textRenderer.trimToWidth(text, Math.max(1, (int) (scaledLimit - ellW)));
        return trimmed + ellipsis;
    }

    private float[] ringNodePos(float cardX, float cardY, int slot, float bloom) {
        float headH = 20f;
        float footH = 72f;
        float cx = cardX + CARD_W / 2f;
        float cy = cardY + headH + (CARD_H - headH - footH) / 2f;
        double angle = -Math.PI / 2.0 + (2.0 * Math.PI * slot / RING_NODES);
        float rx = 44f * bloom;
        float ry = 42f * bloom;
        return new float[]{cx + (float) Math.cos(angle) * rx, cy + (float) Math.sin(angle) * ry};
    }

    private float[] ringNodePos(float cardX, float cardY, int slot) {
        return ringNodePos(cardX, cardY, slot, 1f);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        if (client == null || client.player == null) return;

        long now = System.currentTimeMillis();
        updateViewportSlide(now);

        PlayerStats stats = readPlayerStats(client.player);
        List<PartyActionItem> partyActions = buildPartyActions();
        List<String> invitable = partyPanelMode == PartyPanelMode.INVITE ? getInvitablePlayers() : List.of();
        int maxInviteScroll = Math.max(0, invitable.size() - INVITE_VISIBLE_ROWS);
        inviteScrollOffset = MathHelper.clamp(inviteScrollOffset, 0, maxInviteScroll);
        List<MemberInfo> partyMembers = partyPanelMode == PartyPanelMode.MEMBERS ? SaoPartyClient.getMembers() : List.of();
        int maxMemberScroll = Math.max(0, partyMembers.size() - MEMBERS_VISIBLE_ROWS);
        membersScrollOffset = MathHelper.clamp(membersScrollOffset, 0, maxMemberScroll);
        int inviteRowIdx = findPanelActionIndex(partyActions, PartyPanelMode.INVITE);
        int membersRowIdx = findPanelActionIndex(partyActions, PartyPanelMode.MEMBERS);

        ItemStack hoveredEquipTooltip = ItemStack.EMPTY;
        Text hoveredActionTooltip = null;

        if (dialog == DialogKind.NONE) {
            // Check hover on the 10 orbital nodes & equipment detail box ONLY when the Player Card is expanded
            if (activeCat == 0) {
                float aCard = panelAnim(catOpenMs);
                float cxCard = cardX(aCard);
                float cyCard = cardY();
                for (int slot = 0; slot < RING_NODES; slot++) {
                    float[] pos = ringNodePos(cxCard, cyCard, slot);
                    if (dist(mouseX, mouseY, pos[0], pos[1]) <= 7.5f) {
                        if (selectedNode != slot) {
                            selectedNode = slot;
                            play(SoundEvents.UI_BUTTON_CLICK.value(), 2.0f);
                        }
                        EquipmentSlot eq = equipmentSlotForNode(slot);
                        if (eq != null) {
                            ItemStack st = client.player.getEquippedStack(eq);
                            if (!st.isEmpty()) hoveredEquipTooltip = st;
                        }
                        break;
                    }
                }
                float footYCard = cyCard + CARD_H - 72f;
                if (hoveredEquipTooltip.isEmpty()
                        && mouseX >= cxCard && mouseX <= cxCard + CARD_W
                        && mouseY >= footYCard && mouseY <= cyCard + CARD_H) {
                    EquipmentSlot eq = equipmentSlotForNode(selectedNode);
                    if (eq != null) {
                        ItemStack st = client.player.getEquippedStack(eq);
                        if (!st.isEmpty()) hoveredEquipTooltip = st;
                    }
                }
            }

            // Level 1: Category column hover (highlight only — click expands smoothly!)
            int newHoverCat = -1;
            for (int i = 0; i < categories.size(); i++) {
                float dx = mouseX - colX(), dy = mouseY - colY(i);
                if (dx * dx + dy * dy <= (R + 3f) * (R + 3f)) {
                    newHoverCat = i;
                    break;
                }
            }
            if (newHoverCat != hoveredCat && newHoverCat >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 1.85f);
            }
            hoveredCat = newHoverCat;

            // Level 2: Submenu hover (highlight only — click toggles cascading panels!)
            int newSub = -1;
            if (activeCat >= 0 && activeCat < categories.size()) {
                List<SubItem> subs = categories.get(activeCat).subs;
                float sx = subX();
                float sy = subStartY(activeCat);
                for (int j = 0; j < subs.size(); j++) {
                    float ry = sy + j * SUB_H;
                    if (mouseX >= sx && mouseX <= sx + SUB_W && mouseY >= ry && mouseY < ry + SUB_H) {
                        newSub = j;
                        break;
                    }
                }
            }
            if (newSub != hoveredSub && newSub >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.0f);
            }
            hoveredSub = newSub;

            // Level 3a: Status panel hover (updates selectedStat live on the Player Card)
            int newStatusHover = -1;
            if (statusMenuOpen && activeCat == 0) {
                float stX = statusPanelX();
                float stY = statusPanelY();
                for (int r = 0; r < 5; r++) {
                    float ry = stY + r * SUB_H;
                    if (mouseX >= stX && mouseX <= stX + STATUS_W && mouseY >= ry && mouseY < ry + SUB_H) {
                        newStatusHover = r;
                        if (r < 4 && selectedNode != r) {
                            selectedNode = r;
                        }
                        break;
                    }
                }
            }
            if (newStatusHover != hoveredStatusIdx && newStatusHover >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.0f);
            }
            hoveredStatusIdx = newStatusHover;

            // Level 3b: Party submenu hover (highlight only — click opens Members or Invite!)
            int newPartyHover = -1;
            if (partyMenuOpen && activeCat == 2) {
                float sx2 = sub2X();
                float sy2 = sub2StartY(partyActions.size());
                for (int k = 0; k < partyActions.size(); k++) {
                    float ry = sy2 + k * SUB_H;
                    if (mouseX >= sx2 && mouseX <= sx2 + SUB2_W && mouseY >= ry && mouseY < ry + SUB_H) {
                        newPartyHover = k;
                        break;
                    }
                }
            }
            if (newPartyHover != hoveredPartyIdx && newPartyHover >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.0f);
            }
            hoveredPartyIdx = newPartyHover;

            // Level 4a: Invite player list hover
            int newInvHover = -1;
            if (partyPanelMode == PartyPanelMode.INVITE && partyMenuOpen && activeCat == 2 && inviteRowIdx >= 0) {
                invitable = getInvitablePlayers();
                maxInviteScroll = Math.max(0, invitable.size() - INVITE_VISIBLE_ROWS);
                inviteScrollOffset = MathHelper.clamp(inviteScrollOffset, 0, maxInviteScroll);
                int visCount = Math.min(INVITE_VISIBLE_ROWS, Math.max(1, invitable.size()));
                float sx3 = sub3X();
                float sy3 = sub3StartY(inviteRowIdx, partyActions.size(), visCount);
                for (int m = 0; m < Math.min(INVITE_VISIBLE_ROWS, invitable.size() - inviteScrollOffset); m++) {
                    float ry = sy3 + m * SUB_H;
                    if (mouseX >= sx3 && mouseX <= sx3 + SUB3_W - (maxInviteScroll > 0 ? 6f : 0f)
                            && mouseY >= ry && mouseY < ry + SUB_H) {
                        newInvHover = inviteScrollOffset + m;
                        break;
                    }
                }
            }
            if (newInvHover != hoveredInviteIdx && newInvHover >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.1f);
            }
            hoveredInviteIdx = newInvHover;

            // Level 4b: Party member list hover (+ leader Transfer / Kick buttons)
            int newMemHover = -1;
            int newMemBtn = -1;
            if (partyPanelMode == PartyPanelMode.MEMBERS && partyMenuOpen && activeCat == 2 && membersRowIdx >= 0) {
                partyMembers = SaoPartyClient.getMembers();
                maxMemberScroll = Math.max(0, partyMembers.size() - MEMBERS_VISIBLE_ROWS);
                membersScrollOffset = MathHelper.clamp(membersScrollOffset, 0, maxMemberScroll);
                int visCount = Math.min(MEMBERS_VISIBLE_ROWS, Math.max(1, partyMembers.size()));
                float sx3 = sub3X();
                float sy3 = sub3StartY(membersRowIdx, partyActions.size(), visCount);
                float contentW = maxMemberScroll > 0 ? (MEMBERS_W - 6f) : MEMBERS_W;
                boolean canManage = SaoPartyClient.isLeader();
                UUID selfId = client.player.getUuid();
                for (int m = 0; m < Math.min(MEMBERS_VISIBLE_ROWS, partyMembers.size() - membersScrollOffset); m++) {
                    int idx = membersScrollOffset + m;
                    MemberInfo mi = partyMembers.get(idx);
                    float ry = sy3 + m * SUB_H;
                    if (mouseX >= sx3 && mouseX <= sx3 + contentW && mouseY >= ry && mouseY < ry + SUB_H) {
                        newMemHover = idx;
                        if (canManage && !mi.uuid().equals(selfId)) {
                            float kickX = sx3 + contentW - 14f;
                            float transX = sx3 + contentW - 28f;
                            float btnY = ry + 4f;
                            if (mouseX >= kickX && mouseX <= kickX + 11f && mouseY >= btnY && mouseY <= btnY + 14f) {
                                newMemBtn = 1;
                                hoveredActionTooltip = Text.translatable("saoui.party.kick");
                            } else if (mouseX >= transX && mouseX <= transX + 11f && mouseY >= btnY && mouseY <= btnY + 14f) {
                                newMemBtn = 0;
                                hoveredActionTooltip = Text.translatable("saoui.party.transfer");
                            }
                        }
                        break;
                    }
                }
            }
            if (newMemHover != hoveredMemberIdx && newMemHover >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.1f);
            }
            hoveredMemberIdx = newMemHover;
            hoveredMemberBtn = newMemBtn;

            // Level 3c: SAO UI Settings category menu hover
            int newCfgCatHover = -1;
            if (saoConfigMenuOpen && activeCat == 3) {
                float cx3 = configCatX();
                float cy3 = configCatY(4);
                boolean pureUiEditable = canEditServerSettings();
                for (int r = 0; r < 4; r++) {
                    float ry = cy3 + r * SUB_H;
                    if (mouseX >= cx3 && mouseX <= cx3 + CONFIG_CAT_W && mouseY >= ry && mouseY < ry + SUB_H) {
                        if (r == 0 && !pureUiEditable) {
                            hoveredActionTooltip = Text.translatable("saoui.settings.locked.admin");
                        } else {
                            newCfgCatHover = r;
                        }
                        break;
                    }
                }
            }
            if (newCfgCatHover != hoveredConfigCatIdx && newCfgCatHover >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.0f);
            }
            hoveredConfigCatIdx = newCfgCatHover;

            // Level 4c: SAO UI Settings items panel hover
            int newCfgItemHover = -1;
            if (saoConfigMenuOpen && activeCat == 3 && configGroup != ConfigGroup.NONE) {
                List<ConfigRowItem> cfgItems = buildConfigItems(configGroup);
                int maxCfgScroll = Math.max(0, cfgItems.size() - CONFIG_VISIBLE_ROWS);
                configScrollOffset = MathHelper.clamp(configScrollOffset, 0, maxCfgScroll);
                int visRows = Math.min(CONFIG_VISIBLE_ROWS, cfgItems.size());
                int parentRow = configGroup == ConfigGroup.GAMEPLAY ? 1 : 2;
                float lx4 = configListX();
                float ly4 = configListY(parentRow, 4, visRows);
                float contentW = maxCfgScroll > 0 ? (CONFIG_LIST_W - 6f) : CONFIG_LIST_W;
                for (int m = 0; m < visRows; m++) {
                    float ry = ly4 + m * SUB_H;
                    if (mouseX >= lx4 && mouseX <= lx4 + contentW && mouseY >= ry && mouseY < ry + SUB_H) {
                        int idx = configScrollOffset + m;
                        ConfigRowItem hoveredItem = cfgItems.get(idx);
                        if (hoveredItem.editable) {
                            newCfgItemHover = idx;
                        } else if (hoveredItem.lockedReason != null) {
                            hoveredActionTooltip = hoveredItem.lockedReason;
                        }
                        break;
                    }
                }
            }
            if (newCfgItemHover != hoveredConfigItemIdx && newCfgItemHover >= 0) {
                play(SoundEvents.UI_BUTTON_CLICK.value(), 2.1f);
            }
            hoveredConfigItemIdx = newCfgItemHover;
        }

        if (activeCat == 0) {
            drawPlayerCard(ctx, mouseX, mouseY, stats);
        }
        drawCategoryColumn(ctx);
        if (activeCat >= 0 && activeCat < categories.size()) {
            drawSubmenu(ctx);
        }
        if (statusMenuOpen && activeCat == 0) {
            drawStatusSubmenu(ctx, stats);
        }
        if (partyMenuOpen && activeCat == 2) {
            drawPartySubmenu(ctx, partyActions);
            if (partyPanelMode == PartyPanelMode.INVITE && inviteRowIdx >= 0) {
                drawInviteList(ctx, invitable, inviteRowIdx, partyActions.size());
            } else if (partyPanelMode == PartyPanelMode.MEMBERS && membersRowIdx >= 0) {
                drawMembersList(ctx, partyMembers, membersRowIdx, partyActions.size());
            }
        }
        if (saoConfigMenuOpen && activeCat == 3) {
            drawConfigCategorySubmenu(ctx);
            if (configGroup != ConfigGroup.NONE) {
                drawConfigItemsSubmenu(ctx);
            }
        }

        inviteBannerHover = false;
        if (dialog == DialogKind.NONE && SaoPartyClient.hasPendingInvite()) {
            drawPendingInviteToast(ctx, mouseX, mouseY);
        }

        if (dialog == DialogKind.NONE) {
            if (!hoveredEquipTooltip.isEmpty()) {
                ctx.drawItemTooltip(textRenderer, hoveredEquipTooltip, mouseX, mouseY);
            } else if (hoveredActionTooltip != null) {
                ctx.drawTooltip(textRenderer, hoveredActionTooltip, mouseX, mouseY);
            }
        }

        if (dialog != DialogKind.NONE) {
            ctx.draw();
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0f, 0f, 400f);
            drawDialog(ctx, mouseX, mouseY);
            ctx.getMatrices().pop();
        }
    }

    private int findPanelActionIndex(List<PartyActionItem> list, PartyPanelMode mode) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).opensPanel == mode) return i;
        }
        return -1;
    }

    private void drawPendingInviteToast(DrawContext ctx, int mouseX, int mouseY) {
        String inviter = SaoPartyClient.getPendingInviter();
        Text msg = Text.translatable("saoui.party.invite_confirm", inviter);
        float w = Math.max(170f, textRenderer.getWidth(msg) * 0.88f + 36f);
        float h = 22f;
        float x = width / 2f - w / 2f;
        float y = 14f;
        inviteBannerHover = mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + h;

        SaoDraw.rect(ctx, x + 2, y + 2, w, h, 0x38000000);
        if (inviteBannerHover) {
            SaoDraw.quadC(ctx, x, y, x, y + h, x + w, y + h, x + w, y, GOLD_TOP, GOLD_BOT, GOLD_BOT, GOLD_TOP);
        } else {
            SaoDraw.rect(ctx, x, y, w, h, PANEL_WHITE);
            SaoDraw.rect(ctx, x, y, w, 2f, GOLD_SOLID);
        }
        SaoDraw.textCentered(ctx, msg, width / 2f, y + 7f, 0.88f, inviteBannerHover ? 0xFFFFFFFF : TEXT_DARK, false);
    }

    /** Left translucent SAO character card with anime radial-spoke 10-node orbital ring and notched grey detail box. */
    private void drawPlayerCard(DrawContext ctx, int mouseX, int mouseY, PlayerStats stats) {
        if (client == null || client.player == null) return;
        float a = panelAnim(catOpenMs);
        if (a <= 0.02f) return;
        float x = cardX(a);
        float y = cardY();

        float headH = 20f;
        float footH = 72f;
        float footY = y + CARD_H - footH;

        // Soft drop shadow + translucent holographic glass rim & frosted white body
        SaoDraw.rect(ctx, x + 2, y + 3, CARD_W, CARD_H, SaoDraw.withAlpha(0x28000000, a));
        SaoDraw.rect(ctx, x - 0.8f, y - 0.8f, CARD_W + 1.6f, CARD_H + 1.6f, SaoDraw.withAlpha(CARD_BORDER, a));
        SaoDraw.rect(ctx, x, y, CARD_W, CARD_H, SaoDraw.withAlpha(PANEL_WHITE, a));
        SaoDraw.rect(ctx, x, y, CARD_W, 1.2f, SaoDraw.withAlpha(0xAAFFFFFF, a));

        // Clean inset header divider line (matching the anime Asuna / Kirito card reference)
        SaoDraw.rect(ctx, x + 10f, y + headH, CARD_W - 20f, 1f, SaoDraw.withAlpha(DIVIDER, a));

        // Bottom notched grey detail panel
        SaoDraw.rect(ctx, x, footY, CARD_W, footH, SaoDraw.withAlpha(PANEL_FOOTER, a));
        SaoDraw.tri(ctx, x + 11f, footY, x + 15.5f, footY - 4.5f, x + 20f, footY, SaoDraw.withAlpha(PANEL_FOOTER, a));

        // Right-pointing white triangle arrow connecting to the active Player category circle
        float ptrY = MathHelper.clamp(colY(0), y + headH + 10f, footY - 10f);
        SaoDraw.tri(ctx, x + CARD_W, ptrY - 5.5f, x + CARD_W, ptrY + 5.5f, x + CARD_W + 7.5f, ptrY, SaoDraw.withAlpha(PANEL_WHITE, a));

        if (a < 0.25f) return;

        // Header: centered player name
        SaoDraw.textCentered(ctx, client.player.getName(), x + CARD_W / 2f, y + 6f, 0.92f, SaoDraw.withAlpha(TEXT_DARK, a), false);

        // Anime radial spoke lines blooming outward from character center to the 10 orbital nodes
        float centerX = x + CARD_W / 2f;
        float centerY = y + headH + (CARD_H - headH - footH) / 2f;
        float bloom = 0.42f + 0.58f * a;
        int activeRingSlot = MathHelper.clamp(selectedNode, 0, RING_NODES - 1);
        for (int slot = 0; slot < RING_NODES; slot++) {
            float[] pos = ringNodePos(x, y, slot, bloom);
            boolean isGold = (slot == activeRingSlot);
            float dx = pos[0] - centerX;
            float dy = pos[1] - centerY;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 14f) {
                float sx0 = centerX + dx * (12f / len);
                float sy0 = centerY + dy * (12f / len);
                float sx1 = pos[0] - dx * (6.2f / len);
                float sy1 = pos[1] - dy * (6.2f / len);
                drawThinLine(ctx, sx0, sy0, sx1, sy1, isGold ? 0.55f : 0.40f,
                        SaoDraw.withAlpha(isGold ? GOLD_SOLID : 0xFF8C9298, (isGold ? 0.85f : 0.50f) * a));
            }
        }

        // 10-node SAO orbital ring blooming outward around the player character
        for (int slot = 0; slot < RING_NODES; slot++) {
            float[] pos = ringNodePos(x, y, slot, bloom);
            boolean isGold = (slot == activeRingSlot);
            EquipmentSlot eqSlot = equipmentSlotForNode(slot);
            boolean hasItem = (eqSlot == null) || !client.player.getEquippedStack(eqSlot).isEmpty();
            int outerRing = isGold ? GOLD_SOLID : (hasItem ? 0xFFA8A8A8 : 0xFF909090);
            int innerFill = isGold ? GOLD_SOLID : ICON_DARK;
            int iconColor = isGold ? 0xFFFFFFFF : (hasItem ? 0xFFF2F2F2 : 0x77CCCCCC);
            SaoDraw.circle(ctx, pos[0], pos[1], 6.0f, SaoDraw.withAlpha(0xFFFFFFFF, a));
            SaoDraw.ring(ctx, pos[0], pos[1], 6.0f, 0.9f, SaoDraw.withAlpha(outerRing, a));
            SaoDraw.circle(ctx, pos[0], pos[1], 4.5f, SaoDraw.withAlpha(innerFill, a));
            drawVectorIcon(ctx, iconForNode(slot), pos[0], pos[1], 0.42f, SaoDraw.withAlpha(iconColor, a));
        }

        // 3D character preview centered inside the orbital ring
        if (dialog == DialogKind.NONE && a >= 0.45f) {
            int ex = Math.round(x + CARD_W / 2f);
            int ey = Math.round(footY - 12f);
            InventoryScreen.drawEntity(ctx, ex, ey, 32, ex - mouseX, ey - 45f - mouseY, client.player);
        }

        // Bottom grey detail box: icon badge + title + multi-line breakdown of selected stat or equipment slot
        drawStatDetailBox(ctx, x, footY, a, stats);
    }

    private static void drawThinLine(DrawContext ctx, float x1, float y1, float x2, float y2, float halfW, int color) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.2f) return;
        float px = -dy / len * halfW;
        float py = dx / len * halfW;
        SaoDraw.quad(ctx, x1 + px, y1 + py, x1 - px, y1 - py, x2 - px, y2 - py, x2 + px, y2 + py, color);
    }

    private void drawStatDetailBox(DrawContext ctx, float x, float footY, float a, PlayerStats s) {
        int node = MathHelper.clamp(selectedNode, 0, RING_NODES - 1);
        Icon badgeIcon = iconForNode(node);
        Text title = titleForNode(node);

        // Circular dark icon badge + stat/slot title
        float bx = x + 15f;
        float by = footY + 12f;
        SaoDraw.circle(ctx, bx, by, 6.2f, SaoDraw.withAlpha(ICON_DARK, a));
        drawVectorIcon(ctx, badgeIcon, bx, by, 0.54f, SaoDraw.withAlpha(0xFFF6F6F6, a));
        SaoDraw.textScaled(ctx, title, x + 25f, footY + 8.5f, 0.90f, TEXT_DARK, false);

        float lx = x + 11f;
        float ly = footY + 23f;
        float ls = 0.72f;
        float step = 10.2f;

        EquipmentSlot eqSlot = equipmentSlotForNode(node);
        if (eqSlot != null) {
            drawEquipmentDetail(ctx, x, footY, lx, ly, a, eqSlot);
            return;
        }

        switch (node) {
            case 0 -> { // LEVEL
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.sao_level", s.level, SaoLevelLogic.MAX_LEVEL),
                        lx, ly, ls, TEXT_DARK, false);
                // Fine SAO EXP bar
                float expW = CARD_W - 22f;
                float expY = ly + 9.5f;
                float expFrac = SaoLevelClient.getExpProgress(client.player);
                SaoDraw.rect(ctx, lx, expY, expW, 2.5f, SaoDraw.withAlpha(0x885A6066, a));
                if (expW * expFrac > 0.3f) {
                    SaoDraw.rect(ctx, lx, expY, expW * expFrac, 2.5f, SaoDraw.withAlpha(s.maxLevel ? GOLD_SOLID : 0xFF3CAEE8, a));
                }
                String expTxt = s.maxLevel ? "EXP MAX" : ("EXP " + s.xp + " / " + s.xpNext);
                SaoDraw.textScaled(ctx, Text.literal(expTxt), lx, ly + 14.5f, 0.68f, TEXT_MUTED, false);
                String bonuses = "HP +" + fmt(s.saoHpBonus) + "  ATK +" + fmt(s.saoAttackBonus) + "  DEF +" + fmt(s.saoArmorBonus);
                SaoDraw.textScaled(ctx, Text.literal(bonuses), lx, ly + 25.5f, 0.66f, TEXT_MUTED, false);
            }
            case 1 -> { // HEALTH
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.hp_now", (int) Math.ceil(s.hp), (int) Math.ceil(s.maxHp)),
                        lx, ly, ls, TEXT_DARK, false);
                float frac = MathHelper.clamp(s.hp / s.maxHp, 0f, 1f);
                HealthTracker.State st = HealthTracker.update("player_hud", frac);
                SaoBar.stepped(ctx, lx, ly + 9.5f, CARD_W - 22f, 6.2f, 3.8f, 0.55f, 3.2f,
                        st.display, st.lag, frac, 0xFF909090, a);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.hp_base", fmt(s.baseHp)),
                        lx, ly + 19.5f, ls, TEXT_MUTED, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.sao_bonus", fmt(s.saoHpBonus)),
                        lx, ly + 29.5f, ls, TEXT_MUTED, false);
            }
            case 2 -> { // DEFENSE
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.def_total", fmt(s.totalArmor), fmt(s.totalToughness)),
                        lx, ly, ls, TEXT_DARK, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.def_gear", fmt(s.gearArmor)),
                        lx, ly + step, ls, TEXT_MUTED, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.sao_bonus", fmt(s.saoArmorBonus)),
                        lx, ly + step * 2f, ls, TEXT_MUTED, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.food", client.player.getHungerManager().getFoodLevel()),
                        lx, ly + step * 3f, ls, TEXT_MUTED, false);
            }
            case 3 -> { // ATTACK
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.atk_total", fmt(s.totalAttack)),
                        lx, ly, ls, TEXT_DARK, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.atk_weapon", fmt(s.weaponAttack)),
                        lx, ly + step, ls, TEXT_MUTED, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.sao_bonus", fmt(s.saoAttackBonus)),
                        lx, ly + step * 2f, ls, TEXT_MUTED, false);
                SaoDraw.textScaled(ctx, Text.translatable("saoui.stat.atk_ranged", fmt(s.saoAttackBonus)),
                        lx, ly + step * 3f, ls, TEXT_MUTED, false);
            }
        }
    }

    /** Renders equipped item details (icon, name, durability/count, slot stats, enchantments) in the card footer. */
    private void drawEquipmentDetail(DrawContext ctx, float x, float footY, float lx, float ly, float a, EquipmentSlot eqSlot) {
        if (client == null || client.player == null) return;
        ItemStack stack = client.player.getEquippedStack(eqSlot);
        float maxW = CARD_W - 22f;

        if (stack.isEmpty()) {
            SaoDraw.textScaled(ctx, Text.translatable("saoui.equip.empty"), lx, ly + 2f, 0.74f, TEXT_MUTED, false);
            return;
        }

        // Native 16x16 item icon in the top-right corner of the detail header (hidden behind modal dialogs)
        if (dialog == DialogKind.NONE && a >= 0.95f) {
            ctx.drawItem(stack, Math.round(x + CARD_W - 23f), Math.round(footY + 3f));
        }

        // Line 1: Item name (+ stack count when > 1)
        String rawName = stack.getName().getString();
        if (stack.getCount() > 1) {
            rawName = rawName + " x" + stack.getCount();
        }
        SaoDraw.textScaled(ctx, Text.literal(trimToWidth(rawName, maxW, 0.72f)),
                lx, footY + 22.5f, 0.72f, TEXT_DARK, false);

        // Collect attribute bonuses contributed by this item in its equipped slot
        final double[] vals = new double[4]; // 0:atk, 1:armor, 2:toughness, 3:kbRes
        final boolean[] hasBaseAtk = new boolean[1];
        Multimap<EntityAttribute, EntityAttributeModifier> mods = stack.getAttributeModifiers(eqSlot);
        for (Map.Entry<EntityAttribute, EntityAttributeModifier> en : mods.entries()) {
            EntityAttribute attr = en.getKey();
            EntityAttributeModifier mod = en.getValue();
            if (mod.getOperation() != EntityAttributeModifier.Operation.ADDITION) continue;
            if (attr.equals(EntityAttributes.GENERIC_ATTACK_DAMAGE)) {
                vals[0] += mod.getValue();
                if (mod.getId().equals(BASE_ATTACK_MODIFIER_UUID)) hasBaseAtk[0] = true;
            } else if (attr.equals(EntityAttributes.GENERIC_ARMOR)) {
                vals[1] += mod.getValue();
            } else if (attr.equals(EntityAttributes.GENERIC_ARMOR_TOUGHNESS)) {
                vals[2] += mod.getValue();
            } else if (attr.equals(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE)) {
                vals[3] += mod.getValue();
            }
        }

        List<String> statParts = new ArrayList<>();
        if (Math.abs(vals[0]) > 1e-4) {
            double shownAtk = hasBaseAtk[0] ? (vals[0] + 1.0) : vals[0];
            statParts.add(Text.translatable("saoui.equip.stat_atk", fmt(shownAtk)).getString());
        }
        if (Math.abs(vals[1]) > 1e-4) {
            statParts.add(Text.translatable("saoui.equip.stat_def", fmt(vals[1])).getString());
        }
        if (Math.abs(vals[2]) > 1e-4) {
            statParts.add(Text.translatable("saoui.equip.stat_tough", fmt(vals[2])).getString());
        }
        if (Math.abs(vals[3]) > 1e-4 && statParts.size() < 2) {
            statParts.add(Text.translatable("saoui.equip.stat_kb", fmt(vals[3] * 100.0)).getString());
        }
        String statSummary = String.join("  ", statParts);

        // Collect enchantments as individual labels so multi-enchant items wrap cleanly up to 2 lines
        Map<Enchantment, Integer> enchants = EnchantmentHelper.get(stack);
        List<String> enchantTokens = new ArrayList<>();
        if (!enchants.isEmpty()) {
            for (Map.Entry<Enchantment, Integer> entry : enchants.entrySet()) {
                enchantTokens.add(entry.getKey().getName(entry.getValue()).getString());
            }
        }

        float nextY;
        float lineStep;
        if (stack.isDamageable()) {
            int maxDmg = Math.max(1, stack.getMaxDamage());
            int rem = Math.max(0, maxDmg - stack.getDamage());
            float frac = MathHelper.clamp(rem / (float) maxDmg, 0f, 1f);
            float barY = footY + 30.5f;
            SaoDraw.rect(ctx, lx, barY, maxW, 2.5f, SaoDraw.withAlpha(0x885A6066, a));
            if (maxW * frac > 0.3f) {
                SaoDraw.rect(ctx, lx, barY, maxW * frac, 2.5f, SaoDraw.withAlpha(SaoDraw.hpColor(frac), a));
            }
            SaoDraw.textScaled(ctx, Text.translatable("saoui.equip.durability", rem, maxDmg),
                    lx, footY + 34.5f, 0.66f, TEXT_MUTED, false);
            nextY = footY + 43.0f;
            lineStep = 8.4f;
        } else {
            SaoDraw.textScaled(ctx, Text.translatable("saoui.equip.count", stack.getCount()),
                    lx, footY + 32.0f, 0.68f, TEXT_MUTED, false);
            nextY = footY + 41.5f;
            lineStep = 9.0f;
        }

        if (!statSummary.isEmpty()) {
            SaoDraw.textScaled(ctx, Text.literal(trimToWidth(statSummary, maxW, 0.65f)),
                    lx, nextY, 0.65f, TEXT_MUTED, false);
            nextY += lineStep;
        }
        if (!enchantTokens.isEmpty()) {
            float enchScale = 0.62f;
            int maxLines = statSummary.isEmpty() ? 3 : 2;
            List<String> lines = wrapTokens(enchantTokens, maxW, enchScale, maxLines);
            for (int li = 0; li < lines.size(); li++) {
                SaoDraw.textScaled(ctx, Text.literal(lines.get(li)),
                        lx, nextY + li * 7.8f, enchScale, 0xFF5A4BA8, false);
            }
        }
    }

    /** Packs comma-separated tokens into up to {@code maxLines} lines, appending ellipsis only if overflow remains. */
    private List<String> wrapTokens(List<String> tokens, float maxWidth, float scale, int maxLines) {
        List<String> lines = new ArrayList<>();
        float limit = maxWidth / scale;
        int idx = 0;
        for (int line = 0; line < maxLines && idx < tokens.size(); line++) {
            boolean isLast = (line == maxLines - 1);
            StringBuilder sb = new StringBuilder();
            while (idx < tokens.size()) {
                String tok = tokens.get(idx);
                String candidate = sb.isEmpty() ? tok : (sb + ", " + tok);
                if (textRenderer.getWidth(candidate) <= limit) {
                    sb.setLength(0);
                    sb.append(candidate);
                    idx++;
                } else if (sb.isEmpty()) {
                    sb.append(trimToWidth(tok, maxWidth, scale));
                    idx++;
                    break;
                } else {
                    break;
                }
            }
            if (isLast && idx < tokens.size()) {
                String suffix = " +" + (tokens.size() - idx);
                while (!sb.isEmpty() && textRenderer.getWidth(sb + suffix) > limit) {
                    int comma = sb.lastIndexOf(", ");
                    if (comma > 0) {
                        sb.setLength(comma);
                    } else {
                        sb.setLength(Math.max(0, sb.length() - 1));
                    }
                }
                sb.append(suffix);
            }
            lines.add(sb.toString());
        }
        return lines;
    }

    private void drawCategoryColumn(DrawContext ctx) {
        float cx = colX();
        for (int i = 0; i < categories.size(); i++) {
            float a = ease(appear(i));
            if (a <= 0f) continue;
            // Anime downward swipe-in stagger (like Kirito's two-finger downward swipe)
            float cy = colY(i) - (1f - a) * 26f;
            boolean active = (i == activeCat);
            boolean hov = (i == hoveredCat) && dialog == DialogKind.NONE;

            if (active) {
                SaoDraw.ring(ctx, cx, cy, R + 3.2f, 1.3f, SaoDraw.withAlpha(GOLD_TOP, 0.90f * a));
                SaoDraw.circle(ctx, cx, cy, R, SaoDraw.withAlpha(GOLD_SOLID, a));
                SaoDraw.ring(ctx, cx, cy, R, 1.0f, SaoDraw.withAlpha(0xFFFFFFFF, 0.92f * a));
                drawVectorIcon(ctx, categories.get(i).icon, cx, cy, 1.0f, SaoDraw.withAlpha(0xFFFFFFFF, a));
            } else {
                SaoDraw.circle(ctx, cx, cy, R, SaoDraw.withAlpha(hov ? 0xD8F6F6F6 : 0xB8E6EAEF, a));
                SaoDraw.ring(ctx, cx, cy, R + 2.4f, hov ? 1.2f : 0.9f,
                        SaoDraw.withAlpha(hov ? GOLD_TOP : 0x99FFFFFF, a));
                SaoDraw.ring(ctx, cx, cy, R, 0.95f, SaoDraw.withAlpha(0xDDFFFFFF, a));
                drawVectorIcon(ctx, categories.get(i).icon, cx, cy, 1.0f,
                        SaoDraw.withAlpha(hov ? GOLD_BOT : ICON_DARK, a));
            }

            if (i == 2 && SaoPartyClient.hasPendingInvite()) {
                SaoDraw.circle(ctx, cx + R - 1.5f, cy - R + 1.5f, 3.2f, SaoDraw.withAlpha(0xFFFF5040, a));
                SaoDraw.ring(ctx, cx + R - 1.5f, cy - R + 1.5f, 3.2f, 0.8f, SaoDraw.withAlpha(0xFFFFFFFF, a));
            }

            // Show a crisp floating SAO label pill when hovering an unexpanded category circle
            if (hov && !active) {
                Text catLabel = categories.get(i).label;
                float lw = textRenderer.getWidth(catLabel) * 0.82f + 12f;
                float lh = 15f;
                boolean placeLeft = (activeCat >= 0 && activeCat != 0);
                float lx = placeLeft ? (cx - R - 7f - lw) : (cx + R + 7f);
                float ly = cy - lh / 2f;
                SaoDraw.roundRect(ctx, lx, ly, lw, lh, 2f, SaoDraw.withAlpha(PANEL_WHITE, a));
                SaoDraw.textCentered(ctx, catLabel, lx + lw / 2f, ly + 4f, 0.82f, SaoDraw.withAlpha(TEXT_DARK, a), false);
            }
        }
    }

    private void drawSubmenu(DrawContext ctx) {
        if (activeCat < 0 || activeCat >= categories.size()) return;
        float a = panelAnim(catOpenMs);
        if (a <= 0.04f) return;

        List<SubItem> subs = categories.get(activeCat).subs;
        float sx = subX() - (1f - a) * 14f;
        float sy = subStartY(activeCat);
        float totalH = subs.size() * SUB_H;

        SaoDraw.rect(ctx, sx + 2, sy + 2, SUB_W, totalH, SaoDraw.withAlpha(0x28000000, a));

        float ptrY = MathHelper.clamp(colY(activeCat), sy + 6, sy + totalH - 6);
        int activeIdx = hoveredSub;
        if (activeIdx < 0) {
            if (activeCat == 0 && statusMenuOpen) activeIdx = 0;
            else if (activeCat == 2 && partyMenuOpen) activeIdx = 0;
            else if (activeCat == 3 && saoConfigMenuOpen) activeIdx = 0;
        }
        int ptrCol = (activeIdx >= 0 && sy + activeIdx * SUB_H <= ptrY && ptrY <= sy + (activeIdx + 1) * SUB_H)
                ? GOLD_SOLID : PANEL_WHITE;
        SaoDraw.tri(ctx, sx - 6, ptrY, sx, ptrY - 5, sx, ptrY + 5, SaoDraw.withAlpha(ptrCol, a));

        for (int j = 0; j < subs.size(); j++) {
            SubItem sub = subs.get(j);
            float ry = sy + j * SUB_H;
            boolean hov = (j == hoveredSub)
                    || (sub.cascade == Cascade.STATUS && statusMenuOpen && activeCat == 0)
                    || (sub.cascade == Cascade.PARTY && partyMenuOpen && activeCat == 2)
                    || (sub.cascade == Cascade.SAO_CONFIG && saoConfigMenuOpen && activeCat == 3);

            if (hov) {
                int top = sub.danger ? 0xEEE85A50 : GOLD_TOP;
                int bot = sub.danger ? 0xEEC8322A : GOLD_BOT;
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + SUB_W, ry + SUB_H, sx + SUB_W, ry,
                        SaoDraw.withAlpha(top, a), SaoDraw.withAlpha(bot, a),
                        SaoDraw.withAlpha(bot, a), SaoDraw.withAlpha(top, a));
            } else {
                SaoDraw.rect(ctx, sx, ry, SUB_W, SUB_H, SaoDraw.withAlpha(SUB_BG, a));
            }

            if (j > 0) {
                SaoDraw.rect(ctx, sx, ry, SUB_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 13f;
            float by = ry + SUB_H / 2f;
            int badgeBg = hov ? 0xFFFFFFFF : ICON_DARK;
            int badgeFg = hov ? (sub.danger ? 0xFFD83A30 : GOLD_BOT) : 0xFFF2F2F2;
            SaoDraw.circle(ctx, bx, by, 6.5f, SaoDraw.withAlpha(badgeBg, a));
            drawVectorIcon(ctx, sub.icon, bx, by, 0.56f, SaoDraw.withAlpha(badgeFg, a));

            int txtCol = hov ? 0xFFFFFFFF : TEXT_DARK;
            SaoDraw.textScaled(ctx, sub.label, sx + 25f, ry + (SUB_H - 7f) / 2f, 0.90f, SaoDraw.withAlpha(txtCol, a), false);

            if (sub.cascade == Cascade.PARTY && SaoPartyClient.hasPendingInvite()) {
                SaoDraw.circle(ctx, sx + SUB_W - 8f, by, 2.8f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : 0xFFFF5040, a));
            }
        }
    }

    /**
     * 3rd-level SAO Status detail list (matching the vertical-spine right list in the reference image):
     * Displays Level, Health, Defense, Attack with live values + Statistics button.
     */
    private void drawStatusSubmenu(DrawContext ctx, PlayerStats s) {
        float a = panelAnim(sub2OpenMs);
        if (a <= 0.04f) return;
        float sx = statusPanelX() - (1f - a) * 14f;
        float sy = statusPanelY();
        int rows = 5;
        float totalH = rows * SUB_H;

        // Soft drop shadow
        SaoDraw.rect(ctx, sx + 2, sy + 2, STATUS_W, totalH, SaoDraw.withAlpha(0x28000000, a));

        // Iconic SAO vertical silver spine bar along the left edge of the 3rd-level list
        SaoDraw.rect(ctx, sx - 2.5f, sy - 4f, 2f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        SaoDraw.rect(ctx, sx - 2.5f, sy - 4f, 0.8f, totalH + 8f, SaoDraw.withAlpha(0x80909090, a));

        // White triangular pointer with tiny dark center dot connecting from "Status" row
        float ptrY = MathHelper.clamp(subStartY(0) + SUB_H / 2f, sy + 6f, sy + totalH - 6f);
        SaoDraw.tri(ctx, sx - 9f, ptrY, sx - 2.5f, ptrY - 5f, sx - 2.5f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        SaoDraw.circle(ctx, sx - 4.8f, ptrY, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));

        Text[] labels = {
                Text.translatable("saoui.stat.level"),
                Text.translatable("saoui.stat.health"),
                Text.translatable("saoui.stat.defense"),
                Text.translatable("saoui.stat.attack"),
                Text.translatable("saoui.menu.vanilla_stats")
        };
        String[] values = {
                "LV " + s.level,
                (int) Math.ceil(s.hp) + "/" + (int) Math.ceil(s.maxHp),
                fmt(s.totalArmor),
                fmt(s.totalAttack),
                "\u203A"
        };
        Icon[] icons = {Icon.STAT_LV, Icon.STAT_HP, Icon.STAT_DEF, Icon.STAT_ATK, Icon.QUESTS};

        for (int r = 0; r < rows; r++) {
            float ry = sy + r * SUB_H;
            boolean hov = (r == hoveredStatusIdx) || (r < 4 && hoveredStatusIdx < 0 && r == selectedNode);

            if (hov) {
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + STATUS_W, ry + SUB_H, sx + STATUS_W, ry,
                        SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                        SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
            } else {
                SaoDraw.rect(ctx, sx, ry, STATUS_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            }
            if (r > 0) {
                SaoDraw.rect(ctx, sx, ry, STATUS_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 13f;
            float by = ry + SUB_H / 2f;
            SaoDraw.circle(ctx, bx, by, 6.5f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : ICON_DARK, a));
            drawVectorIcon(ctx, icons[r], bx, by, 0.56f, SaoDraw.withAlpha(hov ? GOLD_BOT : 0xFFF2F2F2, a));

            int txtCol = hov ? 0xFFFFFFFF : TEXT_DARK;
            int valCol = hov ? 0xFFFFFFFF : TEXT_MUTED;
            SaoDraw.textScaled(ctx, labels[r], sx + 25f, ry + (SUB_H - 7f) / 2f, 0.88f, SaoDraw.withAlpha(txtCol, a), false);

            float valScale = 0.82f;
            float vw = textRenderer.getWidth(values[r]) * valScale;
            SaoDraw.textScaled(ctx, Text.literal(values[r]), sx + STATUS_W - 7f - vw, ry + (SUB_H - 7f * valScale) / 2f,
                    valScale, SaoDraw.withAlpha(valCol, a), false);
        }
    }

    /** 3rd-level SAO Party submenu matching the anime (Members / Create / Invite / Dissolve or Leave). */
    private void drawPartySubmenu(DrawContext ctx, List<PartyActionItem> actions) {
        float a = panelAnim(sub2OpenMs);
        if (a <= 0.04f) return;
        float sx = sub2X() - (1f - a) * 14f;
        float sy = sub2StartY(actions.size());
        float totalH = actions.size() * SUB_H;

        SaoDraw.rect(ctx, sx + 2, sy + 2, SUB2_W, totalH, SaoDraw.withAlpha(0x28000000, a));

        float ptrY = MathHelper.clamp(subStartY(2) + SUB_H / 2f, sy + 6, sy + totalH - 6);
        SaoDraw.tri(ctx, sx - 6, ptrY, sx, ptrY - 5, sx, ptrY + 5, SaoDraw.withAlpha(PANEL_WHITE, a));

        for (int k = 0; k < actions.size(); k++) {
            PartyActionItem item = actions.get(k);
            float ry = sy + k * SUB_H;
            boolean hov = item.enabled && ((k == hoveredPartyIdx)
                    || (item.opensPanel != PartyPanelMode.NONE && item.opensPanel == partyPanelMode));

            if (hov) {
                int top = item.danger ? 0xEEE85A50 : GOLD_TOP;
                int bot = item.danger ? 0xEEC8322A : GOLD_BOT;
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + SUB2_W, ry + SUB_H, sx + SUB2_W, ry,
                        SaoDraw.withAlpha(top, a), SaoDraw.withAlpha(bot, a),
                        SaoDraw.withAlpha(bot, a), SaoDraw.withAlpha(top, a));
            } else {
                SaoDraw.rect(ctx, sx, ry, SUB2_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            }
            if (k > 0) {
                SaoDraw.rect(ctx, sx, ry, SUB2_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 13f;
            float by = ry + SUB_H / 2f;
            int badgeBg = !item.enabled ? 0xFFB0B0B0 : (hov ? 0xFFFFFFFF : ICON_DARK);
            int badgeFg = !item.enabled ? 0xFFE8E8E8 : (hov ? (item.danger ? 0xFFD83A30 : GOLD_BOT) : 0xFFF2F2F2);
            SaoDraw.circle(ctx, bx, by, 6.5f, SaoDraw.withAlpha(badgeBg, a));
            drawVectorIcon(ctx, item.icon, bx, by, 0.56f, SaoDraw.withAlpha(badgeFg, a));

            int txtCol = !item.enabled ? TEXT_DISABLED : (hov ? 0xFFFFFFFF : TEXT_DARK);
            SaoDraw.textScaled(ctx, item.label, sx + 25f, ry + (SUB_H - 7f) / 2f, 0.88f, SaoDraw.withAlpha(txtCol, a), false);
        }
    }

    /** 4th-level scrollable online player picker when clicking "Invite". */
    private void drawInviteList(DrawContext ctx, List<String> players, int inviteRowIdx, int partyCount) {
        float a = panelAnim(sub3OpenMs);
        if (a <= 0.04f) return;
        int total = players.size();
        int visRows = Math.min(INVITE_VISIBLE_ROWS, Math.max(1, total));
        int maxScroll = Math.max(0, total - INVITE_VISIBLE_ROWS);
        inviteScrollOffset = MathHelper.clamp(inviteScrollOffset, 0, maxScroll);

        float sx = sub3X() - (1f - a) * 14f;
        float sy = sub3StartY(inviteRowIdx, partyCount, visRows);
        float totalH = visRows * SUB_H;

        SaoDraw.rect(ctx, sx + 2, sy + 2, SUB3_W, totalH, SaoDraw.withAlpha(0x28000000, a));
        float ptrY = MathHelper.clamp(sub2StartY(partyCount) + inviteRowIdx * SUB_H + SUB_H / 2f, sy + 6, sy + totalH - 6);
        SaoDraw.tri(ctx, sx - 6, ptrY, sx, ptrY - 5, sx, ptrY + 5, SaoDraw.withAlpha(PANEL_WHITE, a));

        if (players.isEmpty()) {
            SaoDraw.rect(ctx, sx, sy, SUB3_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            SaoDraw.textCentered(ctx, Text.translatable("saoui.party.no_players"), sx + SUB3_W / 2f, sy + 7f, 0.78f, SaoDraw.withAlpha(TEXT_DISABLED, a), false);
            return;
        }

        float contentW = maxScroll > 0 ? (SUB3_W - 6f) : SUB3_W;
        for (int i = 0; i < visRows; i++) {
            int idx = inviteScrollOffset + i;
            if (idx >= total) break;
            String name = players.get(idx);
            float ry = sy + i * SUB_H;
            boolean hov = (idx == hoveredInviteIdx);

            if (hov) {
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + contentW, ry + SUB_H, sx + contentW, ry,
                        SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                        SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
            } else {
                SaoDraw.rect(ctx, sx, ry, SUB3_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            }
            if (i > 0) {
                SaoDraw.rect(ctx, sx, ry, contentW, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 12f;
            float by = ry + SUB_H / 2f;
            SaoDraw.circle(ctx, bx, by, 5.8f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : ICON_DARK, a));
            drawVectorIcon(ctx, Icon.PLAYER, bx, by, 0.50f, SaoDraw.withAlpha(hov ? GOLD_BOT : 0xFFF2F2F2, a));
            String shown = trimToWidth(name, contentW - 26f, 0.84f);
            SaoDraw.textScaled(ctx, Text.literal(shown), sx + 22f, ry + (SUB_H - 7f) / 2f, 0.84f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : TEXT_DARK, a), false);
        }

        if (maxScroll > 0) {
            float barX = sx + SUB3_W - 5f;
            SaoDraw.rect(ctx, barX, sy, 5f, totalH, SaoDraw.withAlpha(0xDCE4E6E8, a));
            float trackH = totalH - 4f;
            float thumbH = Math.max(14f, trackH * (visRows / (float) total));
            float thumbY = sy + 2f + (trackH - thumbH) * (inviteScrollOffset / (float) maxScroll);
            SaoDraw.rect(ctx, barX + 1f, thumbY, 3f, thumbH, SaoDraw.withAlpha(GOLD_SOLID, a));
            if (inviteScrollOffset > 0) {
                SaoDraw.textCentered(ctx, Text.literal("\u25B2"), sx + contentW / 2f, sy - 8.5f, 0.65f, SaoDraw.withAlpha(GOLD_SOLID, a), false);
            }
            if (inviteScrollOffset < maxScroll) {
                SaoDraw.textCentered(ctx, Text.literal("\u25BC"), sx + contentW / 2f, sy + totalH + 1.5f, 0.65f, SaoDraw.withAlpha(GOLD_SOLID, a), false);
            }
        }
    }

    /** 4th-level scrollable Party Members panel showing every member's SAO level, leader badge, and leader Kick / Transfer controls. */
    private void drawMembersList(DrawContext ctx, List<MemberInfo> members, int membersRowIdx, int partyCount) {
        float a = panelAnim(sub3OpenMs);
        if (a <= 0.04f) return;
        int total = members.size();
        int visRows = Math.min(MEMBERS_VISIBLE_ROWS, Math.max(1, total));
        int maxScroll = Math.max(0, total - MEMBERS_VISIBLE_ROWS);
        membersScrollOffset = MathHelper.clamp(membersScrollOffset, 0, maxScroll);

        float sx = sub3X() - (1f - a) * 14f;
        float sy = sub3StartY(membersRowIdx, partyCount, visRows);
        float totalH = visRows * SUB_H;

        SaoDraw.rect(ctx, sx + 2, sy + 2, MEMBERS_W, totalH, SaoDraw.withAlpha(0x28000000, a));
        float ptrY = MathHelper.clamp(sub2StartY(partyCount) + membersRowIdx * SUB_H + SUB_H / 2f, sy + 6, sy + totalH - 6);
        SaoDraw.tri(ctx, sx - 6, ptrY, sx, ptrY - 5, sx, ptrY + 5, SaoDraw.withAlpha(PANEL_WHITE, a));

        if (members.isEmpty()) {
            SaoDraw.rect(ctx, sx, sy, MEMBERS_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            SaoDraw.textCentered(ctx, Text.translatable("saoui.party.no_players"), sx + MEMBERS_W / 2f, sy + 7f, 0.78f, SaoDraw.withAlpha(TEXT_DISABLED, a), false);
            return;
        }

        boolean isLeader = SaoPartyClient.isLeader();
        UUID selfId = client != null && client.player != null ? client.player.getUuid() : null;
        float contentW = maxScroll > 0 ? (MEMBERS_W - 6f) : MEMBERS_W;

        for (int i = 0; i < visRows; i++) {
            int idx = membersScrollOffset + i;
            if (idx >= total) break;
            MemberInfo m = members.get(idx);
            float ry = sy + i * SUB_H;
            boolean hov = (idx == hoveredMemberIdx);
            boolean memberIsLeader = SaoPartyClient.isLeaderUuid(m.uuid());
            boolean showActions = isLeader && selfId != null && !m.uuid().equals(selfId);

            if (hov) {
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + contentW, ry + SUB_H, sx + contentW, ry,
                        SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                        SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
            } else {
                SaoDraw.rect(ctx, sx, ry, MEMBERS_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            }
            if (i > 0) {
                SaoDraw.rect(ctx, sx, ry, contentW, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float by = ry + SUB_H / 2f;
            if (memberIsLeader) {
                SaoDraw.textCentered(ctx, Text.literal("\u2605"), sx + 10f, ry + 6.5f, 0.90f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : GOLD_SOLID, a), false);
            } else {
                float frac = MathHelper.clamp(m.hp() / Math.max(1f, m.maxHp()), 0f, 1f);
                SaoDraw.circle(ctx, sx + 10f, by, 3.2f, SaoDraw.withAlpha(SaoDraw.hpColor(frac), a));
            }

            String lvStr = "LV " + m.level();
            float lvW = textRenderer.getWidth(lvStr) * 0.72f;
            float rightReserve = showActions ? 32f : 6f;
            float lvX = sx + contentW - rightReserve - lvW;
            float nameMaxW = Math.max(24f, lvX - (sx + 18f) - 4f);
            String shownName = trimToWidth(m.name(), nameMaxW, 0.80f);

            SaoDraw.textScaled(ctx, Text.literal(shownName), sx + 18f, ry + (SUB_H - 7f * 0.80f) / 2f,
                    0.80f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : TEXT_DARK, a), false);
            SaoDraw.textScaled(ctx, Text.literal(lvStr), lvX, ry + (SUB_H - 7f * 0.72f) / 2f,
                    0.72f, SaoDraw.withAlpha(hov ? 0xFFFFFFFF : TEXT_MUTED, a), false);

            if (showActions) {
                float transX = sx + contentW - 28f;
                float kickX = sx + contentW - 14f;
                float btnY = ry + 4f;
                boolean transHov = hov && hoveredMemberBtn == 0;
                boolean kickHov = hov && hoveredMemberBtn == 1;

                SaoDraw.roundRect(ctx, transX, btnY, 11f, 14f, 2f,
                        SaoDraw.withAlpha(transHov ? 0xFF357BC6 : (hov ? 0x44FFFFFF : 0xFFE6E8EA), a));
                SaoDraw.textCentered(ctx, Text.literal("\u2605"), transX + 5.5f, btnY + 3.2f, 0.78f,
                        SaoDraw.withAlpha(transHov ? 0xFFFFFFFF : (hov ? 0xFFFFFFFF : GOLD_BOT), a), false);

                SaoDraw.roundRect(ctx, kickX, btnY, 11f, 14f, 2f,
                        SaoDraw.withAlpha(kickHov ? 0xFFD83A30 : (hov ? 0x44FFFFFF : 0xFFE6E8EA), a));
                SaoDraw.textCentered(ctx, Text.literal("\u2715"), kickX + 5.5f, btnY + 3.2f, 0.76f,
                        SaoDraw.withAlpha(kickHov ? 0xFFFFFFFF : (hov ? 0xFFFFFFFF : 0xFFD83A30), a), false);
            }
        }

        if (maxScroll > 0) {
            float barX = sx + MEMBERS_W - 5f;
            SaoDraw.rect(ctx, barX, sy, 5f, totalH, SaoDraw.withAlpha(0xDCE4E6E8, a));
            float trackH = totalH - 4f;
            float thumbH = Math.max(14f, trackH * (visRows / (float) total));
            float thumbY = sy + 2f + (trackH - thumbH) * (membersScrollOffset / (float) maxScroll);
            SaoDraw.rect(ctx, barX + 1f, thumbY, 3f, thumbH, SaoDraw.withAlpha(GOLD_SOLID, a));
            if (membersScrollOffset > 0) {
                SaoDraw.textCentered(ctx, Text.literal("\u25B2"), sx + contentW / 2f, sy - 8.5f, 0.65f, SaoDraw.withAlpha(GOLD_SOLID, a), false);
            }
            if (membersScrollOffset < maxScroll) {
                SaoDraw.textCentered(ctx, Text.literal("\u25BC"), sx + contentW / 2f, sy + totalH + 1.5f, 0.65f, SaoDraw.withAlpha(GOLD_SOLID, a), false);
            }
        }
    }

    /** 3rd-level SAO UI Settings category menu matching the exact SAO spine-list aesthetic. */
    private void drawConfigCategorySubmenu(DrawContext ctx) {
        float a = panelAnim(sub2OpenMs);
        if (a <= 0.04f) return;

        int rows = 4;
        float sx = configCatX() - (1f - a) * 14f;
        float sy = configCatY(rows);
        float totalH = rows * SUB_H;

        SaoDraw.rect(ctx, sx + 2, sy + 2, CONFIG_CAT_W, totalH, SaoDraw.withAlpha(0x28000000, a));
        SaoDraw.rect(ctx, sx - 2.5f, sy - 4f, 2f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        SaoDraw.rect(ctx, sx - 2.5f, sy - 4f, 0.8f, totalH + 8f, SaoDraw.withAlpha(0x80909090, a));

        float ptrY = MathHelper.clamp(subStartY(3) + SUB_H / 2f, sy + 6f, sy + totalH - 6f);
        SaoDraw.tri(ctx, sx - 9f, ptrY, sx - 2.5f, ptrY - 5f, sx - 2.5f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        SaoDraw.circle(ctx, sx - 4.8f, ptrY, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));

        boolean pureUi = SaoLevelClient.isPureUiMode();
        boolean pureUiEditable = canEditServerSettings();
        Text[] labels = {
                Text.translatable("saoui.settings.pure_ui_short"),
                Text.translatable("saoui.settings.section.gameplay"),
                Text.translatable("saoui.settings.section.visual"),
                Text.translatable("saoui.settings.reset")
        };
        String[] values = {
                onOff(pureUi),
                "\u203A",
                "\u203A",
                ""
        };
        Icon[] icons = {Icon.STAT_LV, Icon.STAT_ATK, Icon.SETTINGS, Icon.CLOSE};

        for (int r = 0; r < rows; r++) {
            float ry = sy + r * SUB_H;
            boolean isDanger = (r == 3);
            boolean rowLocked = (r == 0 && !pureUiEditable);
            boolean opened = (r == 1 && configGroup == ConfigGroup.GAMEPLAY)
                    || (r == 2 && configGroup == ConfigGroup.VISUAL);
            boolean hov = !rowLocked && ((r == hoveredConfigCatIdx) || opened);

            if (hov) {
                int top = isDanger ? 0xEEE85A50 : GOLD_TOP;
                int bot = isDanger ? 0xEEC8322A : GOLD_BOT;
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + CONFIG_CAT_W, ry + SUB_H, sx + CONFIG_CAT_W, ry,
                        SaoDraw.withAlpha(top, a), SaoDraw.withAlpha(bot, a),
                        SaoDraw.withAlpha(bot, a), SaoDraw.withAlpha(top, a));
            } else {
                int rowBg = rowLocked ? 0xE2E8ECEF : PANEL_WHITE;
                SaoDraw.rect(ctx, sx, ry, CONFIG_CAT_W, SUB_H, SaoDraw.withAlpha(rowBg, a));
            }
            if (r > 0) {
                SaoDraw.rect(ctx, sx, ry, CONFIG_CAT_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 13f;
            float by = ry + SUB_H / 2f;
            int badgeBg = hov ? 0xFFFFFFFF : (rowLocked ? 0xFF9EA4AA : ICON_DARK);
            int badgeFg = hov ? (isDanger ? 0xFFD83A30 : GOLD_BOT) : 0xFFF2F2F2;
            SaoDraw.circle(ctx, bx, by, 6.5f, SaoDraw.withAlpha(badgeBg, a));
            drawVectorIcon(ctx, icons[r], bx, by, 0.56f, SaoDraw.withAlpha(badgeFg, a));

            int txtCol = hov ? 0xFFFFFFFF : (rowLocked ? 0xFF72787E : TEXT_DARK);
            float valScale = 0.80f;
            float vw = values[r].isEmpty() ? 0f : textRenderer.getWidth(values[r]) * valScale;
            float lockReserve = rowLocked ? 9f : 0f;
            float labelMaxW = CONFIG_CAT_W - 32f - (vw > 0f ? vw + 4f + lockReserve : 0f);
            String labelShown = trimToWidth(labels[r].getString(), labelMaxW, 0.86f);
            SaoDraw.textScaled(ctx, Text.literal(labelShown), sx + 25f, ry + (SUB_H - 7f * 0.86f) / 2f,
                    0.86f, SaoDraw.withAlpha(txtCol, a), false);

            if (!values[r].isEmpty()) {
                int valCol;
                if (hov) {
                    valCol = 0xFFFFFFFF;
                } else if (r == 0) {
                    valCol = rowLocked
                            ? (pureUi ? 0xFF6B9E5C : 0xFF969CA2)
                            : (pureUi ? 0xFF3E9424 : TEXT_DISABLED);
                } else {
                    valCol = TEXT_MUTED;
                }
                float valX = sx + CONFIG_CAT_W - 7f - vw;
                if (rowLocked) {
                    drawMiniLock(ctx, valX - 7.5f, ry + SUB_H / 2f, SaoDraw.withAlpha(0xFF8C9298, a));
                }
                SaoDraw.textScaled(ctx, Text.literal(values[r]), valX,
                        ry + (SUB_H - 7f * valScale) / 2f, valScale, SaoDraw.withAlpha(valCol, a), false);
            }
        }
    }

    /** Small vector padlock indicator for read-only (viewable, non-clickable) settings. */
    private static void drawMiniLock(DrawContext ctx, float cx, float cy, int color) {
        // Shackle arch
        SaoDraw.rect(ctx, cx - 1.6f, cy - 3.0f, 3.2f, 0.8f, color);
        SaoDraw.rect(ctx, cx - 1.6f, cy - 2.4f, 0.8f, 1.8f, color);
        SaoDraw.rect(ctx, cx + 0.8f, cy - 2.4f, 0.8f, 1.8f, color);
        // Lock body
        SaoDraw.rect(ctx, cx - 2.4f, cy - 0.7f, 4.8f, 3.6f, color);
    }

    /** 4th-level SAO UI Settings items panel (Gameplay / Visuals) sliding smoothly out to the right. */
    private void drawConfigItemsSubmenu(DrawContext ctx) {
        float a = panelAnim(sub3OpenMs);
        if (a <= 0.04f) return;

        List<ConfigRowItem> items = buildConfigItems(configGroup);
        if (items.isEmpty()) return;

        int total = items.size();
        int visRows = Math.min(CONFIG_VISIBLE_ROWS, total);
        int maxScroll = Math.max(0, total - CONFIG_VISIBLE_ROWS);
        configScrollOffset = MathHelper.clamp(configScrollOffset, 0, maxScroll);

        int parentRow = configGroup == ConfigGroup.GAMEPLAY ? 1 : 2;
        float sx = configListX() - (1f - a) * 14f;
        float sy = configListY(parentRow, 4, visRows);
        float totalH = visRows * SUB_H;

        SaoDraw.rect(ctx, sx + 2, sy + 2, CONFIG_LIST_W, totalH, SaoDraw.withAlpha(0x28000000, a));
        SaoDraw.rect(ctx, sx - 2.5f, sy - 4f, 2f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        SaoDraw.rect(ctx, sx - 2.5f, sy - 4f, 0.8f, totalH + 8f, SaoDraw.withAlpha(0x80909090, a));

        float ptrY = MathHelper.clamp(configCatY(4) + parentRow * SUB_H + SUB_H / 2f, sy + 6f, sy + totalH - 6f);
        SaoDraw.tri(ctx, sx - 9f, ptrY, sx - 2.5f, ptrY - 5f, sx - 2.5f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        SaoDraw.circle(ctx, sx - 4.8f, ptrY, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));

        float contentW = maxScroll > 0 ? (CONFIG_LIST_W - 6f) : CONFIG_LIST_W;
        for (int i = 0; i < visRows; i++) {
            int idx = configScrollOffset + i;
            if (idx >= total) break;
            ConfigRowItem item = items.get(idx);
            float ry = sy + i * SUB_H;
            boolean locked = !item.editable;
            boolean hov = !locked && (idx == hoveredConfigItemIdx);

            if (hov) {
                SaoDraw.quadC(ctx, sx, ry, sx, ry + SUB_H, sx + contentW, ry + SUB_H, sx + contentW, ry,
                        SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                        SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
            } else {
                int rowBg = locked ? 0xE2E8ECEF : PANEL_WHITE;
                SaoDraw.rect(ctx, sx, ry, CONFIG_LIST_W, SUB_H, SaoDraw.withAlpha(rowBg, a));
            }
            if (i > 0) {
                SaoDraw.rect(ctx, sx, ry, contentW, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 12f;
            float by = ry + SUB_H / 2f;
            int badgeBg = hov ? 0xFFFFFFFF : (locked ? 0xFF9EA4AA : ICON_DARK);
            SaoDraw.circle(ctx, bx, by, 6.0f, SaoDraw.withAlpha(badgeBg, a));
            drawVectorIcon(ctx, item.icon, bx, by, 0.52f, SaoDraw.withAlpha(hov ? GOLD_BOT : 0xFFF2F2F2, a));

            float valScale = 0.78f;
            String valStr = item.valueText.getString();
            float vw = textRenderer.getWidth(valStr) * valScale;
            float lockReserve = locked ? 9f : 0f;
            float labelMaxW = contentW - 31f - vw - 5f - lockReserve;
            String labelShown = trimToWidth(item.label.getString(), labelMaxW, 0.82f);

            int txtCol = hov ? 0xFFFFFFFF : (locked ? 0xFF72787E : TEXT_DARK);
            int valCol = hov ? 0xFFFFFFFF : (locked
                    ? (item.activeHighlight ? 0xFF6B9E5C : 0xFF969CA2)
                    : (item.activeHighlight ? 0xFF3E9424 : TEXT_DISABLED));

            SaoDraw.textScaled(ctx, Text.literal(labelShown), sx + 23f, ry + (SUB_H - 7f * 0.82f) / 2f,
                    0.82f, SaoDraw.withAlpha(txtCol, a), false);
            float valX = sx + contentW - 6f - vw;
            if (locked) {
                drawMiniLock(ctx, valX - 7.5f, ry + SUB_H / 2f, SaoDraw.withAlpha(0xFF8C9298, a));
            }
            SaoDraw.textScaled(ctx, Text.literal(valStr), valX,
                    ry + (SUB_H - 7f * valScale) / 2f, valScale, SaoDraw.withAlpha(valCol, a), false);
        }

        if (maxScroll > 0) {
            float barX = sx + CONFIG_LIST_W - 5f;
            SaoDraw.rect(ctx, barX, sy, 5f, totalH, SaoDraw.withAlpha(0xDCE4E6E8, a));
            float trackH = totalH - 4f;
            float thumbH = Math.max(14f, trackH * (visRows / (float) total));
            float thumbY = sy + 2f + (trackH - thumbH) * (configScrollOffset / (float) maxScroll);
            SaoDraw.rect(ctx, barX + 1f, thumbY, 3f, thumbH, SaoDraw.withAlpha(GOLD_SOLID, a));
        }
    }

    /** Crisp 2D SAO vector icons drawn purely with polygons (no 3D item depth issues). */
    private void drawVectorIcon(DrawContext ctx, Icon icon, float cx, float cy, float s, int color) {
        switch (icon) {
            case PLAYER -> {
                SaoDraw.circle(ctx, cx, cy - 2.6f * s, 2.3f * s, color);
                SaoDraw.quad(ctx,
                        cx - 4.4f * s, cy + 4.4f * s,
                        cx + 4.4f * s, cy + 4.4f * s,
                        cx + 3.2f * s, cy + 0.8f * s,
                        cx - 3.2f * s, cy + 0.8f * s, color);
            }
            case PARTY -> {
                SaoDraw.circle(ctx, cx - 2.2f * s, cy - 2.2f * s, 1.8f * s, color);
                SaoDraw.quad(ctx,
                        cx - 5.2f * s, cy + 4.0f * s,
                        cx + 0.8f * s, cy + 4.0f * s,
                        cx - 0.1f * s, cy + 0.6f * s,
                        cx - 4.3f * s, cy + 0.6f * s, color);
                SaoDraw.circle(ctx, cx + 2.3f * s, cy - 1.6f * s, 1.55f * s, color);
                SaoDraw.quad(ctx,
                        cx - 0.2f * s, cy + 4.0f * s,
                        cx + 5.0f * s, cy + 4.0f * s,
                        cx + 4.2f * s, cy + 1.1f * s,
                        cx + 0.6f * s, cy + 1.1f * s, color);
            }
            case ITEMS -> {
                SaoDraw.rect(ctx, cx - 4.5f * s, cy - 2.2f * s, 9f * s, 6.4f * s, color);
                SaoDraw.rect(ctx, cx - 2.2f * s, cy - 4.2f * s, 4.4f * s, 1.2f * s, color);
                SaoDraw.rect(ctx, cx - 2.2f * s, cy - 4.2f * s, 1.1f * s, 2.2f * s, color);
                SaoDraw.rect(ctx, cx + 1.1f * s, cy - 4.2f * s, 1.1f * s, 2.2f * s, color);
            }
            case QUESTS -> {
                SaoDraw.rect(ctx, cx - 4.2f * s, cy - 3.5f * s, 8.4f * s, 1.5f * s, color);
                SaoDraw.rect(ctx, cx - 4.2f * s, cy - 0.7f * s, 8.4f * s, 1.5f * s, color);
                SaoDraw.rect(ctx, cx - 4.2f * s, cy + 2.1f * s, 5.8f * s, 1.5f * s, color);
            }
            case SETTINGS -> {
                SaoDraw.ring(ctx, cx, cy, 4.0f * s, 1.5f * s, color);
                SaoDraw.rect(ctx, cx - 0.9f * s, cy - 5.2f * s, 1.8f * s, 1.6f * s, color);
                SaoDraw.rect(ctx, cx - 0.9f * s, cy + 3.6f * s, 1.8f * s, 1.6f * s, color);
                SaoDraw.rect(ctx, cx - 5.2f * s, cy - 0.9f * s, 1.6f * s, 1.8f * s, color);
                SaoDraw.rect(ctx, cx + 3.6f * s, cy - 0.9f * s, 1.6f * s, 1.8f * s, color);
            }
            case LOGOUT -> {
                SaoDraw.ring(ctx, cx, cy + 0.5f * s, 4.2f * s, 1.4f * s, color);
                SaoDraw.rect(ctx, cx - 0.85f * s, cy - 4.8f * s, 1.7f * s, 4.5f * s, color);
            }
            case PLUS -> {
                SaoDraw.rect(ctx, cx - 4.2f * s, cy - 1.1f * s, 8.4f * s, 2.2f * s, color);
                SaoDraw.rect(ctx, cx - 1.1f * s, cy - 4.2f * s, 2.2f * s, 8.4f * s, color);
            }
            case INVITE -> {
                SaoDraw.circle(ctx, cx, cy - 2.9f * s, 1.7f * s, color);
                SaoDraw.circle(ctx, cx - 2.9f * s, cy + 2.2f * s, 1.7f * s, color);
                SaoDraw.circle(ctx, cx + 2.9f * s, cy + 2.2f * s, 1.7f * s, color);
            }
            case CLOSE -> {
                SaoDraw.quad(ctx, cx - 3.6f * s, cy - 4.6f * s, cx - 4.6f * s, cy - 3.6f * s,
                        cx + 3.6f * s, cy + 4.6f * s, cx + 4.6f * s, cy + 3.6f * s, color);
                SaoDraw.quad(ctx, cx + 3.6f * s, cy - 4.6f * s, cx - 4.6f * s, cy + 3.6f * s,
                        cx - 3.6f * s, cy + 4.6f * s, cx + 4.6f * s, cy - 3.6f * s, color);
            }
            case STAT_LV -> {
                // SAO diamond emblem
                SaoDraw.diamond(ctx, cx, cy, 4.0f * s, 5.2f * s, color);
            }
            case STAT_HP -> {
                // Clean medical / HP cross
                SaoDraw.rect(ctx, cx - 4.4f * s, cy - 1.5f * s, 8.8f * s, 3.0f * s, color);
                SaoDraw.rect(ctx, cx - 1.5f * s, cy - 4.4f * s, 3.0f * s, 8.8f * s, color);
            }
            case STAT_DEF -> {
                // Shield silhouette
                SaoDraw.rect(ctx, cx - 3.8f * s, cy - 4.2f * s, 7.6f * s, 4.5f * s, color);
                SaoDraw.tri(ctx, cx - 3.8f * s, cy + 0.3f * s, cx + 3.8f * s, cy + 0.3f * s, cx, cy + 5.0f * s, color);
            }
            case STAT_ATK -> {
                // Crossed swords (matching the "二刀流" icon in the reference image!)
                SaoDraw.quad(ctx, cx - 4.2f * s, cy - 4.4f * s, cx - 4.8f * s, cy - 3.2f * s,
                        cx + 3.6f * s, cy + 4.4f * s, cx + 4.6f * s, cy + 3.4f * s, color);
                SaoDraw.quad(ctx, cx + 4.2f * s, cy - 4.4f * s, cx - 4.6f * s, cy + 3.4f * s,
                        cx - 3.6f * s, cy + 4.4f * s, cx + 4.8f * s, cy - 3.2f * s, color);
            }
            case EQ_MAINHAND -> {
                // Single diagonal sword (tip top-right, hilt bottom-left)
                SaoDraw.quad(ctx, cx + 2.8f * s, cy - 4.2f * s, cx - 1.8f * s, cy + 0.4f * s,
                        cx - 0.4f * s, cy + 1.8f * s, cx + 4.2f * s, cy - 2.8f * s, color);
                SaoDraw.tri(ctx, cx + 2.8f * s, cy - 4.2f * s, cx + 4.2f * s, cy - 2.8f * s,
                        cx + 4.6f * s, cy - 4.6f * s, color);
                SaoDraw.quad(ctx, cx - 3.2f * s, cy - 0.6f * s, cx - 2.2f * s, cy - 1.6f * s,
                        cx + 1.6f * s, cy + 2.2f * s, cx + 0.6f * s, cy + 3.2f * s, color);
                SaoDraw.quad(ctx, cx - 1.6f * s, cy + 1.0f * s, cx - 4.2f * s, cy + 3.6f * s,
                        cx - 3.2f * s, cy + 4.6f * s, cx - 0.6f * s, cy + 2.0f * s, color);
            }
            case EQ_OFFHAND -> {
                // Hollow buckler shield with center boss (distinct from solid STAT_DEF shield)
                SaoDraw.rect(ctx, cx - 3.6f * s, cy - 4.4f * s, 7.2f * s, 1.6f * s, color);
                SaoDraw.rect(ctx, cx - 3.6f * s, cy - 4.4f * s, 1.5f * s, 5.4f * s, color);
                SaoDraw.rect(ctx, cx + 2.1f * s, cy - 4.4f * s, 1.5f * s, 5.4f * s, color);
                SaoDraw.quad(ctx, cx - 3.6f * s, cy + 0.6f * s, cx, cy + 4.8f * s,
                        cx, cy + 3.2f * s, cx - 2.1f * s, cy + 0.6f * s, color);
                SaoDraw.quad(ctx, cx + 2.1f * s, cy + 0.6f * s, cx, cy + 3.2f * s,
                        cx, cy + 4.8f * s, cx + 3.6f * s, cy + 0.6f * s, color);
                SaoDraw.circle(ctx, cx, cy - 0.6f * s, 1.1f * s, color);
            }
            case EQ_HELMET -> {
                // Medieval T-visor helmet silhouette
                SaoDraw.rect(ctx, cx - 2.4f * s, cy - 4.7f * s, 4.8f * s, 1.1f * s, color);
                SaoDraw.rect(ctx, cx - 3.8f * s, cy - 3.8f * s, 7.6f * s, 3.6f * s, color);
                SaoDraw.rect(ctx, cx - 4.0f * s, cy - 0.4f * s, 2.0f * s, 4.2f * s, color);
                SaoDraw.rect(ctx, cx + 2.0f * s, cy - 0.4f * s, 2.0f * s, 4.2f * s, color);
                SaoDraw.rect(ctx, cx - 0.7f * s, cy - 0.4f * s, 1.4f * s, 2.5f * s, color);
            }
            case EQ_CHESTPLATE -> {
                // Armor chestplate with pauldrons and neck cutout
                SaoDraw.rect(ctx, cx - 4.8f * s, cy - 3.8f * s, 2.2f * s, 3.4f * s, color);
                SaoDraw.rect(ctx, cx + 2.6f * s, cy - 3.8f * s, 2.2f * s, 3.4f * s, color);
                SaoDraw.rect(ctx, cx - 3.2f * s, cy - 4.2f * s, 2.0f * s, 1.6f * s, color);
                SaoDraw.rect(ctx, cx + 1.2f * s, cy - 4.2f * s, 2.0f * s, 1.6f * s, color);
                SaoDraw.rect(ctx, cx - 3.0f * s, cy - 2.6f * s, 6.0f * s, 6.8f * s, color);
            }
            case EQ_LEGGINGS -> {
                // Leggings silhouette
                SaoDraw.rect(ctx, cx - 3.6f * s, cy - 4.2f * s, 7.2f * s, 2.4f * s, color);
                SaoDraw.rect(ctx, cx - 3.6f * s, cy - 1.8f * s, 2.8f * s, 6.2f * s, color);
                SaoDraw.rect(ctx, cx + 0.8f * s, cy - 1.8f * s, 2.8f * s, 6.2f * s, color);
            }
            case EQ_BOOTS -> {
                // Pair of boots facing outward
                SaoDraw.rect(ctx, cx - 3.6f * s, cy - 3.2f * s, 2.4f * s, 4.4f * s, color);
                SaoDraw.rect(ctx, cx - 4.8f * s, cy + 1.2f * s, 3.6f * s, 2.4f * s, color);
                SaoDraw.rect(ctx, cx + 1.2f * s, cy - 3.2f * s, 2.4f * s, 4.4f * s, color);
                SaoDraw.rect(ctx, cx + 1.2f * s, cy + 1.2f * s, 3.6f * s, 2.4f * s, color);
            }
        }
    }

    /** Classic anime 3-band translucent SAO dialog floating over the live scene (matching Alert / Invite / Dissolve). */
    private void drawDialog(DrawContext ctx, int mouseX, int mouseY) {
        float a = ease(MathHelper.clamp((System.currentTimeMillis() - dialogMs) / 180f, 0f, 1f));
        ctx.fill(0, 0, width, height, SaoDraw.withAlpha(0x18000000, a));

        Text title;
        Text body;
        switch (dialog) {
            case DISSOLVE -> {
                title = Text.translatable("saoui.dialog.dissolve_title");
                body = Text.translatable("saoui.party.dissolve_confirm");
            }
            case LEAVE -> {
                title = Text.translatable("saoui.party.leave");
                body = Text.translatable("saoui.party.leave_confirm");
            }
            case INVITE -> {
                title = Text.translatable("saoui.dialog.invite_title");
                String inv = SaoPartyClient.getPendingInviter();
                body = Text.translatable("saoui.party.invite_accept_body", inv == null ? "" : inv);
            }
            case KICK -> {
                title = Text.translatable("saoui.party.kick");
                body = Text.translatable("saoui.party.kick_confirm", pendingActionTarget);
            }
            case TRANSFER -> {
                title = Text.translatable("saoui.party.transfer");
                body = Text.translatable("saoui.party.transfer_confirm", pendingActionTarget);
            }
            case RESET_CONFIG -> {
                title = Text.translatable("saoui.dialog.alert_title");
                body = Text.translatable("saoui.settings.reset_confirm");
            }
            default -> {
                title = Text.translatable("saoui.dialog.alert_title");
                body = Text.translatable("saoui.confirm.logout");
            }
        }

        dialogHover = SaoPartyDialogScreen.drawAnimeDialog(
                ctx, width / 2f, height / 2f + (1f - a) * 6f, mouseX, mouseY, a, title, body);
    }

    private static float dist(double mx, double my, float x, float y) {
        return (float) Math.sqrt((mx - x) * (mx - x) + (my - y) * (my - y));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        // Direct coordinate hit-testing inside mouseClicked so clicks NEVER miss due to hover state lag
        if (dialog != DialogKind.NONE) {
            int clickedBtn = SaoPartyDialogScreen.hitTestDialogButtons(width / 2f, height / 2f, mouseX, mouseY);

            if (clickedBtn == 0) {
                switch (dialog) {
                    case LOGOUT -> {
                        play(SoundEvents.BLOCK_GLASS_BREAK, 1.6f);
                        disconnect();
                    }
                    case DISSOLVE -> {
                        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f);
                        SaoPartyClient.sendAction(PartyPayloads.ACTION_DISSOLVE, "");
                        dialog = DialogKind.NONE;
                        partyMenuOpen = false;
                        partyPanelMode = PartyPanelMode.NONE;
                    }
                    case LEAVE -> {
                        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f);
                        SaoPartyClient.sendAction(PartyPayloads.ACTION_LEAVE, "");
                        dialog = DialogKind.NONE;
                        partyMenuOpen = false;
                        partyPanelMode = PartyPanelMode.NONE;
                    }
                    case INVITE -> {
                        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f);
                        SaoPartyClient.sendAction(PartyPayloads.ACTION_ACCEPT, "");
                        dialog = DialogKind.NONE;
                        partyMenuOpen = false;
                        partyPanelMode = PartyPanelMode.NONE;
                    }
                    case KICK -> {
                        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f);
                        SaoPartyClient.sendAction(PartyPayloads.ACTION_KICK, pendingActionTarget);
                        dialog = DialogKind.NONE;
                        pendingActionTarget = "";
                    }
                    case TRANSFER -> {
                        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f);
                        SaoPartyClient.sendAction(PartyPayloads.ACTION_TRANSFER, pendingActionTarget);
                        dialog = DialogKind.NONE;
                        pendingActionTarget = "";
                    }
                    case RESET_CONFIG -> {
                        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.8f);
                        resetConfigToDefaults();
                        dialog = DialogKind.NONE;
                    }
                    default -> dialog = DialogKind.NONE;
                }
            } else if (clickedBtn == 1) {
                if (dialog == DialogKind.INVITE) {
                    SaoPartyClient.sendAction(PartyPayloads.ACTION_DECLINE, "");
                }
                dialog = DialogKind.NONE;
                play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f);
            }
            return true;
        }

        if (inviteBannerHover && SaoPartyClient.hasPendingInvite()) {
            openDialog(DialogKind.INVITE);
            return true;
        }

        // Click on any of the 10 orbital nodes on the left card (only when Player category is expanded)
        if (activeCat == 0) {
            float cxCard = cardX(1f);
            float cyCard = cardY();
            for (int slot = 0; slot < RING_NODES; slot++) {
                float[] pos = ringNodePos(cxCard, cyCard, slot);
                if (dist(mouseX, mouseY, pos[0], pos[1]) <= 7.5f) {
                    selectedNode = slot;
                    play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                    return true;
                }
            }
        }

        // Level 3a: Status panel direct hit-test
        if (statusMenuOpen && activeCat == 0) {
            float stX = statusPanelX();
            float stY = statusPanelY();
            for (int r = 0; r < 5; r++) {
                float ry = stY + r * SUB_H;
                if (mouseX >= stX && mouseX <= stX + STATUS_W && mouseY >= ry && mouseY < ry + SUB_H) {
                    if (r < 4) {
                        selectedNode = r;
                        play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                    } else if (client != null && client.player != null) {
                        play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                        client.setScreen(new StatsScreen(this, client.player.getStatHandler()));
                    }
                    return true;
                }
            }
        }

        // Level 4a: Online player invite list direct hit-test
        List<PartyActionItem> partyActions = buildPartyActions();
        int inviteRowIdx = findPanelActionIndex(partyActions, PartyPanelMode.INVITE);
        int membersRowIdx = findPanelActionIndex(partyActions, PartyPanelMode.MEMBERS);
        if (partyPanelMode == PartyPanelMode.INVITE && partyMenuOpen && activeCat == 2 && inviteRowIdx >= 0) {
            List<String> players = getInvitablePlayers();
            int maxScroll = Math.max(0, players.size() - INVITE_VISIBLE_ROWS);
            inviteScrollOffset = MathHelper.clamp(inviteScrollOffset, 0, maxScroll);
            int visRows = Math.min(INVITE_VISIBLE_ROWS, Math.max(1, players.size()));
            float sx3 = sub3X();
            float sy3 = sub3StartY(inviteRowIdx, partyActions.size(), visRows);
            float contentW = maxScroll > 0 ? (SUB3_W - 6f) : SUB3_W;
            for (int m = 0; m < Math.min(INVITE_VISIBLE_ROWS, players.size() - inviteScrollOffset); m++) {
                float ry = sy3 + m * SUB_H;
                if (mouseX >= sx3 && mouseX <= sx3 + contentW && mouseY >= ry && mouseY < ry + SUB_H) {
                    String target = players.get(inviteScrollOffset + m);
                    SaoPartyClient.sendAction(PartyPayloads.ACTION_INVITE, target);
                    play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                    partyPanelMode = PartyPanelMode.NONE;
                    return true;
                }
            }
        }

        // Level 4b: Party Members list direct hit-test (leader Transfer & Kick buttons)
        if (partyPanelMode == PartyPanelMode.MEMBERS && partyMenuOpen && activeCat == 2 && membersRowIdx >= 0) {
            List<MemberInfo> members = SaoPartyClient.getMembers();
            int maxScroll = Math.max(0, members.size() - MEMBERS_VISIBLE_ROWS);
            membersScrollOffset = MathHelper.clamp(membersScrollOffset, 0, maxScroll);
            int visRows = Math.min(MEMBERS_VISIBLE_ROWS, Math.max(1, members.size()));
            float sx3 = sub3X();
            float sy3 = sub3StartY(membersRowIdx, partyActions.size(), visRows);
            float contentW = maxScroll > 0 ? (MEMBERS_W - 6f) : MEMBERS_W;
            boolean isLeader = SaoPartyClient.isLeader();
            UUID selfId = client != null && client.player != null ? client.player.getUuid() : null;
            for (int m = 0; m < Math.min(MEMBERS_VISIBLE_ROWS, members.size() - membersScrollOffset); m++) {
                MemberInfo mi = members.get(membersScrollOffset + m);
                float ry = sy3 + m * SUB_H;
                if (mouseX >= sx3 && mouseX <= sx3 + contentW && mouseY >= ry && mouseY < ry + SUB_H) {
                    if (isLeader && selfId != null && !mi.uuid().equals(selfId)) {
                        float transX = sx3 + contentW - 28f;
                        float kickX = sx3 + contentW - 14f;
                        float btnY = ry + 4f;
                        if (mouseX >= kickX && mouseX <= kickX + 11f && mouseY >= btnY && mouseY <= btnY + 14f) {
                            pendingActionTarget = mi.name();
                            openDialog(DialogKind.KICK);
                            return true;
                        } else if (mouseX >= transX && mouseX <= transX + 11f && mouseY >= btnY && mouseY <= btnY + 14f) {
                            pendingActionTarget = mi.name();
                            openDialog(DialogKind.TRANSFER);
                            return true;
                        }
                    }
                    return true;
                }
            }
        }

        // Level 4c: SAO UI Settings items direct hit-test
        if (saoConfigMenuOpen && activeCat == 3 && configGroup != ConfigGroup.NONE) {
            List<ConfigRowItem> cfgItems = buildConfigItems(configGroup);
            int maxCfgScroll = Math.max(0, cfgItems.size() - CONFIG_VISIBLE_ROWS);
            configScrollOffset = MathHelper.clamp(configScrollOffset, 0, maxCfgScroll);
            int visRows = Math.min(CONFIG_VISIBLE_ROWS, cfgItems.size());
            int parentRow = configGroup == ConfigGroup.GAMEPLAY ? 1 : 2;
            float lx4 = configListX();
            float ly4 = configListY(parentRow, 4, visRows);
            float contentW = maxCfgScroll > 0 ? (CONFIG_LIST_W - 6f) : CONFIG_LIST_W;
            for (int m = 0; m < visRows; m++) {
                float ry = ly4 + m * SUB_H;
                if (mouseX >= lx4 && mouseX <= lx4 + contentW && mouseY >= ry && mouseY < ry + SUB_H) {
                    ConfigRowItem item = cfgItems.get(configScrollOffset + m);
                    if (item.editable) {
                        item.onClick.run();
                        play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                    }
                    return true;
                }
            }
        }

        // Level 3c: SAO UI Settings category menu direct hit-test
        if (saoConfigMenuOpen && activeCat == 3) {
            float cx3 = configCatX();
            float cy3 = configCatY(4);
            for (int r = 0; r < 4; r++) {
                float ry = cy3 + r * SUB_H;
                if (mouseX >= cx3 && mouseX <= cx3 + CONFIG_CAT_W && mouseY >= ry && mouseY < ry + SUB_H) {
                    switch (r) {
                        case 0 -> {
                            if (canEditServerSettings()) {
                                boolean nextPureUi = !SaoLevelClient.isPureUiMode();
                                boolean rpgEnabled = !nextPureUi;
                                applyServerConfigChange(
                                        rpgEnabled,
                                        rpgEnabled,
                                        rpgEnabled,
                                        rpgEnabled,
                                        SaoLevelClient.isPkCursorEnabled(),
                                        SaoLevelClient.isLastAttackBonusEnabled(),
                                        SaoLevelClient.isSwordSkillEnabled()
                                );
                                play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                            }
                        }
                        case 1 -> {
                            configGroup = (configGroup == ConfigGroup.GAMEPLAY ? ConfigGroup.NONE : ConfigGroup.GAMEPLAY);
                            configScrollOffset = 0;
                            if (configGroup != ConfigGroup.NONE) sub3OpenMs = System.currentTimeMillis();
                            play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, configGroup != ConfigGroup.NONE ? 1.95f : 1.45f);
                        }
                        case 2 -> {
                            configGroup = (configGroup == ConfigGroup.VISUAL ? ConfigGroup.NONE : ConfigGroup.VISUAL);
                            configScrollOffset = 0;
                            if (configGroup != ConfigGroup.NONE) sub3OpenMs = System.currentTimeMillis();
                            play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, configGroup != ConfigGroup.NONE ? 1.95f : 1.45f);
                        }
                        case 3 -> openDialog(DialogKind.RESET_CONFIG);
                    }
                    return true;
                }
            }
        }

        // Level 3b: Party submenu direct hit-test
        if (partyMenuOpen && activeCat == 2) {
            float sx2 = sub2X();
            float sy2 = sub2StartY(partyActions.size());
            for (int k = 0; k < partyActions.size(); k++) {
                float ry = sy2 + k * SUB_H;
                if (mouseX >= sx2 && mouseX <= sx2 + SUB2_W && mouseY >= ry && mouseY < ry + SUB_H) {
                    PartyActionItem it = partyActions.get(k);
                    if (it.enabled) {
                        play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                        it.action.run();
                    }
                    return true;
                }
            }
        }

        // Level 2: Submenu direct hit-test
        if (activeCat >= 0 && activeCat < categories.size()) {
            List<SubItem> subs = categories.get(activeCat).subs;
            float sx = subX();
            float sy = subStartY(activeCat);
            for (int j = 0; j < subs.size(); j++) {
                float ry = sy + j * SUB_H;
                if (mouseX >= sx && mouseX <= sx + SUB_W && mouseY >= ry && mouseY < ry + SUB_H) {
                    play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                    subs.get(j).action.run();
                    return true;
                }
            }
        }

        // Level 1: Category circle click — smoothly toggles expansion and slides the viewport!
        for (int i = 0; i < categories.size(); i++) {
            float dx = (float) mouseX - colX(), dy = (float) mouseY - colY(i);
            if (dx * dx + dy * dy <= (R + 3f) * (R + 3f)) {
                if (activeCat == i) {
                    activeCat = -1;
                    statusMenuOpen = false;
                    partyMenuOpen = false;
                    partyPanelMode = PartyPanelMode.NONE;
                    saoConfigMenuOpen = false;
                    configGroup = ConfigGroup.NONE;
                    play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.45f);
                } else {
                    activeCat = i;
                    catOpenMs = System.currentTimeMillis();
                    statusMenuOpen = false;
                    partyMenuOpen = false;
                    partyPanelMode = PartyPanelMode.NONE;
                    saoConfigMenuOpen = false;
                    configGroup = ConfigGroup.NONE;
                    play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.95f);
                }
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double verticalAmount) {
        if (dialog == DialogKind.NONE && verticalAmount != 0) {
            if (partyPanelMode == PartyPanelMode.INVITE && partyMenuOpen && activeCat == 2) {
                List<String> players = getInvitablePlayers();
                int maxScroll = Math.max(0, players.size() - INVITE_VISIBLE_ROWS);
                if (maxScroll > 0) {
                    inviteScrollOffset = MathHelper.clamp(inviteScrollOffset - (int) Math.signum(verticalAmount), 0, maxScroll);
                    return true;
                }
            }
            if (partyPanelMode == PartyPanelMode.MEMBERS && partyMenuOpen && activeCat == 2) {
                List<MemberInfo> members = SaoPartyClient.getMembers();
                int maxScroll = Math.max(0, members.size() - MEMBERS_VISIBLE_ROWS);
                if (maxScroll > 0) {
                    membersScrollOffset = MathHelper.clamp(membersScrollOffset - (int) Math.signum(verticalAmount), 0, maxScroll);
                    return true;
                }
            }
            if (saoConfigMenuOpen && activeCat == 3 && configGroup != ConfigGroup.NONE) {
                List<ConfigRowItem> items = buildConfigItems(configGroup);
                int maxScroll = Math.max(0, items.size() - CONFIG_VISIBLE_ROWS);
                if (maxScroll > 0) {
                    configScrollOffset = MathHelper.clamp(configScrollOffset - (int) Math.signum(verticalAmount), 0, maxScroll);
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, verticalAmount);
    }

    /** Captures live menu layout, real icons, lock states, and dual-language labels for the 3D hologram. */
    public MenuSnapshot captureHologramSnapshot(PlayerEntity player) {
        if (player == null) return MenuStatePayloads.CLOSED;
        boolean hideText = !SaoConfig.get().showWorldMenuHologramText;
        int cat = activeCat;
        int subDepth = 0;
        int l3ParentRow = 0;
        int l4ParentRow = 0;
        List<RowEntry> l2Items = new ArrayList<>();
        List<RowEntry> l3Items = new ArrayList<>();
        List<RowEntry> l4Items = new ArrayList<>();
        PlayerStats stats = readPlayerStats(player);

        if (cat >= 0 && cat < categories.size()) {
            subDepth = 1;
            List<SubItem> subs = categories.get(cat).subs;
            for (int j = 0; j < subs.size(); j++) {
                SubItem sub = subs.get(j);
                boolean openCascade = (sub.cascade == Cascade.STATUS && statusMenuOpen && cat == 0)
                        || (sub.cascade == Cascade.PARTY && partyMenuOpen && cat == 2)
                        || (sub.cascade == Cascade.SAO_CONFIG && saoConfigMenuOpen && cat == 3);
                if (openCascade) {
                    l3ParentRow = j;
                }
                int flags = 0;
                if (j == hoveredSub || openCascade) flags |= RowEntry.FLAG_HIGHLIGHT;
                if (sub.danger) flags |= RowEntry.FLAG_DANGER;
                l2Items.add(new RowEntry(MenuStatePayloads.encodeText(sub.label), "", hologramIconId(sub.icon), flags));
            }

            if (cat == 0 && statusMenuOpen) {
                subDepth = 2;
                Text[] stLabels = {
                        Text.translatable("saoui.stat.level"),
                        Text.translatable("saoui.stat.health"),
                        Text.translatable("saoui.stat.defense"),
                        Text.translatable("saoui.stat.attack"),
                        Text.translatable("saoui.menu.vanilla_stats")
                };
                String[] stValues = {
                        "LV " + stats.level,
                        (int) Math.ceil(stats.hp) + "/" + (int) Math.ceil(stats.maxHp),
                        fmt(stats.totalArmor),
                        fmt(stats.totalAttack),
                        "\u203A"
                };
                Icon[] stIcons = {Icon.STAT_LV, Icon.STAT_HP, Icon.STAT_DEF, Icon.STAT_ATK, Icon.QUESTS};
                for (int r = 0; r < stLabels.length; r++) {
                    boolean hl = (r == hoveredStatusIdx) || (r < 4 && hoveredStatusIdx < 0 && r == selectedNode);
                    int flags = hl ? RowEntry.FLAG_HIGHLIGHT : 0;
                    l3Items.add(new RowEntry(MenuStatePayloads.encodeText(stLabels[r]), stValues[r], hologramIconId(stIcons[r]), flags));
                }
            } else if (cat == 2 && partyMenuOpen) {
                subDepth = 2;
                List<PartyActionItem> actions = buildPartyActions();
                int inviteIdx = -1;
                int membersIdx = -1;
                for (int r = 0; r < actions.size(); r++) {
                    PartyActionItem it = actions.get(r);
                    if (it.opensPanel == PartyPanelMode.INVITE) inviteIdx = r;
                    if (it.opensPanel == PartyPanelMode.MEMBERS) membersIdx = r;
                    boolean opened = (it.opensPanel != PartyPanelMode.NONE && partyPanelMode == it.opensPanel);
                    int flags = 0;
                    if (it.enabled && (r == hoveredPartyIdx || opened)) flags |= RowEntry.FLAG_HIGHLIGHT;
                    if (it.danger) flags |= RowEntry.FLAG_DANGER;
                    if (!it.enabled) flags |= RowEntry.FLAG_LOCKED;
                    String val = it.opensPanel != PartyPanelMode.NONE ? "\u203A" : "";
                    l3Items.add(new RowEntry(MenuStatePayloads.encodeText(it.label), val, hologramIconId(it.icon), flags));
                }
                if (partyPanelMode == PartyPanelMode.INVITE) {
                    subDepth = 3;
                    l4ParentRow = Math.max(0, inviteIdx);
                    List<String> invitable = getInvitablePlayers();
                    if (invitable.isEmpty()) {
                        l4Items.add(new RowEntry(MenuStatePayloads.encodeKey("saoui.party.no_players"), "",
                                MenuStatePayloads.ICON_PLAYER, RowEntry.FLAG_LOCKED));
                    } else {
                        int maxS = Math.max(0, invitable.size() - INVITE_VISIBLE_ROWS);
                        int off = MathHelper.clamp(inviteScrollOffset, 0, maxS);
                        int vis = Math.min(INVITE_VISIBLE_ROWS, invitable.size() - off);
                        for (int m = 0; m < vis; m++) {
                            int idx = off + m;
                            int flags = (idx == hoveredInviteIdx) ? RowEntry.FLAG_HIGHLIGHT : 0;
                            l4Items.add(new RowEntry(invitable.get(idx), "", MenuStatePayloads.ICON_PLAYER, flags));
                        }
                    }
                } else if (partyPanelMode == PartyPanelMode.MEMBERS) {
                    subDepth = 3;
                    l4ParentRow = Math.max(0, membersIdx);
                    List<MemberInfo> members = SaoPartyClient.getMembers();
                    int maxS = Math.max(0, members.size() - MEMBERS_VISIBLE_ROWS);
                    int off = MathHelper.clamp(membersScrollOffset, 0, maxS);
                    int vis = Math.min(MEMBERS_VISIBLE_ROWS, members.size() - off);
                    for (int m = 0; m < vis; m++) {
                        int idx = off + m;
                        MemberInfo mi = members.get(idx);
                        int flags = (idx == hoveredMemberIdx) ? RowEntry.FLAG_HIGHLIGHT : 0;
                        String roleVal = "LV " + mi.level();
                        l4Items.add(new RowEntry(mi.name(), roleVal, MenuStatePayloads.ICON_PLAYER, flags));
                    }
                }
            } else if (cat == 3 && saoConfigMenuOpen) {
                subDepth = 2;
                boolean pureUi = SaoLevelClient.isPureUiMode();
                boolean pureUiEditable = canEditServerSettings();
                Text[] cLabels = {
                        Text.translatable("saoui.settings.pure_ui_short"),
                        Text.translatable("saoui.settings.section.gameplay"),
                        Text.translatable("saoui.settings.section.visual"),
                        Text.translatable("saoui.settings.reset")
                };
                String[] cVals = {MenuStatePayloads.encodeText(onOffText(pureUi)), "\u203A", "\u203A", ""};
                Icon[] cIcons = {Icon.STAT_LV, Icon.STAT_ATK, Icon.SETTINGS, Icon.CLOSE};
                for (int r = 0; r < cLabels.length; r++) {
                    boolean locked = (r == 0 && !pureUiEditable);
                    boolean opened = (r == 1 && configGroup == ConfigGroup.GAMEPLAY)
                            || (r == 2 && configGroup == ConfigGroup.VISUAL);
                    int flags = 0;
                    if (!locked && (r == hoveredConfigCatIdx || opened)) flags |= RowEntry.FLAG_HIGHLIGHT;
                    if (r == 3) flags |= RowEntry.FLAG_DANGER;
                    if (locked) flags |= RowEntry.FLAG_LOCKED;
                    if (r == 0 && pureUi) flags |= RowEntry.FLAG_VALUE_ON;
                    l3Items.add(new RowEntry(MenuStatePayloads.encodeText(cLabels[r]), cVals[r], hologramIconId(cIcons[r]), flags));
                }
                if (configGroup != ConfigGroup.NONE) {
                    subDepth = 3;
                    l4ParentRow = (configGroup == ConfigGroup.GAMEPLAY) ? 1 : 2;
                    List<ConfigRowItem> cfgItems = buildConfigItems(configGroup);
                    int maxS = Math.max(0, cfgItems.size() - CONFIG_VISIBLE_ROWS);
                    int off = MathHelper.clamp(configScrollOffset, 0, maxS);
                    int vis = Math.min(CONFIG_VISIBLE_ROWS, cfgItems.size() - off);
                    for (int m = 0; m < vis; m++) {
                        int idx = off + m;
                        ConfigRowItem item = cfgItems.get(idx);
                        int flags = 0;
                        if (item.editable && idx == hoveredConfigItemIdx) flags |= RowEntry.FLAG_HIGHLIGHT;
                        if (!item.editable) flags |= RowEntry.FLAG_LOCKED;
                        if (item.activeHighlight) flags |= RowEntry.FLAG_VALUE_ON;
                        l4Items.add(new RowEntry(
                                MenuStatePayloads.encodeText(item.label),
                                MenuStatePayloads.encodeText(item.valueText),
                                hologramIconId(item.icon),
                                flags));
                    }
                }
            }
        }

        // Player card detail footer (title + 3 concise lines matching selected orbital node)
        String cardTitle = "";
        List<String> cardLines = new ArrayList<>();
        if (cat == 0 && !hideText) {
            int node = MathHelper.clamp(selectedNode, 0, RING_NODES - 1);
            cardTitle = MenuStatePayloads.encodeText(titleForNode(node));
            EquipmentSlot eqSlot = equipmentSlotForNode(node);
            if (eqSlot != null) {
                ItemStack stack = player.getEquippedStack(eqSlot);
                if (stack.isEmpty()) {
                    cardLines.add(MenuStatePayloads.encodeKey("saoui.equip.empty"));
                } else {
                    String itemName = stack.getName().getString();
                    if (stack.getCount() > 1) itemName = itemName + " x" + stack.getCount();
                    cardLines.add(itemName);
                    if (stack.isDamageable()) {
                        int maxDmg = Math.max(1, stack.getMaxDamage());
                        int rem = Math.max(0, maxDmg - stack.getDamage());
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.equip.durability", rem, maxDmg));
                    }
                }
            } else {
                switch (node) {
                    case 0 -> {
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.sao_level", stats.level, SaoLevelLogic.MAX_LEVEL));
                        cardLines.add(stats.maxLevel ? "EXP MAX" : ("EXP " + stats.xp + " / " + stats.xpNext));
                        cardLines.add("HP +" + fmt(stats.saoHpBonus) + " ATK +" + fmt(stats.saoAttackBonus));
                    }
                    case 1 -> {
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.hp_now", (int) Math.ceil(stats.hp), (int) Math.ceil(stats.maxHp)));
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.hp_base", fmt(stats.baseHp)));
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.sao_bonus", fmt(stats.saoHpBonus)));
                    }
                    case 2 -> {
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.def_total", fmt(stats.totalArmor), fmt(stats.totalToughness)));
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.def_gear", fmt(stats.gearArmor)));
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.sao_bonus", fmt(stats.saoArmorBonus)));
                    }
                    default -> {
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.atk_total", fmt(stats.totalAttack)));
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.atk_weapon", fmt(stats.weaponAttack)));
                        cardLines.add(MenuStatePayloads.encodeKey("saoui.stat.sao_bonus", fmt(stats.saoAttackBonus)));
                    }
                }
            }
        }

        // Modal dialog title + body
        int dlg = dialog == DialogKind.NONE ? 0 : 1;
        String dlgTitle = "";
        String dlgBody = "";
        if (dialog != DialogKind.NONE && !hideText) {
            switch (dialog) {
                case DISSOLVE -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.dialog.dissolve_title");
                    dlgBody = MenuStatePayloads.encodeKey("saoui.party.dissolve_confirm");
                }
                case LEAVE -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.party.leave");
                    dlgBody = MenuStatePayloads.encodeKey("saoui.party.leave_confirm");
                }
                case INVITE -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.dialog.invite_title");
                    String inv = SaoPartyClient.getPendingInviter();
                    dlgBody = MenuStatePayloads.encodeKey("saoui.party.invite_accept_body", inv == null ? "" : inv);
                }
                case KICK -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.party.kick");
                    dlgBody = MenuStatePayloads.encodeKey("saoui.party.kick_confirm", pendingActionTarget);
                }
                case TRANSFER -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.party.transfer");
                    dlgBody = MenuStatePayloads.encodeKey("saoui.party.transfer_confirm", pendingActionTarget);
                }
                case RESET_CONFIG -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.dialog.alert_title");
                    dlgBody = MenuStatePayloads.encodeKey("saoui.settings.reset_confirm");
                }
                default -> {
                    dlgTitle = MenuStatePayloads.encodeKey("saoui.dialog.alert_title");
                    dlgBody = MenuStatePayloads.encodeKey("saoui.confirm.logout");
                }
            }
        }

        return new MenuSnapshot(
                true, cat, subDepth, selectedNode, dlg,
                l2Items.size(), l3Items.size(), l4Items.size(),
                player.getYaw(), hideText,
                l2Items, l3Items, l4Items,
                l3ParentRow, l4ParentRow,
                cardTitle, cardLines,
                dlgTitle, dlgBody
        ).sanitized();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (client != null && client.options.togglePerspectiveKey.matchesKey(keyCode, scanCode)) {
            client.options.setPerspective(client.options.getPerspective().next());
            return true;
        }
        if (dialog != DialogKind.NONE && keyCode == 256) {
            dialog = DialogKind.NONE;
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void disconnect() {
        if (client == null || client.world == null) return;
        boolean singleplayer = client.isInSingleplayer();
        boolean realms = client.isConnectedToRealms();
        client.world.disconnect();
        if (singleplayer) {
            client.disconnect(new MessageScreen(Text.translatable("menu.savingLevel")));
        } else {
            client.disconnect();
        }
        TitleScreen title = new TitleScreen();
        if (singleplayer) {
            client.setScreen(title);
        } else if (realms) {
            client.setScreen(new RealmsMainScreen(title));
        } else {
            client.setScreen(new MultiplayerScreen(title));
        }
    }

    @Override
    public boolean shouldPause() {
        // Keep the integrated server unpaused while using Party actions so packets process immediately
        return !partyMenuOpen && dialog != DialogKind.INVITE && dialog != DialogKind.KICK && dialog != DialogKind.TRANSFER;
    }
}
