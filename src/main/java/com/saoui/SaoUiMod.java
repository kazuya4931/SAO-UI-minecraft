package com.saoui;

import com.saoui.command.SaoAdminCommands;
import com.saoui.config.SaoConfig;
import com.saoui.config.SaoConfigSyncPayload;
import com.saoui.fx.BossCelebrationPayload;
import com.saoui.fx.LastAttackPayload;
import com.saoui.level.MobScaling;
import com.saoui.level.PlayerCursorPayload;
import com.saoui.level.SaoCursorLogic;
import com.saoui.level.SaoEntities;
import com.saoui.level.SaoLevelHolder;
import com.saoui.level.SaoLevelLogic;
import com.saoui.level.SaoLevelPayload;
import com.saoui.menu.MenuStatePayloads;
import com.saoui.menu.SaoMenuSyncServer;
import com.saoui.party.PartyPayloads;
import com.saoui.party.SaoPartyManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.S2CPlayChannelEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.mob.ElderGuardianEntity;
import net.minecraft.entity.mob.WardenEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

/** Common entrypoint registering SAO config, level, party, PK cursor, Boss Last Attack Bonus, commands, and mob scaling. */
public class SaoUiMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SaoConfig.load();

        PayloadTypeRegistry.playS2C().register(SaoConfigSyncPayload.ID, SaoConfigSyncPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(SaoLevelPayload.ID, SaoLevelPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(PlayerCursorPayload.ID, PlayerCursorPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(PartyPayloads.PartySyncPayload.ID, PartyPayloads.PartySyncPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(PartyPayloads.PartyInvitePayload.ID, PartyPayloads.PartyInvitePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(BossCelebrationPayload.ID, BossCelebrationPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(LastAttackPayload.ID, LastAttackPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(MenuStatePayloads.MenuStateS2CPayload.ID, MenuStatePayloads.MenuStateS2CPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(PartyPayloads.PartyActionPayload.ID, PartyPayloads.PartyActionPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(MenuStatePayloads.MenuStateC2SPayload.ID, MenuStatePayloads.MenuStateC2SPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(PartyPayloads.PartyActionPayload.ID, (payload, context) ->
                context.server().execute(() ->
                        SaoPartyManager.handleAction(context.server(), context.player(), payload.action(), payload.targetName())));
        ServerPlayNetworking.registerGlobalReceiver(MenuStatePayloads.MenuStateC2SPayload.ID, (payload, context) ->
                context.server().execute(() ->
                        SaoMenuSyncServer.updatePlayerState(context.server(), context.player(), payload.state())));

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            SaoPartyManager.registerCommands(dispatcher);
            SaoAdminCommands.register(dispatcher);
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            SaoPartyManager.clearAll();
            SaoCursorLogic.resetServerTracker();
            SaoMenuSyncServer.clearAll();
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity player = handler.player;
            SaoLevelHolder holder = (SaoLevelHolder) player;
            SaoLevelLogic.applyPlayerStats(player, holder.saoui$getLevel());
            SaoLevelLogic.syncConfig(player);
            SaoLevelLogic.sync(player);
            SaoPartyManager.onPlayerJoin(server, player);
            SaoCursorLogic.syncAllTo(server, player);
            SaoCursorLogic.broadcastSingle(server, player.getUuid(), holder.saoui$getPkStatus());
            SaoMenuSyncServer.syncAllTo(server, player);
        });

        // Re-sync as soon as remote multiplayer clients register their S2C channels (JOIN often fires earlier)
        S2CPlayChannelEvents.REGISTER.register((handler, sender, server, channels) -> {
            ServerPlayerEntity player = handler.player;
            if (channels.contains(SaoConfigSyncPayload.ID.id())) {
                SaoLevelLogic.syncConfig(player);
            }
            if (channels.contains(SaoLevelPayload.ID.id())) {
                SaoLevelLogic.sync(player);
            }
            if (channels.contains(PartyPayloads.PartySyncPayload.ID.id())
                    || channels.contains(PartyPayloads.PartyInvitePayload.ID.id())) {
                SaoPartyManager.onPlayerJoin(server, player);
            }
            if (channels.contains(PlayerCursorPayload.ID.id())) {
                SaoCursorLogic.syncAllTo(server, player);
            }
            if (channels.contains(MenuStatePayloads.MenuStateS2CPayload.ID.id())) {
                SaoMenuSyncServer.syncAllTo(server, player);
            }
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            SaoPartyManager.onPlayerDisconnect(server, handler.player);
            SaoMenuSyncServer.clearPlayerState(server, handler.player);
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            SaoLevelHolder holder = (SaoLevelHolder) newPlayer;
            SaoLevelLogic.applyPlayerStats(newPlayer, holder.saoui$getLevel());
            SaoLevelLogic.syncConfig(newPlayer);
            SaoLevelLogic.sync(newPlayer);
            SaoCursorLogic.syncAllTo(newPlayer.getServer(), newPlayer);
            SaoCursorLogic.broadcastSingle(newPlayer.getServer(), newPlayer.getUuid(), holder.saoui$getPkStatus());
        });

        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> {
            SaoLevelLogic.syncConfig(player);
            SaoLevelLogic.sync(player);
            SaoCursorLogic.syncAllTo(player.getServer(), player);
            SaoMenuSyncServer.syncAllTo(player.getServer(), player);
        });

        // Party friendly-fire protection (configurable in sao-ui.json / SAO UI Settings)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity victim
                    && source.getAttacker() instanceof ServerPlayerEntity attacker
                    && !attacker.getUuid().equals(victim.getUuid())
                    && SaoConfig.get().partyFriendlyFireProtection
                    && SaoPartyManager.areTeammates(attacker.getUuid(), victim.getUuid())) {
                return false;
            }
            return true;
        });

        // Player attacks another Green non-teammate player -> Orange cursor for 5 in-game days
        // Self-defense / attacking Orange or Red players & accidental party hits NEVER trigger Orange cursor
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (!SaoConfig.get().enablePkCursor) return;
            if (entity instanceof ServerPlayerEntity victim
                    && source.getAttacker() instanceof ServerPlayerEntity attacker
                    && !attacker.getUuid().equals(victim.getUuid())
                    && (baseDamageTaken > 0f || damageTaken > 0f)) {
                if (SaoPartyManager.areTeammates(attacker.getUuid(), victim.getUuid())) return;
                int victimStatus = ((SaoLevelHolder) victim).saoui$getPkStatus();
                if (victimStatus != SaoCursorLogic.STATUS_GREEN) return;
                SaoCursorLogic.onPlayerAttackedPlayer(attacker.getServer(), attacker);
            }
        });

        // Boss defeat celebration + Last Attack Bonus, and PK Red cursor on killing a Green non-teammate player
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (entity instanceof LivingEntity bossLe && SaoEntities.isCelebrationBoss(bossLe)
                    && bossLe.getWorld() instanceof ServerWorld sw) {
                // Wither / Warden / Elder Guardian: celebrate at defeat position (Ender Dragon celebrates on removal)
                if (!(bossLe instanceof EnderDragonEntity)) {
                    double bx = bossLe.getX(), by = bossLe.getY(), bz = bossLe.getZ();
                    double ax = bx, ay = by + bossLe.getHeight() + 3.6, az = bz;
                    BossCelebrationPayload payload = new BossCelebrationPayload(
                            bossLe.getId(), bx, by, bz, bossLe.getWidth(), bossLe.getHeight(), ax, ay, az, false);
                    for (ServerPlayerEntity p : sw.getPlayers()) {
                        if (p.networkHandler != null
                                && p.squaredDistanceTo(ax, ay, az) <= 180.0 * 180.0
                                && ServerPlayNetworking.canSend(p, BossCelebrationPayload.ID)) {
                            ServerPlayNetworking.send(p, payload);
                        }
                    }
                }

                // Last Attack Bonus for all 4 celebration bosses (Ender Dragon, Wither, Warden, Elder Guardian)
                if (SaoConfig.get().enableLastAttackBonus) {
                    ServerPlayerEntity lastAttacker = resolveKillerPlayer(bossLe, damageSource);
                    if (lastAttacker != null) {
                        awardBossLastAttackBonus(sw, bossLe, lastAttacker);
                    }
                }
            }

            if (!(entity instanceof ServerPlayerEntity victim)) return;
            SaoMenuSyncServer.clearPlayerState(victim.getServer(), victim);
            if (!SaoConfig.get().enablePkCursor) return;
            ServerPlayerEntity killer = resolveKillerPlayer(victim, damageSource);
            if (killer != null && !killer.getUuid().equals(victim.getUuid())) {
                if (SaoPartyManager.areTeammates(killer.getUuid(), victim.getUuid())) return;
                int victimStatus = ((SaoLevelHolder) victim).saoui$getPkStatus();
                if (victimStatus != SaoCursorLogic.STATUS_GREEN) return;
                SaoCursorLogic.onPlayerKilledPlayer(killer.getServer(), killer);
            }
        });

        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof LivingEntity le && SaoEntities.isScalableMob(le)) {
                MobScaling.applyToMob(world, le);
            }
        });

        // Ender Dragon: celebrate above the End central bedrock pillar once it is finally removed (killed)
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof EnderDragonEntity dragon
                    && dragon.getRemovalReason() == Entity.RemovalReason.KILLED) {
                Vec3d anchor = SaoEntities.findEndPillarAnchor(world, dragon.getX(), dragon.getY(), dragon.getZ());
                BossCelebrationPayload payload = new BossCelebrationPayload(
                        dragon.getId(),
                        dragon.getX(), dragon.getY(), dragon.getZ(),
                        Math.max(4.5f, dragon.getWidth() * 0.5f), Math.max(3.5f, dragon.getHeight()),
                        anchor.x, anchor.y, anchor.z, true);
                for (ServerPlayerEntity p : world.getPlayers()) {
                    if (p.networkHandler != null && ServerPlayNetworking.canSend(p, BossCelebrationPayload.ID)) {
                        ServerPlayNetworking.send(p, payload);
                    }
                }
            }
        });

        ServerTickEvents.END_WORLD_TICK.register(world -> {
            if (world.getTime() % 40 == 0) {
                MobScaling.refreshWorld(world);
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            SaoCursorLogic.tickServer(server);
            if (server.getTicks() % 5 == 0) {
                SaoPartyManager.tick(server);
            }
        });
    }

    private static ServerPlayerEntity resolveKillerPlayer(LivingEntity victim, net.minecraft.entity.damage.DamageSource source) {
        if (source != null && source.getAttacker() instanceof ServerPlayerEntity sp) {
            return sp;
        }
        if (victim.getPrimeAdversary() instanceof ServerPlayerEntity sp) {
            return sp;
        }
        return null;
    }

    private static int bossLastAttackXp(LivingEntity boss) {
        if (boss instanceof EnderDragonEntity) return 250;
        if (boss instanceof WitherEntity) return 200;
        if (boss instanceof WardenEntity) return 180;
        if (boss instanceof ElderGuardianEntity) return 100;
        return 100;
    }

    private static void awardBossLastAttackBonus(ServerWorld sw, LivingEntity boss, ServerPlayerEntity killer) {
        boolean levelEnabled = SaoConfig.get().enableSaoLevelSystem;
        int bonusXp = levelEnabled ? bossLastAttackXp(boss) : 0;
        String bossName = boss.getDisplayName().getString();
        String killerName = killer.getName().getString();

        Text chatMsg = bonusXp > 0
                ? Text.translatable("saoui.boss.last_attack.chat", killerName, bossName, bonusXp).formatted(Formatting.GOLD)
                : Text.translatable("saoui.boss.last_attack.chat_no_xp", killerName, bossName).formatted(Formatting.GOLD);

        LastAttackPayload payload = new LastAttackPayload(bossName, killerName, bonusXp);
        boolean isDragon = boss instanceof EnderDragonEntity;
        for (ServerPlayerEntity p : sw.getPlayers()) {
            if (p.networkHandler == null) continue;
            if (!isDragon && p != killer && p.squaredDistanceTo(boss) > 220.0 * 220.0) continue;
            p.sendMessage(chatMsg, false);
            if (ServerPlayNetworking.canSend(p, LastAttackPayload.ID)) {
                ServerPlayNetworking.send(p, payload);
            }
        }

        // Grant XP after sending the Last Attack banner so any resulting LEVEL UP banner queues cleanly right behind it
        if (bonusXp > 0) {
            ((SaoLevelHolder) killer).saoui$addXp(bonusXp);
        }
    }
}
