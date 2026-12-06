package com.saoui.menu;

import com.saoui.config.SaoConfig;
import com.saoui.level.SaoLevelClient;
import com.saoui.menu.MenuStatePayloads.MenuSnapshot;
import com.saoui.menu.MenuStatePayloads.MenuStateC2SPayload;
import com.saoui.menu.MenuStatePayloads.RowEntry;
import com.saoui.screen.SaoMenuScreen;
import com.saoui.screen.SaoPartyDialogScreen;
import com.saoui.screen.SaoSettingsScreen;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Client-side state tracker for all players' 3D curved SAO menu holograms.
 * Tracks both the local player (for instant third-person preview & server sync)
 * and remote players synchronized from the server.
 */
public final class SaoMenuHologramClient {
    private SaoMenuHologramClient() {}

    public static final long CLOSE_FADE_MS = 180L;

    public static final class VisualState {
        public MenuSnapshot current = MenuStatePayloads.CLOSED;
        public MenuSnapshot rendered = MenuStatePayloads.CLOSED;
        public long openMs;
        public long closeMs;
        public long catChangeMs;
        public long sub2ChangeMs;
        public long sub3ChangeMs;
        public long dialogChangeMs;
        public float smoothedYaw;
        public boolean yawInitialized;

        public void apply(MenuSnapshot next, long now) {
            MenuSnapshot clean = next != null ? next.sanitized() : MenuStatePayloads.CLOSED;
            boolean wasOpen = current.open();
            boolean nowOpen = clean.open();

            if (!wasOpen && nowOpen) {
                openMs = now;
                catChangeMs = now;
                sub2ChangeMs = now;
                sub3ChangeMs = now;
                dialogChangeMs = now;
                smoothedYaw = clean.yaw();
                yawInitialized = true;
            } else if (wasOpen && !nowOpen) {
                closeMs = now;
            } else if (nowOpen) {
                if (clean.activeCat() != current.activeCat()) {
                    catChangeMs = now;
                    sub2ChangeMs = now;
                    sub3ChangeMs = now;
                }
                if (clean.subDepth() >= 2 && (current.subDepth() < 2 || clean.l3Rows() != current.l3Rows())) {
                    sub2ChangeMs = now;
                }
                if (clean.subDepth() >= 3 && (current.subDepth() < 3 || clean.l4Rows() != current.l4Rows())) {
                    sub3ChangeMs = now;
                }
                if (clean.dialogKind() != current.dialogKind() && clean.dialogKind() > 0) {
                    dialogChangeMs = now;
                }
            }

            current = clean;
            if (nowOpen) {
                rendered = clean;
            }
        }

        public float masterAlpha(long now) {
            if (current.open()) {
                return 1f;
            }
            if (!rendered.open()) {
                return 0f;
            }
            float t = (now - closeMs) / (float) CLOSE_FADE_MS;
            if (t >= 1f) return 0f;
            float u = 1f - MathHelper.clamp(t, 0f, 1f);
            return u * u;
        }

        public boolean isExpired(long now) {
            return !current.open() && (!rendered.open() || now - closeMs >= CLOSE_FADE_MS + 40L);
        }
    }

    private static final Map<UUID, VisualState> STATES = new HashMap<>();
    private static MenuSnapshot lastSentLocal = MenuStatePayloads.CLOSED;
    private static boolean hasSentInitial = false;

    public static void reset() {
        STATES.clear();
        lastSentLocal = MenuStatePayloads.CLOSED;
        hasSentInitial = false;
    }

    public static Map<UUID, VisualState> getStates() {
        return STATES;
    }

