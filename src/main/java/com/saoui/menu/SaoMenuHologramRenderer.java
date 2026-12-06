package com.saoui.menu;

import com.saoui.config.SaoConfig;
import com.saoui.menu.MenuStatePayloads.MenuSnapshot;
import com.saoui.menu.MenuStatePayloads.RowEntry;
import com.saoui.menu.SaoMenuHologramClient.VisualState;
import com.saoui.render.SaoDraw;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderPhase;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Renders each player's open SAO holographic menu in 3D world space floating in front of them,
 * gently curved along a subtle cylinder arc wrapping around the player (matching the SAO anime),
 * with per-character curved 3D text, real row icons, read-only padlock badges, privacy bar mode,
 * and viewer/sender multi-language support.
 */
public final class SaoMenuHologramRenderer {
    private SaoMenuHologramRenderer() {}

    // Subtle cylindrical curvature wrapping gently around the player without excessive bend
    private static final float DIST_FROM_PLAYER = 0.74f; // blocks in front of player chest
    private static final float CURVE_RADIUS = 1.60f;     // gentle arc radius (~16 deg on main panels)
    private static final float PIXEL_SCALE = 0.0037f;    // world blocks per SAO GUI pixel
    private static final float MAX_QUAD_SEG_PX = 8f;     // horizontal subdivision width for smooth curve
    private static final double MAX_RENDER_DIST = 32.0;
    private static final double FADE_START_DIST = 24.0;

    // Layout constants mirroring SaoMenuScreen
    private static final float R = 12f;
    private static final float SPACING = 29f;
    private static final float CARD_W = 118f;
    private static final float CARD_H = 192f;
    private static final float SUB_W = 92f;
    private static final float SUB_H = 22f;
    private static final float STATUS_W = 116f;
    private static final float SUB2_W = 104f;
    private static final float SUB3_W = 132f;
    private static final float DIALOG_W = 216f;
    private static final float DIALOG_H = 140f;
    private static final float DIALOG_TOP_H = 34f;
    private static final float DIALOG_MID_H = 52f;
    private static final int RING_NODES = 10;

    // Translucent frosted SAO holographic palette
    private static final int GOLD_TOP = 0xE6F7BC2C;
    private static final int GOLD_BOT = 0xE6E2940C;
    private static final int GOLD_SOLID = 0xEBECA618;
    private static final int DANGER_TOP = 0xE6E85A50;
    private static final int DANGER_BOT = 0xE6C8322A;
    private static final int PANEL_WHITE = 0xCCF5F7FA;
    private static final int PANEL_LOCKED = 0xCCE6EAEF;
    private static final int PANEL_FOOTER = 0xC6D8DDE2;
    private static final int SUB_BG = 0xC8EEF1F5;
    private static final int GLASS_RIM = 0x7ADCF4FF;
    private static final int DIVIDER = 0x8CA0A6AC;
    private static final int ICON_DARK = 0xD8444A50;
    private static final int ICON_LOCKED = 0xCC989EA4;
    private static final int TEXT_LINE_DARK = 0xAA3A4046;
    private static final int TEXT_LINE_LIGHT = 0xDDFFFFFF;
    private static final int TEXT_DARK = 0xFF282E34;
    private static final int TEXT_MUTED = 0xFF565E66;
    private static final int TEXT_LOCKED = 0xFF72787E;
    private static final int VALUE_ON = 0xFF2E8818;
    private static final int VALUE_ON_LOCKED = 0xFF6B9E5C;
    private static final int VALUE_OFF = 0xFF7A8086;
    private static final int SILHOUETTE = 0xC4363C44;
    private static final int BLUE_BTN = 0xEB4B8FD6;
    private static final int RED_BTN = 0xEBD6456B;

    private static final RenderLayer HOLOGRAM_LAYER = HologramLayerFactory.create();

    private static final class HologramLayerFactory extends RenderLayer {
        private HologramLayerFactory() {
            super("", VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS, 256, false, false, () -> {}, () -> {});
        }

        static RenderLayer create() {
            return RenderLayer.of(
                    "saoui_world_menu_hologram",
                    VertexFormats.POSITION_COLOR,
                    VertexFormat.DrawMode.QUADS,
                    1536,
                    false,
                    false,
                    RenderLayer.MultiPhaseParameters.builder()
                            .program(RenderPhase.COLOR_PROGRAM)
                            .transparency(RenderPhase.TRANSLUCENT_TRANSPARENCY)
                            .depthTest(RenderPhase.LEQUAL_DEPTH_TEST)
                            .cull(RenderPhase.DISABLE_CULLING)
                            .writeMaskState(RenderPhase.COLOR_MASK)
                            .build(false)
            );
        }
    }

    private record RenderTarget(PlayerEntity player, VisualState state, double sqDist) {}

    private record TextLabel(
            String text,
            String rightText,
            float gx,
            float gy,
            float boxWidth,
            float scale,
            int color,
            int rightColor,
            boolean centered,
            float lockReserveGui,
            float radialOffset
    ) {}

    public static void render(WorldRenderContext ctx) {
        if (!SaoConfig.get().showWorldMenuHologram) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientWorld world = ctx.world();
        if (world == null || mc.player == null) return;

        // Keep local player visual state updated even when singleplayer ESC pauses client ticks
        SaoMenuHologramClient.syncLocal(mc, false);

        Map<UUID, VisualState> states = SaoMenuHologramClient.getStates();
        if (states.isEmpty()) return;

        VertexConsumerProvider provider = ctx.consumers();
        VertexConsumerProvider.Immediate immediate = (provider instanceof VertexConsumerProvider.Immediate imm)
                ? imm
                : mc.getBufferBuilders().getEntityVertexConsumers();

        Vec3d cam = ctx.camera().getPos();
        Matrix4f viewMat = ctx.matrixStack() != null ? ctx.matrixStack().peek().getPositionMatrix() : new Matrix4f();
        float tickDelta = ctx.tickDelta();
        long now = System.currentTimeMillis();
        boolean firstPerson = mc.options.getPerspective().isFirstPerson();

        List<RenderTarget> targets = new ArrayList<>();
        for (PlayerEntity player : world.getPlayers()) {
            if (player == mc.player && firstPerson) continue;
            if (!player.isAlive() || player.isSpectator()) continue;
            if (player != mc.player && player.isInvisibleTo(mc.player)) continue;

            VisualState vs = states.get(player.getUuid());
            if (vs == null) continue;
            float masterAlpha = vs.masterAlpha(now);
            if (masterAlpha <= 0.01f) continue;

            double sqDist = player.squaredDistanceTo(cam);
            if (sqDist > MAX_RENDER_DIST * MAX_RENDER_DIST) continue;
            targets.add(new RenderTarget(player, vs, sqDist));
        }

        if (targets.isEmpty()) return;

        // Back-to-front sort across multiple players so translucent holograms blend cleanly
        targets.sort((a, b) -> Double.compare(b.sqDist, a.sqDist));

        boolean followViewerLang = SaoConfig.get().hologramFollowViewerLanguage;
        for (RenderTarget target : targets) {
            renderForPlayer(target.player, target.state, target.sqDist, cam, viewMat, tickDelta, now,
                    mc.textRenderer, immediate, followViewerLang);
        }
    }

