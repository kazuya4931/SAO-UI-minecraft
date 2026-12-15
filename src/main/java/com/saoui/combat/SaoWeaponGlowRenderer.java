package com.saoui.combat;

import com.saoui.combat.SaoSwordSkillClient.GlowState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderPhase;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.render.model.BakedQuad;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.util.Arm;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.Random;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Renders the SAO anime-style single-color luminous Sword Skill flash on held melee weapons
 * (exact weapon silhouette core + soft additive outer glow shells + 4-point star flare)
 * and bare hands in both first-person and third-person views.
 */
public final class SaoWeaponGlowRenderer {
    private SaoWeaponGlowRenderer() {}

    private static final RenderLayer WEAPON_GLOW_LAYER = GlowLayers.createWeaponGlow();
    private static final RenderLayer FLARE_LAYER = GlowLayers.createFlareLayer();

    private static final class GlowLayers extends RenderLayer {
        private GlowLayers() {
            super("", VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS, 256, false, false, () -> {}, () -> {});
        }

        static RenderLayer createWeaponGlow() {
            return RenderLayer.of(
                    "saoui_sword_skill_weapon_glow",
                    VertexFormats.POSITION_COLOR_TEXTURE,
                    VertexFormat.DrawMode.QUADS,
                    1536,
                    false,
                    false,
                    RenderLayer.MultiPhaseParameters.builder()
                            .program(new RenderPhase.ShaderProgram(GameRenderer::getRenderTypeOutlineProgram))
                            .texture(new RenderPhase.Texture(PlayerScreenHandler.BLOCK_ATLAS_TEXTURE, false, false))
                            .transparency(RenderPhase.ADDITIVE_TRANSPARENCY)
                            .depthTest(RenderPhase.LEQUAL_DEPTH_TEST)
                            .cull(RenderPhase.DISABLE_CULLING)
                            .writeMaskState(RenderPhase.COLOR_MASK)
                            .build(false)
            );
        }

        static RenderLayer createFlareLayer() {
            return RenderLayer.of(
                    "saoui_sword_skill_flare",
                    VertexFormats.POSITION_COLOR,
                    VertexFormat.DrawMode.QUADS,
                    512,
                    false,
                    false,
                    RenderLayer.MultiPhaseParameters.builder()
                            .program(RenderPhase.COLOR_PROGRAM)
                            .transparency(RenderPhase.ADDITIVE_TRANSPARENCY)
                            .depthTest(RenderPhase.LEQUAL_DEPTH_TEST)
                            .cull(RenderPhase.DISABLE_CULLING)
                            .writeMaskState(RenderPhase.COLOR_MASK)
                            .build(false)
            );
        }
    }

    /** Renders the single-color luminous flash on a held weapon (both 1st-person and 3rd-person). */
    public static void renderWeaponGlow(PlayerEntity player, ItemStack stack, ModelTransformationMode renderMode,
                                        boolean leftHanded, MatrixStack matrices, VertexConsumerProvider vertexConsumers) {
        if (player == null || stack == null || stack.isEmpty()) return;
        GlowState st = SaoSwordSkillClient.getGlowState(player.getUuid());
        if (st == null) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        BakedModel model = mc.getItemRenderer().getModel(stack, player.getWorld(), player, 0);
        if (model == null) return;

        float elapsed = Math.max(0f, (System.currentTimeMillis() - st.activatedAtMs()) / 1000f);
        float flash = Math.max(0f, 1f - elapsed / 0.38f);
        flash *= flash;
        float pulse = 0.88f + 0.12f * (float) Math.sin(elapsed * 8.5);

        float sr = ((st.colorRgb() >> 16) & 0xFF) / 255f;
        float sg = ((st.colorRgb() >> 8) & 0xFF) / 255f;
        float sb = (st.colorRgb() & 0xFF) / 255f;

        // Luminous white-hot tinted core (like Klein's glowing katana in SAO Ep. 1)
        float coreMix = MathHelper.clamp(0.50f + 0.35f * flash, 0f, 0.92f);
        float coreIntensity = 0.72f * pulse + 0.42f * flash;
        float coreR = Math.min(1f, MathHelper.lerp(coreMix, sr, 1f) * coreIntensity);
        float coreG = Math.min(1f, MathHelper.lerp(coreMix, sg, 1f) * coreIntensity);
        float coreB = Math.min(1f, MathHelper.lerp(coreMix, sb, 1f) * coreIntensity);

        // Inner & outer pure single-color aura shells
        float innerIntensity = 0.48f * pulse + 0.34f * flash;
        float outerIntensity = 0.24f * pulse + 0.24f * flash;

        matrices.push();
        model.getTransformation().getTransformation(renderMode).apply(leftHanded, matrices);
        matrices.translate(-0.5f, -0.5f, -0.5f);

        VertexConsumer glowVc = vertexConsumers.getBuffer(WEAPON_GLOW_LAYER);
        emitScaledModel(model, matrices, glowVc, 1.015f, 1.025f, coreR, coreG, coreB);
        emitScaledModel(model, matrices, glowVc, 1.095f, 1.13f,
                Math.min(1f, sr * innerIntensity), Math.min(1f, sg * innerIntensity), Math.min(1f, sb * innerIntensity));
        emitScaledModel(model, matrices, glowVc, 1.19f, 1.24f,
                Math.min(1f, sr * outerIntensity), Math.min(1f, sg * outerIntensity), Math.min(1f, sb * outerIntensity));

        // Anime 4-point Sword Skill ignition flare & gentle blade glint
        VertexConsumer flareVc = vertexConsumers.getBuffer(FLARE_LAYER);
        float flareSize = 0.16f * pulse + 0.42f * flash;
        float flareAlpha = 0.30f * pulse + 0.65f * flash;
        drawStarFlare(matrices, flareVc, 0.58f, 0.58f, 0.50f, flareSize, sr, sg, sb, flareAlpha);

        matrices.pop();
    }

