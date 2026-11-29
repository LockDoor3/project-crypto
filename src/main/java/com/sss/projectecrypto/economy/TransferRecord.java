package com.sss.projectecrypto.economy;

import java.math.BigDecimal;

/** Versioned details stored with the same journal entry as both balance changes. */
record TransferRecord(MarketAsset asset, String senderName, String recipientName, BigDecimal fee, BigDecimal price) {
    private static final String PREFIX = "v2:";

    String encode() {
        if (!validName(senderName) || !validName(recipientName)) throw new IllegalArgumentException("Invalid transfer profile");
        return PREFIX + String.join(":", asset == null ? "USDT" : asset.name(), senderName, recipientName,
                fee.toPlainString(), price == null ? "-" : price.stripTrailingZeros().toPlainString());
    }

    static TransferRecord read(UsdtLedger.Entry entry) {
        String details = entry.details();
        boolean tokens = entry.operation() == UsdtLedger.Operation.SPOT_TRANSFER;
        if (details == null || !details.startsWith(PREFIX)) {
            if (tokens) return new TransferRecord(MarketAsset.valueOf(details), null, null, BigDecimal.ZERO, null);
            if (details != null && !validName(details)) throw new IllegalArgumentException("Invalid legacy transfer");
            return new TransferRecord(null, details, null, BigDecimal.ZERO, null);
        }
        String[] fields = details.split(":", -1);
        if (fields.length != 6 || !validName(fields[2]) || !validName(fields[3])
                || (!tokens && (!fields[1].equals("USDT") || !fields[5].equals("-")))) {
            throw new IllegalArgumentException("Invalid transfer details");
        }
        MarketAsset asset = tokens ? MarketAsset.valueOf(fields[1]) : null;
        if (!fields[4].matches("[0-9]+(\\.[0-9]{1,8})?")) throw new IllegalArgumentException("Invalid transfer fee");
        BigDecimal fee = new BigDecimal(fields[4]);
        if (fee.compareTo(entry.amount()) >= 0 || (asset == null && fee.stripTrailingZeros().scale() > 2)) {
            throw new IllegalArgumentException("Invalid transfer fee");
        }
        return new TransferRecord(asset, fields[2], fields[3], fee, tokens ? FuturesBook.price(fields[5]) : null);
    }

    private static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{1,16}");
    }

    BigDecimal net(BigDecimal gross) { return gross.subtract(fee); }

    BigDecimal feeUsdt() { return price == null ? fee : fee.multiply(price); }
}
