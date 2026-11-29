package com.sss.projectecrypto.client;

import com.mojang.math.Axis;
import com.sss.projectecrypto.network.ExchangeWire.Candle;
import com.sss.projectecrypto.network.ExchangeWire.ValuePoint;
import com.sss.projectecrypto.network.ExchangeWire.TradeMarker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static com.sss.projectecrypto.client.ExchangeTheme.*;

final class ExchangeChart {
    static final List<String> INTERVALS = List.of("1m", "5m", "15m", "30m", "1h", "4h", "1d", "1w", "1M");
    private static final int MAX_CANDLES = 1800;
    private static final Comparator<Candle> BY_OPEN_TIME = Comparator.comparingLong(Candle::opened);

    interface ChartText {
        int width(String value);
        boolean modernFont();
        void draw(GuiGraphics graphics, String value, int x, int y, int maxWidth, int color);
    }

    record TradingLine(Component title, BigDecimal price, int color, Runnable edit) {}
    private record Segment(int x, int open, int high, int low, int close, int volume, int color) {}
    private record Geometry(Area plot, int start, int end, List<Segment> segments, double minimum, double maximum) {
        int y(double price) {
            return plot.bottom() - (int) Math.round((price - minimum) / (maximum - minimum) * plot.height());
        }
    }

    private List<Candle> data = List.of();
    private final ChartTimeAxis candleAxis = new ChartTimeAxis();
    private final ChartTimeAxis portfolioAxis = new ChartTimeAxis();
    private int visible = 86;
    private int offset;
    private double pendingPan;
    private boolean historyEnd;
    private Geometry geometry;
    private Double fixedLow;
    private Double fixedHigh;
    private boolean fixed;

    void clear() {
        data = List.of();
        historyEnd = false;
        reset();
    }

    void reset() {
        visible = 86;
        offset = 0;
        pendingPan = 0;
        fixedLow = fixedHigh = null;
        geometry = null;
    }

    long oldest() { return data.isEmpty() ? 0 : data.get(0).opened(); }
    boolean needsOlder() { return !historyEnd && offset > 0 && offset + visible >= data.size() - 15 && data.size() < MAX_CANDLES; }
    void historyEnd() { historyEnd = true; }
    boolean viewingHistory() { return offset > 0; }
    boolean hasData() { return !data.isEmpty(); }

    void merge(List<Candle> incoming, boolean older) {
        if (incoming.isEmpty()) return;
        int start = Collections.binarySearch(data, incoming.get(0), BY_OPEN_TIME);
        if (start >= 0 && incoming.size() <= data.size() - start
                && data.subList(start, start + incoming.size()).equals(incoming)) return;
        long anchor = offset > 0 && !data.isEmpty() ? data.get(data.size() - 1 - offset).opened() : -1;
        var points = new java.util.TreeMap<Long, Candle>();
        data.forEach(candle -> points.put(candle.opened(), candle));
        incoming.forEach(candle -> points.put(candle.opened(), candle));
        while (points.size() > MAX_CANDLES) {
            if (older) points.pollLastEntry();
            else points.pollFirstEntry();
        }
        data = List.copyOf(points.values());
        if (anchor >= 0) offset = Math.min(Math.max(0, data.size() - visible), points.tailMap(anchor, false).size());
        geometry = null;
    }

    void zoom(double delta) {
        visible = Math.min(220, Math.max(18, visible + (delta > 0 ? -8 : 8)));
        offset = Math.min(offset, Math.max(0, data.size() - visible));
        geometry = null;
    }

    void pan(double dx, int width) {
        pendingPan += dx * Math.min(visible, width) / width;
        int move = (int) pendingPan;
        if (move == 0) return;
        pendingPan -= move;
        int next = Math.min(Math.max(0, data.size() - visible), Math.max(0, offset + move));
        if (next != offset + move) pendingPan = 0;
        if (next != offset) {
            offset = next;
            geometry = null;
        }
    }

