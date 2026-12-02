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
    private static final int DEFAULT_VISIBLE = 86, MIN_VISIBLE = 18, MAX_VISIBLE = 220;
    private static final int PRICE_AXIS_WIDTH = 63, TIME_AXIS_HEIGHT = 16;

    enum ScaleAxis { PRICE, TIME }
    private record PriceRange(double center, double span) {}
    private static final Comparator<Candle> BY_OPEN_TIME = Comparator.comparingLong(Candle::opened);

    interface ChartText {
        int width(String value);
        boolean modernFont();
        void draw(GuiGraphics graphics, String value, int x, int y, int maxWidth, int color);
    }

    record TradingLine(Component title, BigDecimal price, int color, Runnable edit) {}
    private record PriceTick(int y, BigDecimal value) {}
    private record Segment(int x, int open, int high, int low, int close, int volume, int color) {}
    private record Geometry(Area plot, int start, int end, int slots, List<Segment> segments, double minimum, double maximum) {
        List<PriceTick> priceTicks() {
            int target = Math.max(2, plot.height() / 28);
            double raw = (maximum - minimum) / target;
            int exponent = (int) Math.floor(Math.log10(raw));
            double factor = raw / Math.pow(10, exponent);
            int unit = factor <= 1 ? 1 : factor <= 2 ? 2 : factor <= 5 ? 5 : 10;
            BigDecimal step = BigDecimal.valueOf(unit).scaleByPowerOfTen(exponent);
            BigDecimal level = BigDecimal.valueOf(minimum).divide(step, 0, java.math.RoundingMode.CEILING).multiply(step);
            var ticks = new ArrayList<PriceTick>(target + 1);
            for (int i = 0; i <= target + 1 && level.doubleValue() <= maximum; i++, level = level.add(step)) {
                int y = y(level.doubleValue());
                if (y >= plot.y() && y < plot.bottom()) ticks.add(new PriceTick(y, level));
            }
            return List.copyOf(ticks);
        }

        int y(double price) {
            return plot.bottom() - (int) Math.round(Math.max(-1_000_000, Math.min(1_000_000,
                    (price - minimum) / (maximum - minimum) * plot.height())));
        }
    }

    private List<Candle> data = List.of();
    private final ChartTimeAxis candleAxis = new ChartTimeAxis();
    private final ChartTimeAxis portfolioAxis = new ChartTimeAxis();
    private int visible = DEFAULT_VISIBLE;
    private double timeSlots = DEFAULT_VISIBLE;
    private PriceRange manualPrice;
    private int offset;
    private double pendingPan;
    private boolean historyEnd;
    private Geometry geometry;
    private List<PriceTick> priceTicks = List.of();
    private Double fixedLow;
    private Double fixedHigh;
    private boolean fixed;

    void clear() {
        data = List.of();
        historyEnd = false;
        reset();
    }

    void reset() {
        offset = 0;
        resetTimeScale();
        resetPriceScale();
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

    static Area plotArea(Area region) {
        return new Area(region.x(), region.y(), Math.max(1, region.width() - PRICE_AXIS_WIDTH),
                Math.max(1, region.height() - TIME_AXIS_HEIGHT));
    }

    static ScaleAxis axisAt(Area region, double x, double y) {
        if (!region.contains(x, y)) return null;
        Area plot = plotArea(region);
        if (x >= plot.right() && y < plot.bottom()) return ScaleAxis.PRICE;
        if (y >= plot.bottom() && x < plot.right()) return ScaleAxis.TIME;
        return null;
    }

    void resetTimeScale() {
        setTimeSlots(DEFAULT_VISIBLE);
        pendingPan = 0;
        geometry = null;
    }

    boolean hasManualPriceScale() { return manualPrice != null; }

    void resetPriceScale() {
        manualPrice = null;
        fixedLow = fixedHigh = null;
        geometry = null;
    }

    void scalePrice(double dy) {
        if (data.isEmpty() || dy == 0) return;
        if (manualPrice == null) {
            if (geometry == null) return;
            manualPrice = new PriceRange((geometry.maximum() + geometry.minimum()) / 2,
                    geometry.maximum() - geometry.minimum());
        }
        double center = manualPrice.center();
        double minimum = Math.max(1e-22, center * 1e-7);
        double maximum = Math.max(minimum * 10, center * 4);
        double span = Math.max(minimum, Math.min(maximum, manualPrice.span() * Math.exp(-dy / 110)));
        manualPrice = new PriceRange(center, span);
        geometry = null;
    }

    void scaleTime(double dx) {
        setTimeSlots(timeSlots * Math.exp(-dx / 140));
    }

    void zoom(double delta) {
        setTimeSlots(visible + (delta > 0 ? -8 : 8));
    }

    private void setTimeSlots(double slots) {
        timeSlots = Math.max(MIN_VISIBLE, Math.min(MAX_VISIBLE, slots));
        int next = (int) Math.round(timeSlots);
        if (next == visible) return;
        visible = next;
        offset = Math.min(offset, Math.max(0, data.size() - visible));
        pendingPan = 0;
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

    Component render(GuiGraphics graphics, ChartText text, Area region, int mx, int my, ExchangePreferences prefs,
                     BigDecimal price, List<TradingLine> levels, List<TradeMarker> markers) {
        Area plot = plotArea(region);
        if (data.isEmpty()) return null;
        String interval = prefs.interval;
        boolean auto = prefs.autoScale;
        if (!prefs.currentPriceLine) price = null;
        if (fixed == auto) {
            fixed = !auto;
            fixedLow = fixedHigh = null;
            geometry = null;
        }
        if (geometry == null || !geometry.plot().equals(plot)) {
            geometry = calculate(plot);
            priceTicks = geometry.priceTicks();
        }
        Geometry graph = geometry;
        double remainder = offset == 0 && pendingPan < 0 ? 0 : pendingPan;
        int shift = (int) Math.round(remainder * plot.width() / graph.slots());
        var ticks = candleAxis.ticks(graph, ChartTimeAxis.Detail.candle(interval), plot, shift,
                graph.end() - graph.start(), graph.start() > 0 ? data.get(graph.start() - 1).opened() : null,
                index -> data.get(graph.start() + index).opened(), index -> graph.segments().get(index).x(), text, interval);
        graphics.enableScissor(plot.x(), plot.y(), plot.right(), plot.bottom());
        int grid = themed(0xff1b233b);
        if (prefs.chartGrid) {
            for (var tick : priceTicks) graphics.hLine(plot.x(), plot.right(), tick.y(), grid);
            for (var tick : ticks) graphics.vLine(tick.anchor(), plot.y(), plot.bottom(), grid);
        }
        Segment previous = null;
        int slot = Math.max(1, plot.width() / graph.slots());
        int body = Math.max(1, Math.min(slot - 1, (int) (slot * .7)));
        if (body % 2 == 0) body--;
        int half = body / 2;
        graphics.pose().pushPose();
        graphics.pose().translate(shift, 0, 0);
        for (Segment point : graph.segments()) {
            if (prefs.volumeBars && point.volume() > 0) {
                graphics.fill(point.x() - half, plot.bottom() - point.volume(), point.x() - half + body, plot.bottom(), tint(point.color(), 100));
            }
            if (prefs.line) {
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
        if (price != null) {
            int y = graph.y(price.doubleValue());
            if (y >= plot.y() && y < plot.bottom()) graphics.hLine(plot.x(), plot.right(), y, tint(GREEN, 135));
        }
        Component markerHover = prefs.tradeMarkers
                ? renderMarkers(graphics, graph, shift, half, prefs.line, interval, markers, mx, my) : null;
        int candleIndex = Math.max(graph.start(), Math.min(graph.end(),
                graph.end() + (int) Math.floor((mx - plot.right() - shift) * (double) graph.slots() / plot.width())));
        boolean candleHover = markerHover == null && plot.contains(mx, my) && candleIndex < graph.end()
                && mx >= plot.right() - graph.segments().size() * (double) plot.width() / graph.slots() + shift;
        boolean cursor = prefs.crosshair && candleHover;
        if (cursor) {
            graphics.hLine(plot.x(), plot.right(), my, themed(0xff657595));
            graphics.vLine(mx, plot.y(), plot.bottom(), themed(0xff657595));
        }
        graphics.disableScissor();
        int priceY = price == null ? Integer.MIN_VALUE / 2 : graph.y(price.doubleValue());
        int importantY = priceY >= plot.y() && priceY < plot.bottom()
                ? Math.min(plot.bottom() - 11, Math.max(plot.y(), priceY - 5)) : Integer.MIN_VALUE / 2;
        for (var tick : priceTicks) {
            int axisY = Math.max(plot.y(), Math.min(plot.bottom() - 9, tick.y() - 4));
            if (Math.abs(axisY - importantY) < 11 || cursor && Math.abs(tick.y() - my) < 11) continue;
            text.draw(graphics, axisPrice(text, tick.value(), 55), plot.right() + 5, axisY, 55, MUTED);
        }
        if (price != null) {
            int y = graph.y(price.doubleValue());
            if (y >= plot.y() && y < plot.bottom()) {
                var tag = new Area(plot.right() + 2, Math.min(plot.bottom() - 11, Math.max(plot.y(), y - 5)), 59, 11);
                rounded(graphics, tag, 3, GREEN);
                text.draw(graphics, axisPrice(text, price, 54), tag.x() + 2, tag.y() + 1, 54, 0xff09291b);
            }
        }
        int dateLeft = 0, dateWidth = 0;
        String dateLabel = "";
        if (cursor) {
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
            text.draw(graphics, axisPrice(text, BigDecimal.valueOf(value).round(new java.math.MathContext(9)), priceTag.width() - 6), priceTag.x() + 3,
                    priceTag.y() + 2, priceTag.width() - 6, TEXT);
        }
        if (candleHover) {
            Candle candle = data.get(candleIndex);
            String opened = candleAxis.hover(candle.opened());
            String info = "O " + exact(candle.open()) + "  H " + exact(candle.high())
                    + "  L " + exact(candle.low()) + "  C " + exact(candle.close());
            boolean showPrices = plot.height() >= 24;
            int boxWidth = Math.max(text.width(opened), showPrices ? text.width(info) : 0) + 10;
            graphics.fill(plot.x() + 1, plot.y() + 1, Math.min(plot.right(), plot.x() + boxWidth),
                    Math.min(plot.bottom(), plot.y() + (showPrices ? 23 : 13)), themed(0xee131c34));
            graphics.enableScissor(plot.x(), plot.y(), plot.right(), plot.bottom());
            text.draw(graphics, opened, plot.x() + 5, plot.y() + 3, plot.width() - 10, TEXT);
            if (showPrices) text.draw(graphics, info, plot.x() + 5, plot.y() + 13, plot.width() - 10, TEXT);
            graphics.disableScissor();
        }
        return markerHover;
    }

    private record MarkerKey(int candle, boolean buy) {}
    private record MarkerHit(Area area, List<TradeMarker> trades) {}
    private record MarkerLayout(Geometry graph, int shift, int halfBody, boolean lineMode, String interval,
                                List<TradeMarker> source, List<MarkerHit> hits) {}
    private static final int MARKER_PAGE_SIZE = 4;
    private MarkerLayout markerLayout;
    private MarkerHit hoveredMarker;
    private int markerPage;

    boolean scrollMarker(double x, double y, double delta) {
        if (hoveredMarker == null || !hoveredMarker.area().contains(x, y)
                || hoveredMarker.trades().size() <= MARKER_PAGE_SIZE) return false;
        int lastPage = (hoveredMarker.trades().size() - 1) / MARKER_PAGE_SIZE;
        markerPage = Math.max(0, Math.min(lastPage, markerPage + (delta < 0 ? 1 : -1)));
        return true;
    }

    private Component renderMarkers(GuiGraphics graphics, Geometry graph, int shift, int halfBody, boolean lineMode,
                                    String interval, List<TradeMarker> markers, int mx, int my) {
        if (markerLayout == null || markerLayout.graph() != graph || markerLayout.shift() != shift
                || markerLayout.halfBody() != halfBody || markerLayout.lineMode() != lineMode
                || !markerLayout.interval().equals(interval) || !markerLayout.source().equals(markers)) {
            markerLayout = new MarkerLayout(graph, shift, halfBody, lineMode, interval, markers,
                    layoutMarkers(graph, shift, halfBody, lineMode, interval, markers));
        }
        MarkerHit hit = null;
        for (var marker : markerLayout.hits()) {
            drawMarker(graphics, marker.area(), marker.trades().get(0).buy());
            if (marker.area().contains(mx, my)) hit = marker;
        }
        if (hit != hoveredMarker) markerPage = 0;
        hoveredMarker = hit;
        if (hit == null) return null;

        var tooltip = Component.empty();
        int start = markerPage * MARKER_PAGE_SIZE;
        int end = Math.min(start + MARKER_PAGE_SIZE, hit.trades().size());
        for (int i = start; i < end; i++) {
            if (i > start) tooltip.append("\n");
            var trade = hit.trades().get(i);
            tooltip.append(ExchangeScreen.label(trade.buy() ? "buy" : "sell").withStyle(style ->
                    style.withColor((trade.buy() ? GREEN : RED) & 0xffffff)));
            tooltip.append(" · " + exact(trade.price()) + "\n" + candleAxis.hover(trade.time()));
        }
        if (hit.trades().size() > MARKER_PAGE_SIZE) {
            int pages = (hit.trades().size() + MARKER_PAGE_SIZE - 1) / MARKER_PAGE_SIZE;
            tooltip.append("\n" + (markerPage + 1) + "/" + pages + "  ·  Shift + ↕");
        }
        return tooltip;
    }

    private List<MarkerHit> layoutMarkers(Geometry graph, int shift, int halfBody, boolean lineMode, String interval,
                                          List<TradeMarker> markers) {
        var groups = new java.util.TreeMap<MarkerKey, List<TradeMarker>>(
                Comparator.comparingInt(MarkerKey::candle).thenComparing(MarkerKey::buy));
        for (var marker : markers) {
            int index = candleAt(graph, marker.time(), interval);
            if (index >= 0) groups.computeIfAbsent(new MarkerKey(index - graph.start(), marker.buy()),
                    key -> new ArrayList<>()).add(marker);
        }

        var occupied = new ArrayList<MarkerHit>();
        var segments = graph.segments();
        for (var group : groups.entrySet()) {
            int index = group.getKey().candle();
            boolean buy = group.getKey().buy();
            int x = segments.get(index).x() + shift;
            if (x - 2 < graph.plot().x() || x + 3 > graph.plot().right()) continue;
            int edge = markerEdge(segments, index, halfBody, lineMode, buy);
            if (edge < graph.plot().y() || edge >= graph.plot().bottom()) continue;

            Area arrow = new Area(x - 2, buy ? edge + 3 : edge - 8, 5, 6);
            while (arrow.y() >= graph.plot().y() && arrow.bottom() <= graph.plot().bottom()) {
                MarkerHit collision = intersectingMarker(occupied, arrow);
                if (collision == null) {
                    occupied.add(new MarkerHit(arrow, group.getValue()));
                    break;
                }
                int next = buy ? collision.area().bottom() + 1 : collision.area().y() - arrow.height() - 1;
                Area moved = new Area(arrow.x(), next, arrow.width(), arrow.height());
                if (moved.y() < graph.plot().y() || moved.bottom() > graph.plot().bottom()) {
                    if (collision.trades().get(0).buy() == buy) collision.trades().addAll(group.getValue());
                    break;
                }
                arrow = moved;
            }
        }
        occupied.forEach(hit -> hit.trades().sort(Comparator.comparingLong(TradeMarker::time)));
        return List.copyOf(occupied);
    }

    private static MarkerHit intersectingMarker(List<MarkerHit> occupied, Area arrow) {
        for (var hit : occupied) {
            Area area = hit.area();
            if (arrow.x() < area.right() && area.x() < arrow.right()
                    && arrow.y() < area.bottom() && area.y() < arrow.bottom()) return hit;
        }
        return null;
    }

    private static int markerEdge(List<Segment> segments, int index, int halfBody, boolean lineMode, boolean buy) {
        int x = segments.get(index).x(), edge = buy ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        int reach = lineMode ? 2 : 2 + halfBody;
        int first = index, last = index;
        while (first > 0 && x - segments.get(first - 1).x() <= reach) first--;
        while (last + 1 < segments.size() && segments.get(last + 1).x() - x <= reach) last++;
        for (int i = first; i <= last; i++) {
            var point = segments.get(i);
            if (lineMode && i < segments.size() - 1) {
                var next = segments.get(i + 1);
                int toward = Math.min(x + reach, next.x());
                if (toward > point.x() && next.x() != point.x()) {
                    int y = point.close() + (int) Math.round((double) (next.close() - point.close())
                            * (toward - point.x()) / (next.x() - point.x()));
                    edge = buy ? Math.max(edge, y) : Math.min(edge, y);
                }
            }
            if (lineMode && i == first && i > 0) {
                var prev = segments.get(i - 1);
                int toward = Math.max(x - reach, prev.x());
                if (toward < point.x() && point.x() != prev.x()) {
                    int y = prev.close() + (int) Math.round((double) (point.close() - prev.close())
                            * (toward - prev.x()) / (point.x() - prev.x()));
                    edge = buy ? Math.max(edge, y) : Math.min(edge, y);
                }
            }
            int y = lineMode ? point.close() : buy ? point.low() : point.high();
            edge = buy ? Math.max(edge, y) : Math.min(edge, y);
        }
        return edge;
    }

    private static void drawMarker(GuiGraphics graphics, Area arrow, boolean buy) {
        int x = arrow.x() + 2, tip = buy ? arrow.y() : arrow.bottom() - 1;
        int direction = buy ? 1 : -1;
        int color = buy ? GREEN : RED;
        graphics.fill(x, arrow.y(), x + 1, arrow.bottom(), color);
        graphics.hLine(x - 1, x + 1, tip + direction, color);
        graphics.hLine(x - 2, x + 2, tip + direction * 2, color);
    }

    private static String axisPrice(ChartText text, BigDecimal value, int width) {
        String full = CompactAmounts.quote(value);
        return text.width(full) <= width || value.abs().compareTo(BigDecimal.ONE) < 0
                ? full : CompactAmounts.dollars(CompactAmounts.format(value, 5));
    }

    private int candleAt(Geometry graph, long stamp, String interval) {
        if (stamp < data.get(graph.start()).opened()) return -1;
        long end = graph.end() < data.size() ? data.get(graph.end()).opened() : Long.MAX_VALUE;
        if (stamp >= end) return -1;
        int left = graph.start(), right = graph.end() - 1;
        while (left < right) {
            int middle = (left + right + 1) >>> 1;
            if (data.get(middle).opened() <= stamp) left = middle;
            else right = middle - 1;
        }
        long opened = data.get(left).opened();
        if (interval.equals("1M")) {
            long close = java.time.Instant.ofEpochMilli(opened).atOffset(java.time.ZoneOffset.UTC)
                    .plusMonths(1).toInstant().toEpochMilli();
            return stamp < close ? left : -1;
        }
        long step = Long.parseLong(interval.substring(0, interval.length() - 1)) * switch (interval.charAt(interval.length() - 1)) {
            case 'm' -> 60_000L;
            case 'h' -> 3_600_000L;
            case 'd' -> 86_400_000L;
            default -> 604_800_000L;
        };
        return stamp - opened < step ? left : -1;
    }

    private Geometry calculate(Area plot) {
        int end = Math.max(1, data.size() - offset);
        int slots = Math.min(visible, plot.width());
        int start = Math.max(0, end - slots);
        double minimum = Double.POSITIVE_INFINITY;
        double maximum = Double.NEGATIVE_INFINITY;
        double volume = 0;
        for (int i = start; i < end; i++) {
            Candle item = data.get(i);
            minimum = Math.min(minimum, item.low().doubleValue());
            maximum = Math.max(maximum, item.high().doubleValue());
            volume = Math.max(volume, item.volume().doubleValue());
        }
        // Leave enough space outside the wicks for the arrows in short auto-scaled plots.
        double padding = Math.max(.08, 9.0 / Math.max(26, plot.height() - 18));
        double pad = Math.max((maximum - minimum) * padding, Math.max(maximum * .00001, 1e-22));
        if (manualPrice != null) {
            minimum = Math.max(0, manualPrice.center() - manualPrice.span() / 2);
            maximum = minimum + manualPrice.span();
        } else if (fixed && fixedLow != null) {
            minimum = fixedLow;
            maximum = fixedHigh;
        } else {
            minimum = Math.max(0, minimum - pad);
            maximum += pad;
            if (fixed) { fixedLow = minimum; fixedHigh = maximum; }
        }
        var result = new ArrayList<Segment>(end - start);
        var dimensions = new Geometry(plot, start, end, slots, result, minimum, maximum);
        for (int index = start; index < end; index++) {
            Candle item = data.get(index);
            int x = plot.right() - (int) Math.ceil((end - index - .5) * plot.width() / slots);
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
            graphics.hLine(plot.x(), plot.right(), y, themed(0xff232944));
            int x = plot.x() + i * (plot.width() - 1) / 3;
            graphics.vLine(x, plot.y(), plot.bottom(), themed(0xff232944));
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
        graphics.fill(0, 0, Math.max(1, (int) Math.round(Math.hypot(x2 - x1, y2 - y1))), 1, themed(VIOLET));
        stack.popPose();
    }
}
