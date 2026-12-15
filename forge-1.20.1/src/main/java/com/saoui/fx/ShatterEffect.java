package com.saoui.fx;

import com.mojang.blaze3d.systems.RenderSystem;
import com.saoui.config.SaoConfig;
import com.saoui.level.SaoEntities;
import com.saoui.render.SaoDraw;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.ParticlesMode;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.world.ClientWorld;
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
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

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
 * SAO 3D world-space polygon shatter particle system (Forge 1.20.1):
 * - Spawns real {@link net.minecraft.client.particle.Particle} instances ({@link ShatterShardParticle} and
 *   {@link ShatterFlashParticle}) into Minecraft's {@code ParticleManager}, so they pause with the game,
 *   clear on world change, show up in F3 particle stats, stay visible when HUD is hidden (F1), and
 *   respect Minecraft's vanilla Particles video setting (All / Decreased / Minimal).
 * - Batch-rendered in true 3D world space during Forge's {@code RenderLevelStageEvent.Stage.AFTER_PARTICLES}
 *   with full Z-buffer depth testing and Fabulous graphics particle framebuffer support, avoiding fragile
 *   mixins on Forge's patched {@code ParticleManager.render}.
 * - Regular mobs: burst into the classic SAO tumbling polygon shards with luminous glow & sparkle.
 * - Celebration Bosses (Ender Dragon, Wither, Warden, Elder Guardian): shatter into luminous shards
 *   expanding outward for 10 seconds (Ender Dragon after its 200-tick vanilla death animation), then
 *   trigger the 3D "Congratulations!!" hologram at the 5th second.
 */
public final class ShatterEffect {
    private ShatterEffect() {}

    private static final long CELEBRATION_AFTER_SHATTER_MS = 5_000L;
    private static final int BOSS_SHARD_TICKS_MIN = 185;
    private static final int BOSS_SHARD_TICKS_RANGE = 22; // ~9.25s - 10.35s (centered on 10s)
    private static final double MAX_RENDER_DIST = 220.0;
    private static final double MAX_RENDER_DIST_SQ = MAX_RENDER_DIST * MAX_RENDER_DIST;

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

    private record PendingCelebration(
            RegistryKey<World> worldKey,
            double celX, double celY, double celZ,
            boolean isDragon,
            long triggerAtMs
    ) {}

    private record DyingDragon(Box box, double x, double y, double z, int ticksSinceDeath) {}

    private static final int MAX_FLASHES = 32;
    private static final int DRAGON_VANILLA_DEATH_TICKS = 200;
    private static final double DRAGON_FALLBACK_RANGE_SQ = 180.0 * 180.0;

    private static final Deque<ShatterShardParticle> SHARDS = new ArrayDeque<>();
    private static final Deque<ShatterFlashParticle> FLASHES = new ArrayDeque<>();
    private static final List<ShatterShardParticle> SORTED_SHARDS = new ArrayList<>();
    private static final List<PendingCelebration> PENDING_CELEBRATIONS = new ArrayList<>();
    private static final Set<Integer> DONE = new HashSet<>();
    private static final Map<Integer, Long> BOSS_TRIGGERED = new HashMap<>();
    private static final Map<Integer, DyingDragon> DYING_DRAGONS = new HashMap<>();
    private static RegistryKey<World> lastWorldKey = null;

    public static boolean hasActiveParticles() {
        return !SHARDS.isEmpty() || !FLASHES.isEmpty();
    }

    public static void clearParticles() {
        for (ShatterShardParticle s : SHARDS) {
            s.markDead();
        }
        for (ShatterFlashParticle f : FLASHES) {
            f.markDead();
        }
        SHARDS.clear();
        FLASHES.clear();
        SORTED_SHARDS.clear();
    }

    public static void reset() {
        clearParticles();
        PENDING_CELEBRATIONS.clear();
        DONE.clear();
        BOSS_TRIGGERED.clear();
        DYING_DRAGONS.clear();
        lastWorldKey = null;
    }

