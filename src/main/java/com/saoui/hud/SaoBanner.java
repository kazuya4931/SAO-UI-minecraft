package com.saoui.hud;

import com.saoui.level.SaoLevelLogic;
import com.saoui.render.SaoDraw;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * SAO-style animated HUD notification banner with a lightweight queue for:
 * - SAO Level Up ("LEVEL UP!") & death penalty Level Down ("LEVEL DOWN")
 * - Boss "LAST ATTACK BONUS!" announcements
 * - Party Invites
 */
public final class SaoBanner {
    private SaoBanner() {}

    private static final long IN_MS = 260L;
    private static final long HOLD_MS = 2700L;
    private static final long OUT_MS = 480L;
    private static final long TOTAL_MS = IN_MS + HOLD_MS + OUT_MS;

    private enum SoundKind { LEVEL_UP, LEVEL_DOWN, CHIME, LAST_ATTACK }
    private record BannerItem(String title, String subtitle, boolean lightTheme, SoundKind sound) {}

    private static final Deque<BannerItem> QUEUE = new ArrayDeque<>();
    private static long startMs = 0L;
    private static String titleText = "";
    private static String subtitleText = "";
    private static boolean lightTheme = true;
    private static boolean active = false;

    public static void showLevelChange(int oldLevel, int newLevel) {
        if (oldLevel == newLevel) return;
        boolean up = newLevel > oldLevel;
        String title = up ? "LEVEL UP!" : "LEVEL DOWN";
        String sub = "LV " + oldLevel + " \u2192 LV " + newLevel
                + (newLevel >= SaoLevelLogic.MAX_LEVEL ? " (MAX)" : "");
        enqueue(new BannerItem(title, sub, up, up ? SoundKind.LEVEL_UP : SoundKind.LEVEL_DOWN));
    }

    public static void showLastAttackBonus(String bossName, String playerName, int bonusXp) {
        String title = Text.translatable("saoui.boss.last_attack.title").getString();
        String sub = bonusXp > 0
                ? Text.translatable("saoui.boss.last_attack.banner", playerName, bossName, bonusXp).getString()
                : Text.translatable("saoui.boss.last_attack.banner_no_xp", playerName, bossName).getString();
        enqueue(new BannerItem(title, sub, true, SoundKind.LAST_ATTACK));
    }

    public static void showPartyInvite(String title, String subtitle) {
        enqueue(new BannerItem(title, subtitle, true, SoundKind.CHIME));
    }

    private static void enqueue(BannerItem item) {
        if (!active) {
            startItem(item);
        } else if (QUEUE.size() < 4) {
            QUEUE.addLast(item);
        }
    }

