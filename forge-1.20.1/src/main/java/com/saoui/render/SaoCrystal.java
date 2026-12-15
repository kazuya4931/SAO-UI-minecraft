package com.saoui.render;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

/**
 * Renders the SAO anime floating 3D translucent crystal cursor:
 * an elongated double square-pyramid (octahedron) with a fuller upper crown,
 * a longer tapered lower spire, smooth Y-axis rotation, translucent glassy back faces,
 * crisp saturated cel-shaded front facets, and delicate specular bevels.
 */
public final class SaoCrystal {
    private SaoCrystal() {}

    // Anime SAO overhead crystal proportions (shorter fuller crown, sleek tapered lower spire)
    private static final float RADIUS = 4.5f;
    private static final float TOP_H = 5.2f;
    private static final float BOT_H = 8.4f;
    private static final float FOCAL = 48f;

    // Upper-left-front directional key light (screen Y-down: negative Y is up, positive Z is toward viewer)
    private static final float LX = -0.62f;
    private static final float LY = -0.56f;
    private static final float LZ = 0.55f;

    // Reusable render-thread scratch arrays (zero heap allocation)
    private static final float[] VX = new float[6];
    private static final float[] VY = new float[6];
    private static final float[] VZ = new float[6];
    private static final float[] SX = new float[6];
    private static final float[] SY = new float[6];
    private static final float[] NORMAL_SCRATCH = new float[3];

    // 8 octahedron faces with outward winding in right-handed (X right, Y down, Z toward viewer) space
    private static final int[][] FACES = {
            {0, 1, 2}, {0, 2, 3}, {0, 3, 4}, {0, 4, 1}, // upper 4 (top = 0)
            {5, 2, 1}, {5, 3, 2}, {5, 4, 3}, {5, 1, 4}  // lower 4 (bot = 5)
    };

