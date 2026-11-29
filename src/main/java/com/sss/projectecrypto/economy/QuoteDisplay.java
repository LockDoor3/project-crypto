package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Display precision for derived position prices. Execution uses the original value. */
public final class QuoteDisplay {
    private QuoteDisplay() {}

    public static BigDecimal rounded(BigDecimal price) {
        int exponent = price.signum() == 0 ? 0 : price.precision() - price.scale() - 1;
        int decimals = exponent >= 0 ? 2 : 3 - exponent;
        return price.setScale(decimals, RoundingMode.HALF_UP);
    }
}
