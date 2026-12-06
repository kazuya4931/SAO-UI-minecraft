package com.saoui.menu;

import com.saoui.config.SaoConfig;
import com.saoui.menu.MenuStatePayloads.MenuSnapshot;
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
 * gently curved along a subtle cylinder arc wrapping around the player (matching the SAO anime).
 * Visible to all other players in multiplayer and to yourself in third-person perspective.
 */
public final class SaoMenuHologramRenderer {
    private SaoMenuHologramRenderer() {}

    // Subtle cylindrical curvature wrapping gently around the player without excessive bend
    private static final float DIST_FROM_PLAYER = 0.74f; // blocks in front of player chest
    private static final float CURVE_RADIUS = 1.60f;     // gentle arc radius (~16 deg on main panels)
    private static final float PIXEL_SCALE = 0.0037f;    // world blocks per SAO GUI pixel
    private static final float MAX_QUAD_SEG_PX = 12f;    // horizontal subdivision width for smooth curve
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
    private static final float SUB2_W = 96f;
    private static final float SUB3_W = 108f;
    private static final float DIALOG_W = 216f;
    private static final float DIALOG_H = 140f;
    private static final float DIALOG_TOP_H = 34f;
    private static final float DIALOG_MID_H = 52f;
    private static final int RING_NODES = 10;

    // Translucent frosted SAO holographic palette (slightly more airy in 3D space so player shows softly behind)
    private static final int GOLD_TOP = 0xE6F7BC2C;
    private static final int GOLD_BOT = 0xE6E2940C;
    private static final int GOLD_SOLID = 0xEBECA618;
    private static final int PANEL_WHITE = 0xC6F5F7FA;
    private static final int PANEL_FOOTER = 0xBED8DDE2;
    private static final int SUB_BG = 0xC0EEF1F5;
    private static final int GLASS_RIM = 0x7ADCF4FF;
    private static final int DIVIDER = 0x8CA0A6AC;
    private static final int ICON_DARK = 0xD8444A50;
    private static final int TEXT_LINE_DARK = 0xAA3A4046;
    private static final int TEXT_LINE_LIGHT = 0xDDFFFFFF;
    private static final int SILHOUETTE = 0xC4363C44;
    private static final int BLUE_BTN = 0xEB4B8FD6;
    private static final int RED_BTN = 0xEBD6456B;

    // Unlit, double-sided, depth-tested (no depth write) translucent quad layer in strict painter's order
    private static final RenderLayer HOLOGRAM_LAYER = RenderLayer.of(
            "saoui_world_menu_hologram",
            VertexFormats.POSITION_COLOR,
            VertexFormat.DrawMode.QUADS,
            1536,
            false,
            false,
            RenderLayer.MultiPhaseParameters.builder()
                    .program(RenderPhase.POSITION_COLOR_PROGRAM)
                    .transparency(RenderPhase.TRANSLUCENT_TRANSPARENCY)
                    .depthTest(RenderPhase.LEQUAL_DEPTH_TEST)
                    .cull(RenderPhase.DISABLE_CULLING)
                    .writeMaskState(RenderPhase.COLOR_MASK)
                    .build(false)
    );

    private record RenderTarget(PlayerEntity player, VisualState state, double sqDist) {}

    private record TextLabel(String text, float gx, float gy, float scale, int color, float radialOffset) {}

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
        float tickDelta = ctx.tickCounter().getTickDelta(false);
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

