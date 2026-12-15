package com.saoui.combat;

import com.saoui.combat.SwordSkillPayloads.SwordSkillS2CPayload;
import com.saoui.config.SaoConfig;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.EggItem;
import net.minecraft.item.EnderPearlItem;
import net.minecraft.item.FireworkRocketItem;
import net.minecraft.item.FishingRodItem;
import net.minecraft.item.GoatHornItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.MiningToolItem;
import net.minecraft.item.PotionItem;
import net.minecraft.item.RangedWeaponItem;
import net.minecraft.item.ShieldItem;
import net.minecraft.item.SnowballItem;
import net.minecraft.item.SpyglassItem;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolItem;
import net.minecraft.item.TridentItem;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.UseAction;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Common weapon eligibility rules and server-side state manager for the SAO Sword Skill weapon charge:
 * holding right-click for 0.5s with bare hand or a melee weapon ignites a random single-color weapon
 * flash and boosts the next melee strike by 1.25x (stacking with vanilla critical hits).
 */
public final class SaoSwordSkill {
    private SaoSwordSkill() {}

    public static final long CHARGE_DURATION_MS = 500L;
    private static final long SERVER_TOLERANCE_MS = 100L;
    public static final float DAMAGE_MULTIPLIER = 1.25f;

    private static final class ServerState {
        long chargeStartMs;
        boolean charged;
        int colorRgb;
        int slot;
    }

    private static final Map<UUID, ServerState> STATES = new HashMap<>();

