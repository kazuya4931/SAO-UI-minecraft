package com.saoui.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Captures the world camera matrices each frame so HUD code can project world points to screen. */
public final class Projection {
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f PROJ = new Matrix4f();
    private static final Matrix4f VIEW_PROJ = new Matrix4f();
    private static final Vector4f SCRATCH = new Vector4f();
    private static Vec3d camPos = Vec3d.ZERO;
    private static boolean valid;

    private Projection() {}

    public static void capture(Matrix4f view, Matrix4f proj, Vec3d cam) {
        VIEW.set(view);
        PROJ.set(proj);
        PROJ.mul(VIEW, VIEW_PROJ);
        camPos = cam;
        valid = true;
    }

    public static Vec3d cameraPos() {
        return camPos;
    }

    /** Exact scaled GUI pixels per 1.0 world block perpendicular to the camera at clip depth {@code clipW}. */
    public static float pixelsPerBlock(float clipW) {
        if (!valid || clipW <= 0.05f) return 0f;
        float sh = MinecraftClient.getInstance().getWindow().getScaledHeight();
        return sh * 0.5f * PROJ.m11() / clipW;
    }

    /**
     * Zero-allocation projection into {@code out} ({screenX, screenY, depth(w)} in scaled GUI pixels).
     * Must be called on the main render thread.
     * @return {@code true} if in front of the camera, {@code false} if behind or invalid.
     */
    public static boolean projectInto(double x, double y, double z, float[] out) {
        if (!valid) return false;
        SCRATCH.set((float) (x - camPos.x), (float) (y - camPos.y), (float) (z - camPos.z), 1f);
        VIEW_PROJ.transform(SCRATCH);
        if (SCRATCH.w <= 0.05f) return false;
        float invW = 1f / SCRATCH.w;
        float nx = SCRATCH.x * invW;
        float ny = SCRATCH.y * invW;
        MinecraftClient mc = MinecraftClient.getInstance();
        float sw = mc.getWindow().getScaledWidth();
        float sh = mc.getWindow().getScaledHeight();
        out[0] = (nx * 0.5f + 0.5f) * sw;
        out[1] = (1f - (ny * 0.5f + 0.5f)) * sh;
        out[2] = SCRATCH.w;
        return true;
    }

    /** @return {screenX, screenY, depth(w)} in scaled GUI pixels, or null when behind the camera. */
    public static float[] project(double x, double y, double z) {
        float[] out = new float[3];
        return projectInto(x, y, z, out) ? out : null;
    }
}
