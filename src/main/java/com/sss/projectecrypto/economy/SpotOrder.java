package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

record SpotOrder(UUID id, UUID owner, MarketAsset asset, Kind kind, boolean buy, BigDecimal quantity,
                 BigDecimal trigger, BigDecimal peak) {
    enum Kind { LIMIT, STOP_LOSS, TAKE_PROFIT, TRAILING_ABSOLUTE, TRAILING_PERCENT }

    SpotOrder {
        if ((buy && kind != Kind.LIMIT) || quantity.signum() <= 0 || trigger.signum() <= 0
                || peak.signum() < 0 || (kind == Kind.TRAILING_PERCENT && trigger.compareTo(BigDecimal.valueOf(100)) >= 0)) {
            throw new IllegalArgumentException("Invalid spot order");
        }
    }

    boolean trailing() {
        return kind == Kind.TRAILING_ABSOLUTE || kind == Kind.TRAILING_PERCENT;
    }

    SpotOrder withPeak(BigDecimal price) {
        return new SpotOrder(id, owner, asset, kind, buy, quantity, trigger, price);
    }

    BigDecimal reservedUsdt() {
        return buy ? quantity.multiply(trigger).setScale(8, RoundingMode.CEILING) : BigDecimal.ZERO;
    }

    boolean executable(BigDecimal price) {
        return switch (kind) {
            case LIMIT -> buy ? price.compareTo(trigger) <= 0 : price.compareTo(trigger) >= 0;
            case STOP_LOSS -> price.compareTo(trigger) <= 0;
            case TAKE_PROFIT -> price.compareTo(trigger) >= 0;
            case TRAILING_ABSOLUTE -> peak.subtract(price).compareTo(trigger) >= 0;
            case TRAILING_PERCENT -> peak.subtract(price).movePointRight(2).compareTo(peak.multiply(trigger)) >= 0;
        };
    }

    String journalDetails() {
        return String.join(":", id.toString(), asset.name(), kind.name(), Boolean.toString(buy),
                trigger.toPlainString(), peak.toPlainString());
    }

    static SpotOrder fromJournal(UsdtLedger.Entry entry) {
        String[] parts = entry.details().split(":", -1);
        if (parts.length != 6 || !(parts[3].equals("true") || parts[3].equals("false"))) {
            throw new IllegalArgumentException("Invalid spot order record");
        }
        return new SpotOrder(UUID.fromString(parts[0]), entry.player(), MarketAsset.valueOf(parts[1]),
                Kind.valueOf(parts[2]), Boolean.parseBoolean(parts[3]), entry.amount(),
                new BigDecimal(parts[4]), new BigDecimal(parts[5]));
    }
}
