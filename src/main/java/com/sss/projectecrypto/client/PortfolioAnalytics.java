package com.sss.projectecrypto.client;

import com.sss.projectecrypto.network.ExchangeWire.History;
import com.sss.projectecrypto.network.ExchangeWire.ValuePoint;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

final class PortfolioAnalytics {
    static final long DAY = 86_400_000L;
    private static final long MINUTE = 60_000L;
    // The existing history snapshot returns at most this many journal rows.
    private static final int HISTORY_LIMIT = 1000;

    enum Market { ALL, SPOT, FUTURES }

    record DailyChange(BigDecimal usdt, BigDecimal percent) {}
    record Summary(long trades, long exits, long wins, long losses, long liquidations,
                   BigDecimal turnover, BigDecimal realized, BigDecimal deposits, BigDecimal withdrawals,
                   BigDecimal fees, BigDecimal best, BigDecimal worst, BigDecimal averageProfit,
                   BigDecimal averageLoss, BigDecimal profitFactor, String longShort) {}

    private PortfolioAnalytics() {}

    private static boolean covers(List<History> history, long cutoff) {
        return history.size() < HISTORY_LIMIT || history.get(history.size() - 1).time() <= cutoff;
    }

    static DailyChange daily(List<ValuePoint> series, List<History> history) {
        if (series.size() < 2) return null;
        var end = series.get(series.size() - 1);
        var start = series.get(0);
        if (end.time() - start.time() != DAY || !covers(history, start.time() - 1)) return null;
        BigDecimal flows = BigDecimal.ZERO;
        for (var row : history) {
            long time = row.time();
            if (time < start.time() || time >= end.time() + MINUTE) continue;
            BigDecimal flow = switch (row.operation()) {
                case "BUY_USDT", "SELL_USDT", "TRANSFER", "GIVE", "TAKE" -> row.amount();
                case "SPOT_TRANSFER" -> row.usdtValue() == null ? null
                        : row.amount().signum() < 0 ? row.usdtValue().negate() : row.usdtValue();
                case "SET", "PAYOUT" -> null;
                default -> BigDecimal.ZERO;
            };
            // Samples only store the minute. A flow in either endpoint minute cannot be placed reliably.
            if (flow == null || flow.signum() != 0 && (time < start.time() + MINUTE || time >= end.time())) return null;
            flows = flows.add(flow);
        }
        BigDecimal change = end.value().subtract(start.value()).subtract(flows);
        return new DailyChange(change, start.value().signum() == 0 ? null : divide(change.movePointRight(2), start.value()));
    }

    static Summary summarize(List<History> history, Market market, long cutoff) {
        if (!covers(history, cutoff)) return null;
        long trades = 0, exits = 0, wins = 0, losses = 0, liquidations = 0, longs = 0, shorts = 0;
        boolean turnoverKnown = true, exitsKnown = true, sidesKnown = true, feesKnown = true;
        BigDecimal turnover = BigDecimal.ZERO, deposits = BigDecimal.ZERO, withdrawals = BigDecimal.ZERO;
        BigDecimal profits = BigDecimal.ZERO, lossesTotal = BigDecimal.ZERO, best = null, worst = null;
        for (var row : history) {
            if (row.time() <= cutoff) continue;
            String operation = row.operation();
            if (market == Market.ALL) {
                switch (operation) {
                    case "BUY_USDT" -> deposits = deposits.add(row.amount());
                    case "SELL_USDT" -> { withdrawals = withdrawals.add(row.amount().abs()); feesKnown = false; }
                    case "TRANSFER", "SPOT_TRANSFER" -> { if (row.amount().signum() < 0) feesKnown = false; }
                    default -> { }
                }
            }
            boolean spot = operation.equals("SPOT_BUY") || operation.equals("SPOT_SELL");
            boolean opening = operation.equals("FUT_OPEN") || operation.equals("FUT_FILL_LIMIT");
            boolean closing = operation.equals("FUT_CLOSE") || operation.equals("FUT_AUTO_CLOSE") || operation.equals("FUT_LIQUIDATE");
            boolean futures = opening || closing || operation.equals("FUT_INCREASE");
            if ((!spot || market == Market.FUTURES) && (!futures || market == Market.SPOT)) continue;
            trades++;
            BigDecimal notional = spot ? row.amount().abs() : row.usdtValue();
            if (notional == null) turnoverKnown = false;
            else turnover = turnover.add(notional);
            if (opening) {
                if (row.tradeQuantity() == null || row.tradeQuantity().signum() == 0) sidesKnown = false;
                else if (row.tradeQuantity().signum() > 0) longs++;
                else shorts++;
            }
            if (operation.equals("FUT_LIQUIDATE")) liquidations++;
            if (closing || operation.equals("SPOT_SELL")) {
                exits++;
                BigDecimal pnl = row.profit();
                if (pnl == null) {
                    exitsKnown = false;
                    continue;
                }
                best = best == null ? pnl : best.max(pnl);
                worst = worst == null ? pnl : worst.min(pnl);
                if (pnl.signum() > 0) { wins++; profits = profits.add(pnl); }
                if (pnl.signum() < 0) { losses++; lossesTotal = lossesTotal.add(pnl); }
            }
        }
        return new Summary(trades, exits, exitsKnown ? wins : -1, exitsKnown ? losses : -1, liquidations,
                turnoverKnown ? turnover : null, exitsKnown ? profits.add(lossesTotal) : null,
                market == Market.ALL ? deposits : null, market == Market.ALL ? withdrawals : null,
                market == Market.ALL && feesKnown ? BigDecimal.ZERO : null,
                exitsKnown ? best : null, exitsKnown ? worst : null,
                exitsKnown && wins > 0 ? divide(profits, BigDecimal.valueOf(wins)) : null,
                exitsKnown && losses > 0 ? divide(lossesTotal, BigDecimal.valueOf(losses)) : null,
                exitsKnown && losses > 0 ? divide(profits, lossesTotal.abs()) : null,
                sidesKnown && longs + shorts > 0 ? longs + " : " + shorts : null);
    }

    static BigDecimal divide(BigDecimal amount, BigDecimal denominator) {
        return amount.divide(denominator, 12, RoundingMode.HALF_EVEN);
    }
}
