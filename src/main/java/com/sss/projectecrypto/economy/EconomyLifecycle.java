package com.sss.projectecrypto.economy;

import com.sss.projectecrypto.ProjectECrypto;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.IdentityHashMap;
import java.util.Map;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = ProjectECrypto.MOD_ID)
public final class EconomyLifecycle {
    private static final Map<MinecraftServer, WorldEconomy> WORLDS = new IdentityHashMap<>();

    private EconomyLifecycle() {}

    @SubscribeEvent
    public static void start(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        WORLDS.put(server, new WorldEconomy(server, server.getWorldPath(LevelResource.ROOT)
                .resolve("projecte_crypto-usdt.journal")));
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) {
        WorldEconomy economy = WORLDS.remove(event.getServer());
        if (economy != null) {
            economy.close();
        }
    }

    @SubscribeEvent
    public static void registerCommands(RegisterCommandsEvent event) {
        EconomyCommands.register(event);
    }

    @SubscribeEvent
    public static void serverTick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 20 != 0) return;
        WorldEconomy economy = get(server);
        if (economy != null) economy.marketConnectionTick();
    }

    @SubscribeEvent
    public static void loadPlayer(PlayerEvent.LoadFromFile event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        WorldEconomy economy = get(player.server);
        if (economy == null) {
            throw new IllegalStateException("Exchange recovery not initialized");
        }
        UsdtLedger ledger = economy.loadedLedger();
        UUID id = player.getUUID();
        UsdtLedger.Entry pending = ledger.pendingExchange(id);
        UUID pendingId = pending == null ? null : pending.id();
        try {
            UUID marker = EmcCheckpoint.restore(player, event.getPlayerDirectory().toPath(),
                    ledger.committedMarker(id), pendingId);
            if (pending != null) {
                economy.submit(storage -> {
                    storage.finishExchange(pending, pending.id().equals(marker));
                    return null;
                });
            }
        } catch (IOException error) {
            // Continuing login with an older EMC snapshot would invalidate an acknowledged exchange.
            throw new UncheckedIOException("Cannot verify ProjectE Crypto checkpoint for " + id, error);
        }
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer) {
            EmcCheckpoint.preserveMarker(event.getOriginal(), event.getEntity());
        }
    }

    @SubscribeEvent
    public static void playerJoined(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            WorldEconomy economy = get(player.server);
            if (economy != null) {
                economy.transferChat.deliver(player.server, economy, player.getUUID());
                economy.marketConnectionOnLogin(player);
            }
        }
    }

    @SubscribeEvent
    public static void playerLeft(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            WorldEconomy economy = get(player.server);
            if (economy != null) {
                economy.transferDrafts.remove(player.getUUID());
                economy.futuresDrafts.remove(player.getUUID());
            }
        }
    }

    static WorldEconomy get(MinecraftServer server) {
        return WORLDS.get(server);
    }
}
