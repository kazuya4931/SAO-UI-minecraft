package com.saoui.fx;

import com.saoui.config.SaoConfig;
import com.saoui.render.Projection;
import com.saoui.render.SaoDraw;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.registry.RegistryKey;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * SAO boss-clear celebration: a world-anchored "Congratulations!!" hologram (vector chamfered lettering above a
 * pinched white bar) that floats for 20 seconds where an Ender Dragon (above the End central bedrock pillar),
 * Wither, Warden or Elder Guardian was defeated, then fades out.
 */
public final class BossCelebration {
    private BossCelebration() {}

    private static final long HOLD_END_MS = 20_000L;
    private static final long FADE_OUT_MS = 900L;
    private static final long TOTAL_MS = HOLD_END_MS + FADE_OUT_MS;
    private static final double MAX_RENDER_DIST = 180.0;
    private static final float DRAGON_WORLD_H = 2.4f;
    private static final float BOSS_WORLD_H = 1.65f;

    private record Entry(RegistryKey<World> worldKey, double x, double y, double z, float worldHeight, long startMs) {}

    private static final List<Entry> ACTIVE = new ArrayList<>();

    // ---------- vector glyphs (em units, baseline y = 0, up is negative) ----------
    private static final float S = 0.088f;
    private static final float CH = 0.045f;
    private static final float GAP = 0.075f;
    private static final String TEXT = "Congratulations!!";

    private record Glyph(float w, float[][][] polys) {}
    private record Placed(Glyph g, float x) {}

    private static final Placed[] PLACED;
    private static final float TOTAL_EM;

    private static float[][] rc(float x0, float y0, float x1, float y1, String f) {
        List<float[]> p = new ArrayList<>();
        if (f.contains("tl")) { p.add(new float[]{x0, y0 + CH}); p.add(new float[]{x0 + CH, y0}); } else p.add(new float[]{x0, y0});
        if (f.contains("tr")) { p.add(new float[]{x1 - CH, y0}); p.add(new float[]{x1, y0 + CH}); } else p.add(new float[]{x1, y0});
        if (f.contains("br")) { p.add(new float[]{x1, y1 - CH}); p.add(new float[]{x1 - CH, y1}); } else p.add(new float[]{x1, y1});
        if (f.contains("bl")) { p.add(new float[]{x0 + CH, y1}); p.add(new float[]{x0, y1 - CH}); } else p.add(new float[]{x0, y1});
        return p.toArray(new float[0][]);
    }

    private static Glyph glyph(char c) {
        float w;
        switch (c) {
            case 'C': w = .38f; return new Glyph(w, new float[][][]{rc(0, -1, S, 0, "tl bl"), rc(0, -1, w, -1 + S, "tl tr"), rc(0, -S, w, 0, "bl br"), rc(w - S, -1, w, -.82f, "tr"), rc(w - S, -.16f, w, 0, "br")});
            case 'o': w = .32f; return new Glyph(w, new float[][][]{rc(0, -.62f, w, -.62f + S, "tl tr"), rc(0, -S, w, 0, "bl br"), rc(0, -.62f, S, 0, "tl bl"), rc(w - S, -.62f, w, 0, "tr br")});
            case 'n': w = .32f; return new Glyph(w, new float[][][]{rc(0, -.62f, S, 0, "tl"), rc(0, -.62f, w, -.62f + S, "tl tr"), rc(w - S, -.62f, w, 0, "tr")});
            case 'g': w = .32f; return new Glyph(w, new float[][][]{rc(0, -.62f, w, -.62f + S, "tl tr"), rc(0, -.62f, S, -.04f, "tl bl"), rc(0, -.04f - S, w, -.04f, "bl"), rc(w - S, -.62f, w, .22f, "tr br"), rc(.03f, .22f - S, w, .22f, "bl br")});
            case 'r': w = .25f; return new Glyph(w, new float[][][]{rc(0, -.62f, S, 0, "tl"), rc(0, -.62f, w, -.62f + S, "tl tr"), rc(w - S, -.62f, w, -.48f, "tr")});
            case 'a': w = .32f; return new Glyph(w, new float[][][]{rc(0, -.62f, w, -.62f + S, "tl tr"), rc(0, -.62f, S, -.5f, "tl"), rc(w - S, -.62f, w, 0, "tr br"), rc(0, -.34f, w, -.34f + S, "tl"), rc(0, -.34f, S, 0, "tl bl"), rc(0, -S, w, 0, "bl br")});
            case 't': w = .25f; return new Glyph(w, new float[][][]{rc(.07f, -.84f, .07f + S, 0, "tl"), rc(0, -.62f, w, -.62f + S, "tl tr"), rc(.07f, -S, w, 0, "bl br")});
            case 'u': w = .32f; return new Glyph(w, new float[][][]{rc(0, -.62f, S, 0, "bl"), rc(w - S, -.62f, w, 0, "br"), rc(0, -S, w, 0, "bl br")});
            case 'l': w = .14f; return new Glyph(w, new float[][][]{rc(.026f, -.98f, .026f + S, 0, "tl")});
            case 'i': w = .14f; return new Glyph(w, new float[][][]{rc(.026f, -.62f, .026f + S, 0, ""), rc(.026f, -.86f, .026f + S, -.74f, "")});
            case 's': w = .31f; return new Glyph(w, new float[][][]{rc(0, -.62f, w, -.62f + S, "tl tr"), rc(0, -.62f, S, -.33f, "tl"), rc(0, -.35f, w, -.35f + S, ""), rc(w - S, -.35f, w, 0, "br"), rc(0, -S, w, 0, "bl br"), rc(w - S, -.62f, w, -.5f, "tr"), rc(0, -.14f, S, 0, "bl")});
            default: w = .14f; return new Glyph(w, new float[][][]{rc(.026f, -1, .026f + S, -.22f, "tl tr"), rc(.026f, -.12f, .026f + S, 0, "")});
        }
    }

