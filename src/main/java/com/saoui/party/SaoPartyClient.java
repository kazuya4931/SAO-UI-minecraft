package com.saoui.party;

import com.saoui.level.SaoLevelClient;
import com.saoui.party.PartyPayloads.MemberInfo;
import com.saoui.party.PartyPayloads.PartyActionPayload;
import com.saoui.screen.SaoMenuScreen;
import com.saoui.screen.SaoPartyDialogScreen;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Client-side cache of current SAO party members and pending party invitations. */
public final class SaoPartyClient {
    private SaoPartyClient() {}

    private static boolean inParty = false;
    private static boolean isLeader = false;
    private static UUID leaderUuid = PartyPayloads.EMPTY_UUID;
    private static List<MemberInfo> members = List.of();
    private static boolean partyFriendlyFireProtection = true;
    private static boolean partyXpShare = true;
    private static String pendingInviter = null;
    private static boolean pendingPopup = false;
    private static long lastInviteEventMs = 0L;

    public static void updateParty(boolean in, boolean leader, UUID leaderId, List<MemberInfo> list,
                                   boolean friendlyFireProtection, boolean xpShare) {
        inParty = in;
        isLeader = leader;
        leaderUuid = leaderId != null ? leaderId : PartyPayloads.EMPTY_UUID;
        members = list == null ? List.of() : List.copyOf(list);
        partyFriendlyFireProtection = friendlyFireProtection;
        partyXpShare = xpShare;
    }

    public static void updateInvite(String inviterName) {
        if (inviterName == null || inviterName.isEmpty()) {
            pendingInviter = null;
            pendingPopup = false;
            return;
        }
        long now = System.currentTimeMillis();
        // Deduplicate if both S2C payload and chat fallback fire for the same invite within 1s
        if (inviterName.equals(pendingInviter) && (now - lastInviteEventMs) < 1000L) {
            return;
        }
        pendingInviter = inviterName;
        lastInviteEventMs = now;
        pendingPopup = true;
        tryOpenPendingInvitePopup(MinecraftClient.getInstance());
    }

    /** Called each client tick so queued invites pop up immediately once any open container/chat screen closes. */
    public static void tick(MinecraftClient mc) {
        if (pendingPopup && hasPendingInvite()) {
            tryOpenPendingInvitePopup(mc);
        }
    }

    private static void tryOpenPendingInvitePopup(MinecraftClient mc) {
        if (mc == null || mc.player == null || !hasPendingInvite()) return;
        if (mc.currentScreen == null
                || mc.currentScreen instanceof SaoMenuScreen
                || mc.currentScreen instanceof GameMenuScreen
                || mc.currentScreen instanceof SaoPartyDialogScreen) {
            pendingPopup = false;
            mc.setScreen(SaoPartyDialogScreen.receiveInvite(pendingInviter));
        }
    }

    public static void reset() {
        inParty = false;
        isLeader = false;
        leaderUuid = PartyPayloads.EMPTY_UUID;
        members = List.of();
        partyFriendlyFireProtection = true;
        partyXpShare = true;
        pendingInviter = null;
        pendingPopup = false;
        lastInviteEventMs = 0L;
    }

    public static boolean isInParty() {
        return inParty;
    }

    public static boolean isLeader() {
        return isLeader;
    }

    /** Returns true only when the local player is the leader of an active party. */
    public static boolean canEditPartySettings() {
        return inParty && isLeader;
    }

    public static boolean isFriendlyFireProtection() {
        return inParty ? partyFriendlyFireProtection : SaoLevelClient.isDefaultPartyFriendlyFireProtection();
    }

    public static boolean isXpShare() {
        return inParty ? partyXpShare : SaoLevelClient.isDefaultPartyXpShare();
    }

    public static void setFriendlyFireProtection(boolean enabled) {
        if (!canEditPartySettings()) return;
        partyFriendlyFireProtection = enabled;
        sendAction(PartyPayloads.ACTION_SET_FRIENDLY_FIRE, enabled ? "1" : "0");
    }

    public static void setXpShare(boolean enabled) {
        if (!canEditPartySettings()) return;
        partyXpShare = enabled;
        sendAction(PartyPayloads.ACTION_SET_XP_SHARE, enabled ? "1" : "0");
    }

    public static boolean isLeaderUuid(UUID uuid) {
        return inParty && uuid != null && uuid.equals(leaderUuid);
    }

    public static List<MemberInfo> getMembers() {
        return members;
    }

    public static List<MemberInfo> getTeammates(UUID selfUuid) {
        if (!inParty || members.isEmpty()) return Collections.emptyList();
        List<MemberInfo> out = new ArrayList<>();
        for (MemberInfo m : members) {
            if (!m.uuid().equals(selfUuid)) {
                out.add(m);
            }
        }
        return out;
    }

    public static boolean isMember(UUID uuid) {
        for (MemberInfo m : members) {
            if (m.uuid().equals(uuid)) return true;
        }
        return false;
    }

    public static String getPendingInviter() {
        return pendingInviter;
    }

    public static boolean hasPendingInvite() {
        return pendingInviter != null && !pendingInviter.isEmpty();
    }

    /**
     * Sends a party action to the server via C2S payload; falls back to `/party ...` command
     * if a proxy stripped custom channel registration, or shows a clear error message if the
     * server/host does not have SAO UI installed.
     */
    public static void sendAction(int action, String targetName) {
        if (action == PartyPayloads.ACTION_ACCEPT || action == PartyPayloads.ACTION_DECLINE) {
            pendingInviter = null;
            pendingPopup = false;
        }
        String safeTarget = targetName == null ? "" : targetName;
        if (ClientPlayNetworking.canSend(PartyActionPayload.ID)) {
            ClientPlayNetworking.send(PartyActionPayload.ID, new PartyActionPayload(action, safeTarget).toBuf());
            return;
        }

        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayNetworkHandler nh = mc != null ? mc.getNetworkHandler() : null;
        if (nh != null && nh.getCommandDispatcher().getRoot().getChild("party") != null) {
            String cmd = switch (action) {
                case PartyPayloads.ACTION_CREATE -> "party create";
                case PartyPayloads.ACTION_INVITE -> "party invite " + safeTarget;
                case PartyPayloads.ACTION_ACCEPT -> "party accept";
                case PartyPayloads.ACTION_DECLINE -> "party decline";
                case PartyPayloads.ACTION_LEAVE -> "party leave";
                case PartyPayloads.ACTION_DISSOLVE -> "party dissolve";
                case PartyPayloads.ACTION_KICK -> "party kick " + safeTarget;
                case PartyPayloads.ACTION_TRANSFER -> "party leader " + safeTarget;
                case PartyPayloads.ACTION_SET_FRIENDLY_FIRE ->
                        "party friendlyfire " + ("1".equals(safeTarget) ? "on" : "off");
                case PartyPayloads.ACTION_SET_XP_SHARE ->
                        "party xpshare " + ("1".equals(safeTarget) ? "on" : "off");
                default -> null;
            };
            if (cmd != null) {
                nh.sendChatCommand(cmd);
                return;
            }
        }

        if (mc != null && mc.player != null) {
            mc.player.sendMessage(Text.translatable("saoui.party.msg.no_server_mod"), false);
        }
    }
}
