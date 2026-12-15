package com.saoui.network;

import com.saoui.combat.SaoSwordSkillClient;
import com.saoui.combat.SwordSkillPayloads;
import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.fx.BossCelebrationPayload;
import com.saoui.fx.LastAttackPayload;
import com.saoui.fx.ShatterEffect;
import com.saoui.hud.SaoBanner;
import com.saoui.level.PlayerCursorPayload;
import com.saoui.level.SaoCursorClient;
import com.saoui.level.SaoLevelClient;
import com.saoui.level.SaoLevelPayload;
import com.saoui.menu.MenuStatePayloads;
import com.saoui.menu.SaoMenuHologramClient;
import com.saoui.party.PartyPayloads;
import com.saoui.party.SaoPartyClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.ClientConnection;

/** Client-only packet handlers and C2S send helpers, isolated from common classes for dedicated-server safety. */
public final class SaoClientPacketHandler {
    private SaoClientPacketHandler() {}

    public static boolean canSendToServer() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return false;
        ClientPlayNetworkHandler nh = mc.getNetworkHandler();
        if (nh == null) return false;
        ClientConnection conn = nh.getConnection();
        return conn != null && conn.isOpen() && (conn.isLocal() || SaoNetwork.CHANNEL.isRemotePresent(conn));
    }

    public static boolean sendToServer(Object message) {
        if (!canSendToServer()) {
            return false;
        }
        SaoNetwork.CHANNEL.sendToServer(message);
        return true;
    }

    public static void handleConfigSync(SaoConfigSyncPayload payload) {
        SaoLevelClient.updateConfig(payload);
    }

    public static void handleLevel(SaoLevelPayload payload) {
        SaoLevelClient.update(payload.level(), payload.xp());
    }

    public static void handleCursor(PlayerCursorPayload payload) {
        SaoCursorClient.update(payload.statuses());
    }

    public static void handlePartySync(PartyPayloads.PartySyncPayload payload) {
        SaoPartyClient.updateParty(
                payload.inParty(), payload.isLeader(), payload.leaderUuid(), payload.members(),
                payload.friendlyFireProtection(), payload.xpShare()
        );
    }

    public static void handlePartyInvite(PartyPayloads.PartyInvitePayload payload) {
        SaoPartyClient.updateInvite(payload.inviterName());
    }

    public static void handleBossCelebration(BossCelebrationPayload payload) {
        ShatterEffect.onServerBossDefeated(MinecraftClient.getInstance(), payload);
    }

    public static void handleLastAttack(LastAttackPayload payload) {
        SaoBanner.showLastAttackBonus(payload.bossName(), payload.playerName(), payload.bonusXp());
    }

    public static void handleMenuState(MenuStatePayloads.MenuStateS2CPayload payload) {
        SaoMenuHologramClient.applyServerUpdate(payload.states());
    }

    public static void handleSwordSkill(SwordSkillPayloads.SwordSkillS2CPayload payload) {
        SaoSwordSkillClient.applyServerUpdate(payload.states());
    }
}
