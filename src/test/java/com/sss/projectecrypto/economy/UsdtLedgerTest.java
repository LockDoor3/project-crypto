package com.sss.projectecrypto.economy;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.sss.projectecrypto.economy.UsdtLedger.Operation.*;

public final class UsdtLedgerTest {
    public static void main(String[] args) throws Exception {
        checkAssets();
        Path directory = Files.createTempDirectory("projecte-crypto-ledger-");
        Path path = directory.resolve("account.journal");
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID transfer = UUID.randomUUID();
        try (UsdtLedger ledger = new UsdtLedger(path)) {
            ledger.apply(UUID.randomUUID(), GIVE, alice, null, amount("40"));
            check(ledger.apply(transfer, TRANSFER, alice, bob, amount("15")), "first transfer");
            check(!ledger.apply(transfer, TRANSFER, alice, bob, amount("15.000")), "duplicate transfer");
            expectInvalid(() -> ledger.apply(transfer, TRANSFER, alice, bob, amount("16")));
            expectInvalid(() -> ledger.apply(UUID.randomUUID(), TRANSFER, alice, alice, amount("1")));
            expectInvalid(() -> ledger.apply(UUID.randomUUID(), TAKE, alice, null, amount("-1")));
            expectInvalid(() -> ledger.apply(UUID.randomUUID(), GIVE, alice, null, amount("0.000000001")));
            ledger.apply(UUID.randomUUID(), SET, bob, null, ExchangeRates.MAX_USDT);
            expectInvalid(() -> ledger.apply(UUID.randomUUID(), TRANSFER, alice, bob, amount("2")));
            checkAmount("25", ledger.balance(alice).available());
            ledger.apply(UUID.randomUUID(), PAYOUT, bob, null, amount("9999999999999999999999999"));
            ledger.apply(UUID.randomUUID(), TAKE, bob, null, amount("5"));
            checkAmount("9999999999999999999999994", ledger.balance(bob).pending());
            check(ledger.balance(bob).available().compareTo(ExchangeRates.MAX_USDT) == 0, "refill");
            check(ledger.history(bob, 0, 2).get(1).operation() == PAYOUT, "history paging");
            check(ledger.history(alice, 0, 20).size() == 2, "rejected changes absent from history");
        }

        long completeSize = Files.size(path);
        Files.write(path, new byte[]{1, 2, 3}, StandardOpenOption.APPEND);
        try (UsdtLedger restarted = new UsdtLedger(path);
             UsdtLedger separateWorld = new UsdtLedger(directory.resolve("other-world.journal"))) {
            check(Files.size(path) == completeSize, "incomplete tail recovered");
            check(!restarted.apply(transfer, TRANSFER, alice, bob, amount("15")), "duplicate across restart");
            checkAmount("25", restarted.balance(alice).available());
            checkAmount("0", separateWorld.balance(alice).available());
            concurrentSpend(restarted, alice, UUID.randomUUID(), UUID.randomUUID());
            checkAmount("5", restarted.balance(alice).available());
        }

        Path damaged = directory.resolve("damaged.journal");
        byte[] data = Files.readAllBytes(path);
        data[12] ^= 1;
        Files.write(damaged, data);
        try (UsdtLedger ignored = new UsdtLedger(damaged)) {
            throw new AssertionError("Corrupt journal accepted");
        } catch (IOException expected) {
            check(Files.size(damaged) == data.length, "corrupt full record preserved");
        }
        checkRate(directory.resolve("rate.journal"));
    }

    private static void checkAssets() {
        check(MarketAsset.values().length == 20, "twenty market assets");
        check(MarketAsset.GRAM.displayName().equals("Gram"), "GRAM name");
        check(MarketAsset.GRAM.binanceSpotSymbol().equals("GRAMUSDT"), "GRAM spot");
        check(MarketAsset.GRAM.binanceFuturesSymbol().equals("GRAMUSDT"), "GRAM futures");
        check(MarketAsset.GRAM.verifiedCoinGeckoId().orElseThrow().equals("the-open-network"), "CoinGecko ID");
        check(MarketAsset.PEPE.binanceFuturesSymbol().equals("1000PEPEUSDT"), "PEPE multiplier");
    }

    private static void checkRate(Path path) throws IOException {
        UUID sender = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-29T08:00:00Z");
        Clock frozen = Clock.fixed(now, ZoneOffset.UTC);
        try (UsdtLedger ledger = new UsdtLedger(path, frozen)) {
            ledger.apply(UUID.randomUUID(), SET, sender, null, amount("25"));
            for (int index = 0; index < 20; index++) {
                ledger.apply(UUID.randomUUID(), TRANSFER, sender, recipient, amount("1"));
            }
            expectInvalid(() -> ledger.apply(UUID.randomUUID(), TRANSFER, sender, recipient, amount("1")));
        }
        try (UsdtLedger restarted = new UsdtLedger(path, frozen)) {
            expectInvalid(() -> restarted.apply(UUID.randomUUID(), TRANSFER, sender, recipient, amount("1")));
        }
        try (UsdtLedger afterMinute = new UsdtLedger(path, Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC))) {
            check(afterMinute.apply(UUID.randomUUID(), TRANSFER, sender, recipient, amount("1")),
                    "minute rate window expires");
        }
    }

    private static void concurrentSpend(UsdtLedger ledger, UUID sender, UUID first, UUID second) throws Exception {
        var workers = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Future<Boolean> left = workers.submit(() -> spend(ledger, sender, first, start));
            Future<Boolean> right = workers.submit(() -> spend(ledger, sender, second, start));
            start.countDown();
            check(left.get() ^ right.get(), "only one competing transfer succeeds");
            checkAmount("20", ledger.balance(first).available().add(ledger.balance(second).available()));
        } finally {
            workers.shutdownNow();
        }
    }

    private static boolean spend(UsdtLedger ledger, UUID sender, UUID target, CountDownLatch start)
            throws InterruptedException, IOException {
        start.await();
        try {
            return ledger.apply(UUID.randomUUID(), TRANSFER, sender, target, amount("20"));
        } catch (IllegalArgumentException expected) {
            return false;
        }
    }

    private static BigDecimal amount(String value) {
        return new BigDecimal(value);
    }

    private static void checkAmount(String expected, BigDecimal actual) {
        check(amount(expected).compareTo(actual) == 0, "expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    private static void expectInvalid(IoOperation operation) throws IOException {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected request to be rejected");
    }

    private interface IoOperation {
        void run() throws IOException;
    }
}