    /** Renders the single-color luminous energy aura on a bare hand/arm (1st-person or 3rd-person). */
    public static void renderBareHandGlow(PlayerEntity player, Arm arm, boolean firstPerson,
                                          MatrixStack matrices, VertexConsumerProvider vertexConsumers) {
        if (player == null) return;
        GlowState st = SaoSwordSkillClient.getGlowState(player.getUuid());
        if (st == null) return;

        float elapsed = Math.max(0f, (System.currentTimeMillis() - st.activatedAtMs()) / 1000f);
        float flash = Math.max(0f, 1f - elapsed / 0.38f);
        flash *= flash;
        float pulse = 0.88f + 0.12f * (float) Math.sin(elapsed * 8.5);

        float sr = ((st.colorRgb() >> 16) & 0xFF) / 255f;
        float sg = ((st.colorRgb() >> 8) & 0xFF) / 255f;
        float sb = (st.colorRgb() & 0xFF) / 255f;

        float coreMix = MathHelper.clamp(0.45f + 0.35f * flash, 0f, 0.9f);
        float cr = MathHelper.lerp(coreMix, sr, 1f);
        float cg = MathHelper.lerp(coreMix, sg, 1f);
        float cb = MathHelper.lerp(coreMix, sb, 1f);

        VertexConsumer vc = vertexConsumers.getBuffer(FLARE_LAYER);
        matrices.push();

        float cx, cy, cz, hx, hy, hz, flareY;
        if (firstPerson) {
            // Matches PlayerEntityRenderer.renderRightArm / renderLeftArm local coordinates
            cx = arm == Arm.RIGHT ? -0.375f : 0.375f;
            cy = 0.375f;
            cz = 0.0f;
            hx = 0.135f;
            hy = 0.39f;
            hz = 0.135f;
            flareY = 0.60f;
        } else {
            // Matches ModelWithArms.setArmAngle local coordinates (pivot at shoulder, fist toward +Y)
            cx = arm == Arm.LEFT ? 0.0625f : -0.0625f;
            cy = 0.44f;
            cz = 0.0f;
            hx = 0.13f;
            hy = 0.24f;
            hz = 0.13f;
            flareY = 0.56f;
        }

        // 3 layered additive glowing shells around the hand/forearm
        drawGlowBox(matrices, vc, cx, cy, cz, hx * 1.05f, hy * 1.03f, hz * 1.05f, cr, cg, cb, 0.52f * pulse + 0.35f * flash);
        drawGlowBox(matrices, vc, cx, cy, cz, hx * 1.24f, hy * 1.12f, hz * 1.24f, sr, sg, sb, 0.30f * pulse + 0.25f * flash);
        drawGlowBox(matrices, vc, cx, cy, cz, hx * 1.48f, hy * 1.22f, hz * 1.48f, sr, sg, sb, 0.15f * pulse + 0.18f * flash);

        // Anime 4-point star flare at the fist
        float flareSize = (firstPerson ? 0.24f : 0.18f) * pulse + 0.36f * flash;
        drawStarFlare(matrices, vc, cx, flareY, cz, flareSize, sr, sg, sb, 0.35f * pulse + 0.60f * flash);

        matrices.pop();
    }