    public static void onServerBossDefeated(MinecraftClient mc, BossCelebrationPayload p) {
        if (mc == null || mc.world == null) return;
        DYING_DRAGONS.remove(p.entityId());
        double hw = Math.max(0.6, p.boxW() * 0.5);
        double h = Math.max(1.0, p.boxH());
        Box box = new Box(p.bossX() - hw, p.bossY(), p.bossZ() - hw,
                p.bossX() + hw, p.bossY() + h, p.bossZ() + hw);
        triggerBossShatter(mc, p.entityId(), box, p.celX(), p.celY(), p.celZ(), p.isDragon());
    }

    private static float particleModeScale(MinecraftClient mc) {
        if (mc == null || mc.options == null) return 1.0f;
        ParticlesMode mode = mc.options.getParticles().getValue();
        if (mode == ParticlesMode.DECREASED) return 0.55f;
        if (mode == ParticlesMode.MINIMAL) return 0.25f;
        return 1.0f;
    }

    private static void addShard(MinecraftClient mc, ShatterShardParticle s) {
        int cap = SaoConfig.get().maxShatterShards;
        if (cap <= 0 || mc.particleManager == null) return;
        while (!SHARDS.isEmpty() && !SHARDS.peekFirst().isAlive()) {
            SHARDS.pollFirst();
        }
        while (SHARDS.size() >= cap) {
            ShatterShardParticle oldest = SHARDS.pollFirst();
            if (oldest != null) oldest.markDead();
        }
        SHARDS.addLast(s);
        mc.particleManager.addParticle(s);
    }

    private static void addFlash(MinecraftClient mc, ShatterFlashParticle f) {
        if (mc.particleManager == null) return;
        while (!FLASHES.isEmpty() && !FLASHES.peekFirst().isAlive()) {
            FLASHES.pollFirst();
        }
        while (FLASHES.size() >= MAX_FLASHES) {
            ShatterFlashParticle oldest = FLASHES.pollFirst();
            if (oldest != null) oldest.markDead();
        }
        FLASHES.addLast(f);
        mc.particleManager.addParticle(f);
    }

