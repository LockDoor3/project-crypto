package com.sss.projectecrypto.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.sss.projectecrypto.economy.MarketAsset;
import org.slf4j.Logger;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.function.Consumer;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

public final class MarketData implements AutoCloseable {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String BINANCE = "https://data-api.binance.vision/api/v3/";
    private static final String FUTURES = "https://fapi.binance.com/fapi/";
    private static final String COINGECKO = "https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&ids=";
    private static final Set<String> INTERVALS = Set.of("1m", "5m", "15m", "30m", "1h", "4h", "1d", "1w", "1M");
    private static final Duration FRESHNESS = Duration.ofSeconds(5);
    private static final Map<String, MarketAsset> SYMBOLS = Arrays.stream(MarketAsset.values())
            .collect(Collectors.toUnmodifiableMap(MarketAsset::binanceSpotSymbol, asset -> asset));
    private static final Map<String, MarketAsset> GECKO_IDS = Arrays.stream(MarketAsset.values())
            .collect(Collectors.toUnmodifiableMap(MarketAsset::coinGeckoId, asset -> asset));
    private static final Map<String, MarketAsset> FUTURES_SYMBOLS = Arrays.stream(MarketAsset.values())
            .collect(Collectors.toUnmodifiableMap(MarketAsset::binanceFuturesSymbol, asset -> asset));

    public enum PairStatus { UNKNOWN, TRADING, PAUSED, DELISTED }
    public enum Health { WAITING, LIVE, RETRYING, RATE_LIMIT, API_ERROR, OFFLINE }
    public record Settings(int quoteMillis, int staleMillis, int supplySeconds, int candleCount) {}

    public record Quote(BigDecimal price, BigDecimal changePercent, BigDecimal high, BigDecimal low,
                        BigDecimal volume, Instant time) {}
    public record Supply(BigDecimal circulating, BigDecimal marketCap) {}
    public record FuturesQuote(BigDecimal price, BigDecimal markPrice, Instant time) {}
    private record TimedPrice(BigDecimal value, Instant time) {}
    public record Candle(long opened, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                         BigDecimal volume, long closed) {}
    private record CandlePage(MarketAsset asset, String interval, long before, boolean futures) {}
    private record CachedCandles(Instant expires, List<Candle> values) {}
    private record PairSnapshot(Instant received, Map<MarketAsset, PairStatus> pairs) {}

