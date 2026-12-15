package com.saoui.network;

import com.saoui.combat.SaoSwordSkill;
import com.saoui.combat.SwordSkillPayloads;
import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.config.SaoConfigUpdatePayload;
import com.saoui.fx.BossCelebrationPayload;
import com.saoui.fx.LastAttackPayload;
import com.saoui.level.PlayerCursorPayload;
import com.saoui.level.SaoLevelLogic;
import com.saoui.level.SaoLevelPayload;
import com.saoui.menu.MenuStatePayloads;
import com.saoui.menu.SaoMenuSyncServer;
import com.saoui.party.PartyPayloads;
import com.saoui.party.SaoPartyManager;
import net.minecraft.network.ClientConnection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Forge 1.20.1 SimpleChannel networking for SAO UI.
 * Both client and server version predicates accept absent/vanilla peers so the mod works
 * seamlessly client-only on vanilla servers and allows vanilla clients to join modded servers.
 */
public final class SaoNetwork {
    private SaoNetwork() {}

    private static final String PROTOCOL_VERSION = "4.9.2";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new Identifier("saoui", "main"),
            () -> PROTOCOL_VERSION,
            v -> true,
            v -> true
    );

    private static boolean registered = false;

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        int id = 0;

        // S2C packets
        CHANNEL.registerMessage(id++, SaoConfigSyncPayload.class,
                SaoConfigSyncPayload::write, SaoConfigSyncPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleConfigSync(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, SaoLevelPayload.class,
                SaoLevelPayload::write, SaoLevelPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleLevel(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, PlayerCursorPayload.class,
                PlayerCursorPayload::write, PlayerCursorPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleCursor(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, PartyPayloads.PartySyncPayload.class,
                PartyPayloads.PartySyncPayload::write, PartyPayloads.PartySyncPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handlePartySync(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, PartyPayloads.PartyInvitePayload.class,
                PartyPayloads.PartyInvitePayload::write, PartyPayloads.PartyInvitePayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handlePartyInvite(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, BossCelebrationPayload.class,
                BossCelebrationPayload::write, BossCelebrationPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleBossCelebration(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, LastAttackPayload.class,
                LastAttackPayload::write, LastAttackPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleLastAttack(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, MenuStatePayloads.MenuStateS2CPayload.class,
                MenuStatePayloads.MenuStateS2CPayload::write, MenuStatePayloads.MenuStateS2CPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleMenuState(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, SwordSkillPayloads.SwordSkillS2CPayload.class,
                SwordSkillPayloads.SwordSkillS2CPayload::write, SwordSkillPayloads.SwordSkillS2CPayload::fromBuf,
                (msg, ctxSup) -> handleS2C(ctxSup, () -> SaoClientPacketHandler.handleSwordSkill(msg)),
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        // C2S packets
        CHANNEL.registerMessage(id++, PartyPayloads.PartyActionPayload.class,
                PartyPayloads.PartyActionPayload::write, PartyPayloads.PartyActionPayload::fromBuf,
                (msg, ctxSup) -> handleC2S(ctxSup, (server, player) ->
                        SaoPartyManager.handleAction(server, player, msg.action(), msg.targetName())),
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, MenuStatePayloads.MenuStateC2SPayload.class,
                MenuStatePayloads.MenuStateC2SPayload::write, MenuStatePayloads.MenuStateC2SPayload::fromBuf,
                (msg, ctxSup) -> handleC2S(ctxSup, (server, player) ->
                        SaoMenuSyncServer.updatePlayerState(server, player, msg.state())),
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, SaoConfigUpdatePayload.class,
                SaoConfigUpdatePayload::write, SaoConfigUpdatePayload::fromBuf,
                (msg, ctxSup) -> handleC2S(ctxSup, (server, player) ->
                        SaoLevelLogic.handleServerConfigUpdate(server, player, msg)),
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, SwordSkillPayloads.SwordSkillC2SPayload.class,
                SwordSkillPayloads.SwordSkillC2SPayload::write, SwordSkillPayloads.SwordSkillC2SPayload::fromBuf,
                (msg, ctxSup) -> handleC2S(ctxSup, (server, player) ->
                        SaoSwordSkill.handleAction(server, player, msg.action(), msg.colorRgb())),
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    @FunctionalInterface
    private interface ServerHandler {
        void handle(MinecraftServer server, ServerPlayerEntity player);
    }

    private static void handleS2C(Supplier<NetworkEvent.Context> ctxSup, DistExecutor.SafeRunnable clientTask) {
        NetworkEvent.Context ctx = ctxSup.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> clientTask));
        ctx.setPacketHandled(true);
    }

    private static void handleC2S(Supplier<NetworkEvent.Context> ctxSup, ServerHandler handler) {
        NetworkEvent.Context ctx = ctxSup.get();
        ctx.enqueueWork(() -> {
            ServerPlayerEntity sender = ctx.getSender();
            if (sender != null && sender.getServer() != null) {
                handler.handle(sender.getServer(), sender);
            }
        });
        ctx.setPacketHandled(true);
    }

    public static boolean canSendToClient(ServerPlayerEntity player) {
        if (player == null || player.isDisconnected() || player.networkHandler == null) {
            return false;
        }
        ClientConnection conn = player.networkHandler.connection;
        return conn != null && conn.isOpen() && (conn.isLocal() || CHANNEL.isRemotePresent(conn));
    }

    public static boolean sendToClient(ServerPlayerEntity player, Object message) {
        if (!canSendToClient(player)) {
            return false;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
        return true;
    }
}
