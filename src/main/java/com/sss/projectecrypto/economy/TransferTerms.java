package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record TransferTerms(BigDecimal gross, BigDecimal fee, BigDecimal net) {
    private static final BigDecimal RATE = new BigDecimal("0.02");

    public static TransferTerms of(BigDecimal gross, MarketAsset asset) {
        // The spot ledger currently settles every listed asset to eight decimal places.
        BigDecimal fee = gross.multiply(RATE).setScale(asset == null ? 2 : 8, RoundingMode.DOWN);
        return new TransferTerms(gross, fee, gross.subtract(fee));
    }
}