    private static void renderForPlayer(PlayerEntity player, VisualState vs, double sqDist, Vec3d cam,
                                        Matrix4f viewMat, float tickDelta, long now, TextRenderer textRenderer,
                                        VertexConsumerProvider.Immediate immediate, boolean followViewerLang) {
        MenuSnapshot snap = vs.rendered;
        if (!snap.open()) return;

        double dist = Math.sqrt(sqDist);
        float distFade = MathHelper.clamp((float) ((MAX_RENDER_DIST - dist) / (MAX_RENDER_DIST - FADE_START_DIST)), 0f, 1f);
        float masterAlpha = vs.masterAlpha(now) * distFade;
        if (masterAlpha <= 0.01f) return;

        // Smooth yaw settling
        float targetYaw = snap.yaw();
        if (!vs.yawInitialized) {
            vs.smoothedYaw = targetYaw;
            vs.yawInitialized = true;
        } else {
            float diff = MathHelper.wrapDegrees(targetYaw - vs.smoothedYaw);
            vs.smoothedYaw = MathHelper.wrapDegrees(vs.smoothedYaw + diff * 0.25f);
        }

        Vec3d pPos = player.getLerpedPos(tickDelta);
        double anchorX = pPos.x;
        double anchorY = pPos.y + Math.max(0.55f, player.getEyeHeight(player.getPose()) - 0.46f);
        double anchorZ = pPos.z;

        double rad = Math.toRadians(vs.smoothedYaw);
        float fx = (float) -Math.sin(rad);
        float fz = (float) Math.cos(rad);
        // Player's right-hand unit vector: F x U
        float rx = (float) -Math.cos(rad);
        float rz = (float) -Math.sin(rad);

        VertexConsumer vc = immediate.getBuffer(HOLOGRAM_LAYER);
        CurvedCanvas canvas = new CurvedCanvas(vc, viewMat, anchorX - cam.x, anchorY - cam.y, anchorZ - cam.z, fx, fz, rx, rz);
        List<TextLabel> labels = new ArrayList<>();

        int activeCat = snap.activeCat();
        int subDepth = snap.subDepth();
        int dialogKind = snap.dialogKind();

        // 1. Left Player Card (when Player category 0 is expanded)
        if (activeCat == 0) {
            float aCard = ease(anim(now, vs.catChangeMs, 210f)) * masterAlpha;
            if (aCard > 0.02f) {
                drawPlayerCard(canvas, labels, player, snap, followViewerLang, aCard);
            }
        }

        // 2. Central vertical column of 5 circular SAO category buttons (unless standalone invite dialog)
        if (dialogKind == 0 || activeCat >= 0 || snap.l2Rows() > 0) {
            drawCategoryColumn(canvas, activeCat, vs.openMs, now, masterAlpha);
        }

        // 3. Level 2 Submenu (to player's right = viewer's left when facing player, matching the anime!)
        float l3TopY = 0f;
        if (activeCat >= 0 && subDepth >= 1 && snap.l2Rows() > 0) {
            float aSub = ease(anim(now, vs.catChangeMs, 200f)) * masterAlpha;
            if (aSub > 0.02f) {
                drawSubmenuL2(canvas, labels, snap, followViewerLang, aSub);
            }
        }

        // 4. Level 3 Cascading Panel (Status / Party / SAO Config category)
        if (activeCat >= 0 && subDepth >= 2 && snap.l3Rows() > 0) {
            float aSub2 = ease(anim(now, vs.sub2ChangeMs, 200f)) * masterAlpha;
            if (aSub2 > 0.02f) {
                l3TopY = drawSubmenuL3(canvas, labels, textRenderer, snap, followViewerLang, aSub2);
            }
        }

        // 5. Level 4 Cascading Panel (Invite list / Members list / Config items)
        if (activeCat >= 0 && subDepth >= 3 && snap.l4Rows() > 0) {
            float aSub3 = ease(anim(now, vs.sub3ChangeMs, 200f)) * masterAlpha;
            if (aSub3 > 0.02f) {
                drawSubmenuL4(canvas, labels, textRenderer, snap, l3TopY, followViewerLang, aSub3);
            }
        }

        // 6. Floating 3-band SAO Modal Dialog (Alert / Invite / Dissolve)
        if (dialogKind > 0) {
            float aDlg = ease(anim(now, vs.dialogChangeMs, 180f)) * masterAlpha;
            if (aDlg > 0.02f) {
                boolean hasBackMenu = (activeCat >= 0 || snap.l2Rows() > 0);
                boolean frontOutside = isViewingFromFrontOutside(canvas, 0f, 0f);
                canvas.radialOffset = hasBackMenu ? (frontOutside ? 0.03f : -0.03f) : 0f;
                drawModalDialog(canvas, labels, textRenderer, snap, followViewerLang, aDlg);
                canvas.radialOffset = 0f;
            }
        }

        // Flush all curved hologram geometry first so text draws crisply on top
        immediate.draw(HOLOGRAM_LAYER);

        // Render crisp per-character curved 3D labels on whichever side faces the camera
        if (!labels.isEmpty() && textRenderer != null) {
            for (TextLabel lbl : labels) {
                drawCurvedText(textRenderer, immediate, canvas, lbl);
            }
            immediate.draw();
        }
    }

    private static boolean isViewingFromFrontOutside(CurvedCanvas c, float gx, float radialOffset) {
        float theta = (gx * PIXEL_SCALE) / CURVE_RADIUS;
        float sin = (float) Math.sin(theta);
        float cos = (float) Math.cos(theta);
        float lat = (CURVE_RADIUS + radialOffset) * sin;
        float fwd = DIST_FROM_PLAYER - CURVE_RADIUS * (1f - cos) + radialOffset * cos;
        float px = (float) c.baseX + c.rx * lat + c.fx * fwd;
        float pz = (float) c.baseZ + c.rz * lat + c.fz * fwd;
        float nx = c.rx * sin + c.fx * cos;
        float nz = c.rz * sin + c.fz * cos;
        return ((-px) * nx + (-pz) * nz) > 0f;
    }

    private static float colY(int i) {
        return -2f * SPACING + i * SPACING;
    }

    private static float subStartY(int catIdx, int rows) {
        float totalH = rows * SUB_H;
        return MathHelper.clamp(colY(catIdx) - totalH / 2f, -102f, 102f - totalH);
    }

