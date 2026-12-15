package com.saoui;

import com.saoui.combat.SaoSwordSkill;
import com.saoui.command.SaoAdminCommands;
import com.saoui.config.SaoConfig;
import com.saoui.fx.BossCelebrationPayload;
import com.saoui.fx.LastAttackPayload;
import com.saoui.level.MobScaling;
import com.saoui.level.SaoCursorLogic;
import com.saoui.level.SaoEntities;
import com.saoui.level.SaoLevelHolder;
import com.saoui.level.SaoLevelLogic;
import com.saoui.menu.SaoMenuSyncServer;
import com.saoui.network.SaoNetwork;
import com.saoui.party.SaoPartyManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.ElderGuardianEntity;
import net.minecraft.entity.mob.WardenEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkConstants;

/**
 * Forge 1.20.1 mod entrypoint registering SAO config, networking, level, party, PK cursor,
 * Boss Last Attack Bonus, commands, mob scaling, and client UI hooks.
 */
@Mod(SaoUiMod.MOD_ID)
public class SaoUiMod {
    public static final String MOD_ID = "saoui";

    public SaoUiMod() {
        SaoConfig.load();

        // Mark mod as optional on both client and server (works client-only on vanilla servers)
        ModLoadingContext.get().registerExtensionPoint(
                IExtensionPoint.DisplayTest.class,
                () -> new IExtensionPoint.DisplayTest(() -> NetworkConstants.IGNORESERVERONLY, (remote, isServer) -> true)
        );

        SaoNetwork.register();
        MinecraftForge.EVENT_BUS.register(this);

        // Safely initialize client-only hooks without loading client classes on dedicated servers
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> SaoUiClient.init());
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        SaoPartyManager.registerCommands(event.getDispatcher());
        SaoAdminCommands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        SaoPartyManager.loadFromServer(event.getServer());
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        MinecraftServer server = event.getServer();
        SaoPartyManager.saveToServer(server);
        SaoPartyManager.clearAll();
        SaoCursorLogic.resetServerTracker();
        SaoMenuSyncServer.clearAll();
        SaoSwordSkill.clearAll();
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayerEntity player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        SaoLevelHolder holder = (SaoLevelHolder) player;
        SaoLevelLogic.applyPlayerStats(player, holder.saoui$getLevel());
        SaoLevelLogic.syncConfig(player);
        SaoLevelLogic.sync(player);
        SaoPartyManager.onPlayerJoin(server, player);
        SaoCursorLogic.syncAllTo(server, player);
        SaoCursorLogic.broadcastSingle(server, player.getUuid(), holder.saoui$getPkStatus());
        SaoMenuSyncServer.syncAllTo(server, player);
        SaoSwordSkill.syncAllTo(server, player);
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayerEntity player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        SaoPartyManager.onPlayerDisconnect(server, player);
        SaoMenuSyncServer.clearPlayerState(server, player);
        SaoSwordSkill.clearPlayer(server, player);
    }

    @SubscribeEvent
    public void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayerEntity newPlayer)) return;
        MinecraftServer server = newPlayer.getServer();
        if (server == null) return;
        SaoLevelHolder holder = (SaoLevelHolder) newPlayer;
        SaoLevelLogic.applyPlayerStats(newPlayer, holder.saoui$getLevel());
        SaoLevelLogic.syncConfig(newPlayer);
        SaoLevelLogic.sync(newPlayer);
        SaoCursorLogic.syncAllTo(server, newPlayer);
        SaoCursorLogic.broadcastSingle(server, newPlayer.getUuid(), holder.saoui$getPkStatus());
    }

    @SubscribeEvent
    public void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayerEntity player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        SaoLevelLogic.syncConfig(player);
        SaoLevelLogic.sync(player);
        SaoCursorLogic.syncAllTo(server, player);
        SaoMenuSyncServer.syncAllTo(server, player);
        SaoSwordSkill.clearPlayer(server, player);
        SaoSwordSkill.syncAllTo(server, player);
    }

    /** Party friendly-fire protection (controlled per-party by the party leader). */
    @SubscribeEvent
    public void onLivingAttack(LivingAttackEvent event) {
        if (event.getEntity() instanceof ServerPlayerEntity victim
                && event.getSource().getAttacker() instanceof ServerPlayerEntity attacker
                && !attacker.getUuid().equals(victim.getUuid())
                && SaoPartyManager.isFriendlyFireProtected(attacker.getUuid(), victim.getUuid())) {
            event.setCanceled(true);
        }
    }

    /**
     * 1. Applies the player's SAO level attack bonus to ranged weapons without double-applying to melee.
     * 2. Scales indirect/ranged monster attacks and non-attribute boss attacks according to their SAO level.
     */
    @SubscribeEvent
    public void onLivingHurt(LivingHurtEvent event) {
        float amount = event.getAmount();
        if (amount <= 0f) return;
        LivingEntity self = event.getEntity();
        if (!(self.getWorld() instanceof ServerWorld world)) return;
        DamageSource source = event.getSource();
        if (source == null) return;

        boolean isDirect = source.getSource() == source.getAttacker();

        // SAO Sword Skill charged melee attack (x1.25 damage, stacks with vanilla critical hit)
        if (isDirect
                && source.isOf(DamageTypes.PLAYER_ATTACK)
                && source.getAttacker() instanceof ServerPlayerEntity player) {
            float mult = SaoSwordSkill.consumeMeleeMultiplier(player, self);
            if (mult != 1.0f) {
                event.setAmount(amount * mult);
            }
            return;
        }

        // Player ranged weapon bonus (bow, crossbow, fireworks, thrown trident, etc.)
        if (!isDirect
                && source.getSource() instanceof ProjectileEntity
                && source.getAttacker() instanceof ServerPlayerEntity player) {
            if (!SaoConfig.get().enableSaoLevelSystem) return;
            int lvl = ((SaoLevelHolder) player).saoui$getLevel();
            double bonus = SaoLevelLogic.bonusAttackDamage(lvl);
            if (bonus > 0.0) {
                double chargeFactor = Math.min(1.0, amount / 6.0);
                event.setAmount((float) (amount + bonus * chargeFactor));
            }
            return;
        }

        // Monster / boss indirect or non-attribute damage scaling
        if (source.getAttacker() instanceof LivingEntity attacker && SaoEntities.isScalableMob(attacker)) {
            SaoConfig cfg = SaoConfig.get();
            if (!cfg.enableSaoLevelSystem || !cfg.enableMobScaling) return;
            if (!isDirect || attacker.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE) == null) {
                int lvl = MobScaling.resolveLevel(world, attacker);
                double mult = MobScaling.damageMultiplier(lvl);
                if (mult > 0.0) {
                    event.setAmount((float) (amount * (1.0 + mult)));
                }
            }
        }
    }

    /** Player attacks another Green non-teammate player -> Orange cursor for 5 in-game days. */
    @SubscribeEvent
    public void onLivingDamage(LivingDamageEvent event) {
        if (event.getAmount() <= 0f || !SaoConfig.get().enablePkCursor) return;
        if (event.getEntity() instanceof ServerPlayerEntity victim
                && event.getSource() != null
                && event.getSource().getAttacker() instanceof ServerPlayerEntity attacker
                && !attacker.getUuid().equals(victim.getUuid())) {
            if (SaoPartyManager.areTeammates(attacker.getUuid(), victim.getUuid())) return;
            int victimStatus = ((SaoLevelHolder) victim).saoui$getPkStatus();
            if (victimStatus != SaoCursorLogic.STATUS_GREEN) return;
            MinecraftServer server = attacker.getServer();
            if (server != null) {
                SaoCursorLogic.onPlayerAttackedPlayer(server, attacker);
            }
        }
    }

    /** Boss defeat celebration + Last Attack Bonus, and PK Red cursor on killing a Green non-teammate player. */
    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        DamageSource damageSource = event.getSource();
        if (!(entity.getWorld() instanceof ServerWorld sw)) return;

        if (SaoEntities.isCelebrationBoss(entity)) {
            // Wither / Warden / Elder Guardian: celebrate at defeat position (Ender Dragon celebrates on removal)
            if (!(entity instanceof EnderDragonEntity)) {
                double bx = entity.getX(), by = entity.getY(), bz = entity.getZ();
                double ax = bx, ay = by + entity.getHeight() + 3.6, az = bz;
                BossCelebrationPayload payload = new BossCelebrationPayload(
                        entity.getId(), bx, by, bz, entity.getWidth(), entity.getHeight(), ax, ay, az, false);
                for (ServerPlayerEntity p : sw.getPlayers()) {
                    if (p.squaredDistanceTo(ax, ay, az) <= 180.0 * 180.0) {
                        SaoNetwork.sendToClient(p, payload);
                    }
                }
            }

            // Last Attack Bonus for all 4 celebration bosses (Ender Dragon, Wither, Warden, Elder Guardian)
            if (SaoConfig.get().enableLastAttackBonus) {
                ServerPlayerEntity lastAttacker = resolveKillerPlayer(entity, damageSource);
                if (lastAttacker != null) {
                    awardBossLastAttackBonus(sw, entity, lastAttacker);
                }
            }
        }

        if (!(entity instanceof ServerPlayerEntity victim)) return;
        MinecraftServer server = victim.getServer();
        if (server != null) {
            SaoMenuSyncServer.clearPlayerState(server, victim);
            SaoSwordSkill.clearPlayer(server, victim);
        }
        if (!SaoConfig.get().enablePkCursor) return;
        ServerPlayerEntity killer = resolveKillerPlayer(victim, damageSource);
        if (killer != null && !killer.getUuid().equals(victim.getUuid())) {
            if (SaoPartyManager.areTeammates(killer.getUuid(), victim.getUuid())) return;
            int victimStatus = ((SaoLevelHolder) victim).saoui$getPkStatus();
            if (victimStatus != SaoCursorLogic.STATUS_GREEN) return;
            if (killer.getServer() != null) {
                SaoCursorLogic.onPlayerKilledPlayer(killer.getServer(), killer);
            }
        }
    }

    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClient() || !(event.getLevel() instanceof ServerWorld sw)) return;
        if (event.getEntity() instanceof LivingEntity le && SaoEntities.isScalableMob(le)) {
            MobScaling.applyToMob(sw, le);
        }
    }

    /** Ender Dragon: celebrate above the End central bedrock pillar once it is finally removed (killed). */
    @SubscribeEvent
    public void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClient() || !(event.getLevel() instanceof ServerWorld sw)) return;
        if (event.getEntity() instanceof EnderDragonEntity dragon
                && dragon.getRemovalReason() == Entity.RemovalReason.KILLED) {
            Vec3d anchor = SaoEntities.findEndPillarAnchor(sw, dragon.getX(), dragon.getY(), dragon.getZ());
            BossCelebrationPayload payload = new BossCelebrationPayload(
                    dragon.getId(),
                    dragon.getX(), dragon.getY(), dragon.getZ(),
                    Math.max(4.5f, dragon.getWidth() * 0.5f), Math.max(3.5f, dragon.getHeight()),
                    anchor.x, anchor.y, anchor.z, true);
            for (ServerPlayerEntity p : sw.getPlayers()) {
                SaoNetwork.sendToClient(p, payload);
            }
        }
    }

    @SubscribeEvent
    public void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side != LogicalSide.SERVER) return;
        if (event.level instanceof ServerWorld sw && sw.getTime() % 40 == 0) {
            MobScaling.refreshWorld(sw);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server == null) return;
        SaoCursorLogic.tickServer(server);
        SaoSwordSkill.tickServer(server);
        if (server.getTicks() % 5 == 0) {
            SaoPartyManager.tick(server);
        }
    }

    private static ServerPlayerEntity resolveKillerPlayer(LivingEntity victim, DamageSource source) {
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
            SaoNetwork.sendToClient(p, payload);
        }

        // Grant XP after sending the Last Attack banner so any resulting LEVEL UP banner queues cleanly right behind it
        if (bonusXp > 0) {
            ((SaoLevelHolder) killer).saoui$addXp(bonusXp);
        }
    }
}
