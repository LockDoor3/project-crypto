package com.sss.projectecrypto.client;

import net.minecraft.client.Minecraft;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;

import static com.sss.projectecrypto.client.ExchangeTheme.Area;

/** Formats existing epoch timestamps in the player's locale and lays out ticks at their sample positions. */
final class ChartTimeAxis {
    enum Detail {
        TIME, DATE_TIME, DATE, MONTH;

        static Detail candle(String interval) {
            return switch (interval) {
                case "1h", "4h" -> DATE_TIME;
                case "1d", "1w" -> DATE;
                case "1M" -> MONTH;
                default -> TIME;
            };
        }

        static Detail portfolio(long spanMillis) {
            if (spanMillis <= Duration.ofHours(24).toMillis()) return TIME;
            if (spanMillis <= Duration.ofDays(3).toMillis()) return DATE_TIME;
            if (spanMillis <= Duration.ofDays(120).toMillis()) return DATE;
            return MONTH;
        }
    }

    record Tick(String label, int left, int width, int anchor) {
        int right() { return left + width; }
    }

    private record Candidate(Tick tick, boolean dayBoundary) {}
    private record Layout(Object samples, Detail detail, String interval, Area plot, int shift, boolean modernFont, List<Tick> ticks) {}

    private String language;
    private ZoneId zone;
    private DateTimeFormatter time, dateTime, date, month, hover;
    private Layout layout;

    List<Tick> ticks(Object samples, Detail detail, Area plot, int shift, int count, Long previous,
                     IntToLongFunction timestamp, IntUnaryOperator position, ExchangeChart.ChartText text) {
        return ticks(samples, detail, plot, shift, count, previous, timestamp, position, text, null);
    }

    List<Tick> ticks(Object samples, Detail detail, Area plot, int shift, int count, Long previous,
                     IntToLongFunction timestamp, IntUnaryOperator position, ExchangeChart.ChartText text, String interval) {
        updateFormats();
        if (layout != null && layout.samples() == samples && layout.detail() == detail && layout.plot().equals(plot)
                && java.util.Objects.equals(layout.interval(), interval) && layout.shift() == shift && layout.modernFont() == text.modernFont()) return layout.ticks();

        var candidates = new ArrayList<Candidate>(count);
        int stride = interval == null ? 1 : tickStride(interval, (double) count * 76 / Math.max(1, plot.width()));
        LocalDate precedingDate = previous == null ? null : local(previous).toLocalDate();
        for (int sample = 0; sample < count; sample++) {
            ZonedDateTime value = local(timestamp.applyAsLong(sample));
            LocalDate currentDate = value.toLocalDate();
            boolean boundary = detail == Detail.TIME && precedingDate != null && !currentDate.equals(precedingDate);
            precedingDate = currentDate;
            int anchor = position.applyAsInt(sample) + shift;
            if (anchor < plot.x() || anchor >= plot.right()) continue;
            if (interval != null && !boundary && Math.floorMod(ordinal(value, interval), stride) != 0) continue;
            String label = format(value, detail, boundary);
            int width = text.width(label);
            if (boundary && width > plot.width()) {
                label = date.format(value);
                width = text.width(label);
            }
            if (width <= plot.width()) {
                int left = Math.max(plot.x(), Math.min(anchor - width / 2, plot.right() - width));
                candidates.add(new Candidate(new Tick(label, left, width, anchor), boundary));
            }
        }

        var selected = new ArrayList<Tick>();
        var calendarLabels = new HashSet<String>();
        int gap = Math.max(12, plot.width() / 22);
        // If space is tight, a change of day carries more information than another time of day.
        for (Candidate candidate : candidates) {
            if (candidate.dayBoundary()) add(candidate.tick(), selected, calendarLabels, gap, false);
        }
        if (!candidates.isEmpty()) {
            add(candidates.get(0).tick(), selected, calendarLabels, gap, detail == Detail.MONTH || detail == Detail.DATE);
            add(candidates.get(candidates.size() - 1).tick(), selected, calendarLabels, gap,
                    detail == Detail.MONTH || detail == Detail.DATE);
            for (Candidate candidate : candidates) {
                add(candidate.tick(), selected, calendarLabels, gap, detail == Detail.MONTH || detail == Detail.DATE);
            }
        } else if (count > 0) {
            // The renderer scales the only label to fit an unusually narrow plot.
            String label = format(local(timestamp.applyAsLong(count / 2)), detail, false);
            int anchor = Math.max(plot.x(), Math.min(plot.right() - 1, position.applyAsInt(count / 2) + shift));
            selected.add(new Tick(label, plot.x(), plot.width(), anchor));
        }
        selected.sort(Comparator.comparingInt(Tick::left));
        layout = new Layout(samples, detail, interval, plot, shift, text.modernFont(), List.copyOf(selected));
        return layout.ticks();
    }