    void finishPan() {
        if (Math.abs(pendingPan) >= .5) {
            int next = Math.min(Math.max(0, data.size() - visible), Math.max(0, offset + (int) Math.round(pendingPan)));
            if (next != offset) { offset = next; geometry = null; }
        }
        pendingPan = 0;
    }

    boolean clickLine(Area chart, List<TradingLine> lines, double x, double y) {
        if (!chart.contains(x, y) || geometry == null || !geometry.plot().contains(x, y)) return false;
        for (TradingLine line : lines) {
            if (line.edit() != null && Math.abs(y - geometry.y(line.price().doubleValue())) <= 3) {
                line.edit().run();
                return true;
            }
        }
        return false;
    }

    void render(GuiGraphics graphics, ChartText text, Area region, int mx, int my, String interval, boolean bars, boolean lineMode,
                boolean auto, BigDecimal price, List<TradingLine> levels, List<TradeMarker> markers) {
        Area plot = new Area(region.x(), region.y(), Math.max(1, region.width() - 63), Math.max(1, region.height() - 16));
        if (data.isEmpty()) return;
        if (fixed == auto) {
            fixed = !auto;
            fixedLow = fixedHigh = null;
            geometry = null;
        }
        if (geometry == null || !geometry.plot().equals(plot)) geometry = calculate(plot);
        Geometry graph = geometry;
        graphics.enableScissor(plot.x(), plot.y(), plot.right(), plot.bottom());
        int grid = 0xff1b233b;
        for (int row = 0; row <= 5; row++) {
            int y = plot.y() + row * plot.height() / 5;
            graphics.hLine(plot.x(), plot.right(), y, grid);
        }
        for (int column = 1; column <= 6; column++) {
            int x = plot.x() + column * plot.width() / 7;
            graphics.vLine(x, plot.y(), plot.bottom(), grid);
        }
        Segment previous = null;
        int slot = Math.max(1, plot.width() / graph.segments().size());
        int body = Math.max(1, Math.min(slot - 1, (int) (slot * .7)));
        if (body % 2 == 0) body--;
        int half = body / 2;
        double remainder = offset == 0 && pendingPan < 0 ? 0 : pendingPan;
        float shift = (float) (remainder * plot.width() / graph.segments().size());
        graphics.pose().pushPose();
        graphics.pose().translate(shift, 0, 0);
        for (Segment point : graph.segments()) {
            if (bars && point.volume() > 0) {
                graphics.fill(point.x() - half, plot.bottom() - point.volume(), point.x() - half + body, plot.bottom(), tint(point.color(), 100));
            }
            if (lineMode) {
                if (previous != null) diagonal(graphics, previous.x(), previous.close(), point.x(), point.close());
            } else {
                graphics.fill(point.x(), point.high(), point.x() + 1, Math.max(point.high() + 1, point.low() + 1), point.color());
                graphics.fill(point.x() - half, Math.min(point.open(), point.close()), point.x() - half + body,
                        Math.max(point.open(), point.close()) + 1, point.color());
            }
            previous = point;
        }
        graphics.pose().popPose();
        for (TradingLine level : levels) {
            int y = graph.y(level.price().doubleValue());
            if (y >= plot.y() && y < plot.bottom()) {
                graphics.hLine(plot.x(), plot.right(), y, tint(level.color(), 190));
                text.draw(graphics, level.title().getString(), plot.x() + 4, Math.max(plot.y(), y - 9), plot.width() - 8, level.color());
            }
        }
        for (TradeMarker marker : markers) {
            int index = candleAt(graph, marker.time());
            if (index < 0) continue;
            var segment = graph.segments().get(index - graph.start());
            int x = segment.x() + Math.round(shift), y = graph.y(marker.price().doubleValue());
            int color = marker.buy() ? GREEN : RED;
            graphics.fill(x - 2, y - 2, x + 3, y + 3, color);
            graphics.vLine(x, y + (marker.buy() ? 2 : -6), y + (marker.buy() ? 6 : -2), color);
        }
        if (price != null) {
            int y = graph.y(price.doubleValue());
            if (y >= plot.y() && y < plot.bottom()) graphics.hLine(plot.x(), plot.right(), y, tint(GREEN, 135));
        }
        boolean cursor = plot.contains(mx, my);
        if (cursor) {
            graphics.hLine(plot.x(), plot.right(), my, 0xff657595);
            graphics.vLine(mx, plot.y(), plot.bottom(), 0xff657595);
        }
        graphics.disableScissor();
        int priceY = price == null ? Integer.MIN_VALUE / 2 : graph.y(price.doubleValue());
        int importantY = priceY >= plot.y() && priceY < plot.bottom()
                ? Math.min(plot.bottom() - 11, Math.max(plot.y(), priceY - 5)) : Integer.MIN_VALUE / 2;
        for (int row = 0; row <= 5; row++) {
            int axisY = plot.y() + row * (plot.height() - 7) / 5;
            if (Math.abs(axisY - importantY) < 11 || cursor && Math.abs(axisY - my) < 11) continue;
            double value = graph.maximum() - row * (graph.maximum() - graph.minimum()) / 5;
            text.draw(graphics, CompactAmounts.dollars(CompactAmounts.format(BigDecimal.valueOf(value), 5)), plot.right() + 5, axisY, 55, MUTED);
        }
        if (price != null) {
            int y = graph.y(price.doubleValue());
            if (y >= plot.y() && y < plot.bottom()) {
                var tag = new Area(plot.right() + 2, Math.min(plot.bottom() - 11, Math.max(plot.y(), y - 5)), 59, 11);
                rounded(graphics, tag, 3, GREEN);
                text.draw(graphics, CompactAmounts.dollars(CompactAmounts.format(price, 5)), tag.x() + 2, tag.y() + 1, 54, 0xff09291b);
            }
        }
        var ticks = candleAxis.ticks(graph, ChartTimeAxis.Detail.candle(interval), plot, Math.round(shift),
                graph.end() - graph.start(), graph.start() > 0 ? data.get(graph.start() - 1).opened() : null,
                index -> data.get(graph.start() + index).opened(), index -> graph.segments().get(index).x(), text);
        int dateLeft = 0, dateWidth = 0;
        String dateLabel = "";
        int candleIndex = -1;
        if (cursor) {
            candleIndex = Math.max(graph.start(), Math.min(graph.end() - 1, graph.start()
                    + (int) ((mx - plot.x() - shift) * (graph.end() - graph.start()) / plot.width())));
            dateLabel = candleAxis.cursor(data.get(candleIndex).opened(),
                    candleIndex > 0 ? data.get(candleIndex - 1).opened() : null, ChartTimeAxis.Detail.candle(interval));
            dateWidth = Math.min(plot.width(), text.width(dateLabel) + 8);
            dateLeft = Math.max(plot.x(), Math.min(mx - dateWidth / 2, plot.right() - dateWidth));
        }
        for (var tick : ticks) {
            if (cursor && tick.left() < dateLeft + dateWidth + 3 && tick.right() > dateLeft - 3) continue;
            text.draw(graphics, tick.label(), tick.left(), plot.bottom() + 4, tick.width(), MUTED);
        }
        if (cursor) {
            var dateTag = new Area(dateLeft, plot.bottom() + 1, dateWidth, 13);
            rounded(graphics, dateTag, 3, 0xff36305d);
            text.draw(graphics, dateLabel, dateTag.x() + 4, dateTag.y() + 2, dateTag.width() - 8, TEXT);
            int priceTagY = Math.max(plot.y(), Math.min(my - 6, plot.bottom() - 13));
            if (Math.abs(importantY - priceTagY) < 13) {
                int above = importantY - 14, below = importantY + 13;
                priceTagY = above >= plot.y() && (my < importantY + 6 || below > plot.bottom() - 13) ? above : below;
                priceTagY = Math.max(plot.y(), Math.min(plot.bottom() - 13, priceTagY));
            }
            var priceTag = new Area(plot.right() + 2, priceTagY, Math.min(59, region.right() - plot.right() - 2), 13);
            rounded(graphics, priceTag, 3, 0xff36305d);
            double value = graph.maximum() - (my - plot.y()) * (graph.maximum() - graph.minimum()) / plot.height();
            text.draw(graphics, CompactAmounts.dollars(CompactAmounts.format(BigDecimal.valueOf(value), 8)), priceTag.x() + 3,
                    priceTag.y() + 2, priceTag.width() - 6, TEXT);
            Candle candle = data.get(candleIndex);
            String opened = candleAxis.hover(candle.opened());
            String info = "O " + exact(candle.open()) + "  H " + exact(candle.high())
                    + "  L " + exact(candle.low()) + "  C " + exact(candle.close());
            boolean showPrices = plot.height() >= 24;
            int boxWidth = Math.max(text.width(opened), showPrices ? text.width(info) : 0) + 10;
            graphics.fill(plot.x() + 1, plot.y() + 1, Math.min(plot.right(), plot.x() + boxWidth),
                    Math.min(plot.bottom(), plot.y() + (showPrices ? 23 : 13)), 0xee131c34);
            graphics.enableScissor(plot.x(), plot.y(), plot.right(), plot.bottom());
            text.draw(graphics, opened, plot.x() + 5, plot.y() + 3, plot.width() - 10, TEXT);
            if (showPrices) text.draw(graphics, info, plot.x() + 5, plot.y() + 13, plot.width() - 10, TEXT);
            graphics.disableScissor();
        }
    }

