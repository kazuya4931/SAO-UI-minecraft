package com.saoui;

import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.fx.BossCelebration;
import com.saoui.fx.BossCelebrationPayload;
import com.saoui.fx.LastAttackPayload;
import com.saoui.fx.ShatterEffect;
import com.saoui.hud.BossHud;
import com.saoui.hud.HealthTracker;
import com.saoui.hud.MobBars;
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
import net.fabricmc.fabric.api.client.rendering.v1.HudLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.IdentifiedLayer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.consume.UseAction;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;

public class SaoUiClient implements ClientModInitializer {
    public static final String MOD_ID = "saoui";

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SaoConfigSyncPayload.ID, (payload, context) ->
                context.client().execute(() -> SaoLevelClient.updateConfig(payload.levelSystemEnabled(), payload.mobScalingEnabled())));
        ClientPlayNetworking.registerGlobalReceiver(SaoLevelPayload.ID, (payload, context) ->
                context.client().execute(() -> SaoLevelClient.update(payload.level(), payload.xp())));
        ClientPlayNetworking.registerGlobalReceiver(PlayerCursorPayload.ID, (payload, context) ->
                context.client().execute(() -> SaoCursorClient.update(payload.statuses())));
        ClientPlayNetworking.registerGlobalReceiver(PartyPayloads.PartySyncPayload.ID, (payload, context) ->
                context.client().execute(() -> SaoPartyClient.updateParty(payload.inParty(), payload.isLeader(), payload.leaderUuid(), payload.members())));
        ClientPlayNetworking.registerGlobalReceiver(PartyPayloads.PartyInvitePayload.ID, (payload, context) ->
                context.client().execute(() -> SaoPartyClient.updateInvite(payload.inviterName())));
        ClientPlayNetworking.registerGlobalReceiver(BossCelebrationPayload.ID, (payload, context) ->
                context.client().execute(() -> ShatterEffect.onServerBossDefeated(context.client(), payload)));
        ClientPlayNetworking.registerGlobalReceiver(LastAttackPayload.ID, (payload, context) ->
                context.client().execute(() -> SaoBanner.showLastAttackBonus(payload.bossName(), payload.playerName(), payload.bonusXp())));
        ClientPlayNetworking.registerGlobalReceiver(MenuStatePayloads.MenuStateS2CPayload.ID, (payload, context) ->
                context.client().execute(() -> SaoMenuHologramClient.applyServerUpdate(payload.states())));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            SaoLevelClient.reset();
            SaoCursorClient.reset();
            SaoPartyClient.reset();
            ShatterEffect.reset();
            BossCelebration.reset();
            SaoMenuHologramClient.reset();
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

        // Backup trigger for incoming party invites via server game message (even if a proxy strips S2C channels)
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

        // capture camera matrices so HUD code can project world positions
        WorldRenderEvents.LAST.register(ctx ->
                Projection.capture(ctx.positionMatrix(), ctx.projectionMatrix(), ctx.camera().getPos()));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            SaoPartyClient.tick(client);
            ShatterEffect.tick(client);
            BossCelebration.tick(client);
            SaoMenuHologramClient.tick(client);
            if (client.world != null && client.world.getTime() % 100 == 0) HealthTracker.cleanup();
        });

        HudLayerRegistrationCallback.EVENT.register(drawer -> {
            // world-anchored overlays (cursors, mob HP bars, shatter shards) sit under the rest of the HUD
            drawer.attachLayerAfter(IdentifiedLayer.MISC_OVERLAYS, Identifier.of(MOD_ID, "world_overlay"), (ctx, tick) -> {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.options.hudHidden) return;
                float td = tick.getTickDelta(false);
                ShatterEffect.render(ctx, td);
                MobBars.render(ctx, td);
                BossCelebration.render(ctx);
            });
            drawer.attachLayerAfter(IdentifiedLayer.HOTBAR_AND_BARS, Identifier.of(MOD_ID, "player_hud"), (ctx, tick) -> {
                if (MinecraftClient.getInstance().options.hudHidden) return;
                PlayerHud.render(ctx, tick.getTickDelta(false));
                SaoBanner.render(ctx);
            });
            drawer.replaceLayer(IdentifiedLayer.BOSS_BAR, old -> IdentifiedLayer.of(IdentifiedLayer.BOSS_BAR, (ctx, tick) -> {
                if (MinecraftClient.getInstance().options.hudHidden) return;
                BossHud.render(ctx, tick.getTickDelta(false));
            }));
        });
    }
}
