package com.saoui.hud;

import com.saoui.config.SaoConfig;
import com.saoui.level.MobScaling;
import com.saoui.level.SaoCursorClient;
import com.saoui.level.SaoCursorLogic;
import com.saoui.level.SaoEntities;
import com.saoui.level.SaoLevelClient;
import com.saoui.party.SaoPartyClient;
import com.saoui.render.ArcBar;
import com.saoui.render.Projection;
import com.saoui.render.SaoCrystal;
import com.saoui.render.SaoDraw;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.mob.Angerable;
import net.minecraft.entity.mob.BlazeEntity;
import net.minecraft.entity.mob.BreezeEntity;
import net.minecraft.entity.mob.CreakingEntity;
import net.minecraft.entity.mob.ElderGuardianEntity;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.entity.mob.GhastEntity;
import net.minecraft.entity.mob.GiantEntity;
import net.minecraft.entity.mob.GuardianEntity;
import net.minecraft.entity.mob.HoglinEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.mob.PhantomEntity;
import net.minecraft.entity.mob.RavagerEntity;
import net.minecraft.entity.mob.SlimeEntity;
import net.minecraft.entity.mob.SpiderEntity;
import net.minecraft.entity.mob.WardenEntity;
import net.minecraft.entity.mob.ZoglinEntity;
import net.minecraft.entity.mob.ZombifiedPiglinEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.IronGolemEntity;
import net.minecraft.entity.passive.PandaEntity;
import net.minecraft.entity.passive.PolarBearEntity;
import net.minecraft.entity.passive.SnifferEntity;
import net.minecraft.entity.passive.SquidEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Floating SAO cursors (diamond) and curved HP gauges hovering beside mobs / players.
 * Non-boss HP bars appear only when attacked and auto-hide after 10 seconds without being hit;
 * boss-tier monsters always display their gauges. Large-model mobs push gauges outward to clear the 3D model.
 */
public final class MobBars {
    private MobBars() {}

    private static final double RANGE = 32.0;
    private static final double BOSS_RANGE = 64.0;
    private static final long HIT_VISIBLE_MS = 10_000L;

