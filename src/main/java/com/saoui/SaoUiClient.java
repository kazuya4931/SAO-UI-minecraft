package com.saoui;

import com.saoui.combat.SaoSwordSkillClient;
import com.saoui.combat.SwordSkillPayloads;
import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.fx.BossCelebration;
import com.saoui.fx.BossCelebrationPayload;
import com.saoui.fx.LastAttackPayload;
import com.saoui.fx.ShatterEffect;
import com.saoui.hud.HealthTracker;
import com.saoui.hud.PlayerHud;
import com.saoui.hud.SaoBanner;
import com.saoui.level.PlayerCursorPayload;
import com.saoui.level.SaoCursorClient;
import com.saoui.level.SaoLevelClient;
import com.saoui.level.SaoLevelPayload;
import com.saoui.menu.MenuStatePayloads;
import com.saoui.menu.SaoMenuHologramClient;
import com.saoui.menu.SaoMenuHologramRenderer;
import com.saoui.party.PartyPayloads;
import com.saoui.party.SaoPartyClient;
import com.saoui.render.Projection;
import com.saoui.screen.SaoPartyDialogScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.UseAction;

public class SaoUiClient implements ClientModInitializer {
    public static final String MOD_ID = "saoui";

    @Override
    public void onInitializeClient() {
        SaoSwordSkillClient.registerKeyBinding();

        ClientPlayNetworking.registerGlobalReceiver(SaoConfigSyncPayload.ID, (client, handler, buf, responseSender) -> {
            SaoConfigSyncPayload payload = SaoConfigSyncPayload.fromBuf(buf);
            client.execute(() -> SaoLevelClient.updateConfig(payload));
        });
        ClientPlayNetworking.registerGlobalReceiver(SaoLevelPayload.ID, (client, handler, buf, responseSender) -> {
            SaoLevelPayload payload = SaoLevelPayload.fromBuf(buf);
            client.execute(() -> SaoLevelClient.update(payload.level(), payload.xp()));
        });
        ClientPlayNetworking.registerGlobalReceiver(PlayerCursorPayload.ID, (client, handler, buf, responseSender) -> {
            PlayerCursorPayload payload = PlayerCursorPayload.fromBuf(buf);
            client.execute(() -> SaoCursorClient.update(payload.statuses()));
        });
        ClientPlayNetworking.registerGlobalReceiver(PartyPayloads.PartySyncPayload.ID, (client, handler, buf, responseSender) -> {
            PartyPayloads.PartySyncPayload payload = PartyPayloads.PartySyncPayload.fromBuf(buf);
            client.execute(() -> SaoPartyClient.updateParty(
                    payload.inParty(), payload.isLeader(), payload.leaderUuid(), payload.members(),
                    payload.friendlyFireProtection(), payload.xpShare()));
        });
        ClientPlayNetworking.registerGlobalReceiver(PartyPayloads.PartyInvitePayload.ID, (client, handler, buf, responseSender) -> {
            PartyPayloads.PartyInvitePayload payload = PartyPayloads.PartyInvitePayload.fromBuf(buf);
            client.execute(() -> SaoPartyClient.updateInvite(payload.inviterName()));
        });
        ClientPlayNetworking.registerGlobalReceiver(BossCelebrationPayload.ID, (client, handler, buf, responseSender) -> {
            BossCelebrationPayload payload = BossCelebrationPayload.fromBuf(buf);
            client.execute(() -> ShatterEffect.onServerBossDefeated(client, payload));
        });
        ClientPlayNetworking.registerGlobalReceiver(LastAttackPayload.ID, (client, handler, buf, responseSender) -> {
            LastAttackPayload payload = LastAttackPayload.fromBuf(buf);
            client.execute(() -> SaoBanner.showLastAttackBonus(payload.bossName(), payload.playerName(), payload.bonusXp()));
        });
        ClientPlayNetworking.registerGlobalReceiver(MenuStatePayloads.MenuStateS2CPayload.ID, (client, handler, buf, responseSender) -> {
            MenuStatePayloads.MenuStateS2CPayload payload = MenuStatePayloads.MenuStateS2CPayload.fromBuf(buf);
            client.execute(() -> SaoMenuHologramClient.applyServerUpdate(payload.states()));
        });
        ClientPlayNetworking.registerGlobalReceiver(SwordSkillPayloads.SwordSkillS2CPayload.ID, (client, handler, buf, responseSender) -> {
            SwordSkillPayloads.SwordSkillS2CPayload payload = SwordSkillPayloads.SwordSkillS2CPayload.fromBuf(buf);
            client.execute(() -> SaoSwordSkillClient.applyServerUpdate(payload.states()));
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            SaoLevelClient.reset();
            SaoCursorClient.reset();
            SaoPartyClient.reset();
            ShatterEffect.reset();
            BossCelebration.reset();
            SaoMenuHologramClient.reset();
            SaoSwordSkillClient.reset();
        });

        // Face-to-face party invite: right-clicking another player within reach opens the SAO Invite popup
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClient || hand != Hand.MAIN_HAND) return ActionResult.PASS;
            if (!(entity instanceof PlayerEntity target) || target == player) return ActionResult.PASS;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.currentScreen != null || player.isUsingItem()) return ActionResult.PASS;

            UseAction act = player.getMainHandStack().getUseAction();
            if (act != UseAction.NONE) return ActionResult.PASS;

            String targetName = target.getName().getString();
            if (SaoPartyClient.hasPendingInvite() && targetName.equals(SaoPartyClient.getPendingInviter())) {
                mc.setScreen(SaoPartyDialogScreen.receiveInvite(targetName));
                return ActionResult.SUCCESS;
            }
            if (!SaoPartyClient.isMember(target.getUuid()) && (!SaoPartyClient.isInParty() || SaoPartyClient.isLeader())) {
                mc.setScreen(SaoPartyDialogScreen.sendInvite(targetName));
                return ActionResult.SUCCESS;
            }
            return ActionResult.PASS;
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay || message == null) return;
            if (message.getContent() instanceof TranslatableTextContent tc) {
                String key = tc.getKey();
                if ("saoui.party.msg.invite_received".equals(key) && tc.getArgs().length > 0) {
                    Object arg0 = tc.getArgs()[0];
                    String inviter = arg0 instanceof Text t ? t.getString() : String.valueOf(arg0);
                    if (!inviter.isEmpty()) {
                        SaoPartyClient.updateInvite(inviter);
                    }
                } else if ("saoui.party.msg.expired".equals(key)
                        || "saoui.party.msg.no_invite".equals(key)
                        || "saoui.party.msg.dissolved".equals(key)) {
                    SaoPartyClient.updateInvite("");
                }
            }
        });

        // Render curved 3D SAO holographic menus floating around players in world space
        WorldRenderEvents.AFTER_TRANSLUCENT.register(SaoMenuHologramRenderer::render);

        // Capture camera matrices so HUD code can project world positions
        WorldRenderEvents.LAST.register(ctx ->
                Projection.capture(ctx.matrixStack().peek().getPositionMatrix(), ctx.projectionMatrix(), ctx.camera().getPos()));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            SaoPartyClient.tick(client);
            ShatterEffect.tick(client);
            BossCelebration.tick(client);
            SaoMenuHologramClient.tick(client);
            SaoSwordSkillClient.tick(client);
            if (client.world != null && client.world.getTime() % 100 == 0) HealthTracker.cleanup();
        });

        HudRenderCallback.EVENT.register((ctx, tickDelta) -> {
            if (MinecraftClient.getInstance().options.hudHidden) return;
            PlayerHud.render(ctx, tickDelta);
            SaoSwordSkillClient.renderChargeHud(ctx);
            SaoBanner.render(ctx);
        });
    }
}
