package com.sss.projectecrypto.economy;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.UUID;

import static com.sss.projectecrypto.economy.FuturesPosition.Side.LONG;
import static com.sss.projectecrypto.economy.FuturesPosition.Side.SHORT;
import static com.sss.projectecrypto.economy.MarketAsset.BTC;
import static com.sss.projectecrypto.economy.UsdtLedger.Operation.*;

public final class FuturesTradingTest {
    private static final BigDecimal ENTRY = number("100");
    private static final BigDecimal FIVE = number("5");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    public static void main(String[] args) throws IOException {
        formulas();
        persistenceAndRisk();
        limits();
        pendingPayout();
        capacity();
        System.out.println("Futures arithmetic, isolated margin, protections, limits and offline recovery passed.");
    }

    private static void formulas() {
        UUID owner = UUID.randomUUID();
        var buy = FuturesPosition.open(UUID.randomUUID(), owner, BTC, LONG, 125, FIVE, ENTRY);
        var sell = FuturesPosition.open(UUID.randomUUID(), owner, BTC, SHORT, 125, FIVE, ENTRY);
        amount("625", buy.notional());
        amount("99.2", buy.liquidationPrice());
        amount("100.8", sell.liquidationPrice());
        amount("0", buy.pnl(ENTRY));
        amount("6.25", buy.pnl(number("101")));
        amount("6.25", sell.pnl(number("99")));
        require(!buy.liquidatable(number("99.20000001")) && buy.liquidatable(number("99.2")), "long threshold");
        require(!sell.liquidatable(number("100.79999999")) && sell.liquidatable(number("100.8")), "short threshold");
        amount("0", buy.payout(number("1")));
        amount("0", sell.payout(number("999")));

        var padded = sell.addMargin(FIVE);
        amount("625", padded.notional());
        amount("6.25", padded.quantity());
        amount("101.6", padded.liquidationPrice());
        var initial = FuturesPosition.open(UUID.randomUUID(), owner, BTC, LONG, 1, number("10"), ENTRY);
        amount("0", initial.liquidationPrice());
        var increased = initial.increase(number("10"), number("200"));
        amount("20", increased.notional());
        amount("0.15", increased.quantity());
        amount("133.33333333333333333333333333333333", increased.entryPrice());
        amount("2.5", increased.pnl(number("150")));
        rejectUnchecked(() -> FuturesPosition.open(UUID.randomUUID(), owner, BTC, LONG, 0, FIVE, ENTRY));
        rejectUnchecked(() -> FuturesPosition.open(UUID.randomUUID(), owner, BTC, SHORT, 126, FIVE, ENTRY));
        rejectUnchecked(() -> FuturesPosition.open(UUID.randomUUID(), owner, BTC, LONG, 1, number("4.99999999"), ENTRY));
    }

    private static void persistenceAndRisk() throws IOException {
        UUID owner = UUID.randomUUID();
        UUID longId = UUID.randomUUID();
        UUID shortId = UUID.randomUUID();
        var path = Files.createTempDirectory("projecte-futures-risk-").resolve("ledger.journal");
        try (var ledger = new UsdtLedger(path)) {
            ledger.apply(UUID.randomUUID(), SET, owner, null, number("50"));
            ledger.openFuture(owner, longId, BTC, LONG, 125, FIVE, ENTRY);
            ledger.openFuture(owner, shortId, BTC, SHORT, 1, FIVE, ENTRY);
            ledger.addFutureMargin(owner, shortId, FIVE);
            ledger.increaseFuture(owner, shortId, FIVE, ENTRY);
            amount("30", ledger.freeUsdt(owner));
            require(ledger.futuresPositions(owner).size() == 2, "independent positions");
            require(ledger.processFutures(BTC, () -> null, () -> number("90")).isEmpty(), "stale mark blocks liquidation");
            require(ledger.processFutures(BTC, () -> ENTRY, () -> number("90")).isEmpty(), "last price cannot liquidate");
        }
        try (var recovered = new UsdtLedger(path)) {
            amount("15", recovered.futuresPosition(owner, shortId).margin());
            var closed = recovered.processFutures(BTC, () -> number("99.2"), () -> null);
            require(closed.size() == 1 && closed.get(0).operation() == FUT_LIQUIDATE, "fresh mark liquidates offline");
            amount("30", recovered.freeUsdt(owner));
            require(recovered.processFutures(BTC, () -> number("99"), () -> null).isEmpty(), "cannot liquidate twice");
            reject(() -> recovered.closeFuture(owner, longId, ENTRY, ENTRY));
            recovered.protectFuture(owner, shortId, FuturesPosition.Rule.TRAILING_PERCENT, number("10"), ENTRY);
            recovered.processFutures(BTC, () -> number("80"), () -> number("80"));
            amount("80", recovered.futuresPosition(owner, shortId).protection().reference());
        }
        try (var recovered = new UsdtLedger(path)) {
            var position = recovered.futuresPosition(owner, shortId);
            recovered.protectFuture(owner, shortId, FuturesPosition.Rule.STOP_LOSS, number("88"), number("80"));
            recovered.protectFuture(owner, shortId, FuturesPosition.Rule.TAKE_PROFIT, number("60"), number("80"));
            require(recovered.processFutures(BTC, () -> number("87.99"), () -> number("87")).isEmpty(),
                    "short trailing boundary");
            var settled = recovered.processFutures(BTC, () -> number("88"), () -> number("89"));
            require(settled.size() == 1 && settled.get(0).operation() == FUT_AUTO_CLOSE, "overlapping rules settle once");
            amount("16.1", settled.get(0).amount());
            amount("46.1", recovered.freeUsdt(owner));
            require(recovered.futuresPositions(owner).isEmpty(), "automatic close removes protection");
            amount("80", position.protection().reference());
        }
        try (var recovered = new UsdtLedger(path)) {
            require(recovered.futuresPositions(owner).isEmpty(), "closed positions stay closed");
            amount("46.1", recovered.freeUsdt(owner));
        }
    }

