package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

public record ExchangeRates(BigDecimal emcPerUsdt, BigDecimal withdrawalFeePercent, BigDecimal minimumUsdt) {
    public static final BigDecimal MAX_USDT = new BigDecimal("1000000000000000000000000");
    private static final int DECIMAL_PLACES = 8;
    private static final BigDecimal MAX_PERCENT = new BigDecimal("100");

    public ExchangeRates {
        requireRange(emcPerUsdt, BigDecimal.ONE, MAX_USDT, "EMC per USDT");
        requireRange(withdrawalFeePercent, BigDecimal.ZERO, MAX_PERCENT, "Withdrawal fee");
        requireRange(minimumUsdt, BigDecimal.ONE.movePointLeft(DECIMAL_PLACES), MAX_USDT, "Minimum USDT");
    }

    public BigInteger purchaseCost(BigDecimal usdt) {
        requireRange(usdt, minimumUsdt, MAX_USDT, "USDT amount");
        return wholeEmc(usdt.multiply(emcPerUsdt), RoundingMode.CEILING);
    }

    public BigInteger withdrawalProceeds(BigDecimal usdt) {
        requireRange(usdt, minimumUsdt, MAX_USDT, "USDT amount");
        BigDecimal multiplier = BigDecimal.ONE.subtract(withdrawalFeePercent.movePointLeft(2));
        return wholeEmc(usdt.multiply(emcPerUsdt).multiply(multiplier), RoundingMode.FLOOR);
    }

    private static BigInteger wholeEmc(BigDecimal emc, RoundingMode rounding) {
        return emc.setScale(0, rounding).toBigIntegerExact();
    }

    private static void requireRange(BigDecimal value, BigDecimal minimum, BigDecimal maximum, String field) {
        if (value.stripTrailingZeros().scale() > DECIMAL_PLACES
                || value.compareTo(minimum) < 0 || value.compareTo(maximum) > 0) {
            throw new IllegalArgumentException(field + " is outside the allowed range or precision");
        }
    }
}
