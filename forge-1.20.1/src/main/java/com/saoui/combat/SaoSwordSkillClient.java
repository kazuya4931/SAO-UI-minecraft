package com.saoui.combat;

import com.saoui.combat.SwordSkillPayloads.SwordSkillC2SPayload;
import com.saoui.level.SaoLevelClient;
import com.saoui.network.SaoClientPacketHandler;
import com.saoui.render.SaoDraw;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ShieldItem;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Client-side controller for the SAO Sword Skill weapon charge:
 * tracks right-click hold (0.5s), picks a random luminous single color per activation,
 * clears immediately on left-click attack or right-click release, renders the subtle
 * crosshair charge indicator, and stores synced active glow states for all nearby players.
 */
public final class SaoSwordSkillClient {
    private SaoSwordSkillClient() {}

    public record GlowState(int colorRgb, long activatedAtMs) {}

    private static final Random RNG = new Random();
    private static final Map<UUID, GlowState> ACTIVE_GLOWS = new HashMap<>();

    private static KeyBinding swordSkillKey;

    private static boolean charging = false;
    private static boolean charged = false;
    private static boolean requireKeyRelease = false;
    private static long chargeStartMs = 0L;
    private static int chargeSlot = -1;
    private static Item chargeItem = null;
    private static float lastHue = -1f;

    /** Registers the customizable Sword Skill charge keybinding on Forge's MOD event bus (defaults to Right Mouse Button). */
    public static void registerKeyBinding(RegisterKeyMappingsEvent event) {
        if (swordSkillKey == null) {
            swordSkillKey = new KeyBinding(
                    "key.saoui.sword_skill",
                    InputUtil.Type.MOUSE,
                    GLFW.GLFW_MOUSE_BUTTON_RIGHT,
                    "category.saoui"
            );
        }
        event.register(swordSkillKey);
    }

    public static KeyBinding getKeyBinding() {
        return swordSkillKey;
    }

    private static boolean isChargeKeyPressed(MinecraftClient mc) {
        if (mc == null || mc.getWindow() == null || mc.currentScreen != null) return false;
        if (swordSkillKey == null) {
            return mc.options.useKey.isPressed();
        }
        if (swordSkillKey.isUnbound()) return false;
        KeyModifier mod = swordSkillKey.getKeyModifier();
        if (mod != KeyModifier.NONE && !mod.isActive(KeyConflictContext.IN_GAME)) {
            return false;
        }
        InputUtil.Key bound = swordSkillKey.getKey();
        if (bound == null || bound.equals(InputUtil.UNKNOWN_KEY)) return false;
        long handle = mc.getWindow().getHandle();
        if (bound.getCategory() == InputUtil.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(handle, bound.getCode()) == GLFW.GLFW_PRESS;
        }
        if (bound.getCategory() == InputUtil.Type.KEYSYM) {
            return InputUtil.isKeyPressed(handle, bound.getCode());
        }
        return swordSkillKey.isPressed();
    }

    private static boolean isBoundToUseKey(MinecraftClient mc) {
        if (mc == null || swordSkillKey == null) return true;
        InputUtil.Key bound = swordSkillKey.getKey();
        InputUtil.Key useBound = mc.options.useKey.getKey();
        return bound != null && bound.equals(useBound)
                && swordSkillKey.getKeyModifier() == mc.options.useKey.getKeyModifier();
    }

    public static void reset() {
        ACTIVE_GLOWS.clear();
        charging = false;
        charged = false;
        requireKeyRelease = false;
        chargeStartMs = 0L;
        chargeSlot = -1;
        chargeItem = null;
    }

    public static GlowState getGlowState(UUID playerId) {
        return playerId == null ? null : ACTIVE_GLOWS.get(playerId);
    }

    public static boolean isGlowing(UUID playerId) {
        return getGlowState(playerId) != null;
    }