    private static void startItem(BannerItem item) {
        titleText = item.title;
        subtitleText = item.subtitle;
        lightTheme = item.lightTheme;
        startMs = System.currentTimeMillis();
        active = true;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            switch (item.sound) {
                case LEVEL_UP -> {
                    mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.15f, 0.55f));
                    mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.85f, 0.85f));
                }
                case LEVEL_DOWN -> mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, 0.72f, 0.75f));
                case LAST_ATTACK -> {
                    mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.1f, 0.65f));
                    mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f, 0.9f));
                }
                case CHIME -> mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.9f, 0.8f));
            }
        }
    }

    public static void clear() {
        active = false;
        QUEUE.clear();
    }

    public static void render(DrawContext ctx) {
        if (!active) {
            if (!QUEUE.isEmpty()) {
                startItem(QUEUE.pollFirst());
            } else {
                return;
            }
        }
        long elapsed = System.currentTimeMillis() - startMs;
        if (elapsed < 0 || elapsed >= TOTAL_MS) {
            active = false;
            if (!QUEUE.isEmpty()) {
                startItem(QUEUE.pollFirst());
                elapsed = 0L;
            } else {
                return;
            }
        }

        float expandX;
        float alpha;
        if (elapsed < IN_MS) {
            float t = elapsed / (float) IN_MS;
            float ease = 1f - (1f - t) * (1f - t) * (1f - t);
            expandX = 0.25f + 0.75f * ease;
            alpha = ease;
        } else if (elapsed < IN_MS + HOLD_MS) {
            expandX = 1f;
            alpha = 1f;
        } else {
            float t = (elapsed - IN_MS - HOLD_MS) / (float) OUT_MS;
            float ease = 1f - t * t;
            expandX = 1f;
            alpha = ease;
        }
        if (alpha <= 0.01f) return;

        int sw = ctx.getScaledWindowWidth();
        int sh = ctx.getScaledWindowHeight();

        float scale = MathHelper.clamp(Math.min(sw / 480f, sh / 270f), 0.7f, 1.35f);
        float cx = sw / 2f;
        float cy = sh * 0.23f;

        float contentW = Math.max(
                SaoDraw.font().getWidth(titleText) * 1.22f + 40f,
                SaoDraw.font().getWidth(subtitleText) * 0.92f + 36f
        );
        float halfW = Math.max(104f, contentW * 0.65f) * expandX;
        float h = 38f;
        float yTop = -h / 2f;
        float yBot = h / 2f;

        ctx.getMatrices().push();
        ctx.getMatrices().translate(cx, cy, 0f);
        ctx.getMatrices().scale(scale, scale, 1f);

        int bgCenter = lightTheme ? 0xD2F2F4F6 : 0xD2282226;
        int bgEdge = lightTheme ? 0x00F2F4F6 : 0x00282226;
        int accent = lightTheme ? 0xFFF0A618 : 0xFFE0383E;
        int accentEdge = lightTheme ? 0x00F0A618 : 0x00E0383E;
        int titleCol = lightTheme ? 0xFFE29208 : 0xFFFF686C;
        int subCol = lightTheme ? 0xFF34383C : 0xFFF2E6E6;

        int bgC = SaoDraw.withAlpha(bgCenter, alpha);
        int accC = SaoDraw.withAlpha(accent, alpha);
        float innerHalf = halfW * 0.58f;
        SaoDraw.quadC(ctx, -halfW, yTop, -halfW, yBot, -innerHalf, yBot, -innerHalf, yTop,
                bgEdge, bgEdge, bgC, bgC);
        SaoDraw.rect(ctx, -innerHalf, yTop, innerHalf * 2f, h, bgC);
        SaoDraw.quadC(ctx, innerHalf, yTop, innerHalf, yBot, halfW, yBot, halfW, yTop,
                bgC, bgC, bgEdge, bgEdge);

        float lineH = 1.4f;
        drawFadeLine(ctx, -halfW, yTop, halfW, innerHalf, lineH, accC, accentEdge);
        drawFadeLine(ctx, -halfW, yBot - lineH, halfW, innerHalf, lineH, accC, accentEdge);

        drawFadeLine(ctx, -innerHalf * 0.85f, 1.5f, innerHalf * 0.85f, innerHalf * 0.45f, 0.7f,
                SaoDraw.withAlpha(lightTheme ? 0x55889098 : 0x55FF888C, alpha), 0x00000000);

        if (expandX > 0.65f) {
            float txtA = MathHelper.clamp((expandX - 0.65f) / 0.35f, 0f, 1f) * alpha;
            float titleScale = 1.22f;
            float titleW = SaoDraw.font().getWidth(titleText) * titleScale;

            float dOff = titleW / 2f + 9f;
            float dY = yTop + 10.5f;
            SaoDraw.diamond(ctx, -dOff, dY, 3.0f, 4.2f, SaoDraw.withAlpha(accent, txtA));
            SaoDraw.diamond(ctx, dOff, dY, 3.0f, 4.2f, SaoDraw.withAlpha(accent, txtA));

            SaoDraw.textCentered(ctx, Text.literal(titleText), 0f, yTop + 6f, titleScale,
                    SaoDraw.withAlpha(titleCol, txtA), !lightTheme);
            SaoDraw.textCentered(ctx, Text.literal(subtitleText), 0f, 6.5f, 0.92f,
                    SaoDraw.withAlpha(subCol, txtA), !lightTheme);
        }

        ctx.getMatrices().pop();
    }

    private static void drawFadeLine(DrawContext ctx, float xLeft, float y, float xRight, float innerHalf,
                                     float h, int centerCol, int edgeCol) {
        SaoDraw.quadC(ctx, xLeft, y, xLeft, y + h, -innerHalf, y + h, -innerHalf, y,
                edgeCol, edgeCol, centerCol, centerCol);
        SaoDraw.rect(ctx, -innerHalf, y, innerHalf * 2f, h, centerCol);
        SaoDraw.quadC(ctx, innerHalf, y, innerHalf, y + h, xRight, y + h, xRight, y,
                centerCol, centerCol, edgeCol, edgeCol);
    }
}
