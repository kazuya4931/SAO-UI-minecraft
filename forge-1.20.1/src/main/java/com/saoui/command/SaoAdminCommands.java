package com.saoui.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.saoui.level.SaoCursorLogic;
import com.saoui.level.SaoLevelHolder;
import com.saoui.level.SaoLevelLogic;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/**
 * Admin commands under {@code /sao} (OP permission level 2):
 * - {@code /sao level get|set|add <player> [value]}
 * - {@code /sao cursor set <player> green|orange|red}
 * - {@code /sao cursor clear <player>}
 */
public final class SaoAdminCommands {
    private SaoAdminCommands() {}

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("sao")
                .requires(src -> src.hasPermissionLevel(2))
                .then(CommandManager.literal("level")
                        .then(CommandManager.literal("get")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .executes(ctx -> {
                                            ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                                            SaoLevelHolder h = (SaoLevelHolder) target;
                                            int lvl = h.saoui$getLevel();
                                            int xp = h.saoui$getXp();
                                            int need = SaoLevelLogic.xpForNextLevel(lvl);
                                            String xpText = lvl >= SaoLevelLogic.MAX_LEVEL ? "MAX" : (xp + " / " + need);
                                            ctx.getSource().sendFeedback(
                                                    () -> Text.translatable("saoui.cmd.level.get",
                                                            target.getName().getString(), lvl, xpText),
                                                    false);
                                            return lvl;
                                        })))
                        .then(CommandManager.literal("set")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .then(CommandManager.argument("value", IntegerArgumentType.integer(1, SaoLevelLogic.MAX_LEVEL))
                                                .executes(ctx -> {
                                                    ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                                                    int val = IntegerArgumentType.getInteger(ctx, "value");
                                                    setPlayerLevel(target, val);
                                                    ctx.getSource().sendFeedback(
                                                            () -> Text.translatable("saoui.cmd.level.set",
                                                                    target.getName().getString(),
                                                                    ((SaoLevelHolder) target).saoui$getLevel()),
                                                            true);
                                                    return 1;
                                                }))))
                        .then(CommandManager.literal("add")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .then(CommandManager.argument("value", IntegerArgumentType.integer(-SaoLevelLogic.MAX_LEVEL, SaoLevelLogic.MAX_LEVEL))
                                                .executes(ctx -> {
                                                    ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                                                    int delta = IntegerArgumentType.getInteger(ctx, "value");
                                                    int oldLv = ((SaoLevelHolder) target).saoui$getLevel();
                                                    int newLv = SaoLevelLogic.clampLevel(oldLv + delta);
                                                    setPlayerLevel(target, newLv);
                                                    ctx.getSource().sendFeedback(
                                                            () -> Text.translatable("saoui.cmd.level.add",
                                                                    target.getName().getString(), delta, newLv),
                                                            true);
                                                    return 1;
                                                })))))
                .then(CommandManager.literal("cursor")
                        .then(CommandManager.literal("clear")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .executes(ctx -> {
                                            ServerPlayerEntity target = EntityArgumentType.getPlayer(ctx, "player");
                                            applyCursor(ctx.getSource().getServer(), target, SaoCursorLogic.STATUS_GREEN);
                                            ctx.getSource().sendFeedback(
                                                    () -> Text.translatable("saoui.cmd.cursor.cleared",
                                                            target.getName().getString()),
                                                    true);
                                            return 1;
                                        })))
                        .then(CommandManager.literal("set")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .then(CommandManager.literal("green")
                                                .executes(ctx -> setCursorCmd(ctx.getSource(),
                                                        EntityArgumentType.getPlayer(ctx, "player"),
                                                        SaoCursorLogic.STATUS_GREEN, "green")))
                                        .then(CommandManager.literal("orange")
                                                .executes(ctx -> setCursorCmd(ctx.getSource(),
                                                        EntityArgumentType.getPlayer(ctx, "player"),
                                                        SaoCursorLogic.STATUS_ORANGE, "orange")))
                                        .then(CommandManager.literal("red")
                                                .executes(ctx -> setCursorCmd(ctx.getSource(),
                                                        EntityArgumentType.getPlayer(ctx, "player"),
                                                        SaoCursorLogic.STATUS_RED, "red")))))));
    }

    private static void setPlayerLevel(ServerPlayerEntity target, int newLevel) {
        float oldMax = target.getMaxHealth();
        SaoLevelHolder holder = (SaoLevelHolder) target;
        holder.saoui$setLevelAndXp(newLevel, 0);
        float gained = target.getMaxHealth() - oldMax;
        if (gained > 0f && target.isAlive()) {
            target.setHealth(Math.min(target.getMaxHealth(), target.getHealth() + gained));
        }
        SaoLevelLogic.sync(target);
    }

    private static int setCursorCmd(ServerCommandSource source, ServerPlayerEntity target, int status, String colorKey) {
        applyCursor(source.getServer(), target, status);
        source.sendFeedback(
                () -> Text.translatable("saoui.cmd.cursor.set",
                        target.getName().getString(),
                        Text.translatable("saoui.cursor.color." + colorKey)),
                true);
        return 1;
    }

    private static void applyCursor(MinecraftServer server, ServerPlayerEntity target, int status) {
        SaoLevelHolder holder = (SaoLevelHolder) target;
        int ticks = status == SaoCursorLogic.STATUS_GREEN ? 0 : SaoCursorLogic.DURATION_TICKS;
        holder.saoui$setPkState(status, ticks);
        SaoCursorLogic.broadcastSingle(server, target.getUuid(), status);
    }
}
