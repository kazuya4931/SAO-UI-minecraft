package com.saoui.screen;

import com.saoui.config.SaoConfig;
import com.saoui.level.SaoLevelClient;
import com.saoui.menu.MenuStatePayloads;
import com.saoui.menu.MenuStatePayloads.MenuSnapshot;
import com.saoui.menu.MenuStatePayloads.RowEntry;
import com.saoui.party.SaoPartyClient;
import com.saoui.render.SaoDraw;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * SAO-styled in-game configuration screen backed by {@code config/sao-ui.json}.
 * Enforces role-based permissions:
 * - Server-side gameplay settings: viewable by all, editable only by server admins (OP / SP host).
 * - Party settings (friendly-fire shield, XP sharing): viewable by all, editable only by the party leader.
 * - Client visual settings: editable locally by every player.
 */
public class SaoSettingsScreen extends Screen {
    private static final int GOLD_TOP = 0xFFF7BC2C;
    private static final int GOLD_BOT = 0xFFE2940C;
    private static final int GOLD_SOLID = 0xFFECA618;
    private static final int PANEL_WHITE = 0xE2F6F8FA;
    private static final int PANEL_LOCKED = 0xE2E8ECEF;
    private static final int PANEL_FOOTER = 0xD8DCE0E4;
    private static final int ROW_ALT = 0xDCEEF1F4;
    private static final int DIVIDER = 0xFFC2C6CA;
    private static final int TEXT_DARK = 0xFF34383C;
    private static final int TEXT_MUTED = 0xFF64686C;
    private static final int TEXT_LOCKED = 0xFF72787E;
    private static final int PILL_ON = 0xFF56B830;
    private static final int PILL_OFF = 0xFF8C9298;
    private static final int PILL_ON_LOCKED = 0xFF7CA470;
    private static final int PILL_OFF_LOCKED = 0xFFA2A8AE;

    private static final int[] SHARD_PRESETS = {400, 800, 1200, 1600, 2400};
    private static final float[] HUD_SCALE_PRESETS = {0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f};

    private static final float ROW_H = 22f;
    private static final float HEADER_H = 28f;
    private static final float FOOTER_H = 30f;

    private enum Scope { SERVER_ADMIN, PARTY_LEADER, CLIENT_LOCAL }

    private final Screen parent;
    private final List<Entry> entries = new ArrayList<>();
    private long openMs;
    private int scrollOffset = 0;
    private int hoveredRow = -1;
    private int hoveredFooterBtn = -1; // 0 = Reset, 1 = Save & Back

    private sealed interface Entry permits SectionEntry, ToggleEntry, CycleEntry {}
    private record SectionEntry(Text title) implements Entry {}
    private record ToggleEntry(Text label, BooleanSupplier getter, Consumer<Boolean> setter, Scope scope) implements Entry {}
    private record CycleEntry(Text label, Supplier<String> valueText, Runnable onClick, Scope scope) implements Entry {}

    public SaoSettingsScreen(Screen parent) {
        super(Text.translatable("saoui.settings.title"));
        this.parent = parent;
    }

    private boolean isEditable(Scope scope) {
        return switch (scope) {
            case SERVER_ADMIN -> SaoLevelClient.canEditServerConfig(client);
            case PARTY_LEADER -> SaoPartyClient.canEditPartySettings();
            case CLIENT_LOCAL -> true;
        };
    }

    private Text lockedTooltip(Scope scope) {
        return switch (scope) {
            case SERVER_ADMIN -> Text.translatable("saoui.settings.locked.admin");
            case PARTY_LEADER -> Text.translatable("saoui.settings.locked.leader");
            case CLIENT_LOCAL -> null;
        };
    }

    private void applyServerConfigChange(boolean levelSys, boolean deathPenalty, boolean mobScaling,
                                         boolean lootScaling, boolean pkCursor, boolean lastAttack,
                                         boolean swordSkill) {
        SaoLevelClient.applyServerConfigChange(client, levelSys, deathPenalty, mobScaling, lootScaling, pkCursor, lastAttack, swordSkill);
    }

