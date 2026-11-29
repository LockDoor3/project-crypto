package com.sss.projectecrypto.market;

import com.sss.projectecrypto.economy.MarketAsset;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static com.sss.projectecrypto.economy.MarketAsset.*;

public final class MarketDataTest {
    public static void main(String[] args) throws Exception {
        checkParsers();
        if (args.length == 1 && args[0].equals("live")) {
            checkLiveFeeds();
        }
    }

    private static void checkParsers() {
        var pairs = MarketData.parsePairs("""
                {"symbols":[{"symbol":"BTCUSDT","status":"TRADING"},
                            {"symbol":"GRAMUSDT","status":"BREAK"}]}
                """);
        require(pairs.get(BTC) == MarketData.PairStatus.TRADING, "active pair");
        require(pairs.get(GRAM) == MarketData.PairStatus.PAUSED, "temporary suspension");
        require(pairs.get(SHIB) == MarketData.PairStatus.DELISTED, "missing from successful listing");
        reject(() -> MarketData.parsePairs("{\"symbols\":[]}"));
        reject(() -> MarketData.parsePairs("{\"code\":429}"));

        String payload = """
                [{"symbol":"BTCUSDT","lastPrice":"100","highPrice":"120","lowPrice":"90",
                  "volume":"50","priceChangePercent":"-0.5","closeTime":100000}]
                """;
        var quote = MarketData.parseQuotes(payload).get(BTC);
        amount("100", quote.price());
        amount("-0.5", quote.changePercent());
        require(MarketData.fresh(quote.time(), Instant.ofEpochMilli(105000)), "freshness boundary");
        require(!MarketData.fresh(quote.time(), Instant.ofEpochMilli(105001)), "stale quote");
        require(!MarketData.fresh(quote.time(), Instant.ofEpochMilli(94999)), "clock skew boundary");
        reject(() -> MarketData.parseQuotes(payload.replace("\"100\"", "\"NaN\"")));
        reject(() -> MarketData.parseQuotes(payload.replace("\"100\"", "\"121\"")));
        var supply = MarketData.parseSupplies("""
                [{"id":"the-open-network","circulating_supply":2900385278.502892,"market_cap":2700000000},
                 {"id":"bitcoin","circulating_supply":null,"market_cap":1}]
                """);
        amount("2900385278.502892", supply.get(GRAM).circulating());
        require(!supply.containsKey(BTC), "missing supply");
        reject(() -> MarketData.parseSupplies("[]"));

        var futures = MarketData.parseFutures("""
                [{"symbol":"1000SHIBUSDT","price":"0.012","time":100000},
                 {"symbol":"1000PEPEUSDT","price":"0.021","time":99999}]
                """, """
                [{"symbol":"1000SHIBUSDT","markPrice":"0.011","time":99998},
                 {"symbol":"1000PEPEUSDT","markPrice":"0.020","time":100003}]
                """);
        amount("0.000012", futures.get(SHIB).price());
        amount("0.000011", futures.get(SHIB).markPrice());
        amount("0.000020", futures.get(PEPE).markPrice());
        require(futures.get(SHIB).time().toEpochMilli() == 99998, "older feed timestamp");
        String candles = """
                [[100000,"5","7","4","6","10",100999],[101000,"6","6","4","5","20",101999]]
                """;
        var parsedCandles = MarketData.parseCandles(candles, 1000);
        amount("0.006", parsedCandles.get(0).close());
        amount("10000", parsedCandles.get(0).volume());
        reject(() -> MarketData.parseCandles(candles.replace("\"7\"", "\"3\"")));
        System.out.println("Market parsing, supply, staleness, delisting and contract normalization passed.");
    }

    private static void checkLiveFeeds() throws Exception {
        var snapshot = Files.createTempDirectory("projecte-crypto-market-").resolve("supply.json");
        try (var service = new MarketData(snapshot)) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
            while (System.nanoTime() < deadline
                    && (service.quote(BTC, Instant.now()) == null || service.supply(GRAM) == null
                    || service.futuresQuote(BTC, Instant.now()) == null)) {
                Thread.sleep(250);
            }
            require(service.quote(BTC, Instant.now()) != null, "live spot");
            require(service.futuresQuote(BTC, Instant.now()) != null, "live futures");
            require(service.supply(GRAM) != null && Files.isRegularFile(snapshot), "live supply snapshot");
            require(service.candles(GRAM, "1m", 0).get(8, TimeUnit.SECONDS).size() == 300, "live spot candles");
            System.out.println("Binance Spot, Binance USD-M Futures and CoinGecko live smoke checks passed.");
        }
    }

    private static void amount(String expected, BigDecimal value) {
        require(new BigDecimal(expected).compareTo(value) == 0, "amount " + expected);
    }

    private static void require(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void reject(Runnable parse) {
        try {
            parse.run();
        } catch (IllegalArgumentException | IllegalStateException | NullPointerException expected) {
            return;
        }
        throw new AssertionError("Invalid payload accepted");
    }
}
