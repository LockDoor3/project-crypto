package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class FuturesMath {
    private FuturesMath() {}

    public static BigDecimal quantity(BigDecimal notional, BigDecimal entry) {
        return notional.divide(entry, 32, RoundingMode.DOWN);
    }

    public static BigDecimal liquidation(BigDecimal basis, BigDecimal margin, BigDecimal quantity, boolean longSide) {
        return (longSide ? basis.subtract(margin) : basis.add(margin)).max(BigDecimal.ZERO)
                .divide(quantity, 32, RoundingMode.HALF_EVEN);
    }

    public static BigDecimal target(BigDecimal entry, BigDecimal margin, BigDecimal quantity,
                                    BigDecimal returnOnMargin, boolean longSide) {
        BigDecimal movement = margin.multiply(returnOnMargin).divide(quantity, 32, RoundingMode.HALF_EVEN);
        return (longSide ? entry.add(movement) : entry.subtract(movement)).setScale(24, RoundingMode.HALF_EVEN)
                .stripTrailingZeros();
    }
}