    /**
     * Draws the 3D rotating translucent SAO crystal centered at {@code (cx, cy)} in local GUI space.
     *
     * @param ctx     DrawContext (already translated/scaled to cursor anchor)
     * @param cx      local X center
     * @param cy      local Y center (equator height)
     * @param baseCol ARGB cursor color (Yellow / Green / Sky Blue / Orange / Red)
     * @param spinRad Y-axis rotation angle in radians (wrapped cleanly to [0, 2*PI))
     * @param tiltRad X-axis pitch tilt in radians (positive reveals upper crown facets)
     * @param fade    overall visibility alpha [0..1]
     */
    public static void draw(DrawContext ctx, float cx, float cy, int baseCol,
                            float spinRad, float tiltRad, float fade) {
        if (fade <= 0.01f) return;

        // Normalize angle to [0, 2*PI) to prevent any float precision or MathHelper lookup overflow
        double twoPi = Math.PI * 2.0;
        double safeSpin = ((spinRad % twoPi) + twoPi) % twoPi;

        float cosT = (float) Math.cos(tiltRad);
        float sinT = (float) Math.sin(tiltRad);

        // Vertex 0: top apex, Vertex 5: bottom apex
        setVertex(0, 0f, -TOP_H, 0f, cosT, sinT, cx, cy);
        setVertex(5, 0f, BOT_H, 0f, cosT, sinT, cx, cy);
        // Vertices 1..4: equator square rotated smoothly around Y
        for (int i = 0; i < 4; i++) {
            double ang = safeSpin + i * (Math.PI * 0.5);
            float ex = (float) Math.cos(ang) * RADIUS;
            float ez = (float) Math.sin(ang) * RADIUS;
            setVertex(1 + i, ex, 0f, ez, cosT, sinT, cx, cy);
        }

        // Vivid saturated jewel palette derived cleanly from baseCol (no murky brown/grey)
        int deepCol = saturateDark(baseCol, 0.56f);
        int shadeCol = saturateDark(baseCol, 0.78f);
        int brightCol = SaoDraw.lerpColor(baseCol, 0xFFFFFFFF, 0.28f);
        int specCol = SaoDraw.lerpColor(baseCol, 0xFFFFFFFF, 0.68f);

        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
        VertexConsumer vc = ctx.getVertexConsumers().getBuffer(RenderLayer.getGui());

        // 1. Subtle tight luminous halo behind the crystal silhouette
            int haloTop = SaoDraw.withAlpha(brightCol, 0.16f * fade);
            int haloMid = SaoDraw.withAlpha(baseCol, 0.13f * fade);
            int haloBot = SaoDraw.withAlpha(baseCol, 0.05f * fade);
            float hw = RADIUS * 1.13f;
            float ht = TOP_H * 1.11f;
            float hb = BOT_H * 1.08f;
            quadC(vc, m,
                    cx, cy - ht, cx - hw, cy, cx, cy + hb, cx + hw, cy,
                    haloTop, haloMid, haloBot, haloMid);

            // 2. Back-facing 4 crystal facets (delicate translucent inner glass refraction)
            for (int f = 0; f < 8; f++) {
                int[] idx = FACES[f];
                if (faceNormalZ(idx[0], idx[1], idx[2]) >= 0f) continue;
                boolean upper = f < 4;
                int tipCol = SaoDraw.withAlpha(upper ? shadeCol : deepCol, (upper ? 0.34f : 0.20f) * fade);
                int eqCol = SaoDraw.withAlpha(shadeCol, (upper ? 0.40f : 0.30f) * fade);
                triC(vc, m,
                        SX[idx[0]], SY[idx[0]], tipCol,
                        SX[idx[1]], SY[idx[1]], eqCol,
                        SX[idx[2]], SY[idx[2]], eqCol);
            }

            // 3. Front-facing 4 crystal facets with crisp anime cel-shaded contrast & glossy translucent tip
            for (int f = 0; f < 8; f++) {
                int[] idx = FACES[f];
                float[] n = faceNormal(idx[0], idx[1], idx[2]);
                if (n[2] < 0f) continue;
                boolean upper = f < 4;

                float ndotl = MathHelper.clamp(n[0] * LX + n[1] * LY + n[2] * LZ, 0f, 1f);
                // Strong contrast between left/right and upper/lower facets so 3D form reads instantly
                float light = MathHelper.clamp(ndotl * 0.92f + (upper ? 0.22f : -0.10f), 0f, 1f);

                int faceColor;
                if (light > 0.68f) {
                    faceColor = SaoDraw.lerpColor(brightCol, specCol, (light - 0.68f) / 0.32f);
                } else if (light > 0.34f) {
                    faceColor = SaoDraw.lerpColor(baseCol, brightCol, (light - 0.34f) / 0.34f);
                } else {
                    faceColor = SaoDraw.lerpColor(deepCol, baseCol, light / 0.34f);
                }

                // Anime crystal is vibrant & clear on top, tapering to slightly more translucent at the bottom point
                float eqAlpha = (upper ? 0.92f : 0.88f) * fade;
                float tipAlpha = (upper ? 0.95f : 0.56f) * fade;
                int tipColor = upper
                        ? SaoDraw.withAlpha(SaoDraw.lerpColor(faceColor, specCol, 0.24f), tipAlpha)
                        : SaoDraw.withAlpha(SaoDraw.lerpColor(faceColor, deepCol, 0.22f), tipAlpha);
                int eqColor = SaoDraw.withAlpha(faceColor, eqAlpha);

                triC(vc, m,
                        SX[idx[0]], SY[idx[0]], tipColor,
                        SX[idx[1]], SY[idx[1]], eqColor,
                        SX[idx[2]], SY[idx[2]], eqColor);
            }

            // 4. Razor-thin specular bevel glints along front equator & front upper ridge
            int rimHi = SaoDraw.withAlpha(specCol, 0.46f * fade);
            int rimMid = SaoDraw.withAlpha(brightCol, 0.32f * fade);
            int rimBot = SaoDraw.withAlpha(baseCol, 0.14f * fade);

            for (int i = 0; i < 4; i++) {
                int a = 1 + i;
                int b = 1 + ((i + 1) & 3);
                if (faceNormalZ(0, a, b) >= 0f) {
                    edgeLine(vc, m, SX[a], SY[a], SX[b], SY[b], 0.22f, rimHi, rimHi);
                }
                if (VZ[a] > 0.35f) {
                    float vis = MathHelper.clamp((VZ[a] - 0.35f) / (RADIUS - 0.35f), 0f, 1f);
                    int sTop = SaoDraw.withAlpha(specCol, 0.44f * vis * fade);
                    int sMid = SaoDraw.withAlpha(brightCol, 0.30f * vis * fade);
                    edgeLine(vc, m, SX[0], SY[0], SX[a], SY[a], 0.22f, sTop, sMid);
                    edgeLine(vc, m, SX[a], SY[a], SX[5], SY[5], 0.18f, sMid, rimBot);
                }
            }
        ctx.draw();
    }