    private static void limits() throws IOException {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var path = Files.createTempDirectory("projecte-futures-limit-").resolve("ledger.journal");
        try (var ledger = new UsdtLedger(path)) {
            ledger.apply(UUID.randomUUID(), SET, owner, null, number("20"));
            ledger.saveFutureLimit(new FuturesBook.Limit(id, owner, BTC, LONG, 10, FIVE, number("95")));
            amount("15", ledger.freeUsdt(owner));
            ledger.saveFutureLimit(new FuturesBook.Limit(id, owner, BTC, LONG, 10, number("8"), number("90")));
            amount("12", ledger.freeUsdt(owner));
            reject(() -> ledger.apply(UUID.randomUUID(), TAKE, owner, null, number("13")));
            require(ledger.processFutures(BTC, () -> number("90"), () -> number("90.01")).isEmpty(), "no worse fill");
        }
        try (var ledger = new UsdtLedger(path)) {
            amount("12", ledger.freeUsdt(owner));
            require(ledger.processFutures(BTC, () -> null, () -> number("89")).isEmpty(), "no fill without mark");
            var fills = ledger.processFutures(BTC, () -> number("89"), () -> number("89"));
            require(fills.size() == 1 && fills.get(0).operation() == FUT_FILL_LIMIT, "better offline fill");
            amount("89", ledger.futuresPosition(owner, id).entryPrice());
            amount("12", ledger.freeUsdt(owner));
            ledger.closeFuture(owner, id, number("89"), number("89"));
            amount("20", ledger.freeUsdt(owner));
            UUID cancelled = UUID.randomUUID();
            ledger.saveFutureLimit(new FuturesBook.Limit(cancelled, owner, BTC, SHORT, 20, FIVE, number("110")));
            ledger.cancelFutureLimit(owner, cancelled);
            amount("20", ledger.freeUsdt(owner));
        }
    }

    private static void pendingPayout() throws IOException {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        try (var ledger = new UsdtLedger(Files.createTempDirectory("projecte-futures-payout-").resolve("ledger.journal"))) {
            ledger.apply(UUID.randomUUID(), SET, owner, null, ExchangeRates.MAX_USDT);
            ledger.openFuture(owner, id, BTC, LONG, 125, FIVE, ENTRY);
            ledger.apply(UUID.randomUUID(), SET, owner, null, ExchangeRates.MAX_USDT);
            var payout = ledger.closeFuture(owner, id, number("101"), ENTRY);
            amount("11.25", payout.amount());
            amount("11.25", ledger.balance(owner).pending());
            amount(ExchangeRates.MAX_USDT.toPlainString(), ledger.balance(owner).available());
            reject(() -> ledger.closeFuture(owner, id, number("101"), ENTRY));
            amount("11.25", ledger.balance(owner).pending());
        }
    }

    private static void capacity() throws IOException {
        UUID owner = UUID.randomUUID();
        var early = java.time.Instant.parse("2026-11-29T09:00:00Z");
        var path = Files.createTempDirectory("projecte-futures-capacity-").resolve("ledger.journal");
        try (var ledger = new UsdtLedger(path, java.time.Clock.fixed(early, java.time.ZoneOffset.UTC))) {
            ledger.apply(UUID.randomUUID(), SET, owner, null, number("200"));
            var first = ledger.openFuture(owner, UUID.randomUUID(), BTC, LONG, 1, FIVE, ENTRY,
                    number("95"), number("110"));
            require(first.protection().count() == 2, "protection saved with opening");
            for (int i = 1; i < 20; i++) {
                ledger.openFuture(owner, UUID.randomUUID(), BTC, SHORT, 1, FIVE, ENTRY);
            }
            amount("100", ledger.freeUsdt(owner));
        }
        try (var ledger = new UsdtLedger(path, java.time.Clock.fixed(early.plusSeconds(61), java.time.ZoneOffset.UTC))) {
            require(ledger.futuresPositions(owner).size() == 20, "twenty persisted positions");
            require(ledger.futuresPositions(owner).get(0).protection().count() == 2, "protections persisted");
            // The minute-rate limit has expired, so this checks the actual position cap.
            reject(() -> ledger.openFuture(owner, UUID.randomUUID(), BTC, LONG, 1, FIVE, ENTRY));
            amount("100", ledger.freeUsdt(owner));
        }
    }

    private static BigDecimal number(String text) { return new BigDecimal(text); }
    private static void amount(String expected, BigDecimal actual) {
        require(actual.compareTo(number(expected)) == 0, "expected " + expected + ", got " + actual);
    }
    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
    private static void rejectUnchecked(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected rejection");
    }
    private static void reject(IoAction action) throws IOException {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected rejection");
    }
    private interface IoAction { void run() throws IOException; }
}
