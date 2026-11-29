package com.sss.projectecrypto.client;

import net.minecraft.network.chat.Component;
import com.sss.projectecrypto.economy.QuoteDisplay;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.math.MathContext;
import java.text.DecimalFormatSymbols;
import java.text.DecimalFormat;
import java.util.Locale;
import net.minecraft.client.Minecraft;

final class CompactAmounts {
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static String language;
    private static char separator = '.';
    private static char grouping = ' ';
    private static DecimalFormat money;

    private CompactAmounts() {}

    static String format(BigDecimal amount) {
        return format(amount, 6);
    }

    static String format(BigDecimal amount, int precision) {
        if (amount == null) return "—";
        BigDecimal value = amount.stripTrailingZeros();
        int digits = value.signum() == 0 ? 0 : value.precision() - value.scale() - 1;
        if (digits < 3) return localized(value.round(new MathContext(precision, RoundingMode.DOWN)).stripTrailingZeros().toPlainString());
        return abbreviated(value, digits, Math.min(2, precision - 1), RoundingMode.DOWN);
    }

    static String localized(String value) {
        if (value.indexOf('.') < 0) return value;
        locale();
        return value.replace('.', separator);
    }

    private static void locale() {
        String selected = Minecraft.getInstance().getLanguageManager().getSelected();
        if (!selected.equals(language)) {
            language = selected;
            var symbols = DecimalFormatSymbols.getInstance(Locale.forLanguageTag(selected.replace('_', '-')));
            separator = symbols.getDecimalSeparator();
            grouping = symbols.getGroupingSeparator();
            money = new DecimalFormat("#,##0.##", symbols);
            money.setRoundingMode(RoundingMode.HALF_UP);
        }
    }

    static String money(BigDecimal amount) {
        if (amount == null) return "—";
        locale();
        if (amount.abs().compareTo(MILLION) < 0) return money.format(amount);
        BigDecimal value = amount.stripTrailingZeros();
        return abbreviated(value, value.precision() - value.scale() - 1, 2, RoundingMode.HALF_UP);
    }

    static String moneyFull(BigDecimal amount) {
        if (amount == null) return "—";
        locale();
        return money.format(amount);
    }

    static String dollars(String value) {
        if (value.equals("—")) return value;
        if (value.startsWith("-") || value.startsWith("−")) return "−$" + value.substring(1);
        if (value.startsWith("+")) return "+$" + value.substring(1);
        return "$" + value;
    }

    static String quote(BigDecimal amount) { return dollars(groupedExact(amount)); }

    static String previewQuote(BigDecimal amount) {
        return amount == null ? "—" : quote(QuoteDisplay.rounded(amount));
    }

    static String maximumQuantity(BigDecimal amount) {
        if (amount == null) return "—";
        BigDecimal value = amount.stripTrailingZeros();
        int exponent = value.signum() == 0 ? 0 : value.precision() - value.scale() - 1;
        int scale = Math.min(63, Math.max(0, exponent / 3 * 3));
        int decimals = exponent < 0 ? Math.max(2, 1 - exponent) : 2;
        BigDecimal displayed = value.movePointLeft(scale).setScale(decimals, RoundingMode.DOWN).stripTrailingZeros();
        String number = scale == 0 ? groupedExact(displayed)
                : Component.translatable("gui.projecte_crypto.scale." + scale, localized(displayed.toPlainString())).getString();
        return (displayed.movePointRight(scale).compareTo(value) == 0 ? "" : "~") + number;
    }

    static String compactQuantity(BigDecimal amount) {
        return amount == null || amount.abs().compareTo(BigDecimal.valueOf(1000)) < 0
                ? groupedExact(amount) : compactMoney(amount);
    }

    static String compactMoney(BigDecimal amount) {
        if (amount == null) return "—";
        int exponent = amount.precision() - amount.scale() - 1;
        return exponent < 3 ? moneyFull(amount) : abbreviated(amount, exponent, 2, RoundingMode.HALF_UP);
    }

    private static String abbreviated(BigDecimal value, int digits, int fraction, RoundingMode rounding) {
        int scale = Math.min(63, digits / 3 * 3);
        return Component.translatable("gui.projecte_crypto.scale." + scale,
                localized(value.movePointLeft(scale).setScale(fraction, rounding)
                        .stripTrailingZeros().toPlainString())).getString();
    }

    static String groupedExact(BigDecimal amount) {
        if (amount == null) return "—";
        locale();
        String value = exact(amount);
        int dot = value.indexOf('.');
        int end = dot < 0 ? value.length() : dot;
        var result = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > (value.startsWith("-") ? 1 : 0) && (end - i) % 3 == 0) result.append(grouping);
            result.append(value.charAt(i));
        }
        if (dot >= 0) result.append(separator).append(value.substring(end + 1));
        return result.toString();
    }

    static String exact(BigDecimal amount) { return amount == null ? "—" : amount.stripTrailingZeros().toPlainString(); }
}
