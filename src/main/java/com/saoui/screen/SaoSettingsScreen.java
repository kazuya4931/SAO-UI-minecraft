package com.saoui.screen;

import com.saoui.config.SaoConfig;
import com.saoui.level.SaoLevelClient;
import com.saoui.level.SaoLevelLogic;
import com.saoui.render.SaoDraw;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.server.MinecraftServer;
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
 * Accessible from the Settings category of {@link SaoMenuScreen}.
 */
public class SaoSettingsScreen extends Screen {
    private static final int GOLD_TOP = 0xFFF7BC2C;
    private static final int GOLD_BOT = 0xFFE2940C;
    private static final int GOLD_SOLID = 0xFFECA618;
    private static final int PANEL_WHITE = 0xE2F6F8FA;
    private static final int PANEL_FOOTER = 0xD8DCE0E4;
    private static final int ROW_ALT = 0xDCEEF1F4;
    private static final int DIVIDER = 0xFFC2C6CA;
    private static final int TEXT_DARK = 0xFF34383C;
    private static final int TEXT_MUTED = 0xFF64686C;
    private static final int PILL_ON = 0xFF56B830;
    private static final int PILL_OFF = 0xFF8C9298;

    private static final int[] SHARD_PRESETS = {400, 800, 1200, 1600, 2400};
    private static final float[] HUD_SCALE_PRESETS = {0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f};

    private static final float ROW_H = 22f;
    private static final float HEADER_H = 28f;
    private static final float FOOTER_H = 30f;

    private final Screen parent;
    private final List<Entry> entries = new ArrayList<>();
    private long openMs;
    private int scrollOffset = 0;
    private int hoveredRow = -1;
    private int hoveredFooterBtn = -1; // 0 = Reset, 1 = Save & Back

    private sealed interface Entry permits SectionEntry, ToggleEntry, CycleEntry {}
    private record SectionEntry(Text title) implements Entry {}
    private record ToggleEntry(Text label, BooleanSupplier getter, Consumer<Boolean> setter, boolean serverOnly) implements Entry {}
    private record CycleEntry(Text label, Supplier<String> valueText, Runnable onClick, boolean serverOnly) implements Entry {}