    /** Darkens RGB channels while slightly boosting contrast so shaded jewel facets stay rich & saturated. */
    private static int saturateDark(int argb, float factor) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        // Gamma-like darkening preserves vivid hue (e.g. yellow -> rich golden amber, not muddy olive)
        float nr = (float) Math.pow(r / 255.0, 1.35) * factor;
        float ng = (float) Math.pow(g / 255.0, 1.48) * factor;
        float nb = (float) Math.pow(b / 255.0, 1.55) * factor;
        int dr = MathHelper.clamp(Math.round(nr * 255f), 0, 255);
        int dg = MathHelper.clamp(Math.round(ng * 255f), 0, 255);
        int db = MathHelper.clamp(Math.round(nb * 255f), 0, 255);
        return (a << 24) | (dr << 16) | (dg << 8) | db;
    }

    private static void setVertex(int idx, float x, float y, float z,
                                  float cosT, float sinT, float cx, float cy) {
        // Rotate around X axis by tiltRad (Y is screen-down, Z is toward viewer; positive tilt reveals upper crown)
        float ry = y * cosT + z * sinT;
        float rz = -y * sinT + z * cosT;
        VX[idx] = x;
        VY[idx] = ry;
        VZ[idx] = rz;
        float persp = FOCAL / (FOCAL - rz);
        SX[idx] = cx + x * persp;
        SY[idx] = cy + ry * persp;
    }

    private static float faceNormalZ(int i0, int i1, int i2) {
        float ax = VX[i1] - VX[i0], ay = VY[i1] - VY[i0];
        float bx = VX[i2] - VX[i0], by = VY[i2] - VY[i0];
        return ax * by - ay * bx;
    }

    private static float[] faceNormal(int i0, int i1, int i2) {
        float ax = VX[i1] - VX[i0], ay = VY[i1] - VY[i0], az = VZ[i1] - VZ[i0];
        float bx = VX[i2] - VX[i0], by = VY[i2] - VY[i0], bz = VZ[i2] - VZ[i0];
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 1e-5f) {
            float inv = 1f / len;
            nx *= inv;
            ny *= inv;
            nz *= inv;
        }
        NORMAL_SCRATCH[0] = nx;
        NORMAL_SCRATCH[1] = ny;
        NORMAL_SCRATCH[2] = nz;
        return NORMAL_SCRATCH;
    }

    private static void edgeLine(VertexConsumer vc, Matrix4f m,
                                 float x1, float y1, float x2, float y2,
                                 float halfWidth, int c1, int c2) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.1f) return;
        float px = -dy / len * halfWidth;
        float py = dx / len * halfWidth;
        quadC(vc, m,
                x1 + px, y1 + py,
                x1 - px, y1 - py,
                x2 - px, y2 - py,
                x2 + px, y2 + py,
                c1, c1, c2, c2);
    }

    private static void triC(VertexConsumer vc, Matrix4f m,
                             float x1, float y1, int c1,
                             float x2, float y2, int c2,
                             float x3, float y3, int c3) {
        quadC(vc, m, x1, y1, x2, y2, x3, y3, x3, y3, c1, c2, c3, c3);
    }

    private static void quadC(VertexConsumer vc, Matrix4f m,
                              float x1, float y1, float x2, float y2,
                              float x3, float y3, float x4, float y4,
                              int c1, int c2, int c3, int c4) {
        if (((c1 | c2 | c3 | c4) >>> 24) == 0) return;
        float area = (x1 * y2 - x2 * y1) + (x2 * y3 - x3 * y2) + (x3 * y4 - x4 * y3) + (x4 * y1 - x1 * y4);
        if (area > 0) {
            float tx = x2, ty = y2;
            x2 = x4; y2 = y4;
            x4 = tx; y4 = ty;
            int tc = c2; c2 = c4; c4 = tc;
        }
        vc.vertex(m, x1, y1, 0).color(c1).next();
        vc.vertex(m, x2, y2, 0).color(c2).next();
        vc.vertex(m, x3, y3, 0).color(c3).next();
        vc.vertex(m, x4, y4, 0).color(c4).next();
    }
}
