package com.saoui.fx;

import com.saoui.config.SaoConfig;
import com.saoui.level.SaoEntities;
import com.saoui.render.Projection;
import com.saoui.render.SaoDraw;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SAO polygon shatter system:
 * - Regular mobs: burst into the classic SAO random polygon shards enhanced with luminous glow & sparkle.
 * - Celebration Bosses (Ender Dragon, Wither, Warden, Elder Guardian): immediately shatter into luminous
 *   shards expanding outward for 10 seconds, then trigger the 3D "Congratulations!!" hologram at the 5th second.
 */
public final class ShatterEffect {
    private ShatterEffect() {}

    private static final long CELEBRATION_AFTER_SHATTER_MS = 5_000L;
    private static final int BOSS_SHARD_TICKS_MIN = 185;
    private static final int BOSS_SHARD_TICKS_RANGE = 22; // ~9.25s - 10.35s (centered on 10s)

    // Luminous crystal palette matching the SAO anime shatter frames
    private static final int[] BRIGHT_COLORS = {
            0xFF52E5FF, 0xFF7CF2FF, 0xFF34C4FF, 0xFF66EEFF, 0xFF42D6FF, // electric cyan (50%)
            0xFFB4FF7A, 0xFFD8FF8A, 0xFF7EFFC6,                         // lime / mint specular glint (30%)
            0xFFFFFFFF, 0xFFE8FFFF                                      // blinding white (20%)
    };
    private static final int[] GLOW_COLORS = {
            0xFF4CE4FF, 0xFF6CF0FF, 0xFF38C4FF, 0xFF5CEBFF, 0xFF42D6FF,
            0xFFB6FF78, 0xFFD8FF88, 0xFF78FFC4,
            0xFFE8FFFF, 0xFFD6FAFF
    };
    private static final int[] DARK_COLORS = {
            0xFF173A5E, 0xFF1E4C7A, 0xFF143252
    };

    private static final class Shard {
        double x, y, z, px, py, pz;
        double vx, vy, vz;
        float drag, driftY;
        final Vector3f a = new Vector3f(), b = new Vector3f(), c = new Vector3f();
        final Vector3f axis = new Vector3f();
        float angle, prevAngle, spin, phase;
        int age, life;
        int brightColor, darkColor, glowColor;
    }

    private static final class Flash {
        double x, y, z;
        float radius;
        int age, maxAge;
        boolean boss;
    }

    private record PendingCelebration(
            RegistryKey<World> worldKey,
            double celX, double celY, double celZ,
            boolean isDragon,
            long triggerAtMs
    ) {}

    private static final int MAX_FLASHES = 32;

    private static final Deque<Shard> SHARDS = new ArrayDeque<>();
    private static final Deque<Flash> FLASHES = new ArrayDeque<>();
    private static final List<PendingCelebration> PENDING_CELEBRATIONS = new ArrayList<>();
    private static final Set<Integer> DONE = new HashSet<>();
    private static final Map<Integer, Long> BOSS_TRIGGERED = new HashMap<>();
    private static RegistryKey<World> lastWorldKey = null;

    public static void reset() {
        SHARDS.clear();
        FLASHES.clear();
        PENDING_CELEBRATIONS.clear();
        DONE.clear();
        BOSS_TRIGGERED.clear();
        lastWorldKey = null;
    }

    public static void onServerBossDefeated(MinecraftClient mc, BossCelebrationPayload p) {
        if (mc == null || mc.world == null) return;
        double hw = Math.max(0.6, p.boxW() * 0.5);
        double h = Math.max(1.0, p.boxH());
        Box box = new Box(p.bossX() - hw, p.bossY(), p.bossZ() - hw,
                p.bossX() + hw, p.bossY() + h, p.bossZ() + hw);
        triggerBossShatter(mc, p.entityId(), box, p.celX(), p.celY(), p.celZ(), p.isDragon());
    }