    static {
        PLACED = new Placed[TEXT.length()];
        float x = 0f;
        for (int i = 0; i < TEXT.length(); i++) {
            Glyph g = glyph(TEXT.charAt(i));
            PLACED[i] = new Placed(g, x);
            x += g.w() + (i < TEXT.length() - 1 ? GAP : 0f);
        }
        TOTAL_EM = x;
    }

    // ---------- state / triggering ----------
    public static void reset() {
        ACTIVE.clear();
    }

    public static void tick(MinecraftClient mc) {
        if (mc.world == null) {
            reset();
            return;
        }
        long now = System.currentTimeMillis();
        ACTIVE.removeIf(e -> now - e.startMs >= TOTAL_MS);
    }

    /** Called by ShatterEffect at the 5th second of Boss shard expansion to spawn the 3D hologram. */
    public static void spawn(MinecraftClient mc, RegistryKey<World> worldKey, double x, double y, double z, boolean isDragon) {
        if (!SaoConfig.get().enableBossCelebration) return;
        if (mc == null || mc.world == null || !mc.world.getRegistryKey().equals(worldKey)) return;
        long now = System.currentTimeMillis();
        ACTIVE.add(new Entry(worldKey, x, y, z, isDragon ? DRAGON_WORLD_H : BOSS_WORLD_H, now));
        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.8f, 0.85f));
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.05f, 0.5f));
        }
    }

    // ---------- rendering ----------
    private static float easeOut(float t) {
        t = MathHelper.clamp(t, 0f, 1f);
        float u = 1f - t;
        return 1f - u * u * u;
    }

    /** Emits one quad (vertices x1..x4) matching the GUI back-face winding used by SaoDraw. */
    private static void quad(VertexConsumer vc, Matrix4f m, float x1, float y1, float x2, float y2,
                             float x3, float y3, float x4, float y4, int color) {
        if (((color >>> 24) & 0xFF) == 0) return;
        float area = (x1 * y2 - x2 * y1) + (x2 * y3 - x3 * y2) + (x3 * y4 - x4 * y3) + (x4 * y1 - x1 * y4);
        if (area > 0) {
            float tx = x2, ty = y2;
            x2 = x4; y2 = y4;
            x4 = tx; y4 = ty;
        }
        vc.vertex(m, x1, y1, 0).color(color).next();
        vc.vertex(m, x2, y2, 0).color(color).next();
        vc.vertex(m, x3, y3, 0).color(color).next();
        vc.vertex(m, x4, y4, 0).color(color).next();
    }

    private static void rect(VertexConsumer vc, Matrix4f m, float x, float y, float w, float h, int color) {
        quad(vc, m, x, y, x, y + h, x + w, y + h, x + w, y, color);
    }

    /** Convex polygon as a triangle fan. */
    private static void poly(VertexConsumer vc, Matrix4f m, float[][] pts, float gx, float gcx, float sx,
                             float ox, float oy, float baseY, float size, int color) {
        int n = pts.length;
        float[] xs = new float[n], ys = new float[n];
        for (int i = 0; i < n; i++) {
            float vx = gx + pts[i][0] * size + ox;
            xs[i] = gcx + (vx - gcx) * sx;
            ys[i] = baseY + pts[i][1] * size + oy;
        }
        for (int i = 1; i < n - 1; i++) {
            quad(vc, m, xs[0], ys[0], xs[i], ys[i], xs[i + 1], ys[i + 1], xs[i + 1], ys[i + 1], color);
        }
    }

    private static void glyphPass(VertexConsumer vc, Matrix4f m, Glyph g, float gx, float gcx, float sx,
                                  float ox, float oy, float baseY, float size, int color) {
        for (float[][] poly : g.polys()) poly(vc, m, poly, gx, gcx, sx, ox, oy, baseY, size, color);
    }

    private static void bar(VertexConsumer vc, Matrix4f m, float cx, float barY, float hw, float hh, float nw, float wh,
                            float ox, float oy, int color) {
        float L = cx - hw + ox, R = cx + hw + ox, CX = cx + ox;
        float top = barY - hh + oy, bot = barY + hh + oy, ctop = barY - wh + oy, cbot = barY + wh + oy;
        // left wing, left pinch, right pinch, right wing
        quad(vc, m, L, top, L, bot, CX - nw, bot, CX - nw, top, color);
        quad(vc, m, CX - nw, top, CX - nw, bot, CX, cbot, CX, ctop, color);
        quad(vc, m, CX, ctop, CX, cbot, CX + nw, bot, CX + nw, top, color);
        quad(vc, m, CX + nw, top, CX + nw, bot, R, bot, R, top, color);
    }

    public static void render(DrawContext ctx) {
        if (!SaoConfig.get().enableBossCelebration || ACTIVE.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return;
        Vec3d cam = Projection.cameraPos();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        long now = System.currentTimeMillis();

        List<Entry> list = new ArrayList<>(ACTIVE);
        list.sort((a, b) -> Double.compare(cam.squaredDistanceTo(b.x, b.y, b.z), cam.squaredDistanceTo(a.x, a.y, a.z)));

        for (Entry en : list) {
            if (!mc.world.getRegistryKey().equals(en.worldKey)) continue;
            long elapsed = now - en.startMs;
            if (elapsed < 0 || elapsed >= TOTAL_MS) continue;
            float timeFade = elapsed <= HOLD_END_MS ? 1f
                    : 1f - MathHelper.square((elapsed - HOLD_END_MS) / (float) FADE_OUT_MS);
            float[] p = Projection.project(en.x, en.y, en.z);
            if (p == null) continue;
            double dist = Math.sqrt(cam.squaredDistanceTo(en.x, en.y, en.z));
            float distFade = MathHelper.clamp((float) ((MAX_RENDER_DIST - dist) / 20.0), 0f, 1f);
            float alpha = timeFade * distFade;
            if (alpha <= 0.01f) continue;
            if (p[0] < -sw || p[0] > sw * 2 || p[1] < -sh || p[1] > sh * 2) continue;

            float pxPerBlock = sh / (p[2] * 1.15f);
            float size = MathHelper.clamp(en.worldHeight * pxPerBlock, 14f, 115f);
            float t = elapsed / 1000f;
            float tw = TOTAL_EM * size;
            float x0 = p[0] - tw / 2f;
            float base = p[1] + size * 0.305f;
            float barH = size * 0.17f;
            float barY = base + size * 0.30f + barH / 2f;
            float off = Math.max(1.2f, size * 0.03f);
            float glow0 = Math.max(1.0f, size * 0.028f);
            float glow1 = Math.max(2.2f, size * 0.058f);

            float f = 0.3f + 0.7f * easeOut(t / 1.05f);
            float hw = tw / 2f * f, hh = barH / 2f;
            float nw = Math.min(hw * 0.25f, barH * 0.55f), wh = barH * 0.14f;
            float barAlpha = alpha * MathHelper.clamp(t / 0.1f, 0f, 1f);
            final float fcx = p[0];

            Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
            final float fBase = base, fSize = size, fX0 = x0, fBarY = barY, fHw = hw, fHh = hh, fNw = nw, fWh = wh;
            final float fOff = off, fG0 = glow0, fG1 = glow1, fAlpha = alpha, fBarAlpha = barAlpha, fT = t;
            VertexConsumer vc = ctx.getVertexConsumers().getBuffer(RenderLayer.getGui());
            // ----- pinched bar -----
                if (fBarAlpha > 0.01f) {
                    int bloom1 = SaoDraw.withAlpha(0x28D7F0FF, fBarAlpha);
                    int bloom0 = SaoDraw.withAlpha(0x40E8F8FF, fBarAlpha);
                    for (int sxn = -1; sxn <= 1; sxn += 2) {
                        for (int syn = -1; syn <= 1; syn += 2) {
                            bar(vc, m, fcx, fBarY, fHw, fHh, fNw, fWh, sxn * fG1, syn * fG1, bloom1);
                            bar(vc, m, fcx, fBarY, fHw, fHh, fNw, fWh, sxn * fG0, syn * fG0, bloom0);
                        }
                    }
                    bar(vc, m, fcx, fBarY, fHw, fHh, fNw, fWh, -fOff, fOff * 0.9f, SaoDraw.withAlpha(0xC79BAFBE, fBarAlpha));
                    bar(vc, m, fcx, fBarY, fHw, fHh, fNw, fWh, 0f, 0f, SaoDraw.withAlpha(0xFFFFFFFF, fBarAlpha));
                }
                // ----- lettering -----
                for (int i = 0; i < PLACED.length; i++) {
                    Placed pl = PLACED[i];
                    float st = 0.06f + i * 0.056f;
                    float gx = fX0 + pl.x() * fSize, gw = pl.g().w() * fSize;
                    if (fT < st - 0.07f) continue;
                    if (fT < st) {
                        int wire = SaoDraw.withAlpha(0x4CDCF0FF, fAlpha);
                        float lw = Math.max(0.8f, fSize * 0.014f);
                        rect(vc, m, gx, fBase - fSize, lw, fSize, wire);
                        rect(vc, m, gx + gw, fBase - fSize, lw, fSize, wire);
                        continue;
                    }
                    float k = easeOut((fT - st) / 0.11f);
                    float sx = 0.12f + 0.88f * k;
                    float pulse = 1f - k;
                    float gcx = gx + gw * 0.5f;
                    int bl1 = SaoDraw.withAlpha(0xFFD7F0FF, fAlpha * (0.14f + 0.16f * pulse) * 0.5f);
                    int bl0 = SaoDraw.withAlpha(0xFFE8F8FF, fAlpha * (0.24f + 0.22f * pulse) * 0.5f);
                    for (int sxn = -1; sxn <= 1; sxn += 2) {
                        for (int syn = -1; syn <= 1; syn += 2) {
                            glyphPass(vc, m, pl.g(), gx, gcx, sx, sxn * fG1, syn * fG1, fBase, fSize, bl1);
                            glyphPass(vc, m, pl.g(), gx, gcx, sx, sxn * fG0, syn * fG0, fBase, fSize, bl0);
                        }
                    }
                    glyphPass(vc, m, pl.g(), gx, gcx, sx, fOff * 0.7f, 0f, fBase, fSize, SaoDraw.withAlpha(0x5250DCFF, fAlpha));
                    glyphPass(vc, m, pl.g(), gx, gcx, sx, -fOff * 0.7f, 0f, fBase, fSize, SaoDraw.withAlpha(0x47FFBE6E, fAlpha));
                    glyphPass(vc, m, pl.g(), gx, gcx, sx, -fOff, fOff, fBase, fSize, SaoDraw.withAlpha(0xC79BAFBE, fAlpha));
                    glyphPass(vc, m, pl.g(), gx, gcx, sx, 0f, 0f, fBase, fSize, SaoDraw.withAlpha(0xFFFFFFFF, fAlpha));
                }
            ctx.draw();
        }
    }
}