    /** Applies server-broadcast menu states for remote players. */
    public static void applyServerUpdate(Map<UUID, MenuSnapshot> incoming) {
        if (incoming == null || incoming.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        UUID selfId = mc.player != null ? mc.player.getUuid() : null;
        long now = System.currentTimeMillis();

        for (Map.Entry<UUID, MenuSnapshot> en : incoming.entrySet()) {
            UUID id = en.getKey();
            if (id == null || id.equals(selfId)) continue;
            MenuSnapshot snap = en.getValue() != null ? en.getValue() : MenuStatePayloads.CLOSED;
            VisualState vs = STATES.get(id);
            if (vs == null) {
                if (!snap.open()) continue;
                vs = new VisualState();
                STATES.put(id, vs);
            }
            vs.apply(snap, now);
        }
    }

    /** Captures and updates the local player's live menu state (also called during render when paused in SP). */
    public static void syncLocal(MinecraftClient mc, boolean allowNetworkSend) {
        if (mc == null || mc.player == null || mc.world == null) return;
        MenuSnapshot snap = captureLocalSnapshot(mc);
        UUID selfId = mc.player.getUuid();
        long now = System.currentTimeMillis();

        VisualState vs = STATES.get(selfId);
        if (vs == null) {
            if (snap.open()) {
                vs = new VisualState();
                vs.apply(snap, now);
                STATES.put(selfId, vs);
            }
        } else if (!snap.sameVisualState(vs.current)) {
            vs.apply(snap, now);
        }

        if (allowNetworkSend && (!hasSentInitial || !snap.sameVisualState(lastSentLocal))) {
            if (ClientPlayNetworking.canSend(MenuStateC2SPayload.ID)) {
                ClientPlayNetworking.send(MenuStateC2SPayload.ID, new MenuStateC2SPayload(snap).toBuf());
                lastSentLocal = snap;
                hasSentInitial = true;
            }
        }
    }

    public static void tick(MinecraftClient mc) {
        if (mc == null || mc.world == null || mc.player == null) {
            reset();
            return;
        }
        syncLocal(mc, true);

        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, VisualState>> it = STATES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, VisualState> en = it.next();
            if (en.getValue().isExpired(now)) {
                it.remove();
            }
        }
    }

    private static MenuSnapshot captureLocalSnapshot(MinecraftClient mc) {
        Screen s = mc.currentScreen;
        if (s == null || mc.player == null) {
            return MenuStatePayloads.CLOSED;
        }
        float yaw = mc.player.getYaw();
        boolean hideText = !SaoConfig.get().showWorldMenuHologramText;
        if (s instanceof SaoMenuScreen saoMenu) {
            return saoMenu.captureHologramSnapshot(mc.player);
        }
        if (s instanceof SaoPartyDialogScreen partyDlg) {
            return new MenuSnapshot(
                    true, -1, 0, 0, 1, 0, 0, 0, yaw, hideText,
                    List.of(), List.of(), List.of(), 0, 0,
                    "", List.of(),
                    partyDlg.getDialogTitleText(), partyDlg.getDialogBodyText()
            ).sanitized();
        }
        if (s instanceof SaoSettingsScreen settingsScreen) {
            return settingsScreen.captureHologramSnapshot(mc.player);
        }
        if (s instanceof InventoryScreen) {
            // Opening player inventory shows the iconic anime equipment card + circles + items list
            List<RowEntry> invL2 = List.of(
                    new RowEntry(MenuStatePayloads.encodeKey("saoui.menu.stats"), "", MenuStatePayloads.ICON_STAT_LV, 0),
                    new RowEntry(MenuStatePayloads.encodeKey("saoui.menu.items"), "", MenuStatePayloads.ICON_ITEMS, RowEntry.FLAG_HIGHLIGHT),
                    new RowEntry(MenuStatePayloads.encodeKey("saoui.menu.quests"), "", MenuStatePayloads.ICON_QUESTS, 0)
            );
            ItemStack main = mc.player.getMainHandStack();
            String cardTitle = MenuStatePayloads.encodeKey("saoui.equip.mainhand");
            List<String> cardLines = new ArrayList<>();
            cardLines.add(main.isEmpty() ? MenuStatePayloads.encodeKey("saoui.equip.empty") : main.getName().getString());
            cardLines.add("LV " + SaoLevelClient.getDisplayLevel(mc.player)
                    + "  HP " + (int) Math.ceil(mc.player.getHealth()) + "/" + (int) Math.ceil(mc.player.getMaxHealth()));
            return new MenuSnapshot(
                    true, 0, 1, 4, 0, invL2.size(), 0, 0, yaw, hideText,
                    invL2, List.of(), List.of(), 0, 0,
                    cardTitle, cardLines, "", ""
            ).sanitized();
        }
        return MenuStatePayloads.CLOSED;
    }
}
