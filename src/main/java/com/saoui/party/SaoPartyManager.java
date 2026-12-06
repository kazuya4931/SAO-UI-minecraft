package com.saoui.party;

import com.mojang.brigadier.CommandDispatcher;
import com.saoui.config.SaoConfig;
import com.saoui.level.SaoLevelHolder;
import com.saoui.party.PartyPayloads.MemberInfo;
import com.saoui.party.PartyPayloads.PartyInvitePayload;
import com.saoui.party.PartyPayloads.PartySyncPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side manager for multiplayer SAO parties: invitations, kick, leader transfer,
 * friendly-fire teammate lookup, range-based SAO XP sharing, and live teammate HP synchronization.
 */
public final class SaoPartyManager {
    private SaoPartyManager() {}

    public static final int MAX_PARTY_SIZE = 6;
    private static final long INVITE_TIMEOUT_MS = 60_000L;

    private static final class Party {
        final UUID id;
        UUID leader;
        final List<UUID> members = new ArrayList<>();
        final Map<UUID, String> memberNames = new HashMap<>();
        boolean friendlyFireProtection;
        boolean xpShare;

        Party(UUID leader, String leaderName) {
            this.id = UUID.randomUUID();
            this.leader = leader;
            this.members.add(leader);
            if (leaderName != null && !leaderName.isEmpty()) {
                this.memberNames.put(leader, leaderName);
            }
            SaoConfig cfg = SaoConfig.get();
            this.friendlyFireProtection = cfg.partyFriendlyFireProtection;
            this.xpShare = cfg.partyXpShare;
        }

        Party(SaoPartyState.SavedParty saved) {
            this.id = saved.id();
            this.leader = saved.leader();
            this.members.addAll(saved.members());
            this.memberNames.putAll(saved.memberNames());
            this.friendlyFireProtection = saved.friendlyFireProtection();
            this.xpShare = saved.xpShare();
        }
    }

    private record PendingInvite(UUID partyId, UUID inviterUuid, String inviterName, long expiresAtMs) {}

    private static final Map<UUID, Party> PLAYER_PARTY = new HashMap<>();
    private static final Map<UUID, PendingInvite> PENDING_INVITES = new HashMap<>();

    public static void clearAll() {
        PLAYER_PARTY.clear();
        PENDING_INVITES.clear();
    }

    /** Restores persisted parties from Overworld {@link SaoPartyState} when the server starts. */
    public static void loadFromServer(MinecraftServer server) {
        clearAll();
        SaoPartyState state = SaoPartyState.get(server);
        if (state == null) return;
        for (SaoPartyState.SavedParty saved : state.getParties()) {
            if (saved == null || saved.members().isEmpty()) continue;
            Party party = new Party(saved);
            for (UUID uid : party.members) {
                PLAYER_PARTY.put(uid, party);
            }
        }
    }

    /** Saves all current parties into Overworld {@link SaoPartyState} so they survive restarts. */
    public static void saveToServer(MinecraftServer server) {
        SaoPartyState state = SaoPartyState.get(server);
        if (state == null) return;
        Set<Party> unique = new HashSet<>(PLAYER_PARTY.values());
        List<SaoPartyState.SavedParty> snapshot = new ArrayList<>(unique.size());
        for (Party p : unique) {
            if (p.members.isEmpty()) continue;
            snapshot.add(new SaoPartyState.SavedParty(
                    p.id,
                    p.leader,
                    List.copyOf(p.members),
                    new HashMap<>(p.memberNames),
                    p.friendlyFireProtection,
                    p.xpShare
            ));
        }
        state.setParties(snapshot);
    }

    /** Returns true if {@code a} and {@code b} are distinct players currently in the same party. */
    public static boolean areTeammates(UUID a, UUID b) {
        if (a == null || b == null || a.equals(b)) return false;
        Party pa = PLAYER_PARTY.get(a);
        return pa != null && pa == PLAYER_PARTY.get(b);
    }

    /** Returns true if {@code a} and {@code b} are teammates in a party with friendly-fire protection enabled. */
    public static boolean isFriendlyFireProtected(UUID a, UUID b) {
        if (a == null || b == null || a.equals(b)) return false;
        Party pa = PLAYER_PARTY.get(a);
        return pa != null && pa == PLAYER_PARTY.get(b) && pa.friendlyFireProtection;
    }