    public SaoSettingsScreen(Screen parent) {
        super(Text.translatable("saoui.settings.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        openMs = System.currentTimeMillis();
        entries.clear();
        SaoConfig cfg = SaoConfig.get();

        entries.add(new SectionEntry(Text.translatable("saoui.settings.section.gameplay")));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.pure_ui"),
                cfg::isPureUiMode,
                cfg::setPureUiMode,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.level_system"),
                () -> cfg.enableSaoLevelSystem,
                v -> cfg.enableSaoLevelSystem = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.death_penalty"),
                () -> cfg.enableDeathLevelPenalty,
                v -> cfg.enableDeathLevelPenalty = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.mob_scaling"),
                () -> cfg.enableMobScaling,
                v -> cfg.enableMobScaling = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.loot_scaling"),
                () -> cfg.enableLootScaling,
                v -> cfg.enableLootScaling = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.party_friendly_fire"),
                () -> cfg.partyFriendlyFireProtection,
                v -> cfg.partyFriendlyFireProtection = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.party_xp_share"),
                () -> cfg.partyXpShare,
                v -> cfg.partyXpShare = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.pk_cursor"),
                () -> cfg.enablePkCursor,
                v -> cfg.enablePkCursor = v,
                true
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.last_attack"),
                () -> cfg.enableLastAttackBonus,
                v -> cfg.enableLastAttackBonus = v,
                true
        ));

        entries.add(new SectionEntry(Text.translatable("saoui.settings.section.visual")));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.mob_bars"),
                () -> cfg.showMobBars,
                v -> cfg.showMobBars = v,
                false
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.mount_hud"),
                () -> cfg.showMountHud,
                v -> cfg.showMountHud = v,
                false
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.shatter_effect"),
                () -> cfg.enableShatterEffect,
                v -> cfg.enableShatterEffect = v,
                false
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
                },
                false
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.boss_celebration"),
                () -> cfg.enableBossCelebration,
                v -> cfg.enableBossCelebration = v,
                false
        ));
        entries.add(new ToggleEntry(
                Text.translatable("saoui.settings.world_menu_hologram"),
                () -> cfg.showWorldMenuHologram,
                v -> cfg.showWorldMenuHologram = v,
                false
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
                },
                false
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

    private void applyAndSave() {
        SaoConfig.save();
        if (client != null) {
            if (client.isIntegratedServerRunning() && client.getServer() != null) {
                MinecraftServer server = client.getServer();
                server.execute(() -> SaoLevelLogic.applyConfigToServer(server));
            } else {
                SaoLevelClient.refreshLocalFallback();
            }
        }
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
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

        // Header title + subtle note if connected to remote server
        SaoDraw.textCentered(ctx, title, px + pw / 2f, py + 9f, 1.05f, SaoDraw.withAlpha(TEXT_DARK, a), false);

        // Hit-test rows
        hoveredRow = -1;
        for (int i = 0; i < vis; i++) {
            int idx = scrollOffset + i;
            if (idx >= entries.size()) break;
            Entry entry = entries.get(idx);
            float ry = listY + i * ROW_H;
            boolean clickable = !(entry instanceof SectionEntry);
            boolean hov = clickable && mouseX >= px && mouseX <= px + pw - 8f && mouseY >= ry && mouseY < ry + ROW_H;
            if (hov) hoveredRow = idx;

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
                if (hov) {
                    SaoDraw.quadC(ctx, px, ry, px, ry + ROW_H, px + pw - 7f, ry + ROW_H, px + pw - 7f, ry,
                            SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a),
                            SaoDraw.withAlpha(GOLD_BOT, a), SaoDraw.withAlpha(GOLD_TOP, a));
                } else if (i % 2 == 1) {
                    SaoDraw.rect(ctx, px, ry, pw - 7f, ROW_H, SaoDraw.withAlpha(ROW_ALT, a));
                }

                if (i > 0) {
                    SaoDraw.rect(ctx, px, ry, pw - 7f, 0.7f, SaoDraw.withAlpha(DIVIDER, a * 0.7f));
                }

                Text label = entry instanceof ToggleEntry te ? te.label : ((CycleEntry) entry).label;
                int labelCol = hov ? 0xFFFFFFFF : TEXT_DARK;
                SaoDraw.textScaled(ctx, label, px + 12f, ry + (ROW_H - 7f * 0.86f) / 2f, 0.86f,
                        SaoDraw.withAlpha(labelCol, a), false);

                float pillW = 46f;
                float pillH = 14f;
                float pillX = px + pw - 14f - pillW;
                float pillY = ry + (ROW_H - pillH) / 2f;

                if (entry instanceof ToggleEntry te) {
                    boolean on = te.getter.getAsBoolean();
                    int pillCol = on ? PILL_ON : PILL_OFF;
                    SaoDraw.roundRect(ctx, pillX, pillY, pillW, pillH, 2.5f, SaoDraw.withAlpha(pillCol, a));
                    Text stateTxt = Text.translatable(on ? "saoui.settings.on" : "saoui.settings.off");
                    SaoDraw.textCentered(ctx, stateTxt, pillX + pillW / 2f, pillY + 3.5f, 0.78f,
                            SaoDraw.withAlpha(0xFFFFFFFF, a), false);
                } else if (entry instanceof CycleEntry ce) {
                    int pillCol = hov ? 0xFF42464A : 0xFF5A6066;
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
            if (entry instanceof ToggleEntry te) {
                te.setter.accept(!te.getter.getAsBoolean());
                applyAndSave();
                play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                return true;
            } else if (entry instanceof CycleEntry ce) {
                ce.onClick.run();
                applyAndSave();
                play(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 2.0f);
                return true;
            }
        }

        if (hoveredFooterBtn == 0) {
            SaoConfig fresh = new SaoConfig();
            SaoConfig cfg = SaoConfig.get();
            cfg.enableSaoLevelSystem = fresh.enableSaoLevelSystem;
            cfg.enableDeathLevelPenalty = fresh.enableDeathLevelPenalty;
            cfg.enableMobScaling = fresh.enableMobScaling;
            cfg.enableLootScaling = fresh.enableLootScaling;
            cfg.enablePkCursor = fresh.enablePkCursor;
            cfg.partyFriendlyFireProtection = fresh.partyFriendlyFireProtection;
            cfg.partyXpShare = fresh.partyXpShare;
            cfg.partyXpShareRange = fresh.partyXpShareRange;
            cfg.enableLastAttackBonus = fresh.enableLastAttackBonus;
            cfg.showMobBars = fresh.showMobBars;
            cfg.showMountHud = fresh.showMountHud;
            cfg.enableShatterEffect = fresh.enableShatterEffect;
            cfg.maxShatterShards = fresh.maxShatterShards;
            cfg.enableBossCelebration = fresh.enableBossCelebration;
            cfg.showWorldMenuHologram = fresh.showWorldMenuHologram;
            cfg.hudScale = fresh.hudScale;
            applyAndSave();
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
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (maxScroll() > 0 && verticalAmount != 0) {
            scrollOffset -= (int) Math.signum(verticalAmount);
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void close() {
        applyAndSave();
        play(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.35f);
        if (client != null) {
            client.setScreen(parent);
        }
    }

    @Override
    public boolean shouldPause() {
        return true;
    }
}