    private static void addShard(Shard s) {
        int cap = SaoConfig.get().maxShatterShards;
        if (cap <= 0) return;
        while (SHARDS.size() >= cap) {
            SHARDS.pollFirst();
        }
        SHARDS.addLast(s);
    }

    private static void addFlash(Flash f) {
        while (FLASHES.size() >= MAX_FLASHES) {
            FLASHES.pollFirst();
        }
        FLASHES.addLast(f);
    }

    private static void trimShardsToCap() {
        int cap = SaoConfig.get().maxShatterShards;
        while (SHARDS.size() > cap) {
            SHARDS.pollFirst();
        }
    }

    public static void tick(MinecraftClient mc) {
        if (mc.world == null) {
            reset();
            return;
        }
        trimShardsToCap();
        RegistryKey<World> worldKey = mc.world.getRegistryKey();
        if (lastWorldKey != null && !lastWorldKey.equals(worldKey)) {
            SHARDS.clear();
            FLASHES.clear();
            PENDING_CELEBRATIONS.clear();
            DONE.clear();
            BOSS_TRIGGERED.clear();
        }
        lastWorldKey = worldKey;

        long now = System.currentTimeMillis();
        BOSS_TRIGGERED.values().removeIf(t -> now - t > 120_000L);

        Set<Integer> alive = new HashSet<>();
        for (Entity e : mc.world.getEntities()) {
            int id = e.getId();
            alive.add(id);
            if (!(e instanceof LivingEntity le) || e instanceof ArmorStandEntity) continue;

            if (SaoEntities.isCelebrationBoss(le)) {
                boolean dead = le.isDead() || le.deathTime > 0 || le.getHealth() <= 0f
                        || (le instanceof EnderDragonEntity dr && dr.ticksSinceDeath > 0);
                if (dead) {
                    DONE.add(id);
                    if (!BOSS_TRIGGERED.containsKey(id)) {
                        boolean isDragon = le instanceof EnderDragonEntity;
                        Vec3d cel = isDragon
                                ? SaoEntities.findEndPillarAnchor(mc.world, le.getX(), le.getY(), le.getZ())
                                : new Vec3d(le.getX(), le.getY() + le.getHeight() + 3.6, le.getZ());
                        triggerBossShatter(mc, id, le.getBoundingBox(), cel.x, cel.y, cel.z, isDragon);
                    }
                }
            } else if (le.isDead()) {
                if (DONE.add(id) && SaoConfig.get().enableShatterEffect) spawnRegularMob(mc, le);
            }
        }
        DONE.retainAll(alive);

        // Trigger delayed Boss celebrations at the 5th second of shard expansion
        Iterator<PendingCelebration> pit = PENDING_CELEBRATIONS.iterator();
        while (pit.hasNext()) {
            PendingCelebration pc = pit.next();
            if (now >= pc.triggerAtMs()) {
                BossCelebration.spawn(mc, pc.worldKey(), pc.celX(), pc.celY(), pc.celZ(), pc.isDragon());
                pit.remove();
            }
        }

        // Update Shards
        Iterator<Shard> it = SHARDS.iterator();
        while (it.hasNext()) {
            Shard s = it.next();
            s.px = s.x; s.py = s.y; s.pz = s.z;
            s.prevAngle = s.angle;
            s.x += s.vx; s.y += s.vy; s.z += s.vz;
            s.vx *= s.drag;
            s.vy = s.vy * s.drag + s.driftY;
            s.vz *= s.drag;
            s.angle += s.spin;
            if (++s.age >= s.life) it.remove();
        }
        FLASHES.removeIf(f -> ++f.age > f.maxAge);
    }

