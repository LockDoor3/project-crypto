package com.sss.projectecrypto.economy;

import java.math.BigDecimal;

/** Two independent price or return targets. Relative values are stored as fractions of margin. */
record FuturesProtection(String stop, String take) {
    static final FuturesProtection EMPTY = new FuturesProtection("0", "0");

    FuturesProtection {
        if (isZero(stop)) stop = "0";
        if (isZero(take)) take = "0";
        parse(stop, true);
        parse(take, false);
    }

    int count() { return (stop.equals("0") ? 0 : 1) + (take.equals("0") ? 0 : 1); }

    FuturesPosition apply(FuturesPosition position) {
        if (count() == 0) return position;
        BigDecimal stopPrice = resolve(stop, true, position);
        BigDecimal takePrice = resolve(take, false, position);
        boolean longSide = position.side() == FuturesPosition.Side.LONG;
        BigDecimal entry = position.entryPrice(), liquidation = position.liquidationPrice();
        if (stopPrice.signum() != 0 && (longSide
                ? stopPrice.compareTo(liquidation) <= 0 || stopPrice.compareTo(entry) >= 0
                : stopPrice.compareTo(liquidation) >= 0 || stopPrice.compareTo(entry) <= 0)
                || takePrice.signum() != 0 && (longSide ? takePrice.compareTo(entry) <= 0 : takePrice.compareTo(entry) >= 0)) {
            throw new IllegalArgumentException("Invalid futures protection for the position");
        }
        return position.withProtection(position.protection()
                .with(FuturesPosition.Rule.STOP_LOSS, stopPrice, entry)
                .with(FuturesPosition.Rule.TAKE_PROFIT, takePrice, entry));
    }

    static BigDecimal resolve(String input, boolean stop, FuturesPosition position) {
        BigDecimal parsed = parse(input, stop);
        if (!input.startsWith("r")) return parsed;
        BigDecimal result = FuturesMath.target(position.entryPrice(), position.margin(), position.quantity(),
                parsed, position.side() == FuturesPosition.Side.LONG);
        if (result.signum() <= 0) throw new IllegalArgumentException("Non-positive futures trigger");
        return result;
    }

    private static BigDecimal parse(String value, boolean stop) {
        if (isZero(value)) return BigDecimal.ZERO;
        if (!value.startsWith("r")) return FuturesBook.price(value);
        if (!value.matches("r-?[0-9]{1,2}(\\.[0-9]{1,8})?")) throw new IllegalArgumentException("Invalid return");
        BigDecimal target = new BigDecimal(value.substring(1));
        if (stop ? target.signum() >= 0 || target.compareTo(BigDecimal.ONE.negate()) <= 0 : target.signum() <= 0) {
            throw new IllegalArgumentException("Invalid return direction");
        }
        return target;
    }

    static boolean isZero(String value) { return value.matches("0{1,25}(\\.0{1,24})?"); }
}