    private static void emitScaledModel(BakedModel model, MatrixStack matrices, VertexConsumer vc,
                                        float scaleXY, float scaleZ, float r, float g, float b) {
        matrices.push();
        matrices.translate(0.5f, 0.5f, 0.5f);
        matrices.scale(scaleXY, scaleXY, scaleZ);
        matrices.translate(-0.5f, -0.5f, -0.5f);

        Matrix4f posMat = matrices.peek().getPositionMatrix();
        Random rand = Random.create();
        for (Direction dir : Direction.values()) {
            rand.setSeed(42L);
            emitQuads(model.getQuads(null, dir, rand), posMat, vc, r, g, b);
        }
        rand.setSeed(42L);
        emitQuads(model.getQuads(null, null, rand), posMat, vc, r, g, b);

        matrices.pop();
    }

    private static void emitQuads(List<BakedQuad> quads, Matrix4f posMat, VertexConsumer vc,
                                  float r, float g, float b) {
        for (int q = 0; q < quads.size(); q++) {
            int[] data = quads.get(q).getVertexData();
            int stride = data.length / 4;
            if (stride < 6) continue;
            for (int v = 0; v < 4; v++) {
                int base = v * stride;
                float vx = Float.intBitsToFloat(data[base]);
                float vy = Float.intBitsToFloat(data[base + 1]);
                float vz = Float.intBitsToFloat(data[base + 2]);
                float vu = Float.intBitsToFloat(data[base + 4]);
                float vv = Float.intBitsToFloat(data[base + 5]);
                vc.vertex(posMat, vx, vy, vz).color(r, g, b, 1.0f).texture(vu, vv).next();
            }
        }
    }

    private static void drawGlowBox(MatrixStack matrices, VertexConsumer vc,
                                    float cx, float cy, float cz, float hx, float hy, float hz,
                                    float r, float g, float b, float alpha) {
        float a = MathHelper.clamp(alpha, 0f, 1f);
        if (a <= 0.005f) return;
        Matrix4f m = matrices.peek().getPositionMatrix();
        float x0 = cx - hx, x1 = cx + hx;
        float y0 = cy - hy, y1 = cy + hy;
        float z0 = cz - hz, z1 = cz + hz;

        // 6 faces of glowing cuboid
        quad(m, vc, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        quad(m, vc, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a);
        quad(m, vc, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
        quad(m, vc, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
        quad(m, vc, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a);
        quad(m, vc, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
    }

    /** Draws a crisp anime 4-point luminous star flare across 3 orthogonal planes so it shines from every angle. */
    private static void drawStarFlare(MatrixStack matrices, VertexConsumer vc,
                                      float cx, float cy, float cz, float radius,
                                      float r, float g, float b, float alpha) {
        float a = MathHelper.clamp(alpha, 0f, 1f);
        if (a <= 0.01f || radius <= 0.01f) return;
        Matrix4f m = matrices.peek().getPositionMatrix();
        float thin = radius * 0.14f;
        float wr = MathHelper.lerp(0.65f, r, 1f);
        float wg = MathHelper.lerp(0.65f, g, 1f);
        float wb = MathHelper.lerp(0.65f, b, 1f);

        // Colored outer diamond rays + white-hot inner cross on XY, XZ, YZ planes
        drawDiamondCross(m, vc, cx, cy, cz, radius, thin, r, g, b, a * 0.70f);
        drawDiamondCross(m, vc, cx, cy, cz, radius * 0.62f, thin * 0.72f, wr, wg, wb, a);
    }

    private static void drawDiamondCross(Matrix4f m, VertexConsumer vc,
                                         float cx, float cy, float cz, float len, float w,
                                         float r, float g, float b, float a) {
        // Horizontal X beam (XY plane)
        quad(m, vc, cx - len, cy, cz, cx, cy - w, cz, cx + len, cy, cz, cx, cy + w, cz, r, g, b, a);
        // Vertical Y beam (XY plane)
        quad(m, vc, cx, cy - len, cz, cx + w, cy, cz, cx, cy + len, cz, cx - w, cy, cz, r, g, b, a);
        // Depth Z beam (YZ plane)
        quad(m, vc, cx, cy, cz - len, cx, cy - w, cz, cx, cy, cz + len, cx, cy + w, cz, r, g, b, a);
        // Vertical Y beam (YZ plane)
        quad(m, vc, cx, cy - len, cz, cx, cy, cz + w, cx, cy + len, cz, cx, cy, cz - w, r, g, b, a);
    }

    private static void quad(Matrix4f m, VertexConsumer vc,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, z1).color(r, g, b, a).next();
        vc.vertex(m, x2, y2, z2).color(r, g, b, a).next();
        vc.vertex(m, x3, y3, z3).color(r, g, b, a).next();
        vc.vertex(m, x4, y4, z4).color(r, g, b, a).next();
    }
}