    private int candleAt(Geometry graph, long stamp) {
        if (stamp < data.get(graph.start()).opened()) return -1;
        long end = graph.end() < data.size() ? data.get(graph.end()).opened() : Long.MAX_VALUE;
        if (stamp >= end) return -1;
        int left = graph.start(), right = graph.end() - 1;
        while (left < right) {
            int middle = (left + right + 1) >>> 1;
            if (data.get(middle).opened() <= stamp) left = middle;
            else right = middle - 1;
        }
        return left;
    }

    private Geometry calculate(Area plot) {
        int end = Math.max(1, data.size() - offset);
        int start = Math.max(0, end - Math.min(visible, plot.width()));
        double minimum = Double.POSITIVE_INFINITY;
        double maximum = Double.NEGATIVE_INFINITY;
        double volume = 0;
        for (int i = start; i < end; i++) {
            Candle item = data.get(i);
            minimum = Math.min(minimum, item.low().doubleValue());
            maximum = Math.max(maximum, item.high().doubleValue());
            volume = Math.max(volume, item.volume().doubleValue());
        }
        double pad = Math.max((maximum - minimum) * .08, Math.max(maximum * .00001, 1e-22));
        if (fixed && fixedLow != null) {
            minimum = fixedLow;
            maximum = fixedHigh;
        } else {
            minimum = Math.max(0, minimum - pad);
            maximum += pad;
            if (fixed) { fixedLow = minimum; fixedHigh = maximum; }
        }
        var result = new ArrayList<Segment>(end - start);
        var dimensions = new Geometry(plot, start, end, result, minimum, maximum);
        for (int index = start; index < end; index++) {
            Candle item = data.get(index);
            int x = plot.x() + (int) ((index - start + .5) * plot.width() / (end - start));
            result.add(new Segment(x, dimensions.y(item.open().doubleValue()), dimensions.y(item.high().doubleValue()),
                    dimensions.y(item.low().doubleValue()), dimensions.y(item.close().doubleValue()),
                    volume == 0 ? 0 : (int) (item.volume().doubleValue() * plot.height() * .21 / volume),
                    item.close().compareTo(item.open()) >= 0 ? GREEN : RED));
        }
        return dimensions;
    }