    private static void triggerBossShatter(MinecraftClient mc, int entityId, Box box,
                                           double celX, double celY, double celZ, boolean isDragon) {
        if (mc.world == null || BOSS_TRIGGERED.containsKey(entityId)) return;
        long now = System.currentTimeMillis();
        BOSS_TRIGGERED.put(entityId, now);
        SaoConfig cfg = SaoConfig.get();
        if (cfg.enableShatterEffect) {
            spawnBossShatterShards(mc, entityId, box, isDragon);
        }
        if (cfg.enableBossCelebration) {
            long delay = cfg.enableShatterEffect ? CELEBRATION_AFTER_SHATTER_MS : 800L;
            PENDING_CELEBRATIONS.add(new PendingCelebration(
                    mc.world.getRegistryKey(), celX, celY, celZ, isDragon, now + delay));
        }
    }

    /** Regular mob shatter: classic random polygon shard shape with luminous glow & sparkle. */
    public static void spawnRegularMob(MinecraftClient mc, LivingEntity le) {
        Random r = le.getRandom();
        Box box = le.getBoundingBox();
        double cx = (box.minX + box.maxX) * 0.5, cy = (box.minY + box.maxY) * 0.5, cz = (box.minZ + box.maxZ) * 0.5;
        double lenX = box.maxX - box.minX;
        double lenY = box.maxY - box.minY;
        double lenZ = box.maxZ - box.minZ;
        double vol = Math.max(0.2, lenX * lenY * lenZ);
        int count = MathHelper.clamp((int) (vol * 90), 24, 240);
        float sizeBase = (float) MathHelper.clamp(Math.cbrt(vol) * 0.18, 0.08, 0.6);
        for (int i = 0; i < count; i++) {
            Shard s = new Shard();
            s.x = s.px = box.minX + r.nextDouble() * lenX;
            s.y = s.py = box.minY + r.nextDouble() * lenY;
            s.z = s.pz = box.minZ + r.nextDouble() * lenZ;
            Vec3d dir = new Vec3d(s.x - cx, s.y - cy + 0.2, s.z - cz);
            if (dir.lengthSquared() < 1e-4) dir = new Vec3d(r.nextDouble() - 0.5, 0.5, r.nextDouble() - 0.5);
            dir = dir.normalize();
            double sp = 0.03 + r.nextDouble() * 0.12;
            s.vx = dir.x * sp + (r.nextDouble() - 0.5) * 0.04;
            s.vy = dir.y * sp + r.nextDouble() * 0.05;
            s.vz = dir.z * sp + (r.nextDouble() - 0.5) * 0.04;
            s.drag = 0.94f;
            s.driftY = 0.0025f;
            initShardShapeAndColor(s, r, sizeBase, 26 + r.nextInt(26), false);
            addShard(s);
        }
        Flash f = new Flash();
        f.x = cx; f.y = cy; f.z = cz;
        f.radius = (float) Math.max(lenX, lenY);
        f.maxAge = 8;
        f.boss = false;
        addFlash(f);

        if (mc.world != null) {
            mc.world.playSound(cx, cy, cz, SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.NEUTRAL, 1.0f, 1.5f, false);
            mc.world.playSound(cx, cy, cz, SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, SoundCategory.NEUTRAL, 1.0f, 1.2f, false);
        }
    }

