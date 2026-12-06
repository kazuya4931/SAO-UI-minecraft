package com.saoui.level;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SAO Player Cursor / Criminal state system:
 * - Default: Green (0)
 * - Attacking another player: Orange (1) for 5 Minecraft in-game days (120,000 ticks)
 * - Killing another player: Red (2) for 5 Minecraft in-game days (120,000 ticks)
 * Persisted in player NBT and synchronized to all connected clients.
 */
public final class SaoCursorLogic {
    private SaoCursorLogic() {}

    public static final int STATUS_GREEN = 0;
    public static final int STATUS_ORANGE = 1;
    public static final int STATUS_RED = 2;

    /** 5 Minecraft in-game days = 5 * 24,000 ticks = 120,000 ticks. */
    public static final int DURATION_TICKS = 5 * 24_000;

    private static long lastOverworldTimeOfDay = -1L;

    public static void resetServerTracker() {
        lastOverworldTimeOfDay = -1L;
    }

    /** Called when {@code attacker} damages another player: turns Orange (or refreshes Red) for 5 in-game days. */
    public static void onPlayerAttackedPlayer(MinecraftServer server, ServerPlayerEntity attacker) {
        SaoLevelHolder holder = (SaoLevelHolder) attacker;
        int prev = holder.saoui$getPkStatus();
        int next = Math.max(prev, STATUS_ORANGE);
        holder.saoui$setPkState(next, DURATION_TICKS);
        if (prev != next) {
            attacker.sendMessage(Text.translatable("saoui.cursor.msg.orange"), false);
            broadcastSingle(server, attacker.getUuid(), next);
        }
    }

    /** Called when {@code killer} kills another player: turns Red for 5 in-game days. */
    public static void onPlayerKilledPlayer(MinecraftServer server, ServerPlayerEntity killer) {
        SaoLevelHolder holder = (SaoLevelHolder) killer;
        int prev = holder.saoui$getPkStatus();
        holder.saoui$setPkState(STATUS_RED, DURATION_TICKS);
        if (prev != STATUS_RED) {
            killer.sendMessage(Text.translatable("saoui.cursor.msg.red"), false);
            broadcastSingle(server, killer.getUuid(), STATUS_RED);
        }
    }

    /** Decrements active Orange/Red timers each server tick (also accounts for sleeping night skips). */
    public static void tickServer(MinecraftServer server) {
        int step = 1;
        ServerWorld overworld = server.getOverworld();
        if (overworld != null) {
            long tod = overworld.getTimeOfDay();
            if (lastOverworldTimeOfDay >= 0L) {
                long diff = tod - lastOverworldTimeOfDay;
                if (diff > 1L && diff <= 24_000L) {
                    step = (int) diff;
                }
            }
            lastOverworldTimeOfDay = tod;
        }

        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            SaoLevelHolder holder = (SaoLevelHolder) player;
            int status = holder.saoui$getPkStatus();
            if (status <= STATUS_GREEN) continue;

            int rem = holder.saoui$getPkTicks() - step;
            if (rem <= 0) {
                holder.saoui$setPkState(STATUS_GREEN, 0);
                player.sendMessage(Text.translatable("saoui.cursor.msg.cleared"), false);
                broadcastSingle(server, player.getUuid(), STATUS_GREEN);
            } else {
                holder.saoui$setPkState(status, rem);
            }
        }
    }

    /** Sends every online player's current cursor status to {@code target}. */
    public static void syncAllTo(MinecraftServer server, ServerPlayerEntity target) {
        if (target.networkHandler == null || !ServerPlayNetworking.canSend(target, PlayerCursorPayload.ID)) return;
        Map<UUID, Integer> map = new HashMap<>();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            map.put(p.getUuid(), ((SaoLevelHolder) p).saoui$getPkStatus());
        }
        ServerPlayNetworking.send(target, PlayerCursorPayload.ID, new PlayerCursorPayload(map).toBuf());
    }

    /** Broadcasts a single player's cursor status to all online clients. */
    public static void broadcastSingle(MinecraftServer server, UUID playerUuid, int status) {
        PlayerCursorPayload payload = new PlayerCursorPayload(Map.of(playerUuid, status));
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p.networkHandler != null && ServerPlayNetworking.canSend(p, PlayerCursorPayload.ID)) {
                ServerPlayNetworking.send(p, PlayerCursorPayload.ID, payload.toBuf());
            }
        }
    }
}