    private static void drawCategoryColumn(CurvedCanvas c, int activeCat, long openMs, long now, float masterAlpha) {
        int[] icons = {
                MenuStatePayloads.ICON_PLAYER,
                MenuStatePayloads.ICON_ITEMS,
                MenuStatePayloads.ICON_PARTY,
                MenuStatePayloads.ICON_SETTINGS,
                MenuStatePayloads.ICON_LOGOUT
        };
        for (int i = 0; i < 5; i++) {
            float a = ease(MathHelper.clamp((now - openMs - i * 42L) / 200f, 0f, 1f)) * masterAlpha;
            if (a <= 0.01f) continue;

            float cy = colY(i) - (1f - MathHelper.clamp((now - openMs - i * 42L) / 200f, 0f, 1f)) * 22f;
            boolean active = (i == activeCat);

            if (active) {
                c.ring(0f, cy, R + 3.4f, 1.4f, SaoDraw.withAlpha(GOLD_TOP, 0.90f * a));
                c.circle(0f, cy, R, SaoDraw.withAlpha(GOLD_SOLID, a));
                c.ring(0f, cy, R, 1.0f, SaoDraw.withAlpha(0xEEFFFFFF, a));
                drawIcon(c, icons[i], 0f, cy, 1.0f, SaoDraw.withAlpha(0xFFFFFFFF, a));
            } else {
                c.circle(0f, cy, R, SaoDraw.withAlpha(0xBCE8EEF4, a));
                c.ring(0f, cy, R + 2.4f, 0.95f, SaoDraw.withAlpha(GLASS_RIM, a));
                c.ring(0f, cy, R, 0.95f, SaoDraw.withAlpha(0xD8FFFFFF, a));
                drawIcon(c, icons[i], 0f, cy, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));
            }
        }
    }

    private static void drawPlayerCard(CurvedCanvas c, List<TextLabel> labels, PlayerEntity player,
                                       MenuSnapshot snap, boolean followViewerLang, float a) {
        float x = -(R + 14f + CARD_W) + (1f - a) * 16f;
        float y = -CARD_H / 2f;
        float headH = 20f;
        float footH = 72f;
        float footY = y + CARD_H - footH;

        c.rect(x - 1.1f, y - 1.1f, CARD_W + 2.2f, CARD_H + 2.2f, SaoDraw.withAlpha(GLASS_RIM, a));
        c.rect(x, y, CARD_W, CARD_H, SaoDraw.withAlpha(PANEL_WHITE, a));
        c.rect(x, y, CARD_W, 1.4f, SaoDraw.withAlpha(0xCCFFFFFF, a));
        c.rect(x + 10f, y + headH, CARD_W - 20f, 1f, SaoDraw.withAlpha(DIVIDER, a));

        c.rect(x, footY, CARD_W, footH, SaoDraw.withAlpha(PANEL_FOOTER, a));
        c.tri(x + 11f, footY, x + 15.5f, footY - 4.5f, x + 20f, footY, SaoDraw.withAlpha(PANEL_FOOTER, a));

        float ptrY = MathHelper.clamp(colY(0), y + headH + 10f, footY - 10f);
        c.tri(x + CARD_W, ptrY - 5.5f, x + CARD_W, ptrY + 5.5f, x + CARD_W + 7.5f, ptrY, SaoDraw.withAlpha(PANEL_WHITE, a));

        if (a < 0.25f) return;

        // Player name centered in card header
        String name = player.getName().getString();
        labels.add(new TextLabel(name, "", x + CARD_W / 2f, y + 6f, CARD_W - 14f, 0.88f,
                SaoDraw.withAlpha(TEXT_DARK, a), 0, true, 0f, 0f));

        // Center of orbital ring
        float centerX = x + CARD_W / 2f;
        float centerY = y + headH + (CARD_H - headH - footH) / 2f;
        float bloom = 0.45f + 0.55f * a;
        int activeNode = MathHelper.clamp(snap.selectedNode(), 0, RING_NODES - 1);

        for (int slot = 0; slot < RING_NODES; slot++) {
            double ang = -Math.PI / 2.0 + (2.0 * Math.PI * slot / RING_NODES);
            float nx = centerX + (float) Math.cos(ang) * 43f * bloom;
            float ny = centerY + (float) Math.sin(ang) * 40f * bloom;
            boolean isGold = (slot == activeNode);
            float dx = nx - centerX, dy = ny - centerY;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 14f) {
                float sx0 = centerX + dx * (13f / len);
                float sy0 = centerY + dy * (13f / len);
                float sx1 = nx - dx * (6.2f / len);
                float sy1 = ny - dy * (6.2f / len);
                c.thinLine(sx0, sy0, sx1, sy1, isGold ? 0.65f : 0.45f,
                        SaoDraw.withAlpha(isGold ? GOLD_SOLID : 0xFF889098, (isGold ? 0.88f : 0.52f) * a));
            }
        }

        drawCharacterSilhouette(c, centerX, centerY + 2f, a);

        for (int slot = 0; slot < RING_NODES; slot++) {
            double ang = -Math.PI / 2.0 + (2.0 * Math.PI * slot / RING_NODES);
            float nx = centerX + (float) Math.cos(ang) * 43f * bloom;
            float ny = centerY + (float) Math.sin(ang) * 40f * bloom;
            boolean isGold = (slot == activeNode);
            c.circle(nx, ny, 5.8f, SaoDraw.withAlpha(0xEEFFFFFF, a));
            c.ring(nx, ny, 5.8f, 0.9f, SaoDraw.withAlpha(isGold ? GOLD_SOLID : 0xFFA4AAB0, a));
            c.circle(nx, ny, 4.3f, SaoDraw.withAlpha(isGold ? GOLD_SOLID : ICON_DARK, a));
            drawIcon(c, 5 + (slot % 4), nx, ny, 0.40f, SaoDraw.withAlpha(0xFFF6F8FA, a));
        }

        // Bottom detail section: icon badge + live HP bar + real text (or clean privacy bars if hideText)
        float bx = x + 15f;
        float by = footY + 12f;
        c.circle(bx, by, 6.0f, SaoDraw.withAlpha(ICON_DARK, a));
        drawIcon(c, 5 + (activeNode % 4), bx, by, 0.50f, SaoDraw.withAlpha(0xFFF6F8FA, a));

        float lx = x + 10f;
        float barW = CARD_W - 20f;
        float hpFrac = MathHelper.clamp(player.getHealth() / Math.max(1f, player.getMaxHealth()), 0f, 1f);
        c.rect(lx, footY + 23f, barW, 3.8f, SaoDraw.withAlpha(0x88545C64, a));
        if (barW * hpFrac > 0.5f) {
            c.rect(lx, footY + 23f, barW * hpFrac, 3.8f, SaoDraw.withAlpha(SaoDraw.hpColor(hpFrac), a));
        }

        if (snap.hideText()) {
            c.rect(x + 26f, footY + 10f, 44f, 3.6f, SaoDraw.withAlpha(TEXT_LINE_DARK, a));
            c.rect(lx, footY + 35f, barW * 0.72f, 2.8f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.75f));
            c.rect(lx, footY + 44f, barW * 0.58f, 2.8f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.65f));
            c.rect(lx, footY + 53f, barW * 0.66f, 2.8f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.55f));
            return;
        }

        String cardTitle = MenuStatePayloads.resolveText(snap.cardTitle(), followViewerLang);
        if (!cardTitle.isEmpty()) {
            float titleLeft = x + 25f;
            float titleW = CARD_W - 32f;
            labels.add(new TextLabel(cardTitle, "", titleLeft + titleW / 2f, footY + 8.5f, titleW, 0.80f,
                    SaoDraw.withAlpha(TEXT_DARK, a), 0, false, 0f, 0f));
        }

        List<String> lines = snap.cardLines();
        for (int i = 0; i < Math.min(3, lines.size()); i++) {
            String line = MenuStatePayloads.resolveText(lines.get(i), followViewerLang);
            if (line.isEmpty()) continue;
            int col = (i == 0) ? TEXT_DARK : TEXT_MUTED;
            labels.add(new TextLabel(line, "", lx + barW / 2f, footY + 32f + i * 11.5f, barW, 0.68f,
                    SaoDraw.withAlpha(col, a), 0, false, 0f, 0f));
        }
    }

    /** Crisp stylized humanoid silhouette inside the Player Card. */
    private static void drawCharacterSilhouette(CurvedCanvas c, float cx, float cy, float a) {
        int col = SaoDraw.withAlpha(SILHOUETTE, a);
        int hi = SaoDraw.withAlpha(0x55A8DCFF, a);
        c.circle(cx, cy - 2f, 14f, SaoDraw.withAlpha(0x28A8DCFF, a));
        c.circle(cx, cy - 17.5f, 5.2f, col);
        c.rect(cx - 2.0f, cy - 13.0f, 4.0f, 3.0f, col);
        c.quad(cx - 8.5f, cy - 10.5f, cx - 6.8f, cy + 4.5f, cx + 6.8f, cy + 4.5f, cx + 8.5f, cy - 10.5f, col);
        c.quad(cx - 11.2f, cy - 9.5f, cx - 12.2f, cy + 5.0f, cx - 9.2f, cy + 5.0f, cx - 8.2f, cy - 9.5f, col);
        c.quad(cx + 8.2f, cy - 9.5f, cx + 9.2f, cy + 5.0f, cx + 12.2f, cy + 5.0f, cx + 11.2f, cy - 9.5f, col);
        c.quad(cx - 6.2f, cy + 4.5f, cx - 7.0f, cy + 23.0f, cx - 1.5f, cy + 23.0f, cx - 0.8f, cy + 4.5f, col);
        c.quad(cx + 0.8f, cy + 4.5f, cx + 1.5f, cy + 23.0f, cx + 7.0f, cy + 23.0f, cx + 6.2f, cy + 4.5f, col);
        c.diamond(cx, cy - 5.5f, 2.2f, 2.8f, hi);
    }

    private static void drawSubmenuL2(CurvedCanvas c, List<TextLabel> labels, MenuSnapshot snap,
                                      boolean followViewerLang, float a) {
        int activeCat = snap.activeCat();
        int rows = snap.l2Rows();
        List<RowEntry> items = snap.l2Items();
        boolean topRowExpanded = snap.subDepth() >= 2;
        boolean hideText = snap.hideText();

        float sx = (R + 12f) - (1f - a) * 12f;
        float sy = subStartY(activeCat, rows);
        float totalH = rows * SUB_H;

        c.rect(sx - 0.9f, sy - 0.9f, SUB_W + 1.8f, totalH + 1.8f, SaoDraw.withAlpha(GLASS_RIM, a));

        float ptrY = MathHelper.clamp(colY(activeCat), sy + 6f, sy + totalH - 6f);
        int ptrRow = MathHelper.clamp((int) ((ptrY - sy) / SUB_H), 0, Math.max(0, rows - 1));
        boolean ptrGold = (ptrRow < items.size()) ? items.get(ptrRow).isHighlight() : (topRowExpanded && ptrRow == 0);
        c.tri(sx - 6f, ptrY, sx, ptrY - 5f, sx, ptrY + 5f, SaoDraw.withAlpha(ptrGold ? GOLD_SOLID : PANEL_WHITE, a));

        float textLeft = sx + 24f;
        float textW = SUB_W - 30f;

        for (int j = 0; j < rows; j++) {
            float ry = sy + j * SUB_H;
            RowEntry row = j < items.size() ? items.get(j) : null;
            boolean hl = row != null ? row.isHighlight() : (j == 0 && topRowExpanded);
            boolean danger = row != null ? row.isDanger() : (activeCat == 4);

            if (hl) {
                int top = danger ? DANGER_TOP : GOLD_TOP;
                int bot = danger ? DANGER_BOT : GOLD_BOT;
                c.rectGradV(sx, ry, SUB_W, SUB_H, SaoDraw.withAlpha(top, a), SaoDraw.withAlpha(bot, a));
            } else {
                c.rect(sx, ry, SUB_W, SUB_H, SaoDraw.withAlpha(SUB_BG, a));
            }
            if (j > 0) {
                c.rect(sx, ry, SUB_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 12.5f;
            float by = ry + SUB_H / 2f;
            c.circle(bx, by, 6.0f, SaoDraw.withAlpha(hl ? 0xFFFFFFFF : ICON_DARK, a));
            int iconId = row != null ? row.iconId() : submenuIconId(activeCat, j);
            drawIcon(c, iconId, bx, by, 0.52f, SaoDraw.withAlpha(hl ? (danger ? 0xFFD83A30 : GOLD_BOT) : 0xFFF2F4F8, a));

            if (hideText) {
                float lineW = (j % 2 == 0) ? 44f : 36f;
                c.rect(sx + 25f, by - 1.8f, lineW, 3.6f, SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : TEXT_LINE_DARK, a));
            } else if (a >= 0.2f && row != null) {
                String lblStr = MenuStatePayloads.resolveText(row.label(), followViewerLang);
                String valStr = MenuStatePayloads.resolveText(row.value(), followViewerLang);
                if (!lblStr.isEmpty()) {
                    int txtCol = hl ? 0xFFFFFFFF : TEXT_DARK;
                    float textScale = 0.78f;
                    labels.add(new TextLabel(lblStr, valStr, textLeft + textW / 2f,
                            ry + (SUB_H - 7f * textScale) / 2f, textW, textScale,
                            SaoDraw.withAlpha(txtCol, a), SaoDraw.withAlpha(txtCol, a), false, 0f, 0f));
                }
            }
        }
    }

    private static float drawSubmenuL3(CurvedCanvas c, List<TextLabel> labels, TextRenderer tr,
                                       MenuSnapshot snap, boolean followViewerLang, float a) {
        int activeCat = snap.activeCat();
        int rows = snap.l3Rows();
        List<RowEntry> items = snap.l3Items();
        boolean childExpanded = snap.subDepth() >= 3;
        boolean hideText = snap.hideText();

        float panelW = (activeCat == 0) ? STATUS_W : SUB2_W;
        float sx = (R + 12f + SUB_W + 10f) - (1f - a) * 12f;
        float parentY = subStartY(activeCat, Math.max(1, snap.l2Rows())) + snap.l3ParentRow() * SUB_H + SUB_H / 2f;
        float totalH = rows * SUB_H;
        float sy = MathHelper.clamp(parentY - totalH / 2f, -104f, 104f - totalH);

        c.rect(sx - 2.6f, sy - 4f, 2.0f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        float ptrY = MathHelper.clamp(parentY, sy + 6f, sy + totalH - 6f);
        c.tri(sx - 9f, ptrY, sx - 2.6f, ptrY - 5f, sx - 2.6f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        c.circle(sx - 4.8f, ptrY, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));

        c.rect(sx - 0.9f, sy - 0.9f, panelW + 1.8f, totalH + 1.8f, SaoDraw.withAlpha(GLASS_RIM, a));

        int fallbackHl = -1;
        if (activeCat == 0 && snap.selectedNode() < 4) {
            fallbackHl = snap.selectedNode();
        } else if (childExpanded) {
            fallbackHl = Math.min(snap.l4ParentRow(), rows - 1);
        }

        float textLeft = sx + 23f;
        float textW = panelW - 29f;
        float textMidGx = textLeft + textW / 2f;
        boolean frontOutside = isViewingFromFrontOutside(c, textMidGx, 0f);
        float dir = frontOutside ? -1f : 1f;
        float boxRightGx = textMidGx + dir * (textW * 0.5f);

        for (int r = 0; r < rows; r++) {
            float ry = sy + r * SUB_H;
            RowEntry row = r < items.size() ? items.get(r) : null;
            boolean locked = row != null && row.isLocked();
            boolean danger = row != null && row.isDanger();
            boolean hl = !locked && (row != null ? row.isHighlight() : (r == fallbackHl));

            if (hl) {
                int top = danger ? DANGER_TOP : GOLD_TOP;
                int bot = danger ? DANGER_BOT : GOLD_BOT;
                c.rectGradV(sx, ry, panelW, SUB_H, SaoDraw.withAlpha(top, a), SaoDraw.withAlpha(bot, a));
            } else {
                c.rect(sx, ry, panelW, SUB_H, SaoDraw.withAlpha(locked ? PANEL_LOCKED : PANEL_WHITE, a));
            }
            if (r > 0) {
                c.rect(sx, ry, panelW, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 12f;
            float by = ry + SUB_H / 2f;
            int badgeBg = hl ? 0xFFFFFFFF : (locked ? ICON_LOCKED : ICON_DARK);
            int badgeFg = hl ? (danger ? 0xFFD83A30 : GOLD_BOT) : 0xFFF2F4F8;
            c.circle(bx, by, 5.8f, SaoDraw.withAlpha(badgeBg, a));
            int iconId = row != null ? row.iconId() : (activeCat == 0 ? (5 + (r % 4)) : (r % 5));
            drawIcon(c, iconId, bx, by, 0.50f, SaoDraw.withAlpha(badgeFg, a));

            if (hideText) {
                float labelW = (panelW - 46f) * (0.65f + (r % 3) * 0.14f);
                c.rect(sx + 24f, by - 1.7f, labelW, 3.4f, SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : TEXT_LINE_DARK, a));
                if (locked) {
                    drawMiniLock(c, sx + panelW - 11f, by, SaoDraw.withAlpha(0xFF8C9298, a));
                } else {
                    c.rect(sx + panelW - 18f, by - 1.5f, 12f, 3.0f,
                            SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : 0x88687078, a));
                }
            } else if (a >= 0.2f && row != null) {
                String lblStr = MenuStatePayloads.resolveText(row.label(), followViewerLang);
                String valStr = MenuStatePayloads.resolveText(row.value(), followViewerLang);
                if (!lblStr.isEmpty()) {
                    int txtCol = hl ? 0xFFFFFFFF : (locked ? TEXT_LOCKED : TEXT_DARK);
                    int valCol;
                    if (hl) {
                        valCol = 0xFFFFFFFF;
                    } else if (row.isValueOn()) {
                        valCol = locked ? VALUE_ON_LOCKED : VALUE_ON;
                    } else if ("\u203A".equals(valStr)) {
                        valCol = TEXT_MUTED;
                    } else {
                        valCol = locked ? TEXT_LOCKED : VALUE_OFF;
                    }
                    float textScale = 0.74f;
                    float lockReserve = 0f;
                    if (locked) {
                        float rightScale = textScale * 0.92f;
                        float rightGuiW = (!valStr.isEmpty() && tr != null) ? tr.getWidth(valStr) * rightScale : 0f;
                        float lockGx = boxRightGx - dir * (rightGuiW + (rightGuiW > 0f ? 6.0f : 4.5f));
                        drawMiniLock(c, lockGx, by, SaoDraw.withAlpha(0xFF889098, a));
                        lockReserve = 10f;
                    }
                    labels.add(new TextLabel(lblStr, valStr, textMidGx,
                            ry + (SUB_H - 7f * textScale) / 2f, textW, textScale,
                            SaoDraw.withAlpha(txtCol, a), SaoDraw.withAlpha(valCol, a), false, lockReserve, 0f));
                }
            }
        }
        return sy;
    }

    private static void drawSubmenuL4(CurvedCanvas c, List<TextLabel> labels, TextRenderer tr,
                                      MenuSnapshot snap, float l3TopY, boolean followViewerLang, float a) {
        int activeCat = snap.activeCat();
        int rows = snap.l4Rows();
        List<RowEntry> items = snap.l4Items();
        boolean hideText = snap.hideText();

        float prevW = (activeCat == 0) ? STATUS_W : SUB2_W;
        float sx = (R + 12f + SUB_W + 10f + prevW + 10f) - (1f - a) * 12f;
        float parentY = l3TopY + snap.l4ParentRow() * SUB_H + SUB_H / 2f;
        float totalH = rows * SUB_H;
        float sy = MathHelper.clamp(parentY - totalH / 2f, -104f, 104f - totalH);

        c.rect(sx - 2.6f, sy - 4f, 2.0f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        float ptrY = MathHelper.clamp(parentY, sy + 6f, sy + totalH - 6f);
        c.tri(sx - 9f, ptrY, sx - 2.6f, ptrY - 5f, sx - 2.6f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        c.circle(sx - 4.8f, ptrY, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));
        c.rect(sx - 0.9f, sy - 0.9f, SUB3_W + 1.8f, totalH + 1.8f, SaoDraw.withAlpha(GLASS_RIM, a));

        float textLeft = sx + 22f;
        float textW = SUB3_W - 28f;
        float textMidGx = textLeft + textW / 2f;
        boolean frontOutside = isViewingFromFrontOutside(c, textMidGx, 0f);
        float dir = frontOutside ? -1f : 1f;
        float boxRightGx = textMidGx + dir * (textW * 0.5f);

        for (int r = 0; r < rows; r++) {
            float ry = sy + r * SUB_H;
            RowEntry row = r < items.size() ? items.get(r) : null;
            boolean locked = row != null && row.isLocked();
            boolean hl = !locked && row != null && row.isHighlight();

            if (hl) {
                c.rectGradV(sx, ry, SUB3_W, SUB_H, SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a));
            } else {
                c.rect(sx, ry, SUB3_W, SUB_H, SaoDraw.withAlpha(locked ? PANEL_LOCKED : PANEL_WHITE, a));
            }
            if (r > 0) {
                c.rect(sx, ry, SUB3_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 11.5f;
            float by = ry + SUB_H / 2f;
            int badgeBg = hl ? 0xFFFFFFFF : (locked ? ICON_LOCKED : ICON_DARK);
            int badgeFg = hl ? GOLD_BOT : 0xFFF2F4F8;
            c.circle(bx, by, 5.4f, SaoDraw.withAlpha(badgeBg, a));
            int iconId = row != null ? row.iconId() : (activeCat == 2 ? 0 : 3);
            drawIcon(c, iconId, bx, by, 0.46f, SaoDraw.withAlpha(badgeFg, a));

            if (hideText) {
                float lw = 42f + (r % 3) * 12f;
                c.rect(sx + 23f, by - 1.6f, lw, 3.2f, SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : TEXT_LINE_DARK, a * 0.9f));
                if (locked) {
                    drawMiniLock(c, sx + SUB3_W - 11f, by, SaoDraw.withAlpha(0xFF8C9298, a));
                }
            } else if (a >= 0.2f && row != null) {
                String lblStr = MenuStatePayloads.resolveText(row.label(), followViewerLang);
                String valStr = MenuStatePayloads.resolveText(row.value(), followViewerLang);
                if (!lblStr.isEmpty()) {
                    int txtCol = hl ? 0xFFFFFFFF : (locked ? TEXT_LOCKED : TEXT_DARK);
                    int valCol;
                    if (hl) {
                        valCol = 0xFFFFFFFF;
                    } else if (row.isValueOn()) {
                        valCol = locked ? VALUE_ON_LOCKED : VALUE_ON;
                    } else {
                        valCol = locked ? TEXT_LOCKED : VALUE_OFF;
                    }
                    float textScale = 0.72f;
                    float lockReserve = 0f;
                    if (locked) {
                        float rightScale = textScale * 0.92f;
                        float rightGuiW = (!valStr.isEmpty() && tr != null) ? tr.getWidth(valStr) * rightScale : 0f;
                        float lockGx = boxRightGx - dir * (rightGuiW + (rightGuiW > 0f ? 6.0f : 4.5f));
                        drawMiniLock(c, lockGx, by, SaoDraw.withAlpha(0xFF889098, a));
                        lockReserve = 10f;
                    }
                    labels.add(new TextLabel(lblStr, valStr, textMidGx,
                            ry + (SUB_H - 7f * textScale) / 2f, textW, textScale,
                            SaoDraw.withAlpha(txtCol, a), SaoDraw.withAlpha(valCol, a), false, lockReserve, 0f));
                }
            }
        }
    }

    /** Gently curved 3-band SAO modal window (Alert / Invite / Dissolve) with real or privacy-masked content. */
    private static void drawModalDialog(CurvedCanvas c, List<TextLabel> labels, TextRenderer tr,
                                        MenuSnapshot snap, boolean followViewerLang, float a) {
        float x = -DIALOG_W / 2f;
        float y = -DIALOG_H / 2f + (1f - a) * 6f;
        float midY = y + DIALOG_TOP_H;
        float botY = midY + DIALOG_MID_H;
        float botH = DIALOG_H - DIALOG_TOP_H - DIALOG_MID_H;

        c.rect(x - 1.1f, y - 1.1f, DIALOG_W + 2.2f, DIALOG_H + 2.2f, SaoDraw.withAlpha(GLASS_RIM, a));
        c.rect(x, y, DIALOG_W, DIALOG_TOP_H, SaoDraw.withAlpha(0xDCF4F6F8, a));
        c.rect(x, midY, DIALOG_W, DIALOG_MID_H, SaoDraw.withAlpha(0xA4B2B8BE, a));
        c.rect(x, midY, DIALOG_W, 0.9f, SaoDraw.withAlpha(0x44000000, a));
        c.rect(x, botY - 0.9f, DIALOG_W, 0.9f, SaoDraw.withAlpha(0x38000000, a));
        c.rect(x, botY, DIALOG_W, botH, SaoDraw.withAlpha(0xDCF4F6F8, a));

        if (snap.hideText()) {
            labels.add(new TextLabel("Message", "", 0f, y + 12f, DIALOG_W - 24f, 1.05f,
                    SaoDraw.withAlpha(0xFF343A40, a), 0, true, 0f, c.radialOffset));
            c.rect(-52f, midY + 20f, 104f, 3.8f, SaoDraw.withAlpha(0xAA464C52, a));
            c.rect(-34f, midY + 30f, 68f, 3.2f, SaoDraw.withAlpha(0x88464C52, a));
        } else {
            String title = MenuStatePayloads.resolveText(snap.dialogTitle(), followViewerLang);
            if (title.isEmpty()) title = "Message";
            labels.add(new TextLabel(title, "", 0f, y + 12f, DIALOG_W - 24f, 1.05f,
                    SaoDraw.withAlpha(0xFF343A40, a), 0, true, 0f, c.radialOffset));

            String body = MenuStatePayloads.resolveText(snap.dialogBody(), followViewerLang);
            if (!body.isEmpty() && tr != null) {
                float bodyScale = 0.84f;
                int maxWrapW = Math.max(40, (int) ((DIALOG_W - 26f) / bodyScale));
                List<OrderedText> wrapped = tr.wrapLines(Text.literal(body), maxWrapW);
                int count = Math.min(2, wrapped.size());
                if (count <= 1) {
                    labels.add(new TextLabel(body, "", 0f, midY + (DIALOG_MID_H - 7f * bodyScale) / 2f,
                            DIALOG_W - 24f, bodyScale, SaoDraw.withAlpha(0xFF2E343A, a), 0, true, 0f, c.radialOffset));
                } else {
                    int split = findBodySplit(body, tr, maxWrapW);
                    String line1 = body.substring(0, split).trim();
                    String line2 = body.substring(split).trim();
                    labels.add(new TextLabel(line1, "", 0f, midY + 14f, DIALOG_W - 24f, bodyScale,
                            SaoDraw.withAlpha(0xFF2E343A, a), 0, true, 0f, c.radialOffset));
                    labels.add(new TextLabel(line2, "", 0f, midY + 28f, DIALOG_W - 24f, bodyScale,
                            SaoDraw.withAlpha(0xFF2E343A, a), 0, true, 0f, c.radialOffset));
                }
            }
        }

        // Iconic SAO double-ring Blue O (left) and Crimson X (right)
        float by = botY + botH / 2f;
        float okX = -50f;
        float noX = 50f;

        c.ring(okX, by, 15.0f, 1.5f, SaoDraw.withAlpha(BLUE_BTN, a));
        c.circle(okX, by, 12.0f, SaoDraw.withAlpha(BLUE_BTN, a));
        c.ring(okX, by, 7.0f, 2.3f, SaoDraw.withAlpha(0xFFFFFFFF, a));

        c.ring(noX, by, 15.0f, 1.5f, SaoDraw.withAlpha(RED_BTN, a));
        c.circle(noX, by, 12.0f, SaoDraw.withAlpha(RED_BTN, a));
        float arm = 4.6f;
        float thick = 1.25f;
        c.quad(noX - arm, by - arm - thick, noX - arm - thick, by - arm,
                noX + arm, by + arm + thick, noX + arm + thick, by + arm, SaoDraw.withAlpha(0xFFFFFFFF, a));
        c.quad(noX + arm, by - arm - thick, noX - arm - thick, by + arm,
                noX - arm, by + arm + thick, noX + arm + thick, by - arm, SaoDraw.withAlpha(0xFFFFFFFF, a));
    }

    /** Small vector padlock indicator drawn directly on the curved hologram cylinder for read-only settings. */
    private static void drawMiniLock(CurvedCanvas c, float cx, float cy, int color) {
        c.rect(cx - 1.6f, cy - 3.0f, 3.2f, 0.8f, color);
        c.rect(cx - 1.6f, cy - 2.4f, 0.8f, 1.8f, color);
        c.rect(cx + 0.8f, cy - 2.4f, 0.8f, 1.8f, color);
        c.rect(cx - 2.4f, cy - 0.7f, 4.8f, 3.6f, color);
    }

    private static int findBodySplit(String body, TextRenderer tr, int maxPx) {
        int lastSpace = -1;
        for (int i = 1; i < body.length(); i++) {
            if (body.charAt(i) == ' ') lastSpace = i;
            if (tr.getWidth(body.substring(0, i)) > maxPx) {
                return lastSpace > 0 ? lastSpace : Math.max(1, i - 1);
            }
        }
        return body.length() / 2;
    }

    private static int submenuIconId(int cat, int row) {
        return switch (cat) {
            case 0 -> row == 0 ? MenuStatePayloads.ICON_STAT_LV : (row == 1 ? MenuStatePayloads.ICON_ITEMS : MenuStatePayloads.ICON_QUESTS);
            case 1 -> MenuStatePayloads.ICON_ITEMS;
            case 2 -> row == 0 ? MenuStatePayloads.ICON_PARTY : MenuStatePayloads.ICON_PLAYER;
            case 3 -> row == 0 ? MenuStatePayloads.ICON_STAT_LV : MenuStatePayloads.ICON_SETTINGS;
            default -> MenuStatePayloads.ICON_LOGOUT;
        };
    }

    /** All 14 SAO vector icons matching SaoMenuScreen drawn directly onto the curved 3D cylinder. */
    private static void drawIcon(CurvedCanvas c, int id, float cx, float cy, float s, int col) {
        switch (id) {
            case MenuStatePayloads.ICON_PLAYER -> {
                c.circle(cx, cy - 2.6f * s, 2.3f * s, col);
                c.quad(cx - 4.4f * s, cy + 4.4f * s, cx + 4.4f * s, cy + 4.4f * s,
                        cx + 3.2f * s, cy + 0.8f * s, cx - 3.2f * s, cy + 0.8f * s, col);
            }
            case MenuStatePayloads.ICON_ITEMS -> {
                c.rect(cx - 4.5f * s, cy - 2.2f * s, 9f * s, 6.4f * s, col);
                c.rect(cx - 2.2f * s, cy - 4.2f * s, 4.4f * s, 1.2f * s, col);
                c.rect(cx - 2.2f * s, cy - 4.2f * s, 1.1f * s, 2.2f * s, col);
                c.rect(cx + 1.1f * s, cy - 4.2f * s, 1.1f * s, 2.2f * s, col);
            }
            case MenuStatePayloads.ICON_PARTY -> {
                c.circle(cx - 2.2f * s, cy - 2.2f * s, 1.8f * s, col);
                c.quad(cx - 5.2f * s, cy + 4.0f * s, cx + 0.8f * s, cy + 4.0f * s,
                        cx - 0.1f * s, cy + 0.6f * s, cx - 4.3f * s, cy + 0.6f * s, col);
                c.circle(cx + 2.3f * s, cy - 1.6f * s, 1.55f * s, col);
                c.quad(cx - 0.2f * s, cy + 4.0f * s, cx + 5.0f * s, cy + 4.0f * s,
                        cx + 4.2f * s, cy + 1.1f * s, cx + 0.6f * s, cy + 1.1f * s, col);
            }
            case MenuStatePayloads.ICON_SETTINGS -> {
                c.ring(cx, cy, 4.0f * s, 1.5f * s, col);
                c.rect(cx - 0.9f * s, cy - 5.2f * s, 1.8f * s, 1.6f * s, col);
                c.rect(cx - 0.9f * s, cy + 3.6f * s, 1.8f * s, 1.6f * s, col);
                c.rect(cx - 5.2f * s, cy - 0.9f * s, 1.6f * s, 1.8f * s, col);
                c.rect(cx + 3.6f * s, cy - 0.9f * s, 1.6f * s, 1.8f * s, col);
            }
            case MenuStatePayloads.ICON_LOGOUT -> {
                c.ring(cx, cy + 0.5f * s, 4.2f * s, 1.4f * s, col);
                c.rect(cx - 0.85f * s, cy - 4.8f * s, 1.7f * s, 4.5f * s, col);
            }
            case MenuStatePayloads.ICON_STAT_LV -> {
                c.diamond(cx, cy, 4.0f * s, 5.2f * s, col);
            }
            case MenuStatePayloads.ICON_STAT_HP -> {
                c.rect(cx - 4.4f * s, cy - 1.5f * s, 8.8f * s, 3.0f * s, col);
                c.rect(cx - 1.5f * s, cy - 4.4f * s, 3.0f * s, 8.8f * s, col);
            }
            case MenuStatePayloads.ICON_STAT_DEF -> {
                c.rect(cx - 3.8f * s, cy - 4.2f * s, 7.6f * s, 4.5f * s, col);
                c.tri(cx - 3.8f * s, cy + 0.3f * s, cx + 3.8f * s, cy + 0.3f * s, cx, cy + 5.0f * s, col);
            }
            case MenuStatePayloads.ICON_STAT_ATK -> {
                c.quad(cx - 4.2f * s, cy - 4.4f * s, cx - 4.8f * s, cy - 3.2f * s,
                        cx + 3.6f * s, cy + 4.4f * s, cx + 4.6f * s, cy + 3.4f * s, col);
                c.quad(cx + 4.2f * s, cy - 4.4f * s, cx - 4.6f * s, cy + 3.4f * s,
                        cx - 3.6f * s, cy + 4.4f * s, cx + 4.8f * s, cy - 3.2f * s, col);
            }
            case MenuStatePayloads.ICON_QUESTS -> {
                c.rect(cx - 4.2f * s, cy - 3.5f * s, 8.4f * s, 1.5f * s, col);
                c.rect(cx - 4.2f * s, cy - 0.7f * s, 8.4f * s, 1.5f * s, col);
                c.rect(cx - 4.2f * s, cy + 2.1f * s, 5.8f * s, 1.5f * s, col);
            }
            case MenuStatePayloads.ICON_PLUS -> {
                c.rect(cx - 4.2f * s, cy - 1.1f * s, 8.4f * s, 2.2f * s, col);
                c.rect(cx - 1.1f * s, cy - 4.2f * s, 2.2f * s, 8.4f * s, col);
            }
            case MenuStatePayloads.ICON_INVITE -> {
                c.circle(cx, cy - 2.9f * s, 1.7f * s, col);
                c.circle(cx - 2.9f * s, cy + 2.2f * s, 1.7f * s, col);
                c.circle(cx + 2.9f * s, cy + 2.2f * s, 1.7f * s, col);
            }
            case MenuStatePayloads.ICON_CLOSE -> {
                c.quad(cx - 3.6f * s, cy - 4.6f * s, cx - 4.6f * s, cy - 3.6f * s,
                        cx + 3.6f * s, cy + 4.6f * s, cx + 4.6f * s, cy + 3.6f * s, col);
                c.quad(cx + 3.6f * s, cy - 4.6f * s, cx - 4.6f * s, cy + 3.6f * s,
                        cx - 3.6f * s, cy + 4.6f * s, cx + 4.6f * s, cy - 3.6f * s, col);
            }
            default -> { // ICON_SWORD (diagonal sword)
                c.quad(cx + 2.8f * s, cy - 4.2f * s, cx - 1.8f * s, cy + 0.4f * s,
                        cx - 0.4f * s, cy + 1.8f * s, cx + 4.2f * s, cy - 2.8f * s, col);
                c.tri(cx + 2.8f * s, cy - 4.2f * s, cx + 4.2f * s, cy - 2.8f * s,
                        cx + 4.6f * s, cy - 4.6f * s, col);
                c.quad(cx - 3.2f * s, cy - 0.6f * s, cx - 2.2f * s, cy - 1.6f * s,
                        cx + 1.6f * s, cy + 2.2f * s, cx + 0.6f * s, cy + 3.2f * s, col);
                c.quad(cx - 1.6f * s, cy + 1.0f * s, cx - 4.2f * s, cy + 3.6f * s,
                        cx - 3.2f * s, cy + 4.6f * s, cx - 0.6f * s, cy + 2.0f * s, col);
            }
        }
    }

    /**
     * Renders crisp 3D text curved character-by-character directly onto the hologram cylinder surface,
     * facing whichever side the camera is on so text never detaches or clips through the curved panel.
     */
    private static void drawCurvedText(TextRenderer tr, VertexConsumerProvider consumers,
                                       CurvedCanvas c, TextLabel lbl) {
        if ((lbl.text == null || lbl.text.isEmpty()) && (lbl.rightText == null || lbl.rightText.isEmpty())) return;

        boolean viewingFromFrontOutside = isViewingFromFrontOutside(c, lbl.gx, lbl.radialOffset);
        float dir = viewingFromFrontOutside ? -1f : 1f;

        if (lbl.centered) {
            float rawW = Math.max(1f, tr.getWidth(lbl.text));
            float effScale = lbl.scale;
            if (rawW * effScale > lbl.boxWidth) {
                effScale = Math.max(lbl.scale * 0.72f, lbl.boxWidth / rawW);
            }
            String shown = trimForWidth(tr, lbl.text, lbl.boxWidth / effScale);
            float shownGuiW = tr.getWidth(shown) * effScale;
            float startGx = lbl.gx - dir * (shownGuiW * 0.5f);
            drawCurvedRun(tr, consumers, c, shown, startGx, lbl.gy, effScale, lbl.color,
                    viewingFromFrontOutside, lbl.radialOffset);
            return;
        }

        float boxLeftGx = lbl.gx - dir * (lbl.boxWidth * 0.5f);
        float boxRightGx = lbl.gx + dir * (lbl.boxWidth * 0.5f);

        boolean hasRight = lbl.rightText != null && !lbl.rightText.isEmpty();
        float rightScale = lbl.scale * 0.92f;
        float rightGuiW = hasRight ? tr.getWidth(lbl.rightText) * rightScale : 0f;
        float availLeftGui = Math.max(12f, lbl.boxWidth - (hasRight ? (rightGuiW + 4f) : 0f) - lbl.lockReserveGui);

        if (lbl.text != null && !lbl.text.isEmpty()) {
            float rawW = Math.max(1f, tr.getWidth(lbl.text));
            float leftScale = lbl.scale;
            if (rawW * leftScale > availLeftGui) {
                leftScale = Math.max(lbl.scale * 0.76f, availLeftGui / rawW);
            }
            String shown = trimForWidth(tr, lbl.text, availLeftGui / leftScale);
            float yAdjustGui = (lbl.scale - leftScale) * 3.5f;
            drawCurvedRun(tr, consumers, c, shown, boxLeftGx, lbl.gy + yAdjustGui, leftScale, lbl.color,
                    viewingFromFrontOutside, lbl.radialOffset);
        }

        if (hasRight) {
            float rightStartGx = boxRightGx - dir * rightGuiW;
            float yAdjustGui = (lbl.scale - rightScale) * 3.5f;
            drawCurvedRun(tr, consumers, c, lbl.rightText, rightStartGx, lbl.gy + yAdjustGui, rightScale, lbl.rightColor,
                    viewingFromFrontOutside, lbl.radialOffset);
        }
    }

    /** Places each glyph individually tangent to the cylinder curve so long strings bend seamlessly with the panel. */
    private static void drawCurvedRun(TextRenderer tr, VertexConsumerProvider consumers, CurvedCanvas c,
                                      String text, float startGx, float gy, float scale, int color,
                                      boolean viewingFromFrontOutside, float radialOffset) {
        if (text == null || text.isEmpty()) return;
        float dir = viewingFromFrontOutside ? -1f : 1f;
        float s = PIXEL_SCALE * scale;
        float py = (float) c.baseY - gy * PIXEL_SCALE;
        float cursorGx = startGx;

        int len = text.length();
        for (int i = 0; i < len; ) {
            int cp = text.codePointAt(i);
            int charLen = Character.charCount(cp);
            String glyph = text.substring(i, i + charLen);
            i += charLen;

            float glyphFontW = tr.getWidth(glyph);
            float glyphGuiW = glyphFontW * scale;
            float charCenterGx = cursorGx + dir * (glyphGuiW * 0.5f);
            cursorGx += dir * glyphGuiW;

            if (cp == ' ' || glyphFontW <= 0f) continue;

            float theta = (charCenterGx * PIXEL_SCALE) / CURVE_RADIUS;
            float sin = (float) Math.sin(theta);
            float cos = (float) Math.cos(theta);

            float lat = (CURVE_RADIUS + radialOffset) * sin;
            float fwd = DIST_FROM_PLAYER - CURVE_RADIUS * (1f - cos) + radialOffset * cos;
            float px = (float) c.baseX + c.rx * lat + c.fx * fwd;
            float pz = (float) c.baseZ + c.rz * lat + c.fz * fwd;

            float tx = c.rx * cos - c.fx * sin;
            float tz = c.rz * cos - c.fz * sin;
            float nx = c.rx * sin + c.fx * cos;
            float nz = c.rz * sin + c.fz * cos;

            float bx, bz, normalX, normalZ;
            if (viewingFromFrontOutside) {
                bx = -tx;
                bz = -tz;
                normalX = nx;
                normalZ = nz;
            } else {
                bx = tx;
                bz = tz;
                normalX = -nx;
                normalZ = -nz;
            }

            float ox = px + normalX * 0.0024f;
            float oz = pz + normalZ * 0.0024f;

            Matrix4f mat = buildTextMatrix(c.viewMat, bx, bz, normalX, normalZ, ox, py, oz, s);
            tr.draw(Text.literal(glyph), -glyphFontW * 0.5f, 0f, color, false, mat, consumers,
                    TextRenderer.TextLayerType.NORMAL, 0, LightmapTextureManager.MAX_LIGHT_COORDINATE);
        }
    }

    private static Matrix4f buildTextMatrix(Matrix4f viewMat, float bx, float bz, float nx, float nz,
                                            float ox, float oy, float oz, float s) {
        Matrix4f localMat = new Matrix4f(
                bx * s, 0f, bz * s, 0f,
                0f, -s, 0f, 0f,
                nx * s, 0f, nz * s, 0f,
                ox, oy, oz, 1f
        );
        return new Matrix4f(viewMat).mul(localMat);
    }

    private static String trimForWidth(TextRenderer tr, String s, float maxFontPx) {
        if (s == null || s.isEmpty() || tr.getWidth(s) <= maxFontPx) return s == null ? "" : s;
        String ell = "\u2026";
        float ellW = tr.getWidth(ell);
        int end = s.length();
        while (end > 1 && tr.getWidth(s.substring(0, end)) + ellW > maxFontPx) {
            end--;
        }
        return s.substring(0, end) + ell;
    }

    private static float anim(long now, long startMs, float durationMs) {
        return MathHelper.clamp((now - startMs) / durationMs, 0f, 1f);
    }

    private static float ease(float t) {
        float u = 1f - MathHelper.clamp(t, 0f, 1f);
        return 1f - u * u * u;
    }

    /**
     * Maps 2D SAO GUI coordinates (gx, gy) onto a gently curved vertical cylinder wrapping around the player,
     * automatically subdividing wide panels into smooth curved horizontal strips.
     */
    private static final class CurvedCanvas {
        private final VertexConsumer vc;
        final Matrix4f viewMat;
        final double baseX, baseY, baseZ;
        final float fx, fz, rx, rz;
        float radialOffset = 0f;

        CurvedCanvas(VertexConsumer vc, Matrix4f viewMat, double baseX, double baseY, double baseZ,
                     float fx, float fz, float rx, float rz) {
            this.vc = vc;
            this.viewMat = viewMat;
            this.baseX = baseX;
            this.baseY = baseY;
            this.baseZ = baseZ;
            this.fx = fx;
            this.fz = fz;
            this.rx = rx;
            this.rz = rz;
        }

        private void emitVertex(float gx, float gy, int argb) {
            float u = gx * PIXEL_SCALE;
            float v = -gy * PIXEL_SCALE;
            float theta = u / CURVE_RADIUS;
            float sin = (float) Math.sin(theta);
            float cos = (float) Math.cos(theta);
            float lat = (CURVE_RADIUS + radialOffset) * sin;
            float fwd = DIST_FROM_PLAYER - CURVE_RADIUS * (1f - cos) + radialOffset * cos;

            float wx = (float) baseX + rx * lat + fx * fwd;
            float wy = (float) baseY + v;
            float wz = (float) baseZ + rz * lat + fz * fwd;
            vc.vertex(viewMat, wx, wy, wz).color(argb).next();
        }

        void rect(float x, float y, float w, float h, int color) {
            if (((color >>> 24) & 0xFF) == 0 || w <= 0f || h <= 0f) return;
            rectGradV(x, y, w, h, color, color);
        }

        void rectGradV(float x, float y, float w, float h, int topColor, int botColor) {
            if ((((topColor | botColor) >>> 24) & 0xFF) == 0 || w <= 0f || h <= 0f) return;
            int segs = Math.max(1, (int) Math.ceil(w / MAX_QUAD_SEG_PX));
            for (int i = 0; i < segs; i++) {
                float x0 = x + w * (i / (float) segs);
                float x1 = x + w * ((i + 1) / (float) segs);
                emitVertex(x0, y, topColor);
                emitVertex(x0, y + h, botColor);
                emitVertex(x1, y + h, botColor);
                emitVertex(x1, y, topColor);
            }
        }

        void quad(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, int color) {
            if (((color >>> 24) & 0xFF) == 0) return;
            emitVertex(x1, y1, color);
            emitVertex(x2, y2, color);
            emitVertex(x3, y3, color);
            emitVertex(x4, y4, color);
        }

        void tri(float x1, float y1, float x2, float y2, float x3, float y3, int color) {
            quad(x1, y1, x2, y2, x3, y3, x3, y3, color);
        }

        void diamond(float cx, float cy, float w, float h, int color) {
            quad(cx, cy - h, cx - w, cy, cx, cy + h, cx + w, cy, color);
        }

        void thinLine(float x1, float y1, float x2, float y2, float halfW, int color) {
            float dx = x2 - x1, dy = y2 - y1;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len < 0.2f) return;
            float px = -dy / len * halfW;
            float py = dx / len * halfW;
            quad(x1 + px, y1 + py, x1 - px, y1 - py, x2 - px, y2 - py, x2 + px, y2 + py, color);
        }

        void circle(float cx, float cy, float r, int color) {
            if (((color >>> 24) & 0xFF) == 0 || r <= 0f) return;
            int seg = Math.max(14, (int) (r * 2.2f));
            if ((seg & 1) == 1) seg++;
            for (int i = 0; i < seg; i += 2) {
                double a0 = Math.PI * 2 * i / seg;
                double a1 = Math.PI * 2 * (i + 1) / seg;
                double a2 = Math.PI * 2 * (i + 2) / seg;
                quad(cx, cy,
                        cx + (float) Math.cos(a0) * r, cy + (float) Math.sin(a0) * r,
                        cx + (float) Math.cos(a1) * r, cy + (float) Math.sin(a1) * r,
                        cx + (float) Math.cos(a2) * r, cy + (float) Math.sin(a2) * r, color);
            }
        }

        void ring(float cx, float cy, float r, float thickness, int color) {
            if (((color >>> 24) & 0xFF) == 0 || r <= 0f || thickness <= 0f) return;
            int seg = Math.max(18, (int) (r * 2.5f));
            float ri = Math.max(0f, r - thickness);
            for (int i = 0; i < seg; i++) {
                double a0 = Math.PI * 2 * i / seg;
                double a1 = Math.PI * 2 * (i + 1) / seg;
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                quad(cx + c0 * r, cy + s0 * r,
                        cx + c0 * ri, cy + s0 * ri,
                        cx + c1 * ri, cy + s1 * ri,
                        cx + c1 * r, cy + s1 * r, color);
            }
        }
    }
}