    /**
     * Shares SAO XP earned by {@code earner} with alive, non-spectator party teammates in the same
     * dimension within {@link SaoConfig#partyXpShareRange} blocks when this party has XP sharing enabled.
     */
    public static void shareSaoXp(ServerPlayerEntity earner, int amount) {
        if (amount <= 0) return;
        SaoConfig cfg = SaoConfig.get();
        if (!cfg.enableSaoLevelSystem) return;

        Party party = PLAYER_PARTY.get(earner.getUuid());
        if (party == null || !party.xpShare || party.members.size() < 2) return;

        MinecraftServer server = earner.getServer();
        if (server == null) return;

        double maxRangeSq = cfg.partyXpShareRange * cfg.partyXpShareRange;
        int sharedXp = Math.max(1, Math.round(amount * 0.75f));

        for (UUID uid : party.members) {
            if (uid.equals(earner.getUuid())) continue;
            ServerPlayerEntity mate = server.getPlayerManager().getPlayer(uid);
            if (mate == null || !mate.isAlive() || mate.isSpectator()) continue;
            if (mate.getWorld() != earner.getWorld()) continue;
            if (mate.squaredDistanceTo(earner) <= maxRangeSq) {
                ((SaoLevelHolder) mate).saoui$addXp(sharedXp);
            }
        }
    }

    public static void handleAction(MinecraftServer server, ServerPlayerEntity player, int action, String targetName) {
        switch (action) {
            case PartyPayloads.ACTION_CREATE -> createParty(server, player);
            case PartyPayloads.ACTION_INVITE -> {
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(targetName);
                if (target == null) {
                    player.sendMessage(Text.translatable("saoui.party.msg.not_found", targetName), false);
                } else {
                    invitePlayer(server, player, target);
                }
            }
            case PartyPayloads.ACTION_ACCEPT -> acceptInvite(server, player);
            case PartyPayloads.ACTION_DECLINE -> declineInvite(server, player);
            case PartyPayloads.ACTION_LEAVE -> leaveParty(server, player);
            case PartyPayloads.ACTION_DISSOLVE -> dissolveParty(server, player);
            case PartyPayloads.ACTION_KICK -> kickMemberByName(server, player, targetName);
            case PartyPayloads.ACTION_TRANSFER -> transferLeaderByName(server, player, targetName);
            case PartyPayloads.ACTION_SET_FRIENDLY_FIRE ->
                    setPartyFriendlyFire(server, player, "1".equals(targetName) || "true".equalsIgnoreCase(targetName));
            case PartyPayloads.ACTION_SET_XP_SHARE ->
                    setPartyXpShare(server, player, "1".equals(targetName) || "true".equalsIgnoreCase(targetName));
            default -> {}
        }
    }

    /** Leader-only toggle for this party's friendly-fire protection. */
    public static void setPartyFriendlyFire(MinecraftServer server, ServerPlayerEntity player, boolean enabled) {
        Party party = PLAYER_PARTY.get(player.getUuid());
        if (party == null) {
            player.sendMessage(Text.translatable("saoui.party.msg.not_leader_settings"), false);
            sendEmptySync(player);
            return;
        }
        if (!party.leader.equals(player.getUuid())) {
            player.sendMessage(Text.translatable("saoui.party.msg.not_leader_settings"), false);
            syncParty(server, party);
            return;
        }
        if (party.friendlyFireProtection != enabled) {
            party.friendlyFireProtection = enabled;
            saveToServer(server);
            broadcastMessage(server, party, Text.translatable(
                    "saoui.party.msg.friendly_fire_changed",
                    Text.translatable(enabled ? "saoui.settings.on" : "saoui.settings.off")));
        }
        syncParty(server, party);
    }

    /** Leader-only toggle for this party's SAO XP sharing. */
    public static void setPartyXpShare(MinecraftServer server, ServerPlayerEntity player, boolean enabled) {
        Party party = PLAYER_PARTY.get(player.getUuid());
        if (party == null) {
            player.sendMessage(Text.translatable("saoui.party.msg.not_leader_settings"), false);
            sendEmptySync(player);
            return;
        }
        if (!party.leader.equals(player.getUuid())) {
            player.sendMessage(Text.translatable("saoui.party.msg.not_leader_settings"), false);
            syncParty(server, party);
            return;
        }
        if (party.xpShare != enabled) {
            party.xpShare = enabled;
            saveToServer(server);
            broadcastMessage(server, party, Text.translatable(
                    "saoui.party.msg.xp_share_changed",
                    Text.translatable(enabled ? "saoui.settings.on" : "saoui.settings.off")));
        }
        syncParty(server, party);
    }

