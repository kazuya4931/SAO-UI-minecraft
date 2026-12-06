package com.saoui.screen;

import com.saoui.menu.MenuStatePayloads;
import com.saoui.party.PartyPayloads;
import com.saoui.party.SaoPartyClient;
import com.saoui.render.SaoDraw;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * Translucent anime-accurate SAO 3-band confirmation window ("Invite" / "Dissolve")
 * floating directly over the live world with iconic double-ring Blue O and Crimson X buttons.
 * Used for both incoming party invitations and face-to-face right-click player invitations.
 */
public class SaoPartyDialogScreen extends Screen {
    public enum Mode { RECEIVE_INVITE, SEND_INVITE }

    // Anime SAO translucent frosted glass & double-ring button palette
    public static final int FROST_WHITE = 0xDEF4F6F6;
    public static final int FROST_MIDDLE = 0xA8B8BCBE;
    public static final int TEXT_TITLE = 0xFF42464A;
    public static final int TEXT_BODY = 0xFF4A4E52;
    public static final int BLUE_BASE = 0xFF4B8FD6;
    public static final int BLUE_HOVER = 0xFF357BC6;
    public static final int BLUE_GLOW = 0xFF72B6FA;
    public static final int RED_BASE = 0xFFD6456B;
    public static final int RED_HOVER = 0xFFC02F56;
    public static final int RED_GLOW = 0xFFF26C8F;

    public static final float DIALOG_W = 216f;
    public static final float DIALOG_H = 140f;
    public static final float TOP_H = 34f;
    public static final float MID_H = 52f;
    public static final float BOT_H = DIALOG_H - TOP_H - MID_H;
    public static final float BTN_OFFSET_X = 50f;
    public static final float BTN_HIT_R = 16.5f;

    private final Mode mode;
    private final String playerName;
    private final long openMs;

    private SaoPartyDialogScreen(Mode mode, String playerName) {
        super(Text.translatable("saoui.dialog.invite_title"));
        this.mode = mode;
        this.playerName = playerName == null ? "" : playerName;
        this.openMs = System.currentTimeMillis();
    }

    public static SaoPartyDialogScreen receiveInvite(String inviterName) {
        return new SaoPartyDialogScreen(Mode.RECEIVE_INVITE, inviterName);
    }

    public static SaoPartyDialogScreen sendInvite(String targetName) {
        return new SaoPartyDialogScreen(Mode.SEND_INVITE, targetName);
    }

    public String getDialogTitleText() {
        return MenuStatePayloads.encodeKey("saoui.dialog.invite_title");
    }

    public String getDialogBodyText() {
        String key = mode == Mode.SEND_INVITE ? "saoui.party.invite_send_body" : "saoui.party.invite_accept_body";
        return MenuStatePayloads.encodeKey(key, playerName);
    }

