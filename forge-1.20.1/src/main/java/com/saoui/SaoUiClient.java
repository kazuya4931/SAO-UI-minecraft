package com.saoui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.saoui.combat.SaoSwordSkillClient;
import com.saoui.config.SaoConfig;
import com.saoui.fx.BossCelebration;
import com.saoui.fx.ShatterEffect;
import com.saoui.hud.BossHud;
import com.saoui.hud.HealthTracker;
import com.saoui.hud.MobBars;
import com.saoui.hud.PlayerHud;
import com.saoui.hud.SaoBanner;
import com.saoui.level.SaoCursorClient;
import com.saoui.level.SaoLevelClient;
import com.saoui.menu.SaoMenuHologramClient;
import com.saoui.menu.SaoMenuHologramRenderer;
import com.saoui.mixin.GameMenuScreenAccessor;
import com.saoui.party.SaoPartyClient;
import com.saoui.render.Projection;
import com.saoui.screen.SaoMenuScreen;
import com.saoui.screen.SaoPartyDialogScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.UseAction;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.NamedGuiOverlay;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/** Client-only Forge event handler for SAO UI HUD, menus, 3D holograms, shatter effects, and chat/invite hooks. */
public final class SaoUiClient {
    public static final String MOD_ID = "saoui";

    private static boolean initialized = false;

    private SaoUiClient() {}

    public static void init() {
        if (initialized) return;
        initialized = true;
        MinecraftForge.EVENT_BUS.register(new SaoUiClient());
        FMLJavaModLoadingContext.get().getModEventBus().addListener(SaoUiClient::onRegisterKeyMappings);
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        SaoSwordSkillClient.registerKeyBinding(event);
    }

    @SubscribeEvent
    public void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        SaoLevelClient.reset();
        SaoCursorClient.reset();
        SaoPartyClient.reset();
        ShatterEffect.reset();
        BossCelebration.reset();
        SaoMenuHologramClient.reset();
        SaoSwordSkillClient.reset();
    }

    @SubscribeEvent
    public void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClient()) {
            ShatterEffect.clearParticles();
        }
    }

    /** Face-to-face party invite: right-clicking another player within reach opens the SAO Invite popup. */
    @SubscribeEvent
    public void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!event.getLevel().isClient() || event.getHand() != Hand.MAIN_HAND) return;
        if (!(event.getTarget() instanceof PlayerEntity target)) return;
        PlayerEntity player = event.getEntity();
        if (target == player) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null || player.isUsingItem()) return;

        UseAction act = player.getMainHandStack().getUseAction();
        if (act != UseAction.NONE) return;

        String targetName = target.getName().getString();
        if (SaoPartyClient.hasPendingInvite() && targetName.equals(SaoPartyClient.getPendingInviter())) {
            mc.setScreen(SaoPartyDialogScreen.receiveInvite(targetName));
            event.setCancellationResult(ActionResult.SUCCESS);
            event.setCanceled(true);
            return;
        }
        if (!SaoPartyClient.isMember(target.getUuid()) && (!SaoPartyClient.isInParty() || SaoPartyClient.isLeader())) {
            mc.setScreen(SaoPartyDialogScreen.sendInvite(targetName));
            event.setCancellationResult(ActionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onSystemChatReceived(ClientChatReceivedEvent.System event) {
        if (event.isOverlay()) return;
        Text message = event.getMessage();
        if (message == null) return;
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
    }

    @SubscribeEvent
    public void onRenderLevelStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            // Note: Forge 1.20.1's AFTER_LEVEL passes GameRenderer's projection PoseStack instead of the camera view
            // PoseStack. WorldRenderer stages (AFTER_TRANSLUCENT_BLOCKS / AFTER_WEATHER) pass the true view PoseStack.
            Projection.capture(
                    event.getPoseStack().peek().getPositionMatrix(),
                    event.getProjectionMatrix(),
                    event.getCamera().getPos()
            );
            SaoMenuHologramRenderer.render(event.getPoseStack(), event.getCamera(), event.getPartialTick());
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            if (ShatterEffect.hasActiveParticles() && event.getPoseStack() != null && event.getCamera() != null) {
                MatrixStack mv = RenderSystem.getModelViewStack();
                mv.push();
                mv.multiplyPositionMatrix(event.getPoseStack().peek().getPositionMatrix());
                RenderSystem.applyModelViewMatrix();
                try {
                    ShatterEffect.renderWorldParticles(event.getCamera(), event.getPartialTick());
                } finally {
                    mv.pop();
                    RenderSystem.applyModelViewMatrix();
                    RenderSystem.disableBlend();
                }
            }
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            Projection.capture(
                    event.getPoseStack().peek().getPositionMatrix(),
                    event.getProjectionMatrix(),
                    event.getCamera().getPos()
            );
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftClient client = MinecraftClient.getInstance();
        SaoPartyClient.tick(client);
        ShatterEffect.tick(client);
        BossCelebration.tick(client);
        SaoMenuHologramClient.tick(client);
        SaoSwordSkillClient.tick(client);
        if (client.world != null && client.world.getTime() % 100 == 0) {
            HealthTracker.cleanup();
        }
    }

    /** Hide vanilla hearts / armor / food / air / potion icons / boss bar; render world-anchored overlays under HUD. */
    @SubscribeEvent
    public void onRenderGuiOverlayPre(RenderGuiOverlayEvent.Pre event) {
        NamedGuiOverlay overlay = event.getOverlay();
        if (overlay == VanillaGuiOverlay.PLAYER_HEALTH.type()
                || overlay == VanillaGuiOverlay.ARMOR_LEVEL.type()
                || overlay == VanillaGuiOverlay.FOOD_LEVEL.type()
                || overlay == VanillaGuiOverlay.AIR_LEVEL.type()
                || overlay == VanillaGuiOverlay.POTION_ICONS.type()) {
            event.setCanceled(true);
            return;
        }
        if (overlay == VanillaGuiOverlay.MOUNT_HEALTH.type() && SaoConfig.get().showMountHud) {
            event.setCanceled(true);
            return;
        }
        if (overlay == VanillaGuiOverlay.BOSS_EVENT_PROGRESS.type()) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (!mc.options.hudHidden) {
                BossHud.render(event.getGuiGraphics(), event.getPartialTick());
            }
            event.setCanceled(true);
            return;
        }
        if (overlay == VanillaGuiOverlay.CROSSHAIR.type()) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (!mc.options.hudHidden) {
                MobBars.render(event.getGuiGraphics(), event.getPartialTick());
                BossCelebration.render(event.getGuiGraphics());
            }
        }
    }

    @SubscribeEvent
    public void onRenderGuiPost(RenderGuiEvent.Post event) {
        if (MinecraftClient.getInstance().options.hudHidden) return;
        PlayerHud.render(event.getGuiGraphics(), event.getPartialTick());
        SaoSwordSkillClient.renderChargeHud(event.getGuiGraphics());
        SaoBanner.render(event.getGuiGraphics());
    }

    /** Swap the vanilla pause menu for the SAO menu. */
    @SubscribeEvent
    public void onScreenOpening(ScreenEvent.Opening event) {
        Screen screen = event.getScreen();
        if (screen instanceof GameMenuScreen gms && ((GameMenuScreenAccessor) gms).saoui$shouldShowMenu()) {
            if (SaoMenuScreen.bypass) {
                SaoMenuScreen.bypass = false;
                return;
            }
            event.setNewScreen(new SaoMenuScreen());
        }
    }
}
