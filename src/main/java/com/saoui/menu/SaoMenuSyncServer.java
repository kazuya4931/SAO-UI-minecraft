package com.saoui.menu;

import com.saoui.menu.MenuStatePayloads.MenuSnapshot;
import com.saoui.menu.MenuStatePayloads.MenuStateS2CPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Server-side tracker broadcasting players' open SAO holographic menu states to nearby/connected clients. */
public final class SaoMenuSyncServer {
    private SaoMenuSyncServer() {}

    private static final Map<UUID, MenuSnapshot> OPEN_STATES = new HashMap<>();

    public static void clearAll() {
        OPEN_STATES.clear();
    }

    public static void updatePlayerState(MinecraftServer server, ServerPlayerEntity player, MenuSnapshot raw) {
        if (server == null || player == null) return;
        MenuSnapshot clean = raw != null ? raw.sanitized() : MenuStatePayloads.CLOSED;
        UUID id = player.getUuid();
        if (clean.open()) {
            OPEN_STATES.put(id, clean);
        } else {
            OPEN_STATES.remove(id);
        }
        broadcastSingle(server, id, clean);
    }

    public static void clearPlayerState(MinecraftServer server, ServerPlayerEntity player) {
        if (server == null || player == null) return;
        UUID id = player.getUuid();
        if (OPEN_STATES.remove(id) != null) {
            broadcastSingle(server, id, MenuStatePayloads.CLOSED);
        }
    }

    public static void syncAllTo(MinecraftServer server, ServerPlayerEntity target) {
        if (server == null || target == null || target.networkHandler == null) return;
        if (OPEN_STATES.isEmpty()) return;
        if (!ServerPlayNetworking.canSend(target, MenuStateS2CPayload.ID)) return;
        ServerPlayNetworking.send(target, MenuStateS2CPayload.ID, new MenuStateS2CPayload(new HashMap<>(OPEN_STATES)).toBuf());
    }

    private static void broadcastSingle(MinecraftServer server, UUID subjectUuid, MenuSnapshot state) {
        MenuStateS2CPayload payload = new MenuStateS2CPayload(Collections.singletonMap(subjectUuid, state));
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            if (recipient.networkHandler == null) continue;
            if (recipient.getUuid().equals(subjectUuid)) continue;
            if (ServerPlayNetworking.canSend(recipient, MenuStateS2CPayload.ID)) {
                ServerPlayNetworking.send(recipient, MenuStateS2CPayload.ID, payload.toBuf());
            }
        }
    }
}