    public static void render(DrawContext ctx, float tickDelta) {
        if (!SaoConfig.get().showMobBars) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;
        PlayerEntity self = mc.player;
        Entity camEntity = mc.getCameraEntity();
        Vec3d cam = Projection.cameraPos();

        Entity crosshairTarget = mc.crosshairTarget instanceof EntityHitResult ehr ? ehr.getEntity() : null;

        List<LivingEntity> list = new ArrayList<>();
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le)) continue;
            if (e == camEntity && mc.options.getPerspective().isFirstPerson()) continue;
            if (e == self && mc.options.getPerspective().isFirstPerson()) continue;
            if (e instanceof ArmorStandEntity) continue;
            if (!le.isAlive() || le.isDead()) continue;
            if (e.isInvisibleTo(self)) continue;
            double maxRange = SaoEntities.isBoss(le) ? BOSS_RANGE : RANGE;
            if (e.squaredDistanceTo(cam) > maxRange * maxRange) continue;
            if (e != self && !self.canSee(e)) continue;
            list.add(le);
        }
        list.sort((a, b) -> Double.compare(b.squaredDistanceTo(cam), a.squaredDistanceTo(cam)));

        long now = System.currentTimeMillis();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        for (LivingEntity le : list) {
            Vec3d p = le.getLerpedPos(tickDelta);
            // Fixed 3D world-space cursor anchor (equator height):
            // Vanilla nametag spans [height+0.275, height+0.525]; crystal spire extends ~0.20 blocks below equator,
            // so height+0.78 sits right above a player's/renamed mob's nametag without overlap.
            boolean hasNameTag = (le instanceof PlayerEntity) || le.hasCustomName();
            double bobWorld = Math.sin(((now + le.getId() * 337L) % 2513L) / 400.0) * 0.025;
            double cursorY = p.y + le.getHeight() + (hasNameTag ? 0.78 : 0.42) + bobWorld;
            float[] head = Projection.project(p.x, cursorY, p.z);
            if (head == null) continue;
            if (head[0] < -150 || head[0] > sw + 150 || head[1] < -150 || head[1] > sh + 150) continue;

            double dist = Math.sqrt(le.squaredDistanceTo(cam));
            float max = Math.max(1f, le.getMaxHealth());
            float frac = MathHelper.clamp(le.getHealth() / max, 0f, 1f);
            HealthTracker.State st = HealthTracker.update(le.getUuid(), frac);

            // Detect attacks via hurtTime spike in addition to HP drop
            if (le.hurtTime > st.lastHurtTime) {
                st.lastHitMs = now;
            }
            st.lastHurtTime = le.hurtTime;

            boolean boss = SaoEntities.isBoss(le);
            boolean targeted = le == crosshairTarget;
            long sinceHit = now - st.lastHitMs;
            boolean recentlyHit = st.lastHitMs > 0 && sinceHit < HIT_VISIBLE_MS;
            boolean showBar = boss || recentlyHit;

            double maxRange = boss ? BOSS_RANGE : RANGE;
            float fade = MathHelper.clamp((float) ((maxRange - dist) / 6.0), 0f, 1f);

            if (showBar) {
                float hitFade = boss ? 1f : MathHelper.clamp((HIT_VISIBLE_MS - sinceHit) / 500f, 0f, 1f);
                drawGauge(ctx, le, p, cam, st, frac, boss, targeted, fade * hitFade);
            }

            // SAO 3D rotating translucent crystal cursor with fixed 3D world height (~0.32 blocks tall)
            // so it maintains constant physical proportion relative to players/mobs at every distance & FOV.
            float pxPerBlock = Projection.pixelsPerBlock(head[2]);
            float scale = MathHelper.clamp((0.32f / 13.6f) * pxPerBlock, 0.16f, 4.0f);
            int cursor = cursorColor(le, self);
            float spin = (float) (((now + le.getId() * 733L) % 6000L) / 6000.0 * (Math.PI * 2.0));
            double dyCam = cam.y - cursorY;
            float horizDist = (float) Math.max(0.5, Math.sqrt(
                    (cam.x - p.x) * (cam.x - p.x) + (cam.z - p.z) * (cam.z - p.z)));
            float tilt = MathHelper.clamp((float) Math.atan2(dyCam, horizDist) * 0.40f + 0.20f, -0.28f, 0.42f);

            ctx.getMatrices().push();
            ctx.getMatrices().translate(head[0], head[1], 0);
            ctx.getMatrices().scale(scale, scale, 1f);
            SaoCrystal.draw(ctx, 0f, 0f, cursor, spin, tilt, fade);
            if (SaoEntities.isScalableMob(le) && SaoLevelClient.isMobScalingEnabled()) {
                String lvStr = "LV " + MobScaling.readClientLevel(le);
                SaoDraw.textScaled(ctx, Text.literal(lvStr), 7.5f, -3.5f, 0.85f,
                        SaoDraw.withAlpha(0xFFFFFFFF, Math.max(0.1f, fade)), true);
            }
            ctx.getMatrices().pop();
        }
    }

    /**
     * Computes {radius, yTopOffset, startDeg, spanDeg, hFull} using SAO anime gauge proportions:
     * - Radius clears the entity's actual 3D model (wings, tentacles, horns, splayed legs, long bodies)
     *   without pushing tiny mobs far away.
     * - Arc span is derived from a size-scaled target world arc length so wide/boss models never stretch
     *   overly long and the curved tail ends cleanly along the side silhouette (~70..94 deg) instead of
     *   curling behind the mob.
     * - Ribbon thickness scales directly with actual arc length (~11.5:1..13:1 SAO aspect ratio).
     */
    private static double[] visualGeometry(LivingEntity le, boolean boss) {
        double w = le.getWidth(), h = le.getHeight();
        double bodyRef = Math.max(w, h * 0.48);
        double margin = MathHelper.clamp(bodyRef * 0.44 + 0.18, 0.28, boss ? 0.85 : 0.62);
        double radius = w * 0.72 + margin;
        double yTopOff = (h < 0.75) ? (h + 0.14) : (h * 0.92);
        double startDeg = 26.0;

        if (le instanceof EnderDragonEntity) {
            radius = 7.4;
            yTopOff = h + 1.4;
            startDeg = 36.0;
        } else if (le instanceof GiantEntity) {
            radius = 4.2;
            yTopOff = h * 0.92;
            startDeg = 34.0;
        } else if (le instanceof GhastEntity) {
            radius = 3.4;
            yTopOff = h * 0.90;
            startDeg = 34.0;
        } else if (le instanceof ElderGuardianEntity) {
            radius = Math.max(radius, 2.4);
            yTopOff = h + 0.15;
            startDeg = 30.0;
        } else if (le instanceof RavagerEntity) {
            radius = Math.max(radius, 2.25);
            yTopOff = h + 0.15;
            startDeg = 30.0;
        } else if (le instanceof SnifferEntity) {
            radius = Math.max(radius, 2.15);
            yTopOff = h + 0.12;
            startDeg = 30.0;
        } else if (le instanceof WitherEntity) {
            radius = Math.max(radius, 2.05);
            yTopOff = h + 0.25;
            startDeg = 30.0;
        } else if (le instanceof WardenEntity) {
            radius = Math.max(radius, 1.95);
            yTopOff = h + 0.20;
            startDeg = 30.0;
        } else if (le instanceof IronGolemEntity) {
            radius = Math.max(radius, 1.75);
            yTopOff = h + 0.10;
            startDeg = 28.0;
        } else if (le instanceof PhantomEntity) {
            radius = Math.max(radius, 1.55);
            yTopOff = h + 0.22;
            startDeg = 28.0;
        } else if (le instanceof GuardianEntity) {
            radius = Math.max(radius, 1.35);
            startDeg = 28.0;
        } else if (le instanceof BlazeEntity || le instanceof BreezeEntity) {
            radius = Math.max(radius, 1.38);
            startDeg = 28.0;
        } else if (le instanceof SquidEntity) {
            radius = Math.max(radius, 1.15);
            startDeg = 26.0;
        } else if (le instanceof SpiderEntity) {
            radius = Math.max(0.95, w * 0.76 + 0.42);
            startDeg = 28.0;
        } else if (le instanceof SlimeEntity) {
            radius = w * 0.80 + MathHelper.clamp(w * 0.25 + 0.22, 0.32, 0.68);
            startDeg = 28.0;
        } else if (le instanceof AbstractHorseEntity) {
            radius = Math.max(0.95, w * 0.78 + 0.48);
            startDeg = 28.0;
        } else if (le instanceof PolarBearEntity || le instanceof PandaEntity
                || le instanceof HoglinEntity || le instanceof ZoglinEntity) {
            radius = Math.max(1.05, w * 0.78 + 0.48);
            startDeg = 28.0;
        } else if (le instanceof EndermanEntity || le instanceof CreakingEntity) {
            radius = Math.max(radius, 1.25);
            startDeg = 28.0;
        } else if (w >= 1.3 || h >= 2.5) {
            radius = Math.max(radius, w * 0.78 + 0.50);
            startDeg = 28.0;
        }

        double size = Math.sqrt(Math.max(0.05, w * h));
        double targetArc;
        double spanDeg;
        if (boss) {
            targetArc = MathHelper.clamp(1.25 + Math.pow(size, 0.56) * 0.80, 2.00, 4.40);
            spanDeg = MathHelper.clamp(Math.toDegrees(targetArc / radius), 34.0, 64.0);
        } else {
            targetArc = MathHelper.clamp(0.42 + Math.pow(size, 0.62) * 0.86, 0.76, 2.35);
            spanDeg = MathHelper.clamp(Math.toDegrees(targetArc / radius), 38.0, 66.0);
        }

        double actualArc = radius * Math.toRadians(spanDeg);
        double hFull = boss
                ? MathHelper.clamp(actualArc / 12.2, 0.16, 0.34)
                : MathHelper.clamp(actualArc / 11.5, 0.068, 0.19);

        return new double[]{radius, yTopOff, startDeg, spanDeg, hFull};
    }

    private static void drawGauge(DrawContext ctx, LivingEntity le, Vec3d p, Vec3d cam, HealthTracker.State st,
                                  float frac, boolean boss, boolean targeted, float fade) {
        double[] geom = visualGeometry(le, boss);
        double radius = geom[0];
        double yTop = p.y + geom[1];
        float start = (float) geom[2];
        float span = (float) geom[3];
        double hFull = geom[4];
        double hThin = hFull * 0.56;
        Vec3d center = new Vec3d(p.x, p.y, p.z);
        int outline = targeted ? 0xFFFFFFFF : 0xFFB9C6CC;

        if (boss) {
            // stacked gauges: the top one is the gauge being depleted, the ones below are full reserves
            int n = BossHud.SEGMENTS;
            int seg = Math.max(1, (int) Math.ceil(frac * n - 1e-4));
            float base = (seg - 1) / (float) n;
            float segDisp = MathHelper.clamp((st.display - base) * n, 0, 1);
            float segLag = MathHelper.clamp((st.lag - base) * n, 0, 1);
            double gap = hFull * 1.55;
            for (int k = seg - 1; k >= 0; k--) {
                ArcBar.Geo g = ArcBar.build(center, cam, radius, yTop - k * gap, hFull, hThin, start, span);
                if (k == 0) ArcBar.draw(ctx, g, segDisp, segLag, frac, outline, fade);
                else ArcBar.draw(ctx, g, 1, 1, 1, outline, fade);
            }
        } else {
            ArcBar.Geo g = ArcBar.build(center, cam, radius, yTop, hFull, hThin, start, span);
            ArcBar.draw(ctx, g, st.display, st.lag, frac, outline, fade);
        }

        // name label above the start of the ribbon
        ArcBar.Geo g0 = ArcBar.build(center, cam, radius, yTop, hFull, hThin, start, span);
        float[] s = ArcBar.screenAt(g0, 0.02, hFull * 0.4);
        if (s == null) return;
        double dist = Math.sqrt(le.squaredDistanceTo(cam));
        float ts = MathHelper.clamp((float) (6.0 / Math.max(dist, 0.1)), 0.45f, 0.9f);
        Text name = le.getDisplayName();
        int textAlpha = SaoDraw.withAlpha(0xFFFFFFFF, Math.max(0.1f, fade));
        SaoDraw.textScaled(ctx, name, s[0], s[1] - 9 * ts, ts, textAlpha, true);

        String hp = (int) Math.ceil(le.getHealth()) + "/" + (int) Math.ceil(le.getMaxHealth());
        float[] e = ArcBar.screenAt(g0, 0.56, -hFull * 1.25);
        if (e != null) {
            SaoDraw.textScaled(ctx, Text.literal(hp), e[0], e[1], ts * 0.75f,
                    SaoDraw.withAlpha(0xFFE8E8E8, Math.max(0.1f, fade)), true);
        }
    }

    public static int cursorColor(LivingEntity le, PlayerEntity self) {
        if (le instanceof PlayerEntity) {
            if (!le.getUuid().equals(self.getUuid()) && SaoPartyClient.isMember(le.getUuid())) {
                return SaoDraw.CURSOR_PARTY;
            }
            int pk = SaoCursorClient.getStatus(le.getUuid());
            if (pk == SaoCursorLogic.STATUS_RED) return SaoDraw.CURSOR_RED;
            if (pk == SaoCursorLogic.STATUS_ORANGE) return SaoDraw.CURSOR_ORANGE;
            return SaoDraw.CURSOR_GREEN;
        }

        // Enderman & Zombified Piglin are neutral despite implementing Monster: yellow (NPC/neutral) until hostile
        if (le instanceof EndermanEntity enderman) {
            return (enderman.isAngry() || enderman.isProvoked() || enderman.isAttacking()
                    || enderman.getTarget() == self || enderman.hasAngerTime() || enderman.getAngryAt() != null)
                    ? SaoDraw.CURSOR_RED : SaoDraw.CURSOR_YELLOW;
        }
        if (le instanceof ZombifiedPiglinEntity zp) {
            return (zp.isAttacking() || zp.getTarget() == self || zp.hasAngerTime() || zp.getAngryAt() != null)
                    ? SaoDraw.CURSOR_RED : SaoDraw.CURSOR_YELLOW;
        }

        if (le instanceof Monster) return SaoDraw.CURSOR_RED;

        // Villagers, friendly NPCs, passive & neutral mobs: yellow (SAO anime NPC color) until hostile
        // Green is reserved exclusively for non-teammate, non-Orange/Red players
        if (le instanceof PolarBearEntity bear && bear.isWarning()) return SaoDraw.CURSOR_RED;
        if (le instanceof IronGolemEntity golem && golem.getAttackTicksLeft() > 0) return SaoDraw.CURSOR_RED;
        if (le instanceof Angerable ang && (ang.hasAngerTime() || ang.getAngryAt() != null)) return SaoDraw.CURSOR_RED;
        if (le instanceof MobEntity mob && (mob.isAttacking() || mob.getTarget() == self)) return SaoDraw.CURSOR_RED;

        return SaoDraw.CURSOR_YELLOW;
    }
}