    public static void createParty(MinecraftServer server, ServerPlayerEntity player) {
        if (PLAYER_PARTY.containsKey(player.getUuid())) {
            player.sendMessage(Text.translatable("saoui.party.msg.already_in"), false);
            syncParty(server, PLAYER_PARTY.get(player.getUuid()));
            return;
        }
        Party party = new Party(player.getUuid(), player.getName().getString());
        PLAYER_PARTY.put(player.getUuid(), party);
        saveToServer(server);
        player.sendMessage(Text.translatable("saoui.party.msg.created"), false);
        syncParty(server, party);
    }

    public static void invitePlayer(MinecraftServer server, ServerPlayerEntity inviter, ServerPlayerEntity target) {
        if (inviter.getUuid().equals(target.getUuid())) {
            inviter.sendMessage(Text.translatable("saoui.party.msg.self_invite"), false);
            return;
        }
        Party party = PLAYER_PARTY.get(inviter.getUuid());
        if (party == null) {
            party = new Party(inviter.getUuid(), inviter.getName().getString());
            PLAYER_PARTY.put(inviter.getUuid(), party);
            saveToServer(server);
            syncParty(server, party);
        } else if (!party.leader.equals(inviter.getUuid())) {
            inviter.sendMessage(Text.translatable("saoui.party.msg.not_leader"), false);
            return;
        }
        if (party.members.size() >= MAX_PARTY_SIZE) {
            inviter.sendMessage(Text.translatable("saoui.party.msg.full"), false);
            return;
        }
        if (PLAYER_PARTY.containsKey(target.getUuid())) {
            inviter.sendMessage(Text.translatable("saoui.party.msg.target_in_party", target.getName().getString()), false);
            return;
        }

        String inviterName = inviter.getName().getString();
        PENDING_INVITES.put(target.getUuid(), new PendingInvite(
                party.id, inviter.getUuid(), inviterName, System.currentTimeMillis() + INVITE_TIMEOUT_MS));

        boolean sentPacket = sendInvitePacket(target, inviterName);
        inviter.sendMessage(Text.translatable("saoui.party.msg.invited", target.getName().getString()), false);

        if (!sentPacket) {
            MutableText acceptBtn = Text.translatable("saoui.party.chat.accept")
                    .formatted(Formatting.GREEN, Formatting.BOLD)
                    .styled(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/party accept")));
            MutableText declineBtn = Text.translatable("saoui.party.chat.decline")
                    .formatted(Formatting.RED, Formatting.BOLD)
                    .styled(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/party decline")));
            MutableText inviteLine = Text.translatable("saoui.party.msg.invite_received", inviterName)
                    .append(Text.literal("  "))
                    .append(acceptBtn)
                    .append(Text.literal(" "))
                    .append(declineBtn);
            target.sendMessage(inviteLine, false);
        }
    }

    public static void acceptInvite(MinecraftServer server, ServerPlayerEntity target) {
        PendingInvite inv = PENDING_INVITES.remove(target.getUuid());
        sendInvitePacket(target, "");
        if (inv == null || System.currentTimeMillis() > inv.expiresAtMs) {
            target.sendMessage(Text.translatable("saoui.party.msg.no_invite"), false);
            return;
        }
        if (PLAYER_PARTY.containsKey(target.getUuid())) {
            target.sendMessage(Text.translatable("saoui.party.msg.already_in"), false);
            return;
        }
        Party party = findPartyById(inv.partyId);
        if (party == null) {
            target.sendMessage(Text.translatable("saoui.party.msg.expired"), false);
            return;
        }
        if (party.members.size() >= MAX_PARTY_SIZE) {
            target.sendMessage(Text.translatable("saoui.party.msg.full"), false);
            return;
        }

        party.members.add(target.getUuid());
        party.memberNames.put(target.getUuid(), target.getName().getString());
        PLAYER_PARTY.put(target.getUuid(), party);
        saveToServer(server);
        broadcastMessage(server, party, Text.translatable("saoui.party.msg.joined", target.getName().getString()));
        syncParty(server, party);
    }

    public static void declineInvite(MinecraftServer server, ServerPlayerEntity target) {
        PendingInvite inv = PENDING_INVITES.remove(target.getUuid());
        sendInvitePacket(target, "");
        if (inv == null) return;
        target.sendMessage(Text.translatable("saoui.party.msg.declined_self", inv.inviterName), false);
        ServerPlayerEntity inviter = server.getPlayerManager().getPlayer(inv.inviterUuid);
        if (inviter != null) {
            inviter.sendMessage(Text.translatable("saoui.party.msg.declined_other", target.getName().getString()), false);
        }
    }

    public static void kickMemberByName(MinecraftServer server, ServerPlayerEntity leader, String targetName) {
        ServerPlayerEntity target = server.getPlayerManager().getPlayer(targetName);
        if (target != null) {
            kickMember(server, leader, target);
            return;
        }
        // Allow leader to kick an offline persisted teammate by cached username
        Party party = PLAYER_PARTY.get(leader.getUuid());
        if (party == null || !party.leader.equals(leader.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_leader_manage"), false);
            return;
        }
        UUID offlineId = null;
        String matchedName = targetName;
        for (UUID uid : party.members) {
            String cached = party.memberNames.get(uid);
            if (cached != null && cached.equalsIgnoreCase(targetName)) {
                offlineId = uid;
                matchedName = cached;
                break;
            }
        }
        if (offlineId == null) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_found", targetName), false);
            return;
        }
        if (offlineId.equals(leader.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.cannot_self_target"), false);
            return;
        }
        party.members.remove(offlineId);
        party.memberNames.remove(offlineId);
        PLAYER_PARTY.remove(offlineId);
        saveToServer(server);
        broadcastMessage(server, party, Text.translatable("saoui.party.msg.kicked_other", matchedName));
        syncParty(server, party);
    }

    public static void kickMember(MinecraftServer server, ServerPlayerEntity leader, ServerPlayerEntity target) {
        Party party = PLAYER_PARTY.get(leader.getUuid());
        if (party == null || !party.leader.equals(leader.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_leader_manage"), false);
            return;
        }
        if (leader.getUuid().equals(target.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.cannot_self_target"), false);
            return;
        }
        if (!party.members.contains(target.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_in_your_party", target.getName().getString()), false);
            return;
        }

        party.members.remove(target.getUuid());
        party.memberNames.remove(target.getUuid());
        PLAYER_PARTY.remove(target.getUuid());
        saveToServer(server);
        sendEmptySync(target);
        target.sendMessage(Text.translatable("saoui.party.msg.kicked_self", leader.getName().getString()), false);
        broadcastMessage(server, party, Text.translatable("saoui.party.msg.kicked_other", target.getName().getString()));
        syncParty(server, party);
    }

    public static void transferLeaderByName(MinecraftServer server, ServerPlayerEntity leader, String targetName) {
        ServerPlayerEntity target = server.getPlayerManager().getPlayer(targetName);
        if (target == null) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_found", targetName), false);
            return;
        }
        transferLeader(server, leader, target);
    }

    public static void transferLeader(MinecraftServer server, ServerPlayerEntity leader, ServerPlayerEntity target) {
        Party party = PLAYER_PARTY.get(leader.getUuid());
        if (party == null || !party.leader.equals(leader.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_leader_manage"), false);
            return;
        }
        if (leader.getUuid().equals(target.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.cannot_self_target"), false);
            return;
        }
        if (!party.members.contains(target.getUuid())) {
            leader.sendMessage(Text.translatable("saoui.party.msg.not_in_your_party", target.getName().getString()), false);
            return;
        }

        party.leader = target.getUuid();
        party.memberNames.put(target.getUuid(), target.getName().getString());
        saveToServer(server);
        broadcastMessage(server, party, Text.translatable("saoui.party.msg.leader_transferred", target.getName().getString()));
        syncParty(server, party);
    }

    public static void leaveParty(MinecraftServer server, ServerPlayerEntity player) {
        Party party = PLAYER_PARTY.remove(player.getUuid());
        if (party == null) {
            sendEmptySync(player);
            return;
        }
        party.members.remove(player.getUuid());
        party.memberNames.remove(player.getUuid());
        sendEmptySync(player);
        player.sendMessage(Text.translatable("saoui.party.msg.left_self"), false);

        if (party.members.isEmpty()) {
            clearInvitesForParty(server, party.id);
            saveToServer(server);
            return;
        }
        if (party.leader.equals(player.getUuid())) {
            party.leader = party.members.get(0);
            ServerPlayerEntity newLeader = server.getPlayerManager().getPlayer(party.leader);
            String newLeaderName = newLeader != null
                    ? newLeader.getName().getString()
                    : party.memberNames.getOrDefault(party.leader, party.leader.toString());
            broadcastMessage(server, party, Text.translatable("saoui.party.msg.leader_transferred", newLeaderName));
        }
        saveToServer(server);
        broadcastMessage(server, party, Text.translatable("saoui.party.msg.left_other", player.getName().getString()));
        syncParty(server, party);
    }

    public static void dissolveParty(MinecraftServer server, ServerPlayerEntity player) {
        Party party = PLAYER_PARTY.get(player.getUuid());
        if (party == null) {
            sendEmptySync(player);
            return;
        }
        if (!party.leader.equals(player.getUuid())) {
            leaveParty(server, player);
            return;
        }
        List<UUID> former = new ArrayList<>(party.members);
        party.members.clear();
        party.memberNames.clear();
        clearInvitesForParty(server, party.id);
        for (UUID uid : former) {
            PLAYER_PARTY.remove(uid);
            ServerPlayerEntity m = server.getPlayerManager().getPlayer(uid);
            if (m != null) {
                sendEmptySync(m);
                m.sendMessage(Text.translatable("saoui.party.msg.dissolved"), false);
            }
        }
        saveToServer(server);
    }

    public static void onPlayerJoin(MinecraftServer server, ServerPlayerEntity player) {
        Party party = PLAYER_PARTY.get(player.getUuid());
        if (party != null) {
            String curName = player.getName().getString();
            if (!curName.equals(party.memberNames.get(player.getUuid()))) {
                party.memberNames.put(player.getUuid(), curName);
                saveToServer(server);
            }
            syncParty(server, party);
        } else {
            sendEmptySync(player);
        }
        PendingInvite inv = PENDING_INVITES.get(player.getUuid());
        if (inv != null && System.currentTimeMillis() <= inv.expiresAtMs) {
            sendInvitePacket(player, inv.inviterName);
        }
    }

    /** Preserves party membership & leader on disconnect; only clears pending invites and refreshes online teammates. */
    public static void onPlayerDisconnect(MinecraftServer server, ServerPlayerEntity player) {
        PENDING_INVITES.remove(player.getUuid());
        Party party = PLAYER_PARTY.get(player.getUuid());
        if (party == null) return;
        party.memberNames.put(player.getUuid(), player.getName().getString());
        saveToServer(server);
        syncParty(server, party);
    }

    /** Periodically syncs live HP and SAO level of teammates to all active parties. */
    public static void tick(MinecraftServer server) {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, PendingInvite>> it = PENDING_INVITES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, PendingInvite> en = it.next();
            if (now > en.getValue().expiresAtMs) {
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(en.getKey());
                if (target != null) sendInvitePacket(target, "");
                it.remove();
            }
        }

        if (PLAYER_PARTY.isEmpty()) return;
        Set<Party> unique = new HashSet<>(PLAYER_PARTY.values());
        for (Party party : unique) {
            if (party.members.size() >= 1) {
                syncParty(server, party);
            }
        }
    }

    private static Party findPartyById(UUID id) {
        for (Party p : PLAYER_PARTY.values()) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    private static void clearInvitesForParty(MinecraftServer server, UUID partyId) {
        Iterator<Map.Entry<UUID, PendingInvite>> it = PENDING_INVITES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, PendingInvite> en = it.next();
            if (en.getValue().partyId.equals(partyId)) {
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(en.getKey());
                if (target != null) sendInvitePacket(target, "");
                it.remove();
            }
        }
    }

    private static void broadcastMessage(MinecraftServer server, Party party, Text msg) {
        for (UUID uid : party.members) {
            ServerPlayerEntity m = server.getPlayerManager().getPlayer(uid);
            if (m != null) m.sendMessage(msg, false);
        }
    }

    private static void syncParty(MinecraftServer server, Party party) {
        boolean saoLvEnabled = SaoConfig.get().enableSaoLevelSystem;
        List<MemberInfo> infos = new ArrayList<>(party.members.size());
        for (UUID uid : party.members) {
            ServerPlayerEntity m = server.getPlayerManager().getPlayer(uid);
            if (m != null && !m.isDisconnected()) {
                int lvl = saoLvEnabled ? ((SaoLevelHolder) m).saoui$getLevel() : m.experienceLevel;
                infos.add(new MemberInfo(uid, m.getName().getString(), Math.max(0f, m.getHealth()), Math.max(1f, m.getMaxHealth()), lvl));
            }
        }
        for (UUID uid : party.members) {
            ServerPlayerEntity m = server.getPlayerManager().getPlayer(uid);
            if (m != null && !m.isDisconnected() && m.networkHandler != null && ServerPlayNetworking.canSend(m, PartySyncPayload.ID)) {
                ServerPlayNetworking.send(m, PartySyncPayload.ID, new PartySyncPayload(
                        true, party.leader.equals(uid), party.leader, infos,
                        party.friendlyFireProtection, party.xpShare
                ).toBuf());
            }
        }
    }

    private static void sendEmptySync(ServerPlayerEntity player) {
        if (player.networkHandler != null && ServerPlayNetworking.canSend(player, PartySyncPayload.ID)) {
            SaoConfig cfg = SaoConfig.get();
            ServerPlayNetworking.send(player, PartySyncPayload.ID, new PartySyncPayload(
                    false, false, PartyPayloads.EMPTY_UUID, List.of(),
                    cfg.partyFriendlyFireProtection, cfg.partyXpShare
            ).toBuf());
        }
    }

    private static boolean sendInvitePacket(ServerPlayerEntity target, String inviterName) {
        if (target.networkHandler != null && ServerPlayNetworking.canSend(target, PartyInvitePayload.ID)) {
            ServerPlayNetworking.send(target, PartyInvitePayload.ID, new PartyInvitePayload(inviterName).toBuf());
            return true;
        }
        return false;
    }

    /** Registers `/party` chat commands alongside the SAO GUI controls. */
    public static void registerCommands(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("party")
                .then(CommandManager.literal("create").executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    createParty(ctx.getSource().getServer(), p);
                    return 1;
                }))
                .then(CommandManager.literal("invite")
                        .then(CommandManager.argument("player", EntityArgumentType.player()).executes(ctx -> {
                            ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                            ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                            invitePlayer(ctx.getSource().getServer(), p, target);
                            return 1;
                        })))
                .then(CommandManager.literal("kick")
                        .then(CommandManager.argument("player", EntityArgumentType.player()).executes(ctx -> {
                            ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                            ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                            kickMember(ctx.getSource().getServer(), p, target);
                            return 1;
                        })))
                .then(CommandManager.literal("leader")
                        .then(CommandManager.argument("player", EntityArgumentType.player()).executes(ctx -> {
                            ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                            ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                            transferLeader(ctx.getSource().getServer(), p, target);
                            return 1;
                        })))
                .then(CommandManager.literal("accept").executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    acceptInvite(ctx.getSource().getServer(), p);
                    return 1;
                }))
                .then(CommandManager.literal("decline").executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    declineInvite(ctx.getSource().getServer(), p);
                    return 1;
                }))
                .then(CommandManager.literal("leave").executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    leaveParty(ctx.getSource().getServer(), p);
                    return 1;
                }))
                .then(CommandManager.literal("dissolve").executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    dissolveParty(ctx.getSource().getServer(), p);
                    return 1;
                }))
                .then(CommandManager.literal("friendlyfire")
                        .then(CommandManager.literal("on").executes(ctx -> {
                            setPartyFriendlyFire(ctx.getSource().getServer(), ctx.getSource().getPlayerOrThrow(), true);
                            return 1;
                        }))
                        .then(CommandManager.literal("off").executes(ctx -> {
                            setPartyFriendlyFire(ctx.getSource().getServer(), ctx.getSource().getPlayerOrThrow(), false);
                            return 1;
                        })))
                .then(CommandManager.literal("xpshare")
                        .then(CommandManager.literal("on").executes(ctx -> {
                            setPartyXpShare(ctx.getSource().getServer(), ctx.getSource().getPlayerOrThrow(), true);
                            return 1;
                        }))
                        .then(CommandManager.literal("off").executes(ctx -> {
                            setPartyXpShare(ctx.getSource().getServer(), ctx.getSource().getPlayerOrThrow(), false);
                            return 1;
                        })))
        );
    }
}
