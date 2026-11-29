package com.sss.projectecrypto.economy;

import com.mojang.logging.LogUtils;
import com.sss.projectecrypto.network.ExchangeWire;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** Used only on the world storage worker. Snapshot loss cannot change balances. */
final class PortfolioSnapshots {
    private static final class Series {
        final NavigableMap<Long, BigDecimal> samples = new TreeMap<>();
        long compactedHour = Long.MIN_VALUE;
        long responseMinute = Long.MIN_VALUE;
        int responsePeriod;
        List<ExchangeWire.ValuePoint> response = List.of();
    }
    private final Path directory;
    private final LinkedHashMap<UUID, Series> cache = new LinkedHashMap<>(32, .75F, true);

    PortfolioSnapshots(Path directory) { this.directory = directory; }

    List<ExchangeWire.ValuePoint> update(UUID player, long now, BigDecimal equity, boolean complete, int period) {
        if (period == 0 && !complete) return List.of();
        long minute = now / 60_000L;
        var series = cache.computeIfAbsent(player, this::load);
        if (cache.size() > 64) cache.remove(cache.keySet().iterator().next());
        var samples = series.samples;
        if (complete && (samples.isEmpty() || minute > samples.lastKey())) {
            try {
                Files.createDirectories(directory);
                Files.writeString(file(player), row(minute, equity), CREATE, APPEND);
                samples.put(minute, equity);
                series.responseMinute = Long.MIN_VALUE;
                long hour = minute / 60;
                if (samples.size() > 1440 && hour > series.compactedHour) {
                    series.compactedHour = hour;
                    compact(player, samples, minute);
                }
            } catch (IOException error) {
                LogUtils.getLogger().warn("Could not save portfolio sample for {}", player, error);
            }
        }
        if (period == 0 || samples.isEmpty()) return List.of();
        if (series.responseMinute == minute && series.responsePeriod == period) return series.response;
        long earliest = switch (period) {
            case 1 -> minute - 1440;
            case 2 -> minute - 10_080;
            case 3 -> minute - 43_200;
            default -> samples.firstKey();
        };
        if (earliest > minute) return List.of();
        var rows = new ArrayList<>(samples.subMap(earliest, true, minute, true).entrySet());
        int step = Math.max(1, (rows.size() + 119) / 120);
        var response = new ArrayList<ExchangeWire.ValuePoint>(121);
        for (int i = 0; i < rows.size(); i++) {
            if (i % step == 0 || i == rows.size() - 1) {
                var row = rows.get(i);
                response.add(new ExchangeWire.ValuePoint(row.getKey() * 60_000L, row.getValue()));
            }
        }
        series.response = List.copyOf(response);
        series.responseMinute = minute;
        series.responsePeriod = period;
        return series.response;
    }

    private Series load(UUID player) {
        var result = new Series();
        var samples = result.samples;
        try {
            Path path = file(player);
            if (Files.isRegularFile(path) && Files.size(path) < 2_000_000) {
                for (String line : Files.readAllLines(path)) {
                    String[] fields = line.split(" ", 2);
                    if (fields.length != 2) continue;
                    try {
                        long time = Long.parseLong(fields[0]);
                        var value = new BigDecimal(fields[1]);
                        if (time >= 0 && value.signum() >= 0 && value.precision() < 200
                                && Math.abs((long) value.scale()) < 100) samples.put(time, value);
                    } catch (NumberFormatException ignored) {
                        // Ignore an incomplete final line after an abrupt shutdown.
                    }
                }
            }
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not read portfolio samples for {}", player, error);
        }
        return result;
    }

    private void compact(UUID player, NavigableMap<Long, BigDecimal> original, long minute) throws IOException {
        var hourly = new TreeMap<Long, BigDecimal>();
        var daily = new TreeMap<Long, BigDecimal>();
        original.forEach((time, value) -> {
            if (time < minute - 43_200 && time >= minute - 5_256_000) daily.put(time / 1440 * 1440, value);
            else if (time < minute - 1440 && time >= minute - 43_200) hourly.put(time / 60 * 60, value);
        });
        hourly.putAll(original.tailMap(minute - 1440, true));
        daily.putAll(hourly);
        var content = new StringBuilder();
        daily.forEach((time, value) -> content.append(row(time, value)));
        Path target = file(player);
        Path temporary = directory.resolve(player + ".tmp");
        Files.writeString(temporary, content);
        Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING);
        original.clear();
        original.putAll(daily);
    }

    private static String row(long minute, BigDecimal value) {
        return minute + " " + value.setScale(8, java.math.RoundingMode.DOWN).toPlainString() + "\n";
    }

    private Path file(UUID player) { return directory.resolve(player + ".txt"); }
}
