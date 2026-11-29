package com.sss.projectecrypto.economy;

import com.mojang.logging.LogUtils;
import com.sss.projectecrypto.ExchangeConfig;
import com.sss.projectecrypto.market.MarketData;
import com.sss.projectecrypto.network.ExchangeWire;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class WorldEconomy {
    final TransferChat transferChat = new TransferChat();
    final MarketData markets;
    final PortfolioSnapshots portfolio;
    private final MinecraftServer server;
    final Map<UUID, TransferDraft> transferDrafts = new HashMap<>();
    final Map<UUID, FuturesCommands.Draft> futuresDrafts = new HashMap<>();

    record TransferDraft(UUID id, UUID recipient, String recipientName, MarketAsset asset, TransferTerms terms, long expiresAt) {}
    private static final Logger LOG = LogUtils.getLogger();
    private final ExecutorService worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), job -> new Thread(job, "ProjectE Crypto storage"));
    private final CompletableFuture<UsdtLedger> ready = new CompletableFuture<>();
    private UsdtLedger ledger;
    private final Set<MarketAsset> changedMarkets = EnumSet.noneOf(MarketAsset.class);
    private final Set<MarketAsset> changedFutures = EnumSet.noneOf(MarketAsset.class);
    private boolean marketUpdateQueued;
    private final long marketStarted = System.nanoTime();
    private boolean marketConnected, marketOutage;
    private final Set<UUID> outageRecipients = new java.util.HashSet<>();

    public WorldEconomy(MinecraftServer server, Path path) {
        this.server = server;
        markets = new MarketData(path.resolveSibling("projecte_crypto-market-supply.json"), ExchangeConfig.marketSettings());
        portfolio = new PortfolioSnapshots(path.resolveSibling("projecte_crypto-portfolio"));
        worker.execute(() -> {
            try {
                ledger = new UsdtLedger(path);
                ready.complete(ledger);
            } catch (IOException | RuntimeException error) {
                LOG.error("Could not open the ProjectE Crypto journal at {}", path, error);
                ready.completeExceptionally(error);
            }
        });
        markets.onQuotes(assets -> quotesChanged(assets, false));
        markets.onFuturesQuotes(assets -> quotesChanged(assets, true));
    }

    private synchronized void quotesChanged(Set<MarketAsset> assets, boolean futures) {
        (futures ? changedFutures : changedMarkets).addAll(assets);
        if (marketUpdateQueued) {
            return;
        }
        marketUpdateQueued = true;
        submit(storage -> {
            Set<MarketAsset> spotBatch;
            Set<MarketAsset> futuresBatch;
            synchronized (this) {
                spotBatch = EnumSet.copyOf(changedMarkets);
                futuresBatch = EnumSet.copyOf(changedFutures);
                changedMarkets.clear();
                changedFutures.clear();
            }
            for (MarketAsset asset : futuresBatch) {
                processFutures(storage, asset);
            }
            for (MarketAsset asset : spotBatch) {
                processSpotOrders(storage, asset);
            }
            return null;
        }).whenComplete((unused, error) -> {
            synchronized (this) {
                marketUpdateQueued = false;
                if (error == null && (!changedMarkets.isEmpty() || !changedFutures.isEmpty())) {
                    quotesChanged(Set.of(), false);
                }
            }
        });
    }

    void processFutures(UsdtLedger storage, MarketAsset asset) throws IOException {
        var results = storage.processFutures(asset, () -> markets.futuresMark(asset, Instant.now()),
                () -> markets.futuresLast(asset, Instant.now()));
        for (var result : results) {
            LOG.info("ProjectE Crypto {}: player={}, asset={}, position and price={}, payout or margin={}",
                    result.operation(), result.player(), asset, result.details(), result.amount().toPlainString());
            String type = switch (result.operation()) {
                case FUT_LIQUIDATE -> "liquidated";
                case FUT_FILL_LIMIT -> "filled";
                default -> result.details().endsWith(":STOP_LOSS") ? "stop_loss"
                        : result.details().endsWith(":TAKE_PROFIT") ? "take_profit" : "position_closed";
            };
            notify(result.player(), asset, type, Component.literal(asset.name()));
        }
    }

    void processSpotOrders(UsdtLedger storage, MarketAsset asset) throws IOException {
        var supply = markets.supply(asset);
        var events = storage.processSpotOrders(asset, () -> {
            var quote = markets.quote(asset, Instant.now());
            return quote == null ? null : quote.price();
        }, supply == null ? null : supply.circulating());
        for (var event : events) notify(event.player(), asset, "filled", Component.literal(asset.name()));
    }

    void notify(UUID player, MarketAsset asset, String type, Component text) {
        server.execute(() -> {
            var online = server.getPlayerList().getPlayer(player);
            if (online != null) ExchangeWire.activity(online, new ExchangeWire.Activity(asset, type, text));
        });
    }

    void marketConnectionTick() {
        boolean connected = markets.hasAnyFreshBinanceData(Instant.now());
        if (!connected && !marketOutage
                && (marketConnected || System.nanoTime() - marketStarted >= TimeUnit.SECONDS.toNanos(10))) {
            marketOutage = true;
            for (var player : server.getPlayerList().getPlayers()) marketConnectionOnLogin(player);
        } else if (connected && marketOutage) {
            marketOutage = false;
            var restored = marketStatus("connection_restored");
            for (var player : server.getPlayerList().getPlayers()) {
                if (outageRecipients.contains(player.getUUID())) ExchangeWire.activity(player, restored);
            }
            outageRecipients.clear();
        }
        marketConnected = connected;
    }

    void marketConnectionOnLogin(net.minecraft.server.level.ServerPlayer player) {
        if (marketOutage && outageRecipients.add(player.getUUID())) {
            ExchangeWire.activity(player, marketStatus("connection_lost"));
        }
    }

    private static ExchangeWire.Activity marketStatus(String key) {
        return new ExchangeWire.Activity(null, "connection", Component.translatable("gui.projecte_crypto." + key));
    }

    public interface Task<T> {
        T run(UsdtLedger ledger) throws IOException;
    }

    UsdtLedger loadedLedger() {
        return ready.join();
    }

    public <T> CompletableFuture<T> submit(Task<T> task) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            worker.execute(() -> {
                try {
                    if (ledger == null) {
                        throw new IllegalStateException("Exchange storage unavailable");
                    }
                    result.complete(task.run(ledger));
                } catch (IOException error) {
                    LOG.error("ProjectE Crypto storage operation failed", error);
                    result.completeExceptionally(error);
                } catch (RuntimeException error) {
                    result.completeExceptionally(error);
                }
            });
        } catch (RejectedExecutionException error) {
            result.completeExceptionally(error);
        }
        return result;
    }

    public void close() {
        markets.close();
        worker.shutdown();
        boolean interrupted = false;
        try {
            while (!worker.isTerminated()) {
                try {
                    worker.awaitTermination(1, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
            if (ledger != null) {
                ledger.close();
            }
        } catch (IOException error) {
            LOG.error("Could not close the ProjectE Crypto journal", error);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