    private final Path supplyFile;
    private final Settings settings;
    private final Duration quoteFreshness;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(5, job -> {
        Thread thread = new Thread(job, "ProjectE Crypto markets");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean closed = new AtomicBoolean();
    // Chart requests are deliberately low priority and globally limited for this world.
    private final Semaphore candleRequest = new Semaphore(1);
    private final Map<CandlePage, CompletableFuture<List<Candle>>> candleInFlight = new java.util.HashMap<>();
    private final Map<CandlePage, CachedCandles> candles = new java.util.LinkedHashMap<>(32, 0.75f, true);
    private volatile Map<MarketAsset, Quote> quotes = Map.of();
    private volatile Map<MarketAsset, Quote> futuresStats = Map.of();
    private volatile Map<MarketAsset, Supply> supplies = Map.of();
    private volatile PairSnapshot pairs = new PairSnapshot(Instant.EPOCH, Map.of());
    private volatile PairSnapshot futuresPairs = new PairSnapshot(Instant.EPOCH, Map.of());
    private volatile Map<MarketAsset, TimedPrice> futuresLast = Map.of();
    private volatile Map<MarketAsset, TimedPrice> futuresMarks = Map.of();
    private volatile Instant candlesAllowed = Instant.EPOCH;
    private volatile Instant binanceAllowed = Instant.EPOCH;
    private volatile Instant futuresAllowed = Instant.EPOCH;
    private volatile Consumer<Set<MarketAsset>> quoteListener = assets -> {};
    private volatile Consumer<Set<MarketAsset>> futuresListener = assets -> {};
    private int quoteFailures;
    private int supplyFailures;
    private int futuresFailures;
    private int markFailures;
    private Instant nextSpotMetadata = Instant.EPOCH, nextFuturesMetadata = Instant.EPOCH;
    private Instant nextSpotDiagnostic = Instant.EPOCH, nextLastDiagnostic = Instant.EPOCH, nextMarkDiagnostic = Instant.EPOCH;
    private volatile Health spotHealth = Health.WAITING, futuresHealth = Health.WAITING, markHealth = Health.WAITING, supplyHealth = Health.WAITING;

    public Health spotHealth() { return Instant.now().isBefore(binanceAllowed) ? Health.RATE_LIMIT : spotHealth; }
    public Health futuresHealth() {
        if (Instant.now().isBefore(futuresAllowed)) return Health.RATE_LIMIT;
        return markHealth == Health.LIVE ? futuresHealth : markHealth;
    }
    public Health supplyHealth() { return supplyHealth; }
    public boolean hasFreshQuotes(boolean futures, Instant now) {
        return futures ? futuresLast.keySet().stream().anyMatch(asset -> futuresQuote(asset, now) != null)
                : quotes.keySet().stream().anyMatch(asset -> quote(asset, now) != null);
    }

    public boolean hasAnyFreshBinanceData(Instant now) {
        return hasFreshQuotes(false, now) || futuresMarks.keySet().stream().anyMatch(asset -> futuresMark(asset, now) != null)
                || futuresLast.keySet().stream().anyMatch(asset -> futuresLast(asset, now) != null);
    }

    public String candleState(Throwable error, boolean futures) {
        while (error instanceof java.util.concurrent.CompletionException && error.getCause() != null) error = error.getCause();
        if (error == null) return "LIVE";
        if (error instanceof IllegalArgumentException && "Market or interval unavailable".equals(error.getMessage())) return "PAIR";
        if (error instanceof IllegalStateException && "Candle retrieval is busy".equals(error.getMessage())) {
            return Instant.now().isBefore(futures ? futuresAllowed : binanceAllowed) ? "RATE_LIMIT" : "WAITING";
        }
        return error instanceof Exception cause ? health(cause, false).name() : "API_ERROR";
    }

    public MarketData(Path supplyFile) {
        this(supplyFile, new Settings(1000, 10000, 3600, 300));
    }

    public MarketData(Path supplyFile, Settings settings) {
        this.supplyFile = supplyFile;
        this.settings = settings;
        this.quoteFreshness = Duration.ofMillis(settings.staleMillis());
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        worker.execute(this::refreshQuotes);
        worker.execute(() -> refreshFutures(true));
        worker.execute(() -> refreshFutures(false));
        worker.schedule(this::refreshFuturesStats, 4, TimeUnit.SECONDS);
        worker.execute(() -> {
            try {
                if (Files.isRegularFile(supplyFile)) {
                    supplies = Map.copyOf(parseSupplies(Files.readString(supplyFile)));
                }
            } catch (IOException | RuntimeException error) {
                LOG.warn("Cannot load cached CoinGecko supply", error);
            }
            refreshSupply();
        });
    }

    public Quote quote(MarketAsset asset, Instant now) {
        Quote quote = quotes.get(asset);
        return status(asset, now) == PairStatus.TRADING && quote != null && within(quote.time(), now, quoteFreshness)
                ? quote : null;
    }

    public PairStatus status(MarketAsset asset, Instant now) {
        return status(asset, now, false);
    }

    public PairStatus status(MarketAsset asset, Instant now, boolean futures) {
        PairSnapshot snapshot = futures ? futuresPairs : pairs;
        if (snapshot.received().isBefore(now.minusSeconds(300))) {
            return PairStatus.UNKNOWN;
        }
        return snapshot.pairs().getOrDefault(asset, PairStatus.UNKNOWN);
    }

    public FuturesQuote futuresQuote(MarketAsset asset, Instant now) {
        TimedPrice last = futuresLast.get(asset);
        TimedPrice mark = futuresMarks.get(asset);
        return isFuturesPriceUsable(asset, now, last) && isFuturesPriceUsable(asset, now, mark)
                ? combine(last, mark) : null;
    }

    public BigDecimal futuresMark(MarketAsset asset, Instant now) {
        var mark = futuresMarks.get(asset);
        return isFuturesPriceUsable(asset, now, mark) ? mark.value() : null;
    }

    public BigDecimal futuresLast(MarketAsset asset, Instant now) {
        var last = futuresLast.get(asset);
        return isFuturesPriceUsable(asset, now, last) ? last.value() : null;
    }

    private boolean isFuturesPriceUsable(MarketAsset asset, Instant now, TimedPrice price) {
        return !closed.get() && status(asset, now, true) == PairStatus.TRADING && price != null
                && within(price.time(), now, quoteFreshness);
    }

    static boolean fresh(Instant timestamp, Instant now) {
        return within(timestamp, now, FRESHNESS);
    }

    private static boolean within(Instant timestamp, Instant now, Duration freshness) {
        return !timestamp.isBefore(now.minus(freshness)) && !timestamp.isAfter(now.plus(FRESHNESS));
    }

    public Supply supply(MarketAsset asset) {
        return supplies.get(asset);
    }

    public void onQuotes(Consumer<Set<MarketAsset>> listener) {
        quoteListener = listener;
    }

    public void onFuturesQuotes(Consumer<Set<MarketAsset>> listener) {
        futuresListener = listener;
        if (!futuresMarks.isEmpty()) {
            listener.accept(futuresMarks.keySet());
        }
    }

    private void refreshQuotes() {
        long delay = settings.quoteMillis();
        try {
            Instant now = Instant.now();
            if (now.isBefore(binanceAllowed)) {
                delay = Math.max(1000, Duration.between(now, binanceAllowed).toMillis());
                return;
            }
            pairs = refreshPairs(pairs, BINANCE + "exchangeInfo", false, now);
            String symbols = pairs.pairs().entrySet().stream().filter(pair -> pair.getValue() == PairStatus.TRADING)
                    .map(pair -> "\"" + pair.getKey().binanceSpotSymbol() + "\"")
                    .sorted().collect(Collectors.joining(",", "[", "]"));
            var next = symbols.equals("[]") ? Map.<MarketAsset, Quote>of()
                    : parseQuotes(fetch(BINANCE + "ticker/24hr?symbols=" + encode(symbols)));
            if (now.isAfter(nextSpotDiagnostic) && reportStale("Spot", next, Quote::time)) {
                nextSpotDiagnostic = now.plusSeconds(30);
            }
            var changed = java.util.EnumSet.noneOf(MarketAsset.class);
            next.forEach((asset, quote) -> {
                Quote previous = quotes.get(asset);
                if (previous == null || !within(previous.time(), now, quoteFreshness)
                        || previous.price().compareTo(quote.price()) != 0) {
                    changed.add(asset);
                }
            });
            quotes = next;
            quoteFailures = 0;
            spotHealth = Health.LIVE;
            if (!changed.isEmpty()) {
                quoteListener.accept(changed);
            }
        } catch (IOException | RuntimeException error) {
            spotHealth = health(error, quotes.values().stream().anyMatch(quote -> within(quote.time(), Instant.now(), quoteFreshness)));
            delay = retry(++quoteFailures, 60, error) * 1000L;
            if (error instanceof RateLimit limit) {
                deferBinance(false, limit);
            }
            if (quoteFailures == 1 || quoteFailures % 8 == 0) {
                LOG.warn("Binance Spot update failed: {}", error.toString());
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return;
        } finally {
            schedule(this::refreshQuotes, delay);
        }
    }

    private PairSnapshot refreshPairs(PairSnapshot current, String endpoint, boolean futures, Instant now)
            throws IOException, InterruptedException {
        if (now.isBefore(futures ? nextFuturesMetadata : nextSpotMetadata)) return current;
        try {
            var pairs = parsePairs(fetch(endpoint), futures);
            Instant received = Instant.now();
            if (futures) nextFuturesMetadata = received.plusSeconds(120);
            else nextSpotMetadata = received.plusSeconds(120);
            return new PairSnapshot(received, pairs);
        } catch (IOException | RuntimeException error) {
            if (error instanceof RateLimit || current.pairs().isEmpty()) throw error;
            if (futures) nextFuturesMetadata = now.plusSeconds(12);
            else nextSpotMetadata = now.plusSeconds(12);
            LOG.debug("Binance {} exchange information refresh failed: {}", futures ? "Futures" : "Spot", error.toString());
            return current;
        }
    }

    private static Health health(Exception error, boolean hasUsableQuotes) {
        if (error instanceof RateLimit) return Health.RATE_LIMIT;
        if (error instanceof java.net.http.HttpTimeoutException) return Health.RETRYING;
        if (error instanceof ProviderError || error instanceof RuntimeException) return Health.API_ERROR;
        return hasUsableQuotes ? Health.RETRYING : Health.OFFLINE;
    }

    private void refreshSupply() {
        long delay = settings.supplySeconds();
        try {
            String ids = GECKO_IDS.keySet().stream().sorted().collect(Collectors.joining(","));
            var next = new EnumMap<MarketAsset, Supply>(MarketAsset.class);
            next.putAll(supplies);
            next.putAll(parseSupplies(fetch(COINGECKO + encode(ids))));
            JsonArray snapshot = new JsonArray();
            next.forEach((asset, supply) -> {
                JsonObject row = new JsonObject();
                row.addProperty("id", asset.coinGeckoId());
                row.addProperty("circulating_supply", supply.circulating());
                row.addProperty("market_cap", supply.marketCap());
                snapshot.add(row);
            });
            Path temporary = supplyFile.resolveSibling(supplyFile.getFileName() + ".tmp");
            Files.writeString(temporary, snapshot.toString());
            Files.move(temporary, supplyFile, ATOMIC_MOVE, REPLACE_EXISTING);
            supplies = Map.copyOf(next);
            supplyFailures = 0;
            supplyHealth = Health.LIVE;
            quoteListener.accept(next.keySet());
        } catch (IOException | RuntimeException error) {
            supplyHealth = Health.RETRYING;
            delay = Math.max(60, retry(++supplyFailures, 3600, error));
            if (supplyFailures == 1) {
                LOG.warn("CoinGecko supply update failed: {}", error.toString());
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return;
        } finally {
            schedule(this::refreshSupply, delay * 1000L);
        }
    }

    private void refreshFutures(boolean mark) {
        long delay = settings.quoteMillis();
        try {
            Instant now = Instant.now();
            if (now.isBefore(futuresAllowed)) {
                delay = Math.max(1000, Duration.between(now, futuresAllowed).toMillis());
                return;
            }
            PairSnapshot previousPairs = futuresPairs;
            if (mark) futuresPairs = refreshPairs(previousPairs, FUTURES + "v1/exchangeInfo", true, now);
            var previous = mark ? futuresMarks : futuresLast;
            int failures = mark ? markFailures : futuresFailures;
            String endpoint = mark ? "v1/premiumIndex" : "v2/ticker/price";
            var latest = newestFutures(previous, parseFuturesPrices(fetch(FUTURES + endpoint), mark ? "markPrice" : "price"));
            if (now.isAfter(mark ? nextMarkDiagnostic : nextLastDiagnostic)
                    && reportStale(mark ? "Mark Price" : "Futures Last", latest, TimedPrice::time)) {
                if (mark) nextMarkDiagnostic = now.plusSeconds(30);
                else nextLastDiagnostic = now.plusSeconds(30);
            }
            var changed = changedFutures(previous, latest, Instant.now(), futuresPairs != previousPairs || failures > 0);
            if (mark) {
                futuresMarks = latest;
                markFailures = 0;
                markHealth = Health.LIVE;
            } else {
                futuresLast = latest;
                futuresFailures = 0;
                futuresHealth = Health.LIVE;
            }
            if (!changed.isEmpty()) futuresListener.accept(changed);
        } catch (IOException | RuntimeException error) {
            var prices = mark ? futuresMarks : futuresLast;
            Health next = health(error, prices.values().stream().anyMatch(price -> within(price.time(), Instant.now(), quoteFreshness)));
            int failures;
            if (mark) {
                markHealth = next;
                failures = ++markFailures;
            } else {
                futuresHealth = next;
                failures = ++futuresFailures;
            }
            delay = retry(failures, 60, error) * 1000L;
            if (error instanceof RateLimit limit) deferBinance(true, limit);
            if (failures == 1 || failures % 8 == 0) {
                LOG.warn("Binance {} update failed: {}", mark ? "Mark Price" : "Futures Last Price", error.toString());
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return;
        } finally {
            schedule(() -> refreshFutures(mark), delay);
        }
    }

    private <T> boolean reportStale(String feed, Map<MarketAsset, T> data, java.util.function.Function<T, Instant> time) {
        if (!LOG.isDebugEnabled()) return false;
        Instant now = Instant.now();
        var stale = new java.util.StringJoiner(", ");
        data.forEach((asset, row) -> {
            Duration age = Duration.between(time.apply(row), now);
            if (age.compareTo(quoteFreshness) > 0) stale.add(asset.name() + "=" + age.toMillis() + "ms");
        });
        if (stale.length() == 0) return false;
        LOG.debug("Binance {} returned stale market data: {}", feed, stale);
        return true;
    }

    private synchronized void deferBinance(boolean futures, RateLimit limit) {
        Instant until = Instant.now().plusSeconds(limit.retryAfter);
        if (futures) {
            if (until.isAfter(futuresAllowed)) futuresAllowed = until;
        } else if (until.isAfter(binanceAllowed)) binanceAllowed = until;
    }

    public Quote futuresStats(MarketAsset asset) { return futuresStats.get(asset); }

    private void refreshFuturesStats() {
        long delay = 30_000;
        try {
            if (Instant.now().isBefore(futuresAllowed)) return;
            futuresStats = parseTickers(fetch(FUTURES + "v1/ticker/24hr"), FUTURES_SYMBOLS, true);
        } catch (IOException | RuntimeException error) {
            if (error instanceof RateLimit limit) deferBinance(true, limit);
            LOG.debug("Binance futures 24h statistics request failed: {}", error.toString());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            schedule(this::refreshFuturesStats, delay);
        }
    }

    public CompletableFuture<List<Candle>> candles(MarketAsset asset, String interval, long before) {
        return candles(asset, interval, before, false);
    }

    public CompletableFuture<List<Candle>> candles(MarketAsset asset, String interval, long before, boolean futures) {
        if (!INTERVALS.contains(interval) || before < 0 || status(asset, Instant.now(), futures) != PairStatus.TRADING) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Market or interval unavailable"));
        }
        CandlePage page = new CandlePage(asset, interval, before, futures);
        Instant now = Instant.now();
        synchronized (candles) {
            CachedCandles cached = candles.get(page);
            if (cached != null && now.isBefore(cached.expires())) return CompletableFuture.completedFuture(cached.values());
            var pending = candleInFlight.get(page);
            if (pending != null) return pending;
            if (closed.get() || now.isBefore(futures ? futuresAllowed : binanceAllowed) || now.isBefore(candlesAllowed)
                    || !candleRequest.tryAcquire()) {
                return CompletableFuture.failedFuture(new IllegalStateException("Candle retrieval is busy"));
            }
            candlesAllowed = now.plusSeconds(1);
            return scheduleCandle(page);
        }
    }

    private CompletableFuture<List<Candle>> scheduleCandle(CandlePage page) {
        MarketAsset asset = page.asset();
        String interval = page.interval();
        boolean futures = page.futures();
        long before = page.before();
        try {
            var request = CompletableFuture.supplyAsync(() -> {
                try {
                    String end = before == 0 ? "" : "&endTime=" + (before - 1);
                    String endpoint = futures ? FUTURES + "v1/klines" : BINANCE + "klines";
                    String symbol = futures ? asset.binanceFuturesSymbol() : asset.binanceSpotSymbol();
                    var values = parseCandles(fetch(endpoint + "?symbol=" + symbol
                            + "&interval=" + interval + "&limit=" + settings.candleCount() + end),
                            futures ? asset.contractMultiplier() : 1);
                    synchronized (candles) {
                        candles.put(page, new CachedCandles(Instant.now().plusSeconds(before == 0 ? 15 : 3600), values));
                        if (candles.size() > 64) {
                            candles.remove(candles.keySet().iterator().next());
                        }
                    }
                    return values;
                } catch (IOException | RuntimeException | InterruptedException error) {
                    if (error instanceof RateLimit limit) {
                        deferBinance(futures, limit);
                    }
                    if (error instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    } else {
                        LOG.debug("Binance candle request failed for {} {} (futures={}): {}", asset, interval, futures, error.toString());
                    }
                    throw new java.util.concurrent.CompletionException(error);
                } finally {
                    candleRequest.release();
                }
            }, worker);
            candleInFlight.put(page, request);
            request.whenComplete((value, error) -> {
                synchronized (candles) { candleInFlight.remove(page, request); }
            });
            return request;
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            candleRequest.release();
            return CompletableFuture.failedFuture(stopped);
        }
    }

    private String fetch(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> result = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (result.statusCode() == 429 || result.statusCode() == 418) {
            throw new RateLimit(Math.max(30, result.headers().firstValueAsLong("Retry-After").orElse(60)));
        }
        if (result.statusCode() != 200) {
            throw new ProviderError("Market data HTTP " + result.statusCode());
        }
        return result.body();
    }

    private static final class ProviderError extends IOException {
        private ProviderError(String message) { super(message); }
    }

    private static long retry(int failures, int maximum, Exception error) {
        long delay = Math.min(maximum, 1L << Math.min(failures, 12));
        return error instanceof RateLimit limit ? Math.max(delay, limit.retryAfter) : delay;
    }

    private void schedule(Runnable task, long millis) {
        if (!closed.get() && !Thread.currentThread().isInterrupted()) {
            try {
                worker.schedule(task, millis, TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // Server stopped between the check and scheduling.
            }
        }
    }

    static Map<MarketAsset, PairStatus> parsePairs(String json) {
        return parsePairs(json, false);
    }

    static Map<MarketAsset, PairStatus> parsePairs(String json, boolean futures) {
        JsonArray symbols = JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("symbols");
        if (symbols.isEmpty()) {
            throw new IllegalArgumentException("Empty Binance market listing");
        }
        var result = new EnumMap<MarketAsset, PairStatus>(MarketAsset.class);
        var symbolsByName = futures ? FUTURES_SYMBOLS : SYMBOLS;
        symbolsByName.values().forEach(asset -> result.put(asset, PairStatus.DELISTED));
        for (JsonElement symbol : symbols) {
            JsonObject row = symbol.getAsJsonObject();
            MarketAsset asset = symbolsByName.get(row.get("symbol").getAsString());
            if (asset != null) {
                result.put(asset, row.get("status").getAsString().equals("TRADING")
                        ? PairStatus.TRADING : PairStatus.PAUSED);
            }
        }
        return Map.copyOf(result);
    }

    static Map<MarketAsset, FuturesQuote> parseFutures(String prices, String marks) {
        var marksByAsset = parseFuturesPrices(marks, "markPrice");
        var result = new EnumMap<MarketAsset, FuturesQuote>(MarketAsset.class);
        parseFuturesPrices(prices, "price").forEach((asset, last) -> {
            var mark = marksByAsset.get(asset);
            if (mark != null) {
                result.put(asset, combine(last, mark));
            }
        });
        return Map.copyOf(result);
    }

    private static FuturesQuote combine(TimedPrice last, TimedPrice mark) {
        return new FuturesQuote(last.value(), mark.value(), last.time().isBefore(mark.time()) ? last.time() : mark.time());
    }

    private static Map<MarketAsset, TimedPrice> parseFuturesPrices(String json, String field) {
        var prices = new EnumMap<MarketAsset, TimedPrice>(MarketAsset.class);
        for (JsonElement item : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject row = item.getAsJsonObject();
            MarketAsset asset = FUTURES_SYMBOLS.get(row.get("symbol").getAsString());
            if (asset != null) {
                BigDecimal multiplier = BigDecimal.valueOf(asset.contractMultiplier());
                prices.put(asset, new TimedPrice(positive(row.get(field)).divide(multiplier),
                        Instant.ofEpochMilli(row.get("time").getAsLong())));
            }
        }
        return Map.copyOf(prices);
    }

    private Set<MarketAsset> changedFutures(Map<MarketAsset, TimedPrice> previous,
                                            Map<MarketAsset, TimedPrice> next, Instant now, boolean refreshAll) {
        var changed = java.util.EnumSet.noneOf(MarketAsset.class);
        next.forEach((asset, price) -> {
            var old = previous.get(asset);
            if (refreshAll || old == null || !within(old.time(), now, quoteFreshness)
                    || old.value().compareTo(price.value()) != 0) {
                changed.add(asset);
            }
        });
        return changed;
    }

    private static Map<MarketAsset, TimedPrice> newestFutures(Map<MarketAsset, TimedPrice> previous,
                                                               Map<MarketAsset, TimedPrice> received) {
        var latest = new EnumMap<MarketAsset, TimedPrice>(MarketAsset.class);
        Instant futureLimit = Instant.now().plus(FRESHNESS);
        received.forEach((asset, price) -> {
            var old = previous.get(asset);
            if (!price.time().isAfter(futureLimit)) {
                latest.put(asset, old != null && old.time().isAfter(price.time()) && !old.time().isAfter(futureLimit)
                        ? old : price);
            }
        });
        return Map.copyOf(latest);
    }

    static Map<MarketAsset, Quote> parseQuotes(String json) {
        return parseTickers(json, SYMBOLS, false);
    }

    private static Map<MarketAsset, Quote> parseTickers(String json, Map<String, MarketAsset> symbols, boolean futures) {
        var result = new EnumMap<MarketAsset, Quote>(MarketAsset.class);
        for (JsonElement item : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject row = item.getAsJsonObject();
            MarketAsset asset = symbols.get(row.get("symbol").getAsString());
            if (asset != null) {
                BigDecimal price = positive(row.get("lastPrice"));
                BigDecimal high = positive(row.get("highPrice"));
                BigDecimal low = positive(row.get("lowPrice"));
                BigDecimal volume = decimal(row.get("volume"));
                if (low.compareTo(price) > 0 || high.compareTo(price) < 0 || volume.signum() < 0) {
                    throw new IllegalArgumentException("Invalid Binance ticker values");
                }
                BigDecimal multiplier = BigDecimal.valueOf(futures ? asset.contractMultiplier() : 1);
                result.put(asset, new Quote(price.divide(multiplier), decimal(row.get("priceChangePercent")),
                        high.divide(multiplier), low.divide(multiplier), volume.multiply(multiplier),
                        Instant.ofEpochMilli(row.get("closeTime").getAsLong())));
            }
        }
        return Map.copyOf(result);
    }

    static Map<MarketAsset, Supply> parseSupplies(String json) {
        var result = new EnumMap<MarketAsset, Supply>(MarketAsset.class);
        for (JsonElement item : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject row = item.getAsJsonObject();
            MarketAsset asset = GECKO_IDS.get(row.get("id").getAsString());
            if (asset != null && row.has("circulating_supply") && !row.get("circulating_supply").isJsonNull()
                    && row.has("market_cap") && !row.get("market_cap").isJsonNull()) {
                BigDecimal circulating = decimal(row.get("circulating_supply"));
                BigDecimal marketCap = decimal(row.get("market_cap"));
                if (circulating.signum() > 0 && marketCap.signum() >= 0) {
                    result.put(asset, new Supply(circulating, marketCap));
                }
            }
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("No usable CoinGecko supply");
        }
        return result;
    }

    static List<Candle> parseCandles(String json) {
        return parseCandles(json, 1);
    }

    static List<Candle> parseCandles(String json, int multiplier) {
        var result = new java.util.ArrayList<Candle>();
        long last = -1;
        for (JsonElement item : JsonParser.parseString(json).getAsJsonArray()) {
            JsonArray row = item.getAsJsonArray();
            long opened = row.get(0).getAsLong();
            long closed = row.get(6).getAsLong();
            BigDecimal open = positive(row.get(1));
            BigDecimal high = positive(row.get(2));
            BigDecimal low = positive(row.get(3));
            BigDecimal close = positive(row.get(4));
            BigDecimal volume = decimal(row.get(5));
            if (opened <= last || closed < opened || high.compareTo(open.max(close)) < 0
                    || low.compareTo(open.min(close)) > 0 || volume.signum() < 0) {
                throw new IllegalArgumentException("Invalid Binance candle");
            }
            BigDecimal factor = BigDecimal.valueOf(multiplier);
            result.add(new Candle(opened, open.divide(factor), high.divide(factor), low.divide(factor),
                    close.divide(factor), volume.multiply(factor), closed));
            last = opened;
        }
        return List.copyOf(result);
    }

    private static BigDecimal decimal(JsonElement element) {
        String raw = element.getAsString();
        if (raw.length() > 64) {
            throw new IllegalArgumentException("Invalid market decimal");
        }
        BigDecimal value = new BigDecimal(raw);
        if (Math.abs((long) value.scale()) > 40 || value.precision() > 40) {
            throw new IllegalArgumentException("Invalid market precision");
        }
        return value;
    }

    private static BigDecimal positive(JsonElement element) {
        BigDecimal value = decimal(element);
        if (value.signum() <= 0) {
            throw new IllegalArgumentException("Nonpositive market price");
        }
        return value;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static final class RateLimit extends IOException {
        private final long retryAfter;

        private RateLimit(long retryAfter) {
            super("Market data provider throttled requests");
            this.retryAfter = retryAfter;
        }
    }

    @Override
    public void close() {
        closed.set(true);
        worker.shutdownNow();
    }
}