    @Override
    protected void init() {
        if (client != null) {
            client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.85f, 0.7f));
        }
    }

    @Override
    public void tick() {
        // Auto-close incoming invite dialog if invite expired or was accepted/cleared elsewhere
        if (mode == Mode.RECEIVE_INVITE && !SaoPartyClient.hasPendingInvite() && client != null) {
            client.setScreen(null);
        }
    }

    /** Keep the live 3D world completely clear behind the translucent SAO window (no blur/dim). */
    @Override
    public void renderBackground(DrawContext context) {
        // Intentionally empty to match the SAO anime's floating holographic window over the live scene
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        float t = MathHelper.clamp((System.currentTimeMillis() - openMs) / 180f, 0f, 1f);
        float a = 1f - (1f - t) * (1f - t) * (1f - t);

        Text title = Text.translatable("saoui.dialog.invite_title");
        Text body = mode == Mode.RECEIVE_INVITE
                ? Text.translatable("saoui.party.invite_accept_body", playerName)
                : Text.translatable("saoui.party.invite_send_body", playerName);

        drawAnimeDialog(ctx, width / 2f, height / 2f + (1f - a) * 6f, mouseX, mouseY, a, title, body);
    }

    /**
     * Shared anime-style translucent 3-band SAO dialog renderer.
     * @return hovered button index: 0 = Blue O (Confirm/Accept), 1 = Crimson X (Cancel/Decline), -1 = none
     */
    public static int drawAnimeDialog(DrawContext ctx, float cx, float cy, int mouseX, int mouseY,
                                      float alpha, Text title, Text body) {
        float x = cx - DIALOG_W / 2f;
        float y = cy - DIALOG_H / 2f;
        float midY = y + TOP_H;
        float botY = midY + MID_H;

        // Soft floating drop shadow
        SaoDraw.rect(ctx, x + 2.5f, y + 3.5f, DIALOG_W, DIALOG_H, SaoDraw.withAlpha(0x34000000, alpha));

        // Subtle pale translucent outer frame edge
        SaoDraw.rect(ctx, x - 0.7f, y - 0.7f, DIALOG_W + 1.4f, DIALOG_H + 1.4f, SaoDraw.withAlpha(0x55FFFFFF, alpha));

        // Top band: translucent frosted white header
        SaoDraw.rect(ctx, x, y, DIALOG_W, TOP_H, SaoDraw.withAlpha(FROST_WHITE, alpha));

        // Middle band: recessed translucent smoked grey (live world softly visible behind)
        SaoDraw.rect(ctx, x, midY, DIALOG_W, MID_H, SaoDraw.withAlpha(FROST_MIDDLE, alpha));
        // Soft inner top & bottom drop-shadow gradients inside the recessed band
        SaoDraw.quadC(ctx, x, midY, x, midY + 7f, x + DIALOG_W, midY + 7f, x + DIALOG_W, midY,
                SaoDraw.withAlpha(0x2C000000, alpha), 0x00000000, 0x00000000, SaoDraw.withAlpha(0x2C000000, alpha));
        SaoDraw.quadC(ctx, x, midY + MID_H - 7f, x, midY + MID_H, x + DIALOG_W, midY + MID_H, x + DIALOG_W, midY + MID_H - 7f,
                0x00000000, SaoDraw.withAlpha(0x24000000, alpha), SaoDraw.withAlpha(0x24000000, alpha), 0x00000000);
        // Subtle hairline band dividers
        SaoDraw.rect(ctx, x, midY, DIALOG_W, 0.7f, SaoDraw.withAlpha(0x30000000, alpha));
        SaoDraw.rect(ctx, x, botY - 0.7f, DIALOG_W, 0.7f, SaoDraw.withAlpha(0x28000000, alpha));

        // Bottom band: translucent frosted white footer
        SaoDraw.rect(ctx, x, botY, DIALOG_W, BOT_H, SaoDraw.withAlpha(FROST_WHITE, alpha));

        // Header title (clean tall anime style) & centered middle body text
        SaoDraw.textCentered(ctx, title, cx, y + 12f, 1.18f, SaoDraw.withAlpha(TEXT_TITLE, alpha), false);

        float bodyScale = 0.92f;
        float bodyW = SaoDraw.font().getWidth(body) * bodyScale;
        if (bodyW > DIALOG_W - 20f) {
            bodyScale *= (DIALOG_W - 20f) / bodyW;
        }
        SaoDraw.textCentered(ctx, body, cx, midY + (MID_H - 7f * bodyScale) / 2f, bodyScale,
                SaoDraw.withAlpha(TEXT_BODY, alpha), false);

        // Iconic SAO double-ring Blue O (left) and Crimson-Pink X (right) buttons
        float by = botY + BOT_H / 2f;
        float okX = cx - BTN_OFFSET_X;
        float noX = cx + BTN_OFFSET_X;

        int hovered = hitTestDialogButtons(cx, cy, mouseX, mouseY);
        boolean okHov = hovered == 0;
        boolean noHov = hovered == 1;

        // Blue O button: outer thin ring + white gap + solid blue circle + inner white O ring
        int blueCol = okHov ? BLUE_HOVER : BLUE_BASE;
        if (okHov) {
            SaoDraw.ring(ctx, okX, by, 17.5f, 1.4f, SaoDraw.withAlpha(BLUE_GLOW, alpha * 0.85f));
        }
        SaoDraw.ring(ctx, okX, by, 15.2f, 1.5f, SaoDraw.withAlpha(blueCol, alpha));
        SaoDraw.circle(ctx, okX, by, 12.2f, SaoDraw.withAlpha(blueCol, alpha));
        SaoDraw.ring(ctx, okX, by, 7.2f, 2.4f, SaoDraw.withAlpha(0xFFFFFFFF, alpha));

        // Crimson-Pink X button: outer thin ring + white gap + solid crimson circle + bold white X
        int redCol = noHov ? RED_HOVER : RED_BASE;
        if (noHov) {
            SaoDraw.ring(ctx, noX, by, 17.5f, 1.4f, SaoDraw.withAlpha(RED_GLOW, alpha * 0.85f));
        }
        SaoDraw.ring(ctx, noX, by, 15.2f, 1.5f, SaoDraw.withAlpha(redCol, alpha));
        SaoDraw.circle(ctx, noX, by, 12.2f, SaoDraw.withAlpha(redCol, alpha));
        float arm = 4.6f;
        float thick = 1.25f;
        SaoDraw.quad(ctx,
                noX - arm, by - arm - thick,
                noX - arm - thick, by - arm,
                noX + arm, by + arm + thick,
                noX + arm + thick, by + arm,
                SaoDraw.withAlpha(0xFFFFFFFF, alpha));
        SaoDraw.quad(ctx,
                noX + arm, by - arm - thick,
                noX - arm - thick, by + arm,
                noX - arm, by + arm + thick,
                noX + arm + thick, by - arm,
                SaoDraw.withAlpha(0xFFFFFFFF, alpha));

        return hovered;
    }

    public static int hitTestDialogButtons(float cx, float cy, double mouseX, double mouseY) {
        float y = cy - DIALOG_H / 2f;
        float by = y + TOP_H + MID_H + BOT_H / 2f;
        float okX = cx - BTN_OFFSET_X;
        float noX = cx + BTN_OFFSET_X;
        if (dist(mouseX, mouseY, okX, by) <= BTN_HIT_R) return 0;
        if (dist(mouseX, mouseY, noX, by) <= BTN_HIT_R) return 1;
        return -1;
    }

    private static float dist(double mx, double my, float x, float y) {
        return (float) Math.sqrt((mx - x) * (mx - x) + (my - y) * (my - y));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);
        int hit = hitTestDialogButtons(width / 2f, height / 2f, mouseX, mouseY);
        if (hit == 0) {
            if (client != null) {
                client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f, 0.65f));
            }
            if (mode == Mode.RECEIVE_INVITE) {
                SaoPartyClient.sendAction(PartyPayloads.ACTION_ACCEPT, "");
            } else {
                SaoPartyClient.sendAction(PartyPayloads.ACTION_INVITE, playerName);
            }
            if (client != null) client.setScreen(null);
            return true;
        } else if (hit == 1) {
            if (client != null) {
                client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 0.55f));
            }
            if (mode == Mode.RECEIVE_INVITE) {
                SaoPartyClient.sendAction(PartyPayloads.ACTION_DECLINE, "");
            }
            if (client != null) client.setScreen(null);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