        for (RenderTarget target : targets) {
            renderForPlayer(target.player, target.state, target.sqDist, cam, tickDelta, now, mc.textRenderer, immediate);
        }
    }

    private static void renderForPlayer(PlayerEntity player, VisualState vs, double sqDist, Vec3d cam,
                                        float tickDelta, long now, TextRenderer textRenderer,
                                        VertexConsumerProvider.Immediate immediate) {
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
        CurvedCanvas canvas = new CurvedCanvas(vc, anchorX - cam.x, anchorY - cam.y, anchorZ - cam.z, fx, fz, rx, rz);
        List<TextLabel> labels = new ArrayList<>();

        int activeCat = snap.activeCat();
        int subDepth = snap.subDepth();
        int dialogKind = snap.dialogKind();

        // 1. Left Player Card (when Player category 0 is expanded)
        if (activeCat == 0) {
            float aCard = ease(anim(now, vs.catChangeMs, 210f)) * masterAlpha;
            if (aCard > 0.02f) {
                drawPlayerCard(canvas, labels, player, snap.selectedNode(), aCard);
            }
        }

        // 2. Central vertical column of 5 circular SAO category buttons (unless standalone invite dialog)
        if (dialogKind == 0 || activeCat >= 0 || snap.l2Rows() > 0) {
            drawCategoryColumn(canvas, activeCat, vs.openMs, now, masterAlpha);
        }

        // 3. Level 2 Submenu (to player's right = viewer's left when facing player, matching the anime!)
        if (activeCat >= 0 && subDepth >= 1 && snap.l2Rows() > 0) {
            float aSub = ease(anim(now, vs.catChangeMs, 200f)) * masterAlpha;
            if (aSub > 0.02f) {
                drawSubmenuL2(canvas, activeCat, snap.l2Rows(), subDepth >= 2, aSub);
            }
        }

        // 4. Level 3 Cascading Panel (Status / Party / SAO Config category)
        if (activeCat >= 0 && subDepth >= 2 && snap.l3Rows() > 0) {
            float aSub2 = ease(anim(now, vs.sub2ChangeMs, 200f)) * masterAlpha;
            if (aSub2 > 0.02f) {
                drawSubmenuL3(canvas, activeCat, snap.l3Rows(), snap.selectedNode(), subDepth >= 3, aSub2);
            }
        }

        // 5. Level 4 Cascading Panel (Invite list / Members list / Config items)
        if (activeCat >= 0 && subDepth >= 3 && snap.l4Rows() > 0) {
            float aSub3 = ease(anim(now, vs.sub3ChangeMs, 200f)) * masterAlpha;
            if (aSub3 > 0.02f) {
                drawSubmenuL4(canvas, activeCat, snap.l4Rows(), aSub3);
            }
        }

        // 6. Floating 3-band SAO Modal Dialog (Alert / Invite / Dissolve)
        if (dialogKind > 0) {
            float aDlg = ease(anim(now, vs.dialogChangeMs, 180f)) * masterAlpha;
            if (aDlg > 0.02f) {
                canvas.radialOffset = (activeCat >= 0 || snap.l2Rows() > 0) ? -0.03f : 0f;
                drawModalDialog(canvas, labels, aDlg);
                canvas.radialOffset = 0f;
            }
        }

        // Flush all curved hologram geometry first so text draws crisply on top
        immediate.draw(HOLOGRAM_LAYER);

        // Render crisp 3D labels tangent to the cylinder on whichever side faces the camera
        if (!labels.isEmpty() && textRenderer != null) {
            for (TextLabel lbl : labels) {
                drawCurvedText(textRenderer, immediate, canvas, lbl);
            }
            immediate.draw();
        }
    }

    private static float colY(int i) {
        return -2f * SPACING + i * SPACING;
    }

    private static float subStartY(int catIdx, int rows) {
        float totalH = rows * SUB_H;
        return MathHelper.clamp(colY(catIdx) - totalH / 2f, -102f, 102f - totalH);
    }

    private static void drawCategoryColumn(CurvedCanvas c, int activeCat, long openMs, long now, float masterAlpha) {
        int[] icons = {0, 1, 2, 3, 4}; // PLAYER, ITEMS, PARTY, SETTINGS, LOGOUT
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
                                       int selectedNode, float a) {
        float x = -(R + 14f + CARD_W) + (1f - a) * 16f;
        float y = -CARD_H / 2f;
        float headH = 20f;
        float footH = 72f;
        float footY = y + CARD_H - footH;

        // Holographic glass rim + frosted translucent body
        c.rect(x - 1.1f, y - 1.1f, CARD_W + 2.2f, CARD_H + 2.2f, SaoDraw.withAlpha(GLASS_RIM, a));
        c.rect(x, y, CARD_W, CARD_H, SaoDraw.withAlpha(PANEL_WHITE, a));
        c.rect(x, y, CARD_W, 1.4f, SaoDraw.withAlpha(0xCCFFFFFF, a));

        // Header divider
        c.rect(x + 10f, y + headH, CARD_W - 20f, 1f, SaoDraw.withAlpha(DIVIDER, a));

        // Bottom notched grey detail panel
        c.rect(x, footY, CARD_W, footH, SaoDraw.withAlpha(PANEL_FOOTER, a));
        c.tri(x + 11f, footY, x + 15.5f, footY - 4.5f, x + 20f, footY, SaoDraw.withAlpha(PANEL_FOOTER, a));

        // Right-pointing white triangle arrow connecting to Category 0 circle
        float ptrY = MathHelper.clamp(colY(0), y + headH + 10f, footY - 10f);
        c.tri(x + CARD_W, ptrY - 5.5f, x + CARD_W, ptrY + 5.5f, x + CARD_W + 7.5f, ptrY, SaoDraw.withAlpha(PANEL_WHITE, a));

        if (a < 0.25f) return;

        // Player name centered in card header
        String name = player.getName().getString();
        if (name.length() > 14) name = name.substring(0, 13) + "\u2026";
        labels.add(new TextLabel(name, x + CARD_W / 2f, y + 6f, 0.90f, SaoDraw.withAlpha(0xFF2E343A, a), 0f));

        // Center of orbital ring
        float centerX = x + CARD_W / 2f;
        float centerY = y + headH + (CARD_H - headH - footH) / 2f;
        float bloom = 0.45f + 0.55f * a;
        int activeNode = MathHelper.clamp(selectedNode, 0, RING_NODES - 1);

        // Anime radial spoke lines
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

        // Iconic SAO dark character silhouette centered inside the orbital ring (matching the anime frame!)
        drawCharacterSilhouette(c, centerX, centerY + 2f, a);

        // 10-node SAO orbital ring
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

        // Bottom detail section: icon badge + header bar + live HP bar + stat indicator lines
        float bx = x + 15f;
        float by = footY + 12f;
        c.circle(bx, by, 6.0f, SaoDraw.withAlpha(ICON_DARK, a));
        drawIcon(c, 5 + (activeNode % 4), bx, by, 0.50f, SaoDraw.withAlpha(0xFFF6F8FA, a));
        c.rect(x + 26f, footY + 10f, 44f, 3.6f, SaoDraw.withAlpha(TEXT_LINE_DARK, a));

        float lx = x + 11f;
        float barW = CARD_W - 22f;
        float hpFrac = MathHelper.clamp(player.getHealth() / Math.max(1f, player.getMaxHealth()), 0f, 1f);
        c.rect(lx, footY + 24f, barW, 4.2f, SaoDraw.withAlpha(0x88545C64, a));
        if (barW * hpFrac > 0.5f) {
            c.rect(lx, footY + 24f, barW * hpFrac, 4.2f, SaoDraw.withAlpha(SaoDraw.hpColor(hpFrac), a));
        }
        c.rect(lx, footY + 35f, barW * 0.72f, 2.8f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.75f));
        c.rect(lx, footY + 44f, barW * 0.58f, 2.8f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.65f));
        c.rect(lx, footY + 53f, barW * 0.66f, 2.8f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.55f));
    }

    /** Crisp stylized humanoid silhouette inside the Player Card (matching Kirito's holographic card in the anime). */
    private static void drawCharacterSilhouette(CurvedCanvas c, float cx, float cy, float a) {
        int col = SaoDraw.withAlpha(SILHOUETTE, a);
        int hi = SaoDraw.withAlpha(0x55A8DCFF, a);
        // Subtle cyan glow halo behind silhouette
        c.circle(cx, cy - 2f, 14f, SaoDraw.withAlpha(0x28A8DCFF, a));
        // Head
        c.circle(cx, cy - 17.5f, 5.2f, col);
        // Neck & shoulders / torso
        c.rect(cx - 2.0f, cy - 13.0f, 4.0f, 3.0f, col);
        c.quad(cx - 8.5f, cy - 10.5f, cx - 6.8f, cy + 4.5f, cx + 6.8f, cy + 4.5f, cx + 8.5f, cy - 10.5f, col);
        // Arms
        c.quad(cx - 11.2f, cy - 9.5f, cx - 12.2f, cy + 5.0f, cx - 9.2f, cy + 5.0f, cx - 8.2f, cy - 9.5f, col);
        c.quad(cx + 8.2f, cy - 9.5f, cx + 9.2f, cy + 5.0f, cx + 12.2f, cy + 5.0f, cx + 11.2f, cy - 9.5f, col);
        // Legs
        c.quad(cx - 6.2f, cy + 4.5f, cx - 7.0f, cy + 23.0f, cx - 1.5f, cy + 23.0f, cx - 0.8f, cy + 4.5f, col);
        c.quad(cx + 0.8f, cy + 4.5f, cx + 1.5f, cy + 23.0f, cx + 7.0f, cy + 23.0f, cx + 6.2f, cy + 4.5f, col);
        // Tiny chest highlight diamond
        c.diamond(cx, cy - 5.5f, 2.2f, 2.8f, hi);
    }

    private static void drawSubmenuL2(CurvedCanvas c, int activeCat, int rows, boolean topRowExpanded, float a) {
        float sx = (R + 12f) - (1f - a) * 12f;
        float sy = subStartY(activeCat, rows);
        float totalH = rows * SUB_H;

        c.rect(sx - 0.9f, sy - 0.9f, SUB_W + 1.8f, totalH + 1.8f, SaoDraw.withAlpha(GLASS_RIM, a));

        float ptrY = MathHelper.clamp(colY(activeCat), sy + 6f, sy + totalH - 6f);
        boolean ptrGold = topRowExpanded && ptrY <= sy + SUB_H;
        c.tri(sx - 6f, ptrY, sx, ptrY - 5f, sx, ptrY + 5f, SaoDraw.withAlpha(ptrGold ? GOLD_SOLID : PANEL_WHITE, a));

        for (int j = 0; j < rows; j++) {
            float ry = sy + j * SUB_H;
            boolean hl = (j == 0 && topRowExpanded);
            boolean danger = (activeCat == 4);

            if (hl) {
                int top = danger ? 0xE6E85A50 : GOLD_TOP;
                int bot = danger ? 0xE6C8322A : GOLD_BOT;
                c.rectGradV(sx, ry, SUB_W, SUB_H, SaoDraw.withAlpha(top, a), SaoDraw.withAlpha(bot, a));
            } else {
                c.rect(sx, ry, SUB_W, SUB_H, SaoDraw.withAlpha(SUB_BG, a));
            }
            if (j > 0) {
                c.rect(sx, ry, SUB_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 13f;
            float by = ry + SUB_H / 2f;
            c.circle(bx, by, 6.2f, SaoDraw.withAlpha(hl ? 0xFFFFFFFF : ICON_DARK, a));
            int iconId = submenuIconId(activeCat, j);
            drawIcon(c, iconId, bx, by, 0.54f, SaoDraw.withAlpha(hl ? GOLD_BOT : 0xFFF2F4F8, a));

            float lineW = (j % 2 == 0) ? 44f : 36f;
            c.rect(sx + 25f, by - 1.8f, lineW, 3.6f, SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : TEXT_LINE_DARK, a));
        }
    }

    private static void drawSubmenuL3(CurvedCanvas c, int activeCat, int rows, int selectedNode,
                                      boolean childExpanded, float a) {
        float panelW = (activeCat == 0) ? STATUS_W : SUB2_W;
        float sx = (R + 12f + SUB_W + 10f) - (1f - a) * 12f;
        float parentY = subStartY(activeCat, Math.max(1, activeCat == 0 ? 3 : 2)) + SUB_H / 2f;
        float totalH = rows * SUB_H;
        float sy = MathHelper.clamp(parentY - totalH / 2f, -104f, 104f - totalH);

        // Iconic SAO vertical silver spine bar along left edge
        c.rect(sx - 2.6f, sy - 4f, 2.0f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        float ptrY = MathHelper.clamp(parentY, sy + 6f, sy + totalH - 6f);
        c.tri(sx - 9f, ptrY, sx - 2.6f, ptrY - 5f, sx - 2.6f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        c.circle(sx - 4.8f, ptrY, 1.0f, SaoDraw.withAlpha(ICON_DARK, a));

        c.rect(sx - 0.9f, sy - 0.9f, panelW + 1.8f, totalH + 1.8f, SaoDraw.withAlpha(GLASS_RIM, a));

        int hlRow = -1;
        if (activeCat == 0 && selectedNode < 4) {
            hlRow = selectedNode;
        } else if (childExpanded) {
            hlRow = Math.min(1, rows - 1);
        }

        for (int r = 0; r < rows; r++) {
            float ry = sy + r * SUB_H;
            boolean hl = (r == hlRow);
            if (hl) {
                c.rectGradV(sx, ry, panelW, SUB_H, SaoDraw.withAlpha(GOLD_TOP, a), SaoDraw.withAlpha(GOLD_BOT, a));
            } else {
                c.rect(sx, ry, panelW, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            }
            if (r > 0) {
                c.rect(sx, ry, panelW, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }

            float bx = sx + 12.5f;
            float by = ry + SUB_H / 2f;
            c.circle(bx, by, 6.0f, SaoDraw.withAlpha(hl ? 0xFFFFFFFF : ICON_DARK, a));
            drawIcon(c, activeCat == 0 ? (5 + (r % 4)) : (r % 5), bx, by, 0.52f,
                    SaoDraw.withAlpha(hl ? GOLD_BOT : 0xFFF2F4F8, a));

            float labelW = (panelW - 46f) * (0.65f + (r % 3) * 0.14f);
            c.rect(sx + 24f, by - 1.7f, labelW, 3.4f, SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : TEXT_LINE_DARK, a));
            // Right value pill/bar
            c.rect(sx + panelW - 18f, by - 1.5f, 12f, 3.0f,
                    SaoDraw.withAlpha(hl ? TEXT_LINE_LIGHT : 0x88687078, a));
        }
    }

    private static void drawSubmenuL4(CurvedCanvas c, int activeCat, int rows, float a) {
        float prevW = (activeCat == 0) ? STATUS_W : SUB2_W;
        float sx = (R + 12f + SUB_W + 10f + prevW + 10f) - (1f - a) * 12f;
        float totalH = rows * SUB_H;
        float sy = MathHelper.clamp(-totalH / 2f, -104f, 104f - totalH);

        c.rect(sx - 2.6f, sy - 4f, 2.0f, totalH + 8f, SaoDraw.withAlpha(0xCCDEDEDE, a));
        float ptrY = MathHelper.clamp(0f, sy + 6f, sy + totalH - 6f);
        c.tri(sx - 9f, ptrY, sx - 2.6f, ptrY - 5f, sx - 2.6f, ptrY + 5f, SaoDraw.withAlpha(PANEL_WHITE, a));
        c.rect(sx - 0.9f, sy - 0.9f, SUB3_W + 1.8f, totalH + 1.8f, SaoDraw.withAlpha(GLASS_RIM, a));

        for (int r = 0; r < rows; r++) {
            float ry = sy + r * SUB_H;
            c.rect(sx, ry, SUB3_W, SUB_H, SaoDraw.withAlpha(PANEL_WHITE, a));
            if (r > 0) {
                c.rect(sx, ry, SUB3_W, 1f, SaoDraw.withAlpha(DIVIDER, a));
            }
            float bx = sx + 12f;
            float by = ry + SUB_H / 2f;
            c.circle(bx, by, 5.6f, SaoDraw.withAlpha(ICON_DARK, a));
            drawIcon(c, activeCat == 2 ? 0 : 3, bx, by, 0.48f, SaoDraw.withAlpha(0xFFF2F4F8, a));
            float lw = 38f + (r % 3) * 10f;
            c.rect(sx + 23f, by - 1.6f, lw, 3.2f, SaoDraw.withAlpha(TEXT_LINE_DARK, a * 0.9f));
        }
    }

    /** Gently curved 3-band SAO modal window (Alert / Invite / Dissolve) with iconic Blue O and Crimson X buttons. */
    private static void drawModalDialog(CurvedCanvas c, List<TextLabel> labels, float a) {
        float x = -DIALOG_W / 2f;
        float y = -DIALOG_H / 2f + (1f - a) * 6f;
        float midY = y + DIALOG_TOP_H;
        float botY = midY + DIALOG_MID_H;
        float botH = DIALOG_H - DIALOG_TOP_H - DIALOG_MID_H;

        c.rect(x - 1.1f, y - 1.1f, DIALOG_W + 2.2f, DIALOG_H + 2.2f, SaoDraw.withAlpha(GLASS_RIM, a));
        c.rect(x, y, DIALOG_W, DIALOG_TOP_H, SaoDraw.withAlpha(0xD8F4F6F8, a));
        c.rect(x, midY, DIALOG_W, DIALOG_MID_H, SaoDraw.withAlpha(0x9CB2B8BE, a));
        c.rect(x, midY, DIALOG_W, 0.9f, SaoDraw.withAlpha(0x44000000, a));
        c.rect(x, botY - 0.9f, DIALOG_W, 0.9f, SaoDraw.withAlpha(0x38000000, a));
        c.rect(x, botY, DIALOG_W, botH, SaoDraw.withAlpha(0xD8F4F6F8, a));

        labels.add(new TextLabel("Message", 0f, y + 12f, 1.10f, SaoDraw.withAlpha(0xFF3E444A, a), c.radialOffset));

        // Subtle body line bars in middle smoked band
        c.rect(-52f, midY + 20f, 104f, 3.8f, SaoDraw.withAlpha(0xAA464C52, a));
        c.rect(-34f, midY + 30f, 68f, 3.2f, SaoDraw.withAlpha(0x88464C52, a));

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

    private static int submenuIconId(int cat, int row) {
        return switch (cat) {
            case 0 -> row == 0 ? 5 : (row == 1 ? 1 : 0);
            case 1 -> 1;
            case 2 -> row == 0 ? 2 : (row == 1 ? 6 : 0);
            case 3 -> row == 0 ? 5 : 3;
            default -> 4;
        };
    }

    /** Vector icons matching SaoMenuScreen drawn directly onto the curved 3D cylinder. */
    private static void drawIcon(CurvedCanvas c, int id, float cx, float cy, float s, int col) {
        switch (id) {
            case 0 -> { // PLAYER
                c.circle(cx, cy - 2.6f * s, 2.3f * s, col);
                c.quad(cx - 4.4f * s, cy + 4.4f * s, cx + 4.4f * s, cy + 4.4f * s,
                        cx + 3.2f * s, cy + 0.8f * s, cx - 3.2f * s, cy + 0.8f * s, col);
            }
            case 1 -> { // ITEMS
                c.rect(cx - 4.5f * s, cy - 2.2f * s, 9f * s, 6.4f * s, col);
                c.rect(cx - 2.2f * s, cy - 4.2f * s, 4.4f * s, 1.2f * s, col);
                c.rect(cx - 2.2f * s, cy - 4.2f * s, 1.1f * s, 2.2f * s, col);
                c.rect(cx + 1.1f * s, cy - 4.2f * s, 1.1f * s, 2.2f * s, col);
            }
            case 2 -> { // PARTY
                c.circle(cx - 2.2f * s, cy - 2.2f * s, 1.8f * s, col);
                c.quad(cx - 5.2f * s, cy + 4.0f * s, cx + 0.8f * s, cy + 4.0f * s,
                        cx - 0.1f * s, cy + 0.6f * s, cx - 4.3f * s, cy + 0.6f * s, col);
                c.circle(cx + 2.3f * s, cy - 1.6f * s, 1.55f * s, col);
                c.quad(cx - 0.2f * s, cy + 4.0f * s, cx + 5.0f * s, cy + 4.0f * s,
                        cx + 4.2f * s, cy + 1.1f * s, cx + 0.6f * s, cy + 1.1f * s, col);
            }
            case 3 -> { // SETTINGS
                c.ring(cx, cy, 4.0f * s, 1.5f * s, col);
                c.rect(cx - 0.9f * s, cy - 5.2f * s, 1.8f * s, 1.6f * s, col);
                c.rect(cx - 0.9f * s, cy + 3.6f * s, 1.8f * s, 1.6f * s, col);
                c.rect(cx - 5.2f * s, cy - 0.9f * s, 1.6f * s, 1.8f * s, col);
                c.rect(cx + 3.6f * s, cy - 0.9f * s, 1.6f * s, 1.8f * s, col);
            }
            case 4 -> { // LOGOUT
                c.ring(cx, cy + 0.5f * s, 4.2f * s, 1.4f * s, col);
                c.rect(cx - 0.85f * s, cy - 4.8f * s, 1.7f * s, 4.5f * s, col);
            }
            case 5 -> { // STAT_LV diamond
                c.diamond(cx, cy, 4.0f * s, 5.2f * s, col);
            }
            case 6 -> { // STAT_HP cross
                c.rect(cx - 4.4f * s, cy - 1.5f * s, 8.8f * s, 3.0f * s, col);
                c.rect(cx - 1.5f * s, cy - 4.4f * s, 3.0f * s, 8.8f * s, col);
            }
            case 7 -> { // STAT_DEF shield
                c.rect(cx - 3.8f * s, cy - 4.2f * s, 7.6f * s, 4.5f * s, col);
                c.tri(cx - 3.8f * s, cy + 0.3f * s, cx + 3.8f * s, cy + 0.3f * s, cx, cy + 5.0f * s, col);
            }
            default -> { // STAT_ATK crossed swords
                c.quad(cx - 4.2f * s, cy - 4.4f * s, cx - 4.8f * s, cy - 3.2f * s,
                        cx + 3.6f * s, cy + 4.4f * s, cx + 4.6f * s, cy + 3.4f * s, col);
                c.quad(cx + 4.2f * s, cy - 4.4f * s, cx - 4.6f * s, cy + 3.4f * s,
                        cx - 3.6f * s, cy + 4.4f * s, cx + 4.8f * s, cy - 3.2f * s, col);
            }
        }
    }

    /** Renders a centered 3D text label tangent to the curved cylinder facing whichever side the camera is on. */
    private static void drawCurvedText(TextRenderer tr, VertexConsumerProvider consumers,
                                       CurvedCanvas c, TextLabel lbl) {
        float u = lbl.gx * PIXEL_SCALE;
        float v = -lbl.gy * PIXEL_SCALE;
        float theta = u / CURVE_RADIUS;
        float sin = (float) Math.sin(theta);
        float cos = (float) Math.cos(theta);

        float lat = (CURVE_RADIUS + lbl.radialOffset) * sin;
        float fwd = DIST_FROM_PLAYER - CURVE_RADIUS * (1f - cos) + lbl.radialOffset * cos;
        float px = (float) c.baseX + c.rx * lat + c.fx * fwd;
        float py = (float) c.baseY + v;
        float pz = (float) c.baseZ + c.rz * lat + c.fz * fwd;

        // Tangent pointing to player's right (T) and outward normal pointing away from player (N_out)
        float tx = c.rx * cos - c.fx * sin;
        float tz = c.rz * cos - c.fz * sin;
        float nx = c.rx * sin + c.fx * cos;
        float nz = c.rz * sin + c.fz * cos;

        // Since (px, py, pz) is relative to camera, vector from point to camera is (-px, -py, -pz)
        float dotCamOut = (-px) * nx + (-pz) * nz;
        boolean viewingFromFrontOutside = dotCamOut > 0f;

        float bx, bz, normalX, normalZ;
        if (viewingFromFrontOutside) {
            // Viewer is facing the player from outside (like the anime camera): text reads left-to-right for them
            bx = -tx;
            bz = -tz;
            normalX = nx;
            normalZ = nz;
        } else {
            // Viewer is behind the player's shoulder: text reads left-to-right for the player
            bx = tx;
            bz = tz;
            normalX = -nx;
            normalZ = -nz;
        }

        // Offset slightly toward the viewer so text never z-fights with the translucent frosted panel
        float ox = px + normalX * 0.0022f;
        float oy = py;
        float oz = pz + normalZ * 0.0022f;

        float s = PIXEL_SCALE * lbl.scale;
        // Matrix4f columns: X = bx*s, Y = -Up*s (GUI Y-down), Z = normal*s, W = translation
        Matrix4f mat = new Matrix4f(
                bx * s, 0f, bz * s, 0f,
                0f, -s, 0f, 0f,
                normalX * s, 0f, normalZ * s, 0f,
                ox, oy, oz, 1f
        );

        float textW = tr.getWidth(lbl.text);
        tr.draw(Text.literal(lbl.text), -textW / 2f, 0f, lbl.color, false, mat, consumers,
                TextRenderer.TextLayerType.NORMAL, 0, LightmapTextureManager.MAX_LIGHT_COORDINATE);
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
        final double baseX, baseY, baseZ;
        final float fx, fz, rx, rz;
        float radialOffset = 0f;

        CurvedCanvas(VertexConsumer vc, double baseX, double baseY, double baseZ,
                     float fx, float fz, float rx, float rz) {
            this.vc = vc;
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
            vc.vertex(wx, wy, wz).color(argb);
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