    /** Applies server S2C glow updates for all players (preserving local zero-latency activation timestamp). */
    public static void applyServerUpdate(Map<UUID, Integer> updates) {
        if (updates == null || updates.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        UUID selfId = mc != null && mc.player != null ? mc.player.getUuid() : null;
        long now = System.currentTimeMillis();

        for (Map.Entry<UUID, Integer> en : updates.entrySet()) {
            UUID id = en.getKey();
            int rgb = en.getValue() & 0xFFFFFF;
            if (rgb == 0) {
                ACTIVE_GLOWS.remove(id);
                if (id.equals(selfId) && charged) {
                    charged = false;
                    charging = false;
                }
            } else {
                GlowState existing = ACTIVE_GLOWS.get(id);
                if (existing == null || existing.colorRgb != rgb) {
                    ACTIVE_GLOWS.put(id, new GlowState(rgb, now));
                }
            }
        }
    }

    /** Called every client tick to drive the 0.5s right-click hold charge & spawn ambient glow particles. */
    public static void tick(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null) {
            reset();
            return;
        }
        ClientPlayerEntity p = mc.player;
        UUID selfId = p.getUuid();
        if (!SaoLevelClient.isSwordSkillEnabled()) {
            if (charging || charged) {
                clearLocalState(selfId, true);
            }
            requireKeyRelease = false;
            return;
        }
        long now = System.currentTimeMillis();
        ItemStack mainHand = p.getMainHandStack();
        int curSlot = p.getInventory().selectedSlot;

        boolean sameAsUseKey = isBoundToUseKey(mc);
        boolean blockingWithOffhandShield = p.isUsingItem()
                && p.getActiveHand() == Hand.OFF_HAND
                && p.getActiveItem().getItem() instanceof ShieldItem;
        boolean blockedByUsingItem = p.isUsingItem() && (sameAsUseKey || !blockingWithOffhandShield);

        boolean eligible = mc.currentScreen == null
                && p.isAlive()
                && !p.isSpectator()
                && !blockedByUsingItem
                && SaoSwordSkill.isEligibleWeapon(mainHand);

        boolean keyDown = isChargeKeyPressed(mc);

        // Cancel if player switched hotbar slot or swapped the item in their main hand
        if ((charging || charged) && (curSlot != chargeSlot || mainHand.getItem() != chargeItem)) {
            clearLocalState(selfId, true);
            if (keyDown) {
                requireKeyRelease = true;
            }
        }

        if (!keyDown) {
            requireKeyRelease = false;
            if (charging || charged) {
                clearLocalState(selfId, true);
            }
        } else if (!eligible) {
            if (charging || charged) {
                clearLocalState(selfId, true);
            }
        } else if (!requireKeyRelease) {
            if (!charging && !charged) {
                charging = true;
                chargeStartMs = now;
                chargeSlot = curSlot;
                chargeItem = mainHand.getItem();
                sendAction(SwordSkillPayloads.ACTION_START_CHARGE, 0);
            } else if (charging && !charged) {
                if ((now - chargeStartMs) >= SaoSwordSkill.CHARGE_DURATION_MS) {
                    int rgb = pickRandomSkillColor();
                    charging = false;
                    charged = true;
                    ACTIVE_GLOWS.put(selfId, new GlowState(rgb, now));
                    sendAction(SwordSkillPayloads.ACTION_ACTIVATE, rgb);

                    // Crisp SAO Sword Skill ignition chime
                    mc.getSoundManager().play(PositionedSoundInstance.master(
                            SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.1f, 0.72f));
                    mc.getSoundManager().play(PositionedSoundInstance.master(
                            SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.55f, 0.35f));
                }
            }
        }

        // Spawn subtle single-color energy sparks drifting from glowing weapons / hands in the world
        if ((mc.world.getTime() & 1L) == 0L && !ACTIVE_GLOWS.isEmpty()) {
            spawnAmbientParticles(mc);
        }
    }

    /**
     * Called right after {@code MinecraftClient.doAttack()} dispatches the attack/swing packets.
     * Immediately consumes the active Sword Skill glow and requires re-charging after releasing right-click,
     * regardless of whether the swing hit an entity, a block, or empty air.
     */
    public static void onLeftClickAttack() {
        MinecraftClient mc = MinecraftClient.getInstance();
        UUID selfId = mc != null && mc.player != null ? mc.player.getUuid() : null;
        if (charging || charged) {
            clearLocalState(selfId, true);
            requireKeyRelease = true;
        }
    }

    private static void clearLocalState(UUID selfId, boolean notifyServer) {
        boolean hadState = charging || charged;
        charging = false;
        charged = false;
        chargeStartMs = 0L;
        chargeSlot = -1;
        chargeItem = null;
        if (selfId != null) {
            ACTIVE_GLOWS.remove(selfId);
        }
        if (notifyServer && hadState) {
            sendAction(SwordSkillPayloads.ACTION_CLEAR, 0);
        }
    }

    private static void sendAction(int action, int colorRgb) {
        SaoClientPacketHandler.sendToServer(new SwordSkillC2SPayload(action, colorRgb));
    }

