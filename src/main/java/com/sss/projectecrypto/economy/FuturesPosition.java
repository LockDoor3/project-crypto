package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

record FuturesPosition(UUID id, UUID owner, MarketAsset asset, Side side, int leverage, BigDecimal margin,
                       BigDecimal notional, BigDecimal quantity, BigDecimal basis, Protection protection) {
    enum Side { LONG, SHORT }
    enum Rule { STOP_LOSS, TAKE_PROFIT, TRAILING_ABSOLUTE, TRAILING_PERCENT }
    private static final BigDecimal MIN_MARGIN = BigDecimal.valueOf(5);

    record Protection(BigDecimal stop, BigDecimal take, Rule trail, BigDecimal distance, BigDecimal reference) {
        static final Protection EMPTY = new Protection(BigDecimal.ZERO, BigDecimal.ZERO, null,
                BigDecimal.ZERO, BigDecimal.ZERO);

        int count() {
            return (stop.signum() == 0 ? 0 : 1) + (take.signum() == 0 ? 0 : 1) + (trail == null ? 0 : 1);
        }

        Protection with(Rule rule, BigDecimal value, BigDecimal mark) {
            return switch (rule) {
                case STOP_LOSS -> new Protection(value, take, trail, distance, reference);
                case TAKE_PROFIT -> new Protection(stop, value, trail, distance, reference);
                case TRAILING_ABSOLUTE, TRAILING_PERCENT -> new Protection(stop, take, value.signum() == 0 ? null : rule,
                        value, value.signum() == 0 ? BigDecimal.ZERO : mark);
            };
        }

        Protection advance(BigDecimal mark) {
            return new Protection(stop, take, trail, distance, mark);
        }
    }

    static FuturesPosition open(UUID id, UUID owner, MarketAsset asset, Side side, int leverage, BigDecimal margin,
                                BigDecimal price) {
        validateMargin(margin, true);
        if (leverage < 1 || leverage > 125) {
            throw new IllegalArgumentException("Leverage must be between 1 and 125");
        }
        var size = margin.multiply(BigDecimal.valueOf(leverage));
        var quantity = units(size, price);
        return new FuturesPosition(id, owner, asset, side, leverage, margin, size, quantity, quantity.multiply(price),
                Protection.EMPTY);
    }

    FuturesPosition increase(BigDecimal addedMargin, BigDecimal price) {
        validateMargin(addedMargin, false);
        validateMargin(margin.add(addedMargin), true);
        var addedSize = addedMargin.multiply(BigDecimal.valueOf(leverage));
        var extra = units(addedSize, price);
        return new FuturesPosition(id, owner, asset, side, leverage, margin.add(addedMargin),
                notional.add(addedSize), quantity.add(extra), basis.add(extra.multiply(price)), protection);
    }

    FuturesPosition addMargin(BigDecimal amount) {
        validateMargin(amount, false);
        var newMargin = margin.add(amount);
        validateMargin(newMargin, true);
        return new FuturesPosition(id, owner, asset, side, leverage, newMargin, notional, quantity, basis, protection);
    }

    FuturesPosition withProtection(Protection rules) {
        return new FuturesPosition(id, owner, asset, side, leverage, margin, notional, quantity, basis, rules);
    }

    BigDecimal entryPrice() {
        return basis.divide(quantity, 32, RoundingMode.HALF_EVEN);
    }

    BigDecimal pnl(BigDecimal price) {
        var difference = quantity.multiply(price).subtract(basis);
        return side == Side.LONG ? difference : difference.negate();
    }

    BigDecimal payout(BigDecimal price) {
        return margin.add(pnl(price)).max(BigDecimal.ZERO).setScale(8, RoundingMode.FLOOR);
    }

    BigDecimal liquidationPrice() {
        return FuturesMath.liquidation(basis, margin, quantity, side == Side.LONG);
    }

    boolean liquidatable(BigDecimal mark) {
        return pnl(mark).compareTo(margin.negate()) <= 0;
    }

    boolean advancesTrail(BigDecimal mark) {
        return protection.trail() != null && (side == Side.LONG
                ? mark.compareTo(protection.reference()) > 0 : mark.compareTo(protection.reference()) < 0);
    }

    boolean protectedExit(BigDecimal mark) {
        return triggeredRule(mark) != null;
    }

    Rule triggeredRule(BigDecimal mark) {
        if (protection.stop().signum() > 0 && (side == Side.LONG
                ? mark.compareTo(protection.stop()) <= 0 : mark.compareTo(protection.stop()) >= 0)) {
            return Rule.STOP_LOSS;
        }
        if (protection.take().signum() > 0 && (side == Side.LONG
                ? mark.compareTo(protection.take()) >= 0 : mark.compareTo(protection.take()) <= 0)) {
            return Rule.TAKE_PROFIT;
        }
        if (protection.trail() == null) {
            return null;
        }
        var movement = side == Side.LONG ? protection.reference().subtract(mark) : mark.subtract(protection.reference());
        boolean crossed = protection.trail() == Rule.TRAILING_PERCENT
                ? movement.movePointRight(2).compareTo(protection.reference().multiply(protection.distance())) >= 0
                : movement.compareTo(protection.distance()) >= 0;
        return crossed ? protection.trail() : null;
    }

    static void validateMargin(BigDecimal value, boolean opening) {
        if (value.signum() <= 0 || value.stripTrailingZeros().scale() > 8
                || value.compareTo(ExchangeRates.MAX_USDT) > 0 || (opening && value.compareTo(MIN_MARGIN) < 0)) {
            throw new IllegalArgumentException("Invalid isolated margin");
        }
    }

    private static BigDecimal units(BigDecimal size, BigDecimal price) {
        if (price.signum() <= 0 || price.scale() > 60 || price.precision() > 60) {
            throw new IllegalArgumentException("Invalid futures price");
        }
        var quantity = FuturesMath.quantity(size, price);
        if (quantity.signum() == 0) {
            throw new IllegalArgumentException("Position quantity is below supported precision");
        }
        return quantity;
    }
}
