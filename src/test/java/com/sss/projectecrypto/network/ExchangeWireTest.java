package com.sss.projectecrypto.network;

import com.google.gson.Gson;
import com.sss.projectecrypto.economy.MarketAsset;

import java.math.BigDecimal;
import java.util.List;

import static com.sss.projectecrypto.network.ExchangeWire.*;

public final class ExchangeWireTest {
    public static void main(String[] args) {
        var accountingBalance = new BigDecimal("999999999999999999999999.99999999");
        var tinyPrice = new BigDecimal("0.000000000123456789");
        var disconnected = new Quote(MarketAsset.SHIB, null, null, null, null, null, null, null, null, "UNKNOWN");
        var active = new Quote(MarketAsset.PEPE, tinyPrice, tinyPrice, BigDecimal.ZERO, tinyPrice, tinyPrice,
                BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, "TRADING");
        var account = new Account("5000", accountingBalance, accountingBalance, BigDecimal.ZERO, accountingBalance,
                true, List.of(), List.of(), List.of(), List.of(), null,
                List.of(new ValuePoint(1800000000000L, accountingBalance)), MarketAsset.PEPE,
                List.of(new TradeMarker(1800000000000L, tinyPrice, true)));
        var original = new Reply(12, Query.ACCOUNT, MarketAsset.PEPE, "1m", 1, true, List.of(disconnected, active),
                account, List.of(), List.of(), new Health("LIVE", "LIVE", "RETRYING"));
        var gson = new Gson();
        var restored = gson.fromJson(gson.toJson(original), Reply.class);
        if (!original.equals(restored)) {
            throw new AssertionError("UI packet snapshot did not survive serialization exactly");
        }
        System.out.println("UI packet preserves exact amounts, server status and unavailable quotes.");
    }
}