    private static int tickStride(String interval, double ideal) {
        int[] steps = switch (interval) {
            case "1m", "5m" -> new int[]{1, 2, 3, 5, 6, 10, 12, 15, 30, 60, 120, 240};
            case "15m", "30m", "1h", "4h" -> new int[]{1, 2, 3, 4, 6, 8, 12, 24, 48, 96};
            case "1M" -> new int[]{1, 2, 3, 6, 12, 24, 48};
            default -> new int[]{1, 2, 5, 7, 14, 28, 56, 112};
        };
        for (int step : steps) if (step >= ideal) return step;
        return steps[steps.length - 1];
    }

    private static long ordinal(ZonedDateTime date, String interval) {
        long days = date.toLocalDate().toEpochDay();
        long minutes = days * 1440 + date.getHour() * 60L + date.getMinute();
        return switch (interval) {
            case "1m" -> minutes;
            case "5m" -> Math.floorDiv(minutes, 5);
            case "15m" -> Math.floorDiv(minutes, 15);
            case "30m" -> Math.floorDiv(minutes, 30);
            case "1h" -> Math.floorDiv(minutes, 60);
            case "4h" -> Math.floorDiv(minutes, 240);
            case "1w" -> Math.floorDiv(days + 3, 7);
            case "1M" -> date.getYear() * 12L + date.getMonthValue() - 1;
            default -> days;
        };
    }

    String hover(long timestamp) {
        updateFormats();
        return hover.format(local(timestamp));
    }

    String cursor(long timestamp, Long previous, Detail detail) {
        updateFormats();
        ZonedDateTime value = local(timestamp);
        boolean boundary = previous != null && !local(previous).toLocalDate().equals(value.toLocalDate());
        return format(value, detail, boundary);
    }

    private static void add(Tick tick, List<Tick> selected, HashSet<String> calendarLabels, int gap, boolean unique) {
        if (unique && calendarLabels.contains(tick.label())) return;
        for (Tick placed : selected) {
            if (tick.left() < placed.right() + gap && placed.left() < tick.right() + gap) return;
        }
        selected.add(tick);
        if (unique) calendarLabels.add(tick.label());
    }

    private ZonedDateTime local(long timestamp) {
        return Instant.ofEpochMilli(timestamp).atZone(zone);
    }

    private String format(ZonedDateTime value, Detail detail, boolean boundary) {
        return switch (detail) {
            case TIME -> (boundary ? dateTime : time).format(value);
            case DATE_TIME -> dateTime.format(value);
            case DATE -> date.format(value);
            case MONTH -> month.format(value);
        };
    }

    private void updateFormats() {
        String selected = Minecraft.getInstance().getLanguageManager().getSelected();
        ZoneId currentZone = ZoneId.systemDefault();
        if (selected.equals(language) && currentZone.equals(zone)) return;
        language = selected;
        zone = currentZone;
        Locale locale = Locale.forLanguageTag(selected.replace('_', '-'));
        time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale);
        date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale);
        dateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale);
        String monthPattern = switch (locale.getLanguage()) {
            case "ja", "zh" -> "uuuu年LLLL";
            case "ko" -> "uuuu년 LLLL";
            default -> "LLLL uuuu";
        };
        month = DateTimeFormatter.ofPattern(monthPattern, locale);
        hover = new DateTimeFormatterBuilder().appendLocalized(FormatStyle.LONG, FormatStyle.MEDIUM)
                .appendLiteral(" · ").appendOffset("+HH:MM", "+00:00").toFormatter(locale);
        layout = null;
    }
}