    @Override
    protected void init() {
        openMs = System.currentTimeMillis();
        entries.clear();
        SaoConfig cfg = SaoConfig.get();

        entries.add(new SectionEntry(Text.translatable("saoui.settings.section.gameplay")));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.pure_ui"),
                SaoLevelClient::isPureUiMode,
                pureUi -> {
                    boolean rpg = !pureUi;
                    applyServerConfigChange(rpg, rpg, rpg, rpg,
                            SaoLevelClient.isPkCursorEnabled(), SaoLevelClient.isLastAttackBonusEnabled(),
                            SaoLevelClient.isSwordSkillEnabled());
                },
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.level_system"),
                SaoLevelClient::isLevelSystemEnabled,
                v -> applyServerConfigChange(v,
                        SaoLevelClient.isDeathLevelPenaltyEnabled(),
                        SaoLevelClient.isMobScalingSettingEnabled(),
                        SaoLevelClient.isLootScalingEnabled(),
                        SaoLevelClient.isPkCursorEnabled(),
                        SaoLevelClient.isLastAttackBonusEnabled(),
                        SaoLevelClient.isSwordSkillEnabled()),
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.death_penalty"),
                SaoLevelClient::isDeathLevelPenaltyEnabled,
                v -> applyServerConfigChange(
                        SaoLevelClient.isLevelSystemEnabled(),
                        v,
                        SaoLevelClient.isMobScalingSettingEnabled(),
                        SaoLevelClient.isLootScalingEnabled(),
                        SaoLevelClient.isPkCursorEnabled(),
                        SaoLevelClient.isLastAttackBonusEnabled(),
                        SaoLevelClient.isSwordSkillEnabled()),
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.mob_scaling"),
                SaoLevelClient::isMobScalingSettingEnabled,
                v -> applyServerConfigChange(
                        SaoLevelClient.isLevelSystemEnabled(),
                        SaoLevelClient.isDeathLevelPenaltyEnabled(),
                        v,
                        SaoLevelClient.isLootScalingEnabled(),
                        SaoLevelClient.isPkCursorEnabled(),
                        SaoLevelClient.isLastAttackBonusEnabled(),
                        SaoLevelClient.isSwordSkillEnabled()),
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.loot_scaling"),
                SaoLevelClient::isLootScalingEnabled,
                v -> applyServerConfigChange(
                        SaoLevelClient.isLevelSystemEnabled(),
                        SaoLevelClient.isDeathLevelPenaltyEnabled(),
                        SaoLevelClient.isMobScalingSettingEnabled(),
                        v,
                        SaoLevelClient.isPkCursorEnabled(),
                        SaoLevelClient.isLastAttackBonusEnabled(),
                        SaoLevelClient.isSwordSkillEnabled()),
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.party_friendly_fire"),
                SaoPartyClient::isFriendlyFireProtection,
                SaoPartyClient::setFriendlyFireProtection,
                Scope.PARTY_LEADER
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.party_xp_share"),
                SaoPartyClient::isXpShare,
                SaoPartyClient::setXpShare,
                Scope.PARTY_LEADER
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.pk_cursor"),
                SaoLevelClient::isPkCursorEnabled,
                v -> applyServerConfigChange(
                        SaoLevelClient.isLevelSystemEnabled(),
                        SaoLevelClient.isDeathLevelPenaltyEnabled(),
                        SaoLevelClient.isMobScalingSettingEnabled(),
                        SaoLevelClient.isLootScalingEnabled(),
                        v,
                        SaoLevelClient.isLastAttackBonusEnabled(),
                        SaoLevelClient.isSwordSkillEnabled()),
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.last_attack"),
                SaoLevelClient::isLastAttackBonusEnabled,
                v -> applyServerConfigChange(
                        SaoLevelClient.isLevelSystemEnabled(),
                        SaoLevelClient.isDeathLevelPenaltyEnabled(),
                        SaoLevelClient.isMobScalingSettingEnabled(),
                        SaoLevelClient.isLootScalingEnabled(),
                        SaoLevelClient.isPkCursorEnabled(),
                        v,
                        SaoLevelClient.isSwordSkillEnabled()),
                Scope.SERVER_ADMIN
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.sword_skill"),
                SaoLevelClient::isSwordSkillEnabled,
                v -> applyServerConfigChange(
                        SaoLevelClient.isLevelSystemEnabled(),
                        SaoLevelClient.isDeathLevelPenaltyEnabled(),
                        SaoLevelClient.isMobScalingSettingEnabled(),
                        SaoLevelClient.isLootScalingEnabled(),
                        SaoLevelClient.isPkCursorEnabled(),
                        SaoLevelClient.isLastAttackBonusEnabled(),
                        v),
                Scope.SERVER_ADMIN
        ));

        entries.add(new SectionEntry(Text.translatable("saoui.settings.section.visual")));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.mob_bars"),
                () -> cfg.showMobBars,
                v -> { cfg.showMobBars = v; SaoConfig.save(); },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.mount_hud"),
                () -> cfg.showMountHud,
                v -> { cfg.showMountHud = v; SaoConfig.save(); },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.shatter_effect"),
                () -> cfg.enableShatterEffect,
                v -> { cfg.enableShatterEffect = v; SaoConfig.save(); },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new CycleEntry(
                Text.translatable("saoui.settings.max_shards"),
                () -> String.valueOf(cfg.maxShatterShards),
                () -> {
                    int next = SHARD_PRESETS[0];
                    for (int p : SHARD_PRESETS) {
                        if (p > cfg.maxShatterShards) {
                            next = p;
                            break;
                        }
                    }
                    cfg.maxShatterShards = next;
                    SaoConfig.save();
                },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.boss_celebration"),
                () -> cfg.enableBossCelebration,
                v -> { cfg.enableBossCelebration = v; SaoConfig.save(); },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.world_menu_hologram"),
                () -> cfg.showWorldMenuHologram,
                v -> { cfg.showWorldMenuHologram = v; SaoConfig.save(); },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.world_menu_hologram_text"),
                () -> cfg.showWorldMenuHologramText,
                v -> { cfg.showWorldMenuHologramText = v; SaoConfig.save(); },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new CycleEntry(
                Text.translatable("saoui.settings.hologram_viewer_lang"),
                () -> Text.translatable(cfg.hologramFollowViewerLanguage
                        ? "saoui.settings.hologram_lang.viewer"
                        : "saoui.settings.hologram_lang.sender").getString(),
                () -> {
                    cfg.hologramFollowViewerLanguage = !cfg.hologramFollowViewerLanguage;
                    SaoConfig.save();
                },
                Scope.CLIENT_LOCAL
        ));
        entries.add(new CycleEntry(
                Text.translatable("saoui.settings.hud_scale"),
                () -> Math.round(cfg.hudScale * 100f) + "%",
                () -> {
                    float next = HUD_SCALE_PRESETS[0];
                    for (float p : HUD_SCALE_PRESETS) {
                        if (p > cfg.hudScale + 0.01f) {
                            next = p;
                            break;
                        }
                    }
                    cfg.hudScale = next;
                    SaoConfig.save();
                },
                Scope.CLIENT_LOCAL
        ));

        clampScroll();
        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.9f);
    }

    private float panelW() {
        return MathHelper.clamp(width - 40f, 230f, 300f);
    }

    private int visibleRows() {
        float avail = height - 36f - HEADER_H - FOOTER_H;
        return MathHelper.clamp((int) (avail / ROW_H), 4, 10);
    }

    private float panelH() {
        return HEADER_H + visibleRows() * ROW_H + FOOTER_H;
    }

    private float panelX() {
        return (width - panelW()) / 2f;
    }

    private float panelY() {
        return (height - panelH()) / 2f;
    }

    private int maxScroll() {
        return Math.max(0, entries.size() - visibleRows());
    }

    private void clampScroll() {
        scrollOffset = MathHelper.clamp(scrollOffset, 0, maxScroll());
    }

    private void play(net.minecraft.sound.SoundEvent ev, float pitch) {
        if (client != null) {
            client.getSoundManager().play(PositionedSoundInstance.master(ev, pitch, 0.55f));
        }
    }

    private static void drawMiniLock(DrawContext ctx, float cx, float cy, int color) {
        SaoDraw.rect(ctx, cx - 1.6f, cy - 3.0f, 3.2f, 0.8f, color);
        SaoDraw.rect(ctx, cx - 1.6f, cy - 2.4f, 0.8f, 1.8f, color);
        SaoDraw.rect(ctx, cx + 0.8f, cy - 2.4f, 0.8f, 1.8f, color);
        SaoDraw.rect(ctx, cx - 2.4f, cy - 0.7f, 4.8f, 3.6f, color);
    }

    @Override
    public void renderBackground(DrawContext context) {
        // Keep the live first-person 3D world clear behind the frosted SAO settings window
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);

        float t = MathHelper.clamp((System.currentTimeMillis() - openMs) / 200f, 0f, 1f);
        float a = 1f - (1f - t) * (1f - t) * (1f - t);

        float pw = panelW();
        float ph = panelH();
        float px = panelX();
        float py = panelY() + (1f - a) * 8f;
        int vis = visibleRows();
        float listY = py + HEADER_H;
        float listH = vis * ROW_H;
        float footY = listY + listH;

        boolean remoteMultiplayer = client != null && !client.isIntegratedServerRunning();

        // Backdrop shadow + border + body
        SaoDraw.rect(ctx, px + 3f, py + 4f, pw, ph, SaoDraw.withAlpha(0x40000000, a));
        SaoDraw.rect(ctx, px - 1f, py - 1f, pw + 2f, ph + 2f, SaoDraw.withAlpha(0x99B4B4B4, a));
        SaoDraw.rect(ctx, px, py, pw, HEADER_H, SaoDraw.withAlpha(PANEL_WHITE, a));
        SaoDraw.rect(ctx, px, py, pw, 2.2f, SaoDraw.withAlpha(GOLD_SOLID, a));
        SaoDraw.rect(ctx, px, listY, pw, listH, SaoDraw.withAlpha(PANEL_WHITE, a));
        SaoDraw.rect(ctx, px, footY, pw, FOOTER_H, SaoDraw.withAlpha(PANEL_FOOTER, a));
        SaoDraw.rect(ctx, px, listY - 0.8f, pw, 0.8f, SaoDraw.withAlpha(DIVIDER, a));
        SaoDraw.rect(ctx, px, footY, pw, 0.8f, SaoDraw.withAlpha(DIVIDER, a));

        // Header title
        SaoDraw.textCentered(ctx, title, px + pw / 2f, py + 9f, 1.05f, SaoDraw.withAlpha(TEXT_DARK, a), false);

        // Hit-test & draw rows
        hoveredRow = -1;
        Text hoverTooltip = null;
        for (int i = 0; i < vis; i++) {
            int idx = scrollOffset + i;
            if (idx >= entries.size()) break;
            Entry entry = entries.get(idx);
            float ry = listY + i * ROW_H;

            if (entry instanceof SectionEntry sec) {
                SaoDraw.rect(ctx, px, ry, pw, ROW_H, SaoDraw.withAlpha(0xFFE6E9EC, a));
                SaoDraw.rect(ctx, px + 8f, ry + 6f, 2.5f, ROW_H - 12f, SaoDraw.withAlpha(GOLD_SOLID, a));
                SaoDraw.textScaled(ctx, sec.title, px + 15f, ry + (ROW_H - 7f * 0.84f) / 2f, 0.84f,
                        SaoDraw.withAlpha(TEXT_MUTED, a), false);
                if (remoteMultiplayer && idx == 0) {
                    Text note = Text.translatable("saoui.settings.server_note");
                    float nw = textRenderer.getWidth(note) * 0.66f;
                    SaoDraw.textScaled(ctx, note, px + pw - 14f - nw, ry + (ROW_H - 7f * 0.66f) / 2f,
                            0.66f, SaoDraw.withAlpha(0xFF907440, a), false);
                }
            } else {
                Scope scope = entry instanceof ToggleEntry te ? te.scope : ((CycleEntry) entry).scope;
                boolean editable = isEditable(scope);
                boolean inBounds = mouseX >= px && mouseX <= px + pw - 8f && mouseY >= ry && mouseY < ry + ROW_H;
                boolean hov = editable && inBounds;
                if (hov) {
                    hoveredRow = idx;
                } else if (inBounds && !editable) {
                    hoverTooltip = lockedTooltip(scope);
                }

                if (hov) {
                    SaoDraw.quadC(ctx, px, ry, px, ry + ROW_H, px + pw - 7f, ry + ROW_H, px + pw - 7f, ry,
                            SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                            SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
                } else if (!editable) {
                    SaoDraw.rect(ctx, px, ry, pw - 7f, ROW_H, SaoDraw.withAlpha(PANEL_LOCKED, a));
                } else if (i % 2 == 1) {
                    SaoDraw.rect(ctx, px, ry, pw - 7f, ROW_H, SaoDraw.withAlpha(ROW_ALT, a));
                }

                if (i > 0) {
                    SaoDraw.rect(ctx, px, ry, pw - 7f, 0.7f, SaoDraw.withAlpha(DIVIDER, a * 0.7f));
                }

                Text label = entry instanceof ToggleEntry te ? te.label : ((CycleEntry) entry).label;
                int labelCol = hov ? 0xFFFFFFFF : (editable ? TEXT_DARK : TEXT_LOCKED);
                SaoDraw.textScaled(ctx, label, px + 12f, ry + (ROW_H - 7f * 0.86f) / 2f, 0.86f,
                        SaoDraw.withAlpha(labelCol, a), false);

                float pillW = 46f;
                float pillH = 14f;
                float pillX = px + pw - 14f - pillW;
                float pillY = ry + (ROW_H - pillH) / 2f;

                if (!editable) {
                    drawMiniLock(ctx, pillX - 8f, ry + ROW_H / 2f, SaoDraw.withAlpha(0xFF8C9298, a));
                }

                if (entry instanceof ToggleEntry te) {
                    boolean on = te.getter.getAsBoolean();
                    int pillCol = editable
                            ? (on ? PILL_ON : PILL_OFF)
                            : (on ? PILL_ON_LOCKED : PILL_OFF_LOCKED);
                    SaoDraw.roundRect(ctx, pillX, pillY, pillW, pillH, 2.5f, SaoDraw.withAlpha(pillCol, a));
                    Text stateTxt = Text.translatable(on ? "saoui.settings.on" : "saoui.settings.off");
                    SaoDraw.textCentered(ctx, stateTxt, pillX + pillW / 2f, pillY + 3.5f, 0.78f,
                            SaoDraw.withAlpha(0xFFFFFFFF, a), false);
                } else if (entry instanceof CycleEntry ce) {
                    int pillCol = hov ? 0xFF42464A : (editable ? 0xFF5A6066 : 0xFF8C9298);
                    SaoDraw.roundRect(ctx, pillX, pillY, pillW, pillH, 2.5f, SaoDraw.withAlpha(pillCol, a));
                    SaoDraw.textCentered(ctx, Text.literal(ce.valueText.get()), pillX + pillW / 2f, pillY + 3.5f,
                            0.78f, SaoDraw.withAlpha(0xFFFFFFFF, a), false);
                }
            }
        }

        // Scrollbar if needed
        int maxS = maxScroll();
        if (maxS > 0) {
            float barX = px + pw - 5.5f;
            float barW = 3.5f;
            SaoDraw.rect(ctx, barX, listY + 2f, barW, listH - 4f, SaoDraw.withAlpha(0x44808080, a));
            float thumbH = Math.max(18f, (listH - 4f) * (vis / (float) entries.size()));
            float thumbY = listY + 2f + ((listH - 4f) - thumbH) * (scrollOffset / (float) maxS);
            SaoDraw.rect(ctx, barX, thumbY, barW, thumbH, SaoDraw.withAlpha(GOLD_SOLID, a));
        }

        // Footer buttons: Reset Defaults (left) & Save & Back (right)
        float btnH = 18f;
        float btnY = footY + (FOOTER_H - btnH) / 2f;
        float resetW = 84f;
        float doneW = 92f;
        float resetX = px + 12f;
        float doneX = px + pw - 12f - doneW;

        hoveredFooterBtn = -1;
        if (mouseX >= resetX && mouseX <= resetX + resetW && mouseY >= btnY && mouseY <= btnY + btnH) {
            hoveredFooterBtn = 0;
        } else if (mouseX >= doneX && mouseX <= doneX + doneW && mouseY >= btnY && mouseY <= btnY + btnH) {
            hoveredFooterBtn = 1;
        }

        drawFooterButton(ctx, resetX, btnY, resetW, btnH, Text.translatable("saoui.settings.reset"),
                hoveredFooterBtn == 0, false, a);
        drawFooterButton(ctx, doneX, btnY, doneW, btnH, Text.translatable("saoui.settings.done"),
                hoveredFooterBtn == 1, true, a);

        if (hoverTooltip != null) {
            ctx.drawTooltip(textRenderer, hoverTooltip, mouseX, mouseY);
        }
    }

    private void drawFooterButton(DrawContext ctx, float x, float y, float w, float h,
                                  Text label, boolean hov, boolean primary, float a) {
        if (hov) {
            SaoDraw.quadC(ctx, x, y, x, y + h, x + w, y + h, x + w, y,
                    SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                    SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
        } else {
            SaoDraw.roundRect(ctx, x, y, w, h, 2f, SaoDraw.withAlpha(primary ? 0xFF4B8FD6 : 0xFFF4F4F4, a));
        }
        int txtCol = (hov || primary) ? 0xFFFFFFFF : TEXT_DARK;
        SaoDraw.textCentered(ctx, label, x + w / 2f, y + (h - 7f * 0.84f) / 2f, 0.84f,
                SaoDraw.withAlpha(txtCol, a), false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        if (hoveredRow >= 0 && hoveredRow < entries.size()) {
            Entry entry = entries.get(hoveredRow);
            if (entry instanceof ToggleEntry te && isEditable(te.scope)) {
                te.setter.accept(!te.getter.getAsBoolean());
                play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                return true;
            } else if (entry instanceof CycleEntry ce && isEditable(ce.scope)) {
                ce.onClick.run();
                play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                return true;
            }
        }

        if (hoveredFooterBtn == 0) {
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
            SaoConfig.save();

            if (SaoLevelClient.canEditServerConfig(client)) {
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
            if (SaoPartyClient.canEditPartySettings()) {
                SaoPartyClient.setFriendlyFireProtection(fresh.partyFriendlyFireProtection);
                SaoPartyClient.setXpShare(fresh.partyXpShare);
            }
            play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.5f);
            return true;
        }

        if (hoveredFooterBtn == 1) {
            close();
            return true;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double verticalAmount) {
        if (maxScroll() > 0 && verticalAmount != 0) {
            scrollOffset -= (int) Math.signum(verticalAmount);
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, verticalAmount);
    }

    @Override
    public void close() {
        SaoConfig.save();
        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.35f);
        if (client != null) {
            client.setScreen(parent);
        }
    }

    public MenuSnapshot captureHologramSnapshot(PlayerEntity player) {
        if (player == null) return MenuStatePayloads.CLOSED;
        boolean hideText = !SaoConfig.get().showWorldMenuHologramText;
        List<RowEntry> l2 = List.of(
                new RowEntry(MenuStatePayloads.encodeKey("saoui.menu.sao_settings"), "", MenuStatePayloads.ICON_STAT_LV, RowEntry.FLAG_HIGHLIGHT),
                new RowEntry(MenuStatePayloads.encodeKey("saoui.menu.options"), "", MenuStatePayloads.ICON_SETTINGS, 0),
                new RowEntry(MenuStatePayloads.encodeKey("saoui.menu.vanilla"), "", MenuStatePayloads.ICON_SETTINGS, 0)
        );
        List<RowEntry> l3 = new ArrayList<>();
        int vis = Math.min(MenuStatePayloads.MAX_ROWS, entries.size() - scrollOffset);
        for (int i = 0; i < vis; i++) {
            int idx = scrollOffset + i;
            if (idx < 0 || idx >= entries.size()) break;
            Entry e = entries.get(idx);
            if (e instanceof ToggleEntry te) {
                boolean on = te.getter.getAsBoolean();
                boolean ed = isEditable(te.scope);
                int flags = (ed && idx == hoveredRow ? RowEntry.FLAG_HIGHLIGHT : 0)
                        | (!ed ? RowEntry.FLAG_LOCKED : 0)
                        | (on ? RowEntry.FLAG_VALUE_ON : 0);
                int icon = te.scope == Scope.PARTY_LEADER ? MenuStatePayloads.ICON_PARTY : MenuStatePayloads.ICON_SETTINGS;
                l3.add(new RowEntry(MenuStatePayloads.encodeText(te.label),
                        MenuStatePayloads.encodeKey(on ? "saoui.settings.on" : "saoui.settings.off"), icon, flags));
            } else if (e instanceof CycleEntry ce) {
                boolean ed = isEditable(ce.scope);
                int flags = (ed && idx == hoveredRow ? RowEntry.FLAG_HIGHLIGHT : 0)
                        | (!ed ? RowEntry.FLAG_LOCKED : 0)
                        | RowEntry.FLAG_VALUE_ON;
                l3.add(new RowEntry(MenuStatePayloads.encodeText(ce.label), ce.valueText.get(), MenuStatePayloads.ICON_SETTINGS, flags));
            }
        }
        return new MenuSnapshot(
                true, 3, 2, 0, 0,
                l2.size(), l3.size(), 0,
                player.getYaw(), hideText,
                l2, l3, List.of(),
                0, 0,
                "", List.of(), "", ""
        ).sanitized();
    }

    @Override
    public boolean shouldPause() {
        return true;
    }
}