    /** Boss shatter: dense cloud of classic-shape luminous shards expanding outward for 10 seconds. */
    private static void spawnBossShatterShards(MinecraftClient mc, int entityId, Box box, boolean isDragon) {
        Random r = Random.create(entityId * 1337L + System.nanoTime());
        double lx = Math.max(0.8, box.maxX - box.minX);
        double ly = Math.max(0.8, box.maxY - box.minY);
        double lz = Math.max(0.8, box.maxZ - box.minZ);
        double cx = (box.minX + box.maxX) * 0.5;
        double cy = (box.minY + box.maxY) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;
        int count = isDragon ? 420 : 340;
        float sizeBase = isDragon ? 0.56f : 0.34f;

        for (int i = 0; i < count; i++) {
            Shard s = new Shard();
            s.x = s.px = box.minX + r.nextDouble() * lx;
            s.y = s.py = box.minY + r.nextDouble() * ly;
            s.z = s.pz = box.minZ + r.nextDouble() * lz;
            Vec3d dir = new Vec3d(s.x - cx, (s.y - cy) * 0.85 + 0.25, s.z - cz);
            if (dir.lengthSquared() < 1e-4) dir = new Vec3d(r.nextDouble() - 0.5, 0.4, r.nextDouble() - 0.5);
            dir = dir.normalize();

            double sp = (isDragon ? 0.14 : 0.085) + r.nextDouble() * (isDragon ? 0.36 : 0.22);
            s.vx = dir.x * sp + (r.nextDouble() - 0.5) * 0.07;
            s.vy = dir.y * sp + (r.nextDouble() - 0.32) * 0.09;
            s.vz = dir.z * sp + (r.nextDouble() - 0.5) * 0.07;
            s.drag = 0.985f;
            s.driftY = 0.0014f;
            int life = BOSS_SHARD_TICKS_MIN + r.nextInt(BOSS_SHARD_TICKS_RANGE);
            initShardShapeAndColor(s, r, sizeBase, life, true);
            addShard(s);
        }

        Flash f = new Flash();
        f.x = cx; f.y = cy; f.z = cz;
        f.radius = (float) Math.max(Math.max(lx, ly), lz) * 1.4f;
        f.maxAge = 16;
        f.boss = true;
        addFlash(f);

        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_GLASS_BREAK, 1.25f, 1.0f));
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, 1.15f, 1.0f));
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.95f, 0.9f));
        }
    }

    /** Original SAO shard triangle shape + luminous glow colors. */
    private static void initShardShapeAndColor(Shard s, Random r, float sizeBase, int life, boolean boss) {
        float size = sizeBase * (0.5f + r.nextFloat());
        s.a.set(randUnit(r)).mul(size);
        s.b.set(randUnit(r)).mul(size * (0.6f + r.nextFloat() * 0.6f));
        s.c.set(randUnit(r)).mul(size * (0.6f + r.nextFloat() * 0.6f));
        s.axis.set(randUnit(r));
        s.spin = (r.nextFloat() - 0.5f) * (boss ? 0.38f : 0.6f);
        s.phase = r.nextFloat() * MathHelper.TAU;
        s.life = life;
        int idx = r.nextInt(BRIGHT_COLORS.length);
        s.brightColor = BRIGHT_COLORS[idx];
        s.glowColor = GLOW_COLORS[idx];
        s.darkColor = DARK_COLORS[r.nextInt(DARK_COLORS.length)];
    }

    private static Vector3f randUnit(Random r) {
        Vector3f v = new Vector3f(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f);
        if (v.lengthSquared() < 1e-4f) v.set(0, 1, 0);
        return v.normalize();
    }

    // ---------- batched rendering ----------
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

    private static void tri(VertexConsumer vc, Matrix4f m, float x1, float y1, float x2, float y2,
                            float x3, float y3, int color) {
        quad(vc, m, x1, y1, x2, y2, x3, y3, x3, y3, color);
    }

    private static void expandedTri(VertexConsumer vc, Matrix4f m,
                                    float cx, float cy,
                                    float x1, float y1, float x2, float y2, float x3, float y3,
                                    float scale, int color) {
        tri(vc, m,
                cx + (x1 - cx) * scale, cy + (y1 - cy) * scale,
                cx + (x2 - cx) * scale, cy + (y2 - cy) * scale,
                cx + (x3 - cx) * scale, cy + (y3 - cy) * scale,
                color);
    }

    private static void softDisc(VertexConsumer vc, Matrix4f m, float cx, float cy, float r, int color) {
        if (r < 0.6f || ((color >>> 24) & 0xFF) == 0) return;
        int seg = 10;
        for (int i = 0; i < seg; i += 2) {
            double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg, a2 = Math.PI * 2 * (i + 2) / seg;
            quad(vc, m, cx, cy,
                    cx + (float) Math.cos(a0) * r, cy + (float) Math.sin(a0) * r,
                    cx + (float) Math.cos(a1) * r, cy + (float) Math.sin(a1) * r,
                    cx + (float) Math.cos(a2) * r, cy + (float) Math.sin(a2) * r, color);
        }
    }

    public static void render(DrawContext ctx, float tickDelta) {
        if (SHARDS.isEmpty() && FLASHES.isEmpty()) return;
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();

        VertexConsumer vc = ctx.getVertexConsumers().getBuffer(RenderLayer.getGui());
        Vector3f tmp = new Vector3f();
            float[] p1 = new float[3], p2 = new float[3], p3 = new float[3];

            // 1. Burst flashes
            for (Flash f : FLASHES) {
                if (!Projection.projectInto(f.x, f.y, f.z, p1)) continue;
                float t = (f.age + tickDelta) / f.maxAge;
                float pxPerBlock = sh / (p1[2] * 1.2f);
                float r = f.radius * pxPerBlock * (0.45f + t * 1.35f);
                float a = MathHelper.clamp(1f - t, 0f, 1f);
                softDisc(vc, m, p1[0], p1[1], r * 1.05f, SaoDraw.withAlpha(f.boss ? 0x557CF4FF : 0x3A8CF4FF, a));
                softDisc(vc, m, p1[0], p1[1], r * 0.58f, SaoDraw.withAlpha(0xAAFFFFFF, a));
            }

            // 2. Classic polygon shards with luminous glow & specular sparkle
            for (Shard s : SHARDS) {
                double x = MathHelper.lerp(tickDelta, s.px, s.x);
                double y = MathHelper.lerp(tickDelta, s.py, s.y);
                double z = MathHelper.lerp(tickDelta, s.pz, s.z);
                float ang = MathHelper.lerp(tickDelta, s.prevAngle, s.angle);

                if (!projInto(tmp.set(s.a).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z), x, y, z, p1)) continue;
                if (!projInto(tmp.set(s.b).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z), x, y, z, p2)) continue;
                if (!projInto(tmp.set(s.c).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z), x, y, z, p3)) continue;

                float cx = (p1[0] + p2[0] + p3[0]) / 3f;
                float cy = (p1[1] + p2[1] + p3[1]) / 3f;
                if (cx < -60 || cx > sw + 60 || cy < -60 || cy > sh + 60) continue;

                float t = (s.age + tickDelta) / s.life;
                float lifeAlpha = t < 0.72f ? 0.96f : 0.96f * (1f - (t - 0.72f) / 0.28f);
                if (lifeAlpha <= 0.01f) continue;

                float glint = 0.5f + 0.5f * MathHelper.sin(ang * 1.9f + s.phase);
                int faceCol;
                if (glint < 0.35f) {
                    faceCol = SaoDraw.lerpColor(s.darkColor, s.brightColor, glint / 0.35f);
                } else if (glint > 0.78f) {
                    faceCol = SaoDraw.lerpColor(s.brightColor, 0xFFFFFFFF, (glint - 0.78f) / 0.22f);
                } else {
                    faceCol = s.brightColor;
                }

                // Tight, subtle triangle-hugging soft glow matching the anime screenshots (no diamonds or star crosses)
                if (glint > 0.42f) {
                    float gStrength = (glint - 0.42f) / 0.58f;
                    float haloA = lifeAlpha * gStrength;
                    expandedTri(vc, m, cx, cy, p1[0], p1[1], p2[0], p2[1], p3[0], p3[1],
                            1.65f, SaoDraw.withAlpha(s.glowColor, haloA * 0.16f));
                    expandedTri(vc, m, cx, cy, p1[0], p1[1], p2[0], p2[1], p3[0], p3[1],
                            1.28f, SaoDraw.withAlpha(s.brightColor, haloA * 0.28f));
                }

                tri(vc, m, p1[0], p1[1], p2[0], p2[1], p3[0], p3[1], SaoDraw.withAlpha(faceCol, lifeAlpha));
            }
        ctx.draw();
    }

    private static boolean projInto(Vector3f off, double x, double y, double z, float[] out) {
        return Projection.projectInto(x + off.x, y + off.y, z + off.z, out);
    }
}
