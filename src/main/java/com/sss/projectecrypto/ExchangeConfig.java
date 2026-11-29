package com.sss.projectecrypto;

import com.sss.projectecrypto.economy.ExchangeRates;
import com.sss.projectecrypto.market.MarketData;
import net.minecraftforge.common.ForgeConfigSpec;

import java.math.BigDecimal;
import java.util.regex.Pattern;

public final class ExchangeConfig {
    private static final Pattern DECIMAL = Pattern.compile("[0-9]{1,25}(\\.[0-9]{1,8})?");
    private static final ForgeConfigSpec.ConfigValue<String> EMC_PER_USDT;
    private static final ForgeConfigSpec.ConfigValue<String> WITHDRAWAL_FEE;
    private static final ForgeConfigSpec.ConfigValue<String> MINIMUM_AMOUNT;
    private static final ForgeConfigSpec.IntValue QUOTE_UPDATE_INTERVAL;
    private static final ForgeConfigSpec.IntValue QUOTE_STALE_TIMEOUT;
    private static final ForgeConfigSpec.IntValue SUPPLY_UPDATE_INTERVAL;
    private static final ForgeConfigSpec.IntValue CANDLE_COUNT;
    public static final ForgeConfigSpec SPEC;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.push("economy");
        EMC_PER_USDT = builder.define("emc_per_usdt", "100",
                value -> isDecimalInRange(value, BigDecimal.ONE, ExchangeRates.MAX_USDT));
        WITHDRAWAL_FEE = builder.define("withdrawal_fee_percent", "0.5",
                value -> isDecimalInRange(value, BigDecimal.ZERO, new BigDecimal("100")));
        MINIMUM_AMOUNT = builder.define("minimum_exchange_usdt", "5",
                value -> isDecimalInRange(value, new BigDecimal("0.00000001"), ExchangeRates.MAX_USDT));
        builder.pop();
        builder.push("market_data");
        QUOTE_UPDATE_INTERVAL = builder.defineInRange("quote_update_interval_ms", 1000, 1000, 10000);
        QUOTE_STALE_TIMEOUT = builder.defineInRange("quote_stale_timeout_ms", 10000, 10000, 10000);
        SUPPLY_UPDATE_INTERVAL = builder.defineInRange("supply_update_interval_seconds", 3600, 900, 86400);
        CANDLE_COUNT = builder.defineInRange("initial_candle_count", 300, 1, 500);
        builder.pop();
        SPEC = builder.build();
    }

    private ExchangeConfig() {}

    public static ExchangeRates rates() {
        return new ExchangeRates(new BigDecimal(EMC_PER_USDT.get()),
                new BigDecimal(WITHDRAWAL_FEE.get()), new BigDecimal(MINIMUM_AMOUNT.get()));
    }

    public static MarketData.Settings marketSettings() {
        return new MarketData.Settings(QUOTE_UPDATE_INTERVAL.get(), QUOTE_STALE_TIMEOUT.get(),
                SUPPLY_UPDATE_INTERVAL.get(), CANDLE_COUNT.get());
    }

    private static boolean isDecimalInRange(Object value, BigDecimal minimum, BigDecimal maximum) {
        if (!(value instanceof String text) || text.length() > 34 || !DECIMAL.matcher(text).matches()) {
            return false;
        }
        BigDecimal decimal = new BigDecimal(text);
        return decimal.compareTo(minimum) >= 0 && decimal.compareTo(maximum) <= 0;
    }
}