    private static void trimShardsToCap() {
        SHARDS.removeIf(p -> !p.isAlive());
        FLASHES.removeIf(p -> !p.isAlive());
        int cap = SaoConfig.get().maxShatterShards;
        while (SHARDS.size() > cap) {
            ShatterShardParticle oldest = SHARDS.pollFirst();
            if (oldest != null) oldest.markDead();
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
            clearParticles();
            PENDING_CELEBRATIONS.clear();
            DONE.clear();
            BOSS_TRIGGERED.clear();
            DYING_DRAGONS.clear();
        }
        lastWorldKey = worldKey;

        long now = System.currentTimeMillis();
        BOSS_TRIGGERED.values().removeIf(t -> now - t > 120_000L);

        Set<Integer> alive = new HashSet<>();
        for (Entity e : mc.world.getEntities()) {
            int id = e.getId();
            alive.add(id);
            if (!(e instanceof LivingEntity le) || e instanceof ArmorStandEntity) continue;

            if (le instanceof EnderDragonEntity dr) {
                boolean dying = dr.isDead() || dr.deathTime > 0 || dr.getHealth() <= 0f || dr.ticksSinceDeath > 0;
                if (dying) {
                    DONE.add(id);
                    if (!BOSS_TRIGGERED.containsKey(id)) {
                        // Let the vanilla 200-tick Ender Dragon death animation finish before bursting into SAO shards
                        if (dr.ticksSinceDeath >= DRAGON_VANILLA_DEATH_TICKS) {
                            DYING_DRAGONS.remove(id);
                            Vec3d cel = SaoEntities.findEndPillarAnchor(mc.world, dr.getX(), dr.getY(), dr.getZ());
                            triggerBossShatter(mc, id, dr.getBoundingBox(), cel.x, cel.y, cel.z, true);
                        } else {
                            DYING_DRAGONS.put(id, new DyingDragon(dr.getBoundingBox(), dr.getX(), dr.getY(), dr.getZ(), dr.ticksSinceDeath));
                        }
                    }
                }
            } else if (SaoEntities.isCelebrationBoss(le)) {
                boolean dead = le.isDead() || le.deathTime > 0 || le.getHealth() <= 0f;
                if (dead) {
                    DONE.add(id);
                    if (!BOSS_TRIGGERED.containsKey(id)) {
                        Vec3d cel = new Vec3d(le.getX(), le.getY() + le.getHeight() + 3.6, le.getZ());
                        triggerBossShatter(mc, id, le.getBoundingBox(), cel.x, cel.y, cel.z, false);
                    }
                }
            } else if (le.isDead()) {
                if (DONE.add(id) && SaoConfig.get().enableShatterEffect) spawnRegularMob(mc, le);
            }
        }
        DONE.retainAll(alive);

        // Client-only / vanilla-server fallback: when a tracked dying Ender Dragon is removed right at the end
        // of its vanilla death animation (before client ticksSinceDeath hits 200), trigger the SAO shatter now.
        if (!DYING_DRAGONS.isEmpty()) {
            Iterator<Map.Entry<Integer, DyingDragon>> dit = DYING_DRAGONS.entrySet().iterator();
            while (dit.hasNext()) {
                Map.Entry<Integer, DyingDragon> entry = dit.next();
                int id = entry.getKey();
                if (alive.contains(id)) continue;
                DyingDragon dd = entry.getValue();
                dit.remove();
                if (BOSS_TRIGGERED.containsKey(id)) continue;
                if (mc.player != null && mc.player.squaredDistanceTo(dd.x(), dd.y(), dd.z()) <= DRAGON_FALLBACK_RANGE_SQ) {
                    Vec3d cel = SaoEntities.findEndPillarAnchor(mc.world, dd.x(), dd.y(), dd.z());
                    triggerBossShatter(mc, id, dd.box(), cel.x, cel.y, cel.z, true);
                }
            }
        }

        // Trigger delayed Boss celebrations at the 5th second of shard expansion
        Iterator<PendingCelebration> pit = PENDING_CELEBRATIONS.iterator();
        while (pit.hasNext()) {
            PendingCelebration pc = pit.next();
            if (now >= pc.triggerAtMs()) {
                BossCelebration.spawn(mc, pc.worldKey(), pc.celX(), pc.celY(), pc.celZ(), pc.isDragon());
                pit.remove();
            }
        }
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

    /** Regular mob shatter: classic tumbling 3D polygon shards with luminous glow & sparkle. */
    public static void spawnRegularMob(MinecraftClient mc, LivingEntity le) {
        ClientWorld world = mc.world;
        if (world == null) return;
        Random r = le.getRandom();
        Box box = le.getBoundingBox();
        double cx = (box.minX + box.maxX) * 0.5, cy = (box.minY + box.maxY) * 0.5, cz = (box.minZ + box.maxZ) * 0.5;
        double lenX = box.maxX - box.minX;
        double lenY = box.maxY - box.minY;
        double lenZ = box.maxZ - box.minZ;
        double vol = Math.max(0.2, lenX * lenY * lenZ);
        int baseCount = MathHelper.clamp((int) (vol * 90), 24, 240);
        int count = Math.max(8, Math.round(baseCount * particleModeScale(mc)));
        float sizeBase = (float) MathHelper.clamp(Math.cbrt(vol) * 0.18, 0.08, 0.6);

        for (int i = 0; i < count; i++) {
            double sx = box.minX + r.nextDouble() * lenX;
            double sy = box.minY + r.nextDouble() * lenY;
            double sz = box.minZ + r.nextDouble() * lenZ;
            Vec3d dir = new Vec3d(sx - cx, sy - cy + 0.2, sz - cz);
            if (dir.lengthSquared() < 1e-4) dir = new Vec3d(r.nextDouble() - 0.5, 0.5, r.nextDouble() - 0.5);
            dir = dir.normalize();
            double sp = 0.03 + r.nextDouble() * 0.12;
            double vx = dir.x * sp + (r.nextDouble() - 0.5) * 0.04;
            double vy = dir.y * sp + r.nextDouble() * 0.05;
            double vz = dir.z * sp + (r.nextDouble() - 0.5) * 0.04;
            ShatterShardParticle shard = createShard(world, r, sx, sy, sz, vx, vy, vz,
                    0.94f, 0.0025f, sizeBase, 26 + r.nextInt(26), false);
            addShard(mc, shard);
        }

        float flashRadius = (float) Math.max(lenX, lenY);
        addFlash(mc, new ShatterFlashParticle(world, cx, cy, cz, flashRadius, 8, false));

        world.playSound(cx, cy, cz, SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.NEUTRAL, 1.0f, 1.5f, false);
        world.playSound(cx, cy, cz, SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, SoundCategory.NEUTRAL, 1.0f, 1.2f, false);
    }

    /** Boss shatter: dense cloud of classic-shape luminous 3D shards expanding outward for 10 seconds. */
    private static void spawnBossShatterShards(MinecraftClient mc, int entityId, Box box, boolean isDragon) {
        ClientWorld world = mc.world;
        if (world == null) return;
        Random r = Random.create(entityId * 1337L + System.nanoTime());
        double lx = Math.max(0.8, box.maxX - box.minX);
        double ly = Math.max(0.8, box.maxY - box.minY);
        double lz = Math.max(0.8, box.maxZ - box.minZ);
        double cx = (box.minX + box.maxX) * 0.5;
        double cy = (box.minY + box.maxY) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;
        int baseCount = isDragon ? 420 : 340;
        int count = Math.max(60, Math.round(baseCount * particleModeScale(mc)));
        float sizeBase = isDragon ? 0.56f : 0.34f;

        for (int i = 0; i < count; i++) {
            double sx = box.minX + r.nextDouble() * lx;
            double sy = box.minY + r.nextDouble() * ly;
            double sz = box.minZ + r.nextDouble() * lz;
            Vec3d dir = new Vec3d(sx - cx, (sy - cy) * 0.85 + 0.25, sz - cz);
            if (dir.lengthSquared() < 1e-4) dir = new Vec3d(r.nextDouble() - 0.5, 0.4, r.nextDouble() - 0.5);
            dir = dir.normalize();

            double sp = (isDragon ? 0.14 : 0.085) + r.nextDouble() * (isDragon ? 0.36 : 0.22);
            double vx = dir.x * sp + (r.nextDouble() - 0.5) * 0.07;
            double vy = dir.y * sp + (r.nextDouble() - 0.32) * 0.09;
            double vz = dir.z * sp + (r.nextDouble() - 0.5) * 0.07;
            int life = BOSS_SHARD_TICKS_MIN + r.nextInt(BOSS_SHARD_TICKS_RANGE);
            ShatterShardParticle shard = createShard(world, r, sx, sy, sz, vx, vy, vz,
                    0.985f, 0.0014f, sizeBase, life, true);
            addShard(mc, shard);
        }

        float flashRadius = (float) Math.max(Math.max(lx, ly), lz) * 1.4f;
        addFlash(mc, new ShatterFlashParticle(world, cx, cy, cz, flashRadius, 16, true));

        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_GLASS_BREAK, 1.25f, 1.0f));
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, 1.15f, 1.0f));
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.95f, 0.9f));
        }
    }

    /** Creates a tumbling 3D triangle shard particle with classic SAO luminous crystal palette. */
    private static ShatterShardParticle createShard(
            ClientWorld world, Random r,
            double x, double y, double z,
            double vx, double vy, double vz,
            float drag, float driftY,
            float sizeBase, int life, boolean boss
    ) {
        float size = sizeBase * (0.5f + r.nextFloat());
        Vector3f a = randUnit(r).mul(size);
        Vector3f b = randUnit(r).mul(size * (0.6f + r.nextFloat() * 0.6f));
        Vector3f c = randUnit(r).mul(size * (0.6f + r.nextFloat() * 0.6f));
        Vector3f axis = randUnit(r);
        float spin = (r.nextFloat() - 0.5f) * (boss ? 0.38f : 0.6f);
        float phase = r.nextFloat() * MathHelper.TAU;
        int idx = r.nextInt(BRIGHT_COLORS.length);
        return new ShatterShardParticle(
                world, x, y, z, vx, vy, vz,
                drag, driftY, a, b, c, axis, spin, phase, life,
                BRIGHT_COLORS[idx], DARK_COLORS[r.nextInt(DARK_COLORS.length)], GLOW_COLORS[idx]
        );
    }

    private static Vector3f randUnit(Random r) {
        Vector3f v = new Vector3f(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f);
        if (v.lengthSquared() < 1e-4f) v.set(0, 1, 0);
        return v.normalize();
    }

    // ---------- 3D world-space batched particle rendering ----------

    private static void emitTri3D(BufferBuilder buf,
                                  float x1, float y1, float z1,
                                  float x2, float y2, float z2,
                                  float x3, float y3, float z3,
                                  int color) {
        if (((color >>> 24) & 0xFF) == 0) return;
        buf.vertex(x1, y1, z1).color(color).next();
        buf.vertex(x2, y2, z2).color(color).next();
        buf.vertex(x3, y3, z3).color(color).next();
        buf.vertex(x3, y3, z3).color(color).next();
    }

    private static void emitExpandedTri3D(BufferBuilder buf,
                                          float cx, float cy, float cz,
                                          float mcx, float mcy, float mcz,
                                          Vector3f v1, Vector3f v2, Vector3f v3,
                                          float scale, int color) {
        if (((color >>> 24) & 0xFF) == 0) return;
        float bx = cx + mcx, by = cy + mcy, bz = cz + mcz;
        emitTri3D(buf,
                bx + (v1.x - mcx) * scale, by + (v1.y - mcy) * scale, bz + (v1.z - mcz) * scale,
                bx + (v2.x - mcx) * scale, by + (v2.y - mcy) * scale, bz + (v2.z - mcz) * scale,
                bx + (v3.x - mcx) * scale, by + (v3.y - mcy) * scale, bz + (v3.z - mcz) * scale,
                color);
    }

    private static void emitRadialDisc3D(BufferBuilder buf,
                                         float cx, float cy, float cz,
                                         Vector3f right, Vector3f up,
                                         float radius, int centerColor) {
        if (radius < 0.02f || ((centerColor >>> 24) & 0xFF) == 0) return;
        int rimColor = centerColor & 0x00FFFFFF; // smooth alpha falloff to 0 at outer edge
        int seg = 12;
        for (int i = 0; i < seg; i += 2) {
            double a0 = Math.PI * 2.0 * i / seg;
            double a1 = Math.PI * 2.0 * (i + 1) / seg;
            double a2 = Math.PI * 2.0 * (i + 2) / seg;
            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;
            float c2 = (float) Math.cos(a2) * radius, s2 = (float) Math.sin(a2) * radius;

            buf.vertex(cx, cy, cz).color(centerColor).next();
            buf.vertex(cx + right.x * c0 + up.x * s0, cy + right.y * c0 + up.y * s0, cz + right.z * c0 + up.z * s0)
                    .color(rimColor).next();
            buf.vertex(cx + right.x * c1 + up.x * s1, cy + right.y * c1 + up.y * s1, cz + right.z * c1 + up.z * s1)
                    .color(rimColor).next();
            buf.vertex(cx + right.x * c2 + up.x * s2, cy + right.y * c2 + up.y * s2, cz + right.z * c2 + up.z * s2)
                    .color(rimColor).next();
        }
    }

    /**
     * Called during Forge's {@code RenderLevelStageEvent.Stage.AFTER_PARTICLES} while the world camera view
     * matrix, world depth buffer, and active particle framebuffer target (including Fabulous graphics) are bound.
     */
    public static void renderWorldParticles(Camera camera, float tickDelta) {
        if (camera == null || (SHARDS.isEmpty() && FLASHES.isEmpty())) return;

        SHARDS.removeIf(p -> !p.isAlive());
        FLASHES.removeIf(p -> !p.isAlive());
        if (SHARDS.isEmpty() && FLASHES.isEmpty()) return;

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buf = tessellator.getBuffer();
        if (buf.isBuilding()) return;

        Vec3d camPos = camera.getPos();
        double camX = camPos.x, camY = camPos.y, camZ = camPos.z;

        // Collect in-range shards and sort back-to-front so translucent crystal facets blend cleanly
        SORTED_SHARDS.clear();
        for (ShatterShardParticle s : SHARDS) {
            double dx = MathHelper.lerp(tickDelta, s.prevX(), s.curX()) - camX;
            double dy = MathHelper.lerp(tickDelta, s.prevY(), s.curY()) - camY;
            double dz = MathHelper.lerp(tickDelta, s.prevZ(), s.curZ()) - camZ;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq > MAX_RENDER_DIST_SQ) continue;
            s.camSqDist = sq;
            SORTED_SHARDS.add(s);
        }
        SORTED_SHARDS.sort((a, b) -> Double.compare(b.camSqDist, a.camSqDist));

        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camera.getRotation());
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camera.getRotation());
        Vector3f v1 = new Vector3f(), v2 = new Vector3f(), v3 = new Vector3f();

        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();

        try {
            // Pass 1: Burst flashes & luminous shard glow halos (depth-tested against blocks, no depth write so
            // overlapping soft glow never cuts out shards behind it)
            RenderSystem.depthMask(false);
            boolean pass1Began = false;

            for (ShatterFlashParticle f : FLASHES) {
                float fx = (float) (f.curX() - camX);
                float fy = (float) (f.curY() - camY);
                float fz = (float) (f.curZ() - camZ);
                if ((double) fx * fx + (double) fy * fy + (double) fz * fz > MAX_RENDER_DIST_SQ) continue;
                float t = MathHelper.clamp((f.curAge() + tickDelta) / Math.max(1, f.lifeTicks()), 0f, 1f);
                float a = MathHelper.clamp(1f - t, 0f, 1f);
                if (a <= 0.01f) continue;

                if (!pass1Began) {
                    buf.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
                    pass1Began = true;
                }
                float worldR = f.radius * (0.45f + t * 1.35f) * 0.90f;
                emitRadialDisc3D(buf, fx, fy, fz, camRight, camUp, worldR * 1.15f,
                        SaoDraw.withAlpha(f.boss ? 0x8C7CF4FF : 0x6B8CF4FF, a));
                emitRadialDisc3D(buf, fx, fy, fz, camRight, camUp, worldR * 0.60f,
                        SaoDraw.withAlpha(0xD8FFFFFF, a));
            }

            for (ShatterShardParticle s : SORTED_SHARDS) {
                float t = MathHelper.clamp((s.curAge() + tickDelta) / Math.max(1, s.lifeTicks()), 0f, 1f);
                float lifeAlpha = t < 0.72f ? 0.96f : 0.96f * (1f - (t - 0.72f) / 0.28f);
                if (lifeAlpha <= 0.01f) continue;

                float ang = MathHelper.lerp(tickDelta, s.prevSpinAngle(), s.curSpinAngle());
                float glint = 0.5f + 0.5f * MathHelper.sin(ang * 1.9f + s.phase);
                if (glint <= 0.42f) continue;

                float cx = (float) (MathHelper.lerp(tickDelta, s.prevX(), s.curX()) - camX);
                float cy = (float) (MathHelper.lerp(tickDelta, s.prevY(), s.curY()) - camY);
                float cz = (float) (MathHelper.lerp(tickDelta, s.prevZ(), s.curZ()) - camZ);

                v1.set(s.a).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z);
                v2.set(s.b).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z);
                v3.set(s.c).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z);

                float mcx = (v1.x + v2.x + v3.x) / 3f;
                float mcy = (v1.y + v2.y + v3.y) / 3f;
                float mcz = (v1.z + v2.z + v3.z) / 3f;

                if (!pass1Began) {
                    buf.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
                    pass1Began = true;
                }
                float gStrength = (glint - 0.42f) / 0.58f;
                float haloA = lifeAlpha * gStrength;
                emitExpandedTri3D(buf, cx, cy, cz, mcx, mcy, mcz, v1, v2, v3,
                        1.65f, SaoDraw.withAlpha(s.glowColor, haloA * 0.16f));
                emitExpandedTri3D(buf, cx, cy, cz, mcx, mcy, mcz, v1, v2, v3,
                        1.28f, SaoDraw.withAlpha(s.brightColor, haloA * 0.28f));
            }

            if (pass1Began) {
                tessellator.draw();
            }

            // Pass 2: Back-to-front sorted 3D crystal shard cores (depth-tested & depth-writing so blocks
            // occlude them and Fabulous graphics composites them cleanly in front of water and glass)
            if (!SORTED_SHARDS.isEmpty()) {
                RenderSystem.depthMask(true);
                boolean pass2Began = false;
                for (ShatterShardParticle s : SORTED_SHARDS) {
                    float t = MathHelper.clamp((s.curAge() + tickDelta) / Math.max(1, s.lifeTicks()), 0f, 1f);
                    float lifeAlpha = t < 0.72f ? 0.96f : 0.96f * (1f - (t - 0.72f) / 0.28f);
                    if (lifeAlpha <= 0.01f) continue;

                    float cx = (float) (MathHelper.lerp(tickDelta, s.prevX(), s.curX()) - camX);
                    float cy = (float) (MathHelper.lerp(tickDelta, s.prevY(), s.curY()) - camY);
                    float cz = (float) (MathHelper.lerp(tickDelta, s.prevZ(), s.curZ()) - camZ);
                    float ang = MathHelper.lerp(tickDelta, s.prevSpinAngle(), s.curSpinAngle());

                    v1.set(s.a).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z);
                    v2.set(s.b).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z);
                    v3.set(s.c).rotateAxis(ang, s.axis.x, s.axis.y, s.axis.z);

                    float glint = 0.5f + 0.5f * MathHelper.sin(ang * 1.9f + s.phase);
                    int faceCol;
                    if (glint < 0.35f) {
                        faceCol = SaoDraw.lerpColor(s.darkColor, s.brightColor, glint / 0.35f);
                    } else if (glint > 0.78f) {
                        faceCol = SaoDraw.lerpColor(s.brightColor, 0xFFFFFFFF, (glint - 0.78f) / 0.22f);
                    } else {
                        faceCol = s.brightColor;
                    }

                    if (!pass2Began) {
                        buf.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
                        pass2Began = true;
                    }
                    emitTri3D(buf,
                            cx + v1.x, cy + v1.y, cz + v1.z,
                            cx + v2.x, cy + v2.y, cz + v2.z,
                            cx + v3.x, cy + v3.y, cz + v3.z,
                            SaoDraw.withAlpha(faceCol, lifeAlpha));
                }
                if (pass2Began) {
                    tessellator.draw();
                }
            }
        } finally {
            SORTED_SHARDS.clear();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
        }
    }
}
