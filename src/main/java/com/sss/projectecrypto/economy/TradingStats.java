package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;

final class TradingStats {
    record View(long trades, long wins, long exits, long liquidations, BigDecimal turnover, BigDecimal realized,
                BigDecimal deposits, BigDecimal withdrawals, BigDecimal fees, boolean legacyFees, long losses) {}

    private final EnumMap<MarketAsset, BigDecimal> spotBasis = new EnumMap<>(MarketAsset.class);
    private long trades, wins, exits, liquidations, losses;
    private BigDecimal turnover = BigDecimal.ZERO, realized = BigDecimal.ZERO, deposits = BigDecimal.ZERO;
    private BigDecimal withdrawals = BigDecimal.ZERO, fees = BigDecimal.ZERO;
    private boolean legacyFees;

    View view() {
        return new View(trades, wins, exits, liquidations, turnover, realized, deposits, withdrawals, fees, legacyFees, losses);
    }

    void exchange(UsdtLedger.Entry event) {
        if (event.operation() == UsdtLedger.Operation.BUY_USDT) deposits = deposits.add(event.amount());
        else {
            withdrawals = withdrawals.add(event.amount());
            if (event.details() == null) legacyFees = true;
            else fees = fees.add(new BigDecimal(event.details().substring(4)));
        }
    }

    void transferFee(BigDecimal valueUsdt) { fees = fees.add(valueUsdt); }

    BigDecimal spot(MarketAsset asset, BigDecimal priorUnits, BigDecimal tradeUnits, boolean buying, BigDecimal settle) {
        trade(settle);
        BigDecimal basis = spotBasis.getOrDefault(asset, BigDecimal.ZERO);
        if (buying) {
            spotBasis.put(asset, basis.add(settle));
            return null;
        }
        BigDecimal removed = takeBasis(asset, priorUnits, tradeUnits);
        BigDecimal profit = settle.subtract(removed);
        exit(profit);
        return profit;
    }

    BigDecimal takeBasis(MarketAsset asset, BigDecimal priorUnits, BigDecimal units) {
        BigDecimal basis = spotBasis.getOrDefault(asset, BigDecimal.ZERO);
        BigDecimal removed = units.compareTo(priorUnits) == 0 ? basis
                : basis.multiply(units).divide(priorUnits, 16, RoundingMode.HALF_EVEN);
        spotBasis.put(asset, basis.subtract(removed));
        return removed;
    }

    void receiveBasis(MarketAsset asset, BigDecimal basis) { spotBasis.merge(asset, basis, BigDecimal::add); }
    BigDecimal costBasis(MarketAsset asset) { return spotBasis.getOrDefault(asset, BigDecimal.ZERO); }

    BigDecimal futures(UsdtLedger.Entry event, FuturesPosition resulting, FuturesPosition previous) {
        BigDecimal value;
        switch (event.operation()) {
            case FUT_OPEN, FUT_FILL_LIMIT -> value = resulting.notional();
            case FUT_INCREASE -> value = resulting.notional().subtract(previous.notional());
            case FUT_CLOSE, FUT_AUTO_CLOSE, FUT_LIQUIDATE -> {
                if (event.operation() == UsdtLedger.Operation.FUT_LIQUIDATE) liquidations++;
                String[] details = event.details().split(":", -1);
                value = previous.quantity().multiply(new BigDecimal(details[1]));
                exit(event.amount().subtract(previous.margin()));
            }
            default -> { return null; }
        }
        trade(value);
        return value;
    }

    private void trade(BigDecimal value) { trades++; turnover = turnover.add(value); }

    private void exit(BigDecimal result) {
        exits++;
        if (result.signum() > 0) wins++;
        if (result.signum() < 0) losses++;
        realized = realized.add(result);
    }
}