    /**
     * Returns true when {@code stack} represents melee attack intent:
     * bare hand, sword, axe, pickaxe, shovel, hoe, or other melee weapons with attack damage.
     * Excludes bows, crossbows, tridents, throwables, food, potions, shields, etc.
     */
    public static boolean isEligibleWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return true;
        }
        Item item = stack.getItem();
        if (item instanceof RangedWeaponItem
                || item instanceof TridentItem
                || item instanceof ShieldItem
                || item instanceof FishingRodItem
                || item instanceof SnowballItem
                || item instanceof EggItem
                || item instanceof EnderPearlItem
                || item instanceof PotionItem
                || item instanceof FireworkRocketItem
                || item instanceof SpyglassItem
                || item instanceof GoatHornItem
                || item.isFood()) {
            return false;
        }
        if (stack.getUseAction() != UseAction.NONE) {
            return false;
        }
        if (item instanceof SwordItem || item instanceof MiningToolItem || item instanceof ToolItem) {
            return true;
        }
        return stack.getAttributeModifiers(EquipmentSlot.MAINHAND).containsKey(EntityAttributes.GENERIC_ATTACK_DAMAGE);
    }

    private static int sanitizeColor(int rgb) {
        int clean = rgb & 0xFFFFFF;
        return clean == 0 ? 0xFFF280 : clean;
    }

    public static void handleAction(MinecraftServer server, ServerPlayerEntity player, int action, int colorRgb) {
        if (server == null || player == null) return;
        if (!SaoConfig.get().enableSwordSkill) {
            clearPlayer(server, player);
            return;
        }
        UUID id = player.getUuid();
        long now = System.currentTimeMillis();

        switch (action) {
            case SwordSkillPayloads.ACTION_START_CHARGE -> {
                if (player.isSpectator() || !player.isAlive() || !isEligibleWeapon(player.getMainHandStack())) {
                    clearPlayer(server, player);
                    return;
                }
                ServerState st = STATES.computeIfAbsent(id, k -> new ServerState());
                boolean wasCharged = st.charged;
                st.chargeStartMs = now;
                st.charged = false;
                st.colorRgb = 0;
                st.slot = player.getInventory().selectedSlot;
                if (wasCharged) {
                    broadcastSingle(server, id, 0);
                }
            }
            case SwordSkillPayloads.ACTION_ACTIVATE -> {
                if (player.isSpectator() || !player.isAlive() || !isEligibleWeapon(player.getMainHandStack())) {
                    clearPlayer(server, player);
                    return;
                }
                ServerState st = STATES.get(id);
                if (st == null || st.chargeStartMs <= 0L) {
                    return;
                }
                if (st.slot != player.getInventory().selectedSlot) {
                    clearPlayer(server, player);
                    return;
                }
                if ((now - st.chargeStartMs) < (CHARGE_DURATION_MS - SERVER_TOLERANCE_MS)) {
                    return;
                }
                st.charged = true;
                st.colorRgb = sanitizeColor(colorRgb);
                broadcastSingle(server, id, st.colorRgb);
            }
            case SwordSkillPayloads.ACTION_CLEAR -> clearPlayer(server, player);
            default -> {}
        }
    }

    /**
     * Consumes an active Sword Skill charge on a direct melee attack by {@code attacker},
     * spawning a colored impact flash on {@code target} and returning {@link #DAMAGE_MULTIPLIER} (1.25f).
     */
    public static float consumeMeleeMultiplier(ServerPlayerEntity attacker, LivingEntity target) {
        if (attacker == null) return 1.0f;
        if (!SaoConfig.get().enableSwordSkill) {
            clearPlayer(attacker.getServer(), attacker);
            return 1.0f;
        }
        UUID id = attacker.getUuid();
        ServerState st = STATES.get(id);
        if (st == null || !st.charged) return 1.0f;
        if (!isEligibleWeapon(attacker.getMainHandStack()) || st.slot != attacker.getInventory().selectedSlot) {
            clearPlayer(attacker.getServer(), attacker);
            return 1.0f;
        }

        int rgb = st.colorRgb;
        STATES.remove(id);
        MinecraftServer server = attacker.getServer();
        if (server != null) {
            broadcastSingle(server, id, 0);
        }

        if (target != null && target.getWorld() instanceof ServerWorld sw) {
            float r = ((rgb >> 16) & 0xFF) / 255f;
            float g = ((rgb >> 8) & 0xFF) / 255f;
            float b = (rgb & 0xFF) / 255f;
            DustParticleEffect dust = new DustParticleEffect(new Vector3f(r, g, b), 1.35f);
            sw.spawnParticles(dust, target.getX(), target.getBodyY(0.55), target.getZ(),
                    16, target.getWidth() * 0.45, target.getHeight() * 0.35, target.getWidth() * 0.45, 0.08);
            sw.playSound(null, target.getX(), target.getY(), target.getZ(),
                    SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, SoundCategory.PLAYERS, 0.75f, 1.35f);
        }
        return DAMAGE_MULTIPLIER;
    }

    public static void clearPlayer(MinecraftServer server, ServerPlayerEntity player) {
        if (player == null) return;
        ServerState removed = STATES.remove(player.getUuid());
        if (removed != null && removed.charged && server != null) {
            broadcastSingle(server, player.getUuid(), 0);
        }
    }

    public static void clearAll() {
        STATES.clear();
    }

    public static void clearAllAndBroadcast(MinecraftServer server) {
        if (STATES.isEmpty()) return;
        Map<UUID, Integer> clears = new HashMap<>();
        for (Map.Entry<UUID, ServerState> en : STATES.entrySet()) {
            if (en.getValue().charged) {
                clears.put(en.getKey(), 0);
            }
        }
        STATES.clear();
        if (server == null || clears.isEmpty()) return;
        SwordSkillS2CPayload payload = new SwordSkillS2CPayload(clears);
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p != null && !p.isDisconnected() && p.networkHandler != null
                    && ServerPlayNetworking.canSend(p, SwordSkillS2CPayload.ID)) {
                ServerPlayNetworking.send(p, SwordSkillS2CPayload.ID, payload.toBuf());
            }
        }
    }

    public static void tickServer(MinecraftServer server) {
        if (server == null || STATES.isEmpty()) return;
        if (!SaoConfig.get().enableSwordSkill) {
            clearAllAndBroadcast(server);
            return;
        }
        Iterator<Map.Entry<UUID, ServerState>> it = STATES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, ServerState> en = it.next();
            UUID id = en.getKey();
            ServerState st = en.getValue();
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(id);
            boolean invalid = p == null
                    || p.isDisconnected()
                    || !p.isAlive()
                    || p.isSpectator()
                    || p.getInventory().selectedSlot != st.slot
                    || !isEligibleWeapon(p.getMainHandStack());
            if (invalid) {
                boolean wasCharged = st.charged;
                it.remove();
                if (wasCharged) {
                    broadcastSingle(server, id, 0);
                }
            }
        }
    }

    public static void syncAllTo(MinecraftServer server, ServerPlayerEntity viewer) {
        if (server == null || viewer == null || viewer.networkHandler == null) return;
        if (!ServerPlayNetworking.canSend(viewer, SwordSkillS2CPayload.ID)) return;
        Map<UUID, Integer> snapshot = new HashMap<>();
        for (Map.Entry<UUID, ServerState> en : STATES.entrySet()) {
            if (en.getValue().charged && en.getValue().colorRgb != 0) {
                snapshot.put(en.getKey(), en.getValue().colorRgb);
            }
        }
        if (!snapshot.isEmpty()) {
            ServerPlayNetworking.send(viewer, SwordSkillS2CPayload.ID, new SwordSkillS2CPayload(snapshot).toBuf());
        }
    }

    private static void broadcastSingle(MinecraftServer server, UUID playerId, int colorRgb) {
        SwordSkillS2CPayload payload = new SwordSkillS2CPayload(Map.of(playerId, colorRgb & 0xFFFFFF));
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p != null && !p.isDisconnected() && p.networkHandler != null
                    && ServerPlayNetworking.canSend(p, SwordSkillS2CPayload.ID)) {
                ServerPlayNetworking.send(p, SwordSkillS2CPayload.ID, payload.toBuf());
            }
        }
    }
}