    /** Picks a vivid, luminous anime single color (avoiding dull shades and back-to-back near-identical hues). */
    private static int pickRandomSkillColor() {
        float hue = RNG.nextFloat();
        if (lastHue >= 0f) {
            float diff = Math.abs(hue - lastHue);
            diff = Math.min(diff, 1f - diff);
            if (diff < 0.16f) {
                hue = (lastHue + 0.22f + RNG.nextFloat() * 0.56f) % 1f;
            }
        }
        lastHue = hue;
        float sat = 0.72f + RNG.nextFloat() * 0.26f;
        int rgb = MathHelper.hsvToRgb(hue, sat, 1.0f) & 0xFFFFFF;
        return rgb == 0 ? 0xFFF280 : rgb;
    }

    private static void spawnAmbientParticles(MinecraftClient mc) {
        if (mc.world == null || mc.player == null) return;
        for (PlayerEntity player : mc.world.getPlayers()) {
            GlowState st = ACTIVE_GLOWS.get(player.getUuid());
            if (st == null || !player.isAlive()) continue;
            if (player.squaredDistanceTo(mc.player) > 32.0 * 32.0) continue;
            // Skip spawning in front of the local first-person camera (the 3D blade glow handles first-person cleanly)
            if (player == mc.player && mc.options.getPerspective().isFirstPerson()) continue;

            float r = ((st.colorRgb >> 16) & 0xFF) / 255f;
            float g = ((st.colorRgb >> 8) & 0xFF) / 255f;
            float b = (st.colorRgb & 0xFF) / 255f;
            double yawRad = Math.toRadians(player.bodyYaw);
            double sideSign = player.getMainArm() == Arm.RIGHT ? -1.0 : 1.0;
            double sideX = Math.cos(yawRad) * 0.38 * sideSign - Math.sin(yawRad) * 0.42;
            double sideZ = Math.sin(yawRad) * 0.38 * sideSign + Math.cos(yawRad) * 0.42;
            double px = player.getX() + sideX + (RNG.nextDouble() - 0.5) * 0.18;
            double py = player.getBodyY(0.55) + (RNG.nextDouble() - 0.5) * 0.28;
            double pz = player.getZ() + sideZ + (RNG.nextDouble() - 0.5) * 0.18;
            mc.world.addParticle(new DustParticleEffect(new Vector3f(r, g, b), 0.75f), px, py, pz, 0, 0.02, 0);
        }
    }

    /** Renders a minimalist SAO Sword Skill charge bar underneath the crosshair while holding right-click. */
    public static void renderChargeHud(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.currentScreen != null) return;
        if (!SaoLevelClient.isSwordSkillEnabled()) return;
        if (!charging && !charged) return;

        long now = System.currentTimeMillis();
        int sw = ctx.getScaledWindowWidth();
        int sh = ctx.getScaledWindowHeight();
        float cx = sw / 2f;
        float cy = sh / 2f + 11f;
        float barW = 24f;
        float barH = 2.0f;

        if (charging) {
            long elapsed = now - chargeStartMs;
            // Don't flicker on brief normal right-clicks
            if (elapsed < 80L) return;
            float progress = MathHelper.clamp(elapsed / (float) SaoSwordSkill.CHARGE_DURATION_MS, 0f, 1f);
            SaoDraw.rect(ctx, cx - barW / 2f - 0.6f, cy - 0.6f, barW + 1.2f, barH + 1.2f, 0x7016181C);
            SaoDraw.rect(ctx, cx - barW / 2f, cy, barW * progress, barH, 0xD8F2F6FA);
        } else {
            GlowState st = ACTIVE_GLOWS.get(mc.player.getUuid());
            if (st == null) return;
            float pulse = 0.72f + 0.28f * (float) Math.sin((now - st.activatedAtMs) / 90.0);
            int rgb = st.colorRgb;
            int core = 0xFF000000 | rgb;
            int halo = SaoDraw.withAlpha(core, 0.45f * pulse);
            SaoDraw.rect(ctx, cx - barW / 2f - 1.2f, cy - 1.0f, barW + 2.4f, barH + 2.0f, halo);
            SaoDraw.rect(ctx, cx - barW / 2f, cy, barW, barH, SaoDraw.withAlpha(0xFFFFFFFF, 0.90f * pulse));
            SaoDraw.diamond(ctx, cx, cy + barH / 2f, 2.4f, 2.4f, core);
        }
    }
}