    private static String exact(BigDecimal value) { return CompactAmounts.quote(value); }

    private record PortfolioView(Area plot, List<ValuePoint> points, int[] x, int[] y, BigDecimal high, BigDecimal low) {}
    private PortfolioView portfolioView;

    Component renderPortfolio(GuiGraphics graphics, ChartText text, Area graph, List<ValuePoint> points, int mx, int my) {
        if (points.size() < 2 || graph.width() <= 66 || graph.height() <= 22) return null;
        Area plot = new Area(graph.x() + 3, graph.y() + 2, graph.width() - 56, graph.height() - 13);
        if (portfolioView == null || !portfolioView.plot().equals(plot) || !portfolioView.points().equals(points)) {
            var low = points.stream().map(ValuePoint::value).min(BigDecimal::compareTo).orElseThrow();
            var high = points.stream().map(ValuePoint::value).max(BigDecimal::compareTo).orElseThrow();
            double range = high.subtract(low).doubleValue();
            long start = points.get(0).time(), duration = Math.max(1, points.get(points.size() - 1).time() - start);
            int[] x = new int[points.size()], y = new int[points.size()];
            for (int i = 0; i < points.size(); i++) {
                ValuePoint sample = points.get(i);
                x[i] = plot.x() + (int) ((sample.time() - start) * (plot.width() - 1) / (double) duration);
                y[i] = range == 0 ? plot.y() + plot.height() / 2 : plot.bottom() - 1
                        - (int) (sample.value().subtract(low).doubleValue() * (plot.height() - 1) / range);
            }
            portfolioView = new PortfolioView(plot, points, x, y, high, low);
        }
        var view = portfolioView;
        graphics.enableScissor(plot.x(), plot.y(), plot.right(), plot.bottom());
        for (int i = 0; i < 4; i++) {
            int y = plot.y() + i * (plot.height() - 1) / 3;
            graphics.hLine(plot.x(), plot.right(), y, 0xff232944);
            int x = plot.x() + i * (plot.width() - 1) / 3;
            graphics.vLine(x, plot.y(), plot.bottom(), 0xff232944);
        }
        for (int i = 1; i < points.size(); i++) diagonal(graphics, view.x()[i - 1], view.y()[i - 1], view.x()[i], view.y()[i]);
        int nearest = 0;
        if (plot.contains(mx, my)) {
            for (int i = 1; i < points.size(); i++) {
                if (Math.abs(mx - view.x()[i]) <= Math.abs(mx - view.x()[nearest])) nearest = i;
            }
            graphics.vLine(view.x()[nearest], plot.y(), plot.bottom(), MUTED);
            rounded(graphics, new Area(view.x()[nearest] - 2, view.y()[nearest] - 2, 5, 5), 2, VIOLET);
        }
        graphics.disableScissor();
        text.draw(graphics, CompactAmounts.dollars(CompactAmounts.money(view.high())), plot.right() + 3, plot.y(), 50, MUTED);
        if (view.high().compareTo(view.low()) != 0) {
            text.draw(graphics, CompactAmounts.dollars(CompactAmounts.money(view.low())), plot.right() + 3, plot.bottom() - 7, 50, MUTED);
        }
        long span = points.get(points.size() - 1).time() - points.get(0).time();
        var ticks = portfolioAxis.ticks(view, ChartTimeAxis.Detail.portfolio(span), plot, 0, points.size(), null,
                index -> points.get(index).time(), index -> view.x()[index], text);
        for (var tick : ticks) {
            text.draw(graphics, tick.label(), tick.left(), plot.bottom() + 3, tick.width(), MUTED);
        }
        if (!plot.contains(mx, my)) return null;
        ValuePoint sample = points.get(nearest);
        return Component.literal(portfolioAxis.hover(sample.time()) + " · "
                + CompactAmounts.moneyFull(sample.value()) + " USDT");
    }

    private static void diagonal(GuiGraphics graphics, int x1, int y1, int x2, int y2) {
        var stack = graphics.pose();
        stack.pushPose();
        stack.translate(x1, y1, 0);
        stack.mulPose(Axis.ZP.rotation((float) Math.atan2(y2 - y1, x2 - x1)));
        graphics.fill(0, 0, Math.max(1, (int) Math.round(Math.hypot(x2 - x1, y2 - y1))), 1, VIOLET);
        stack.popPose();
    }
}
