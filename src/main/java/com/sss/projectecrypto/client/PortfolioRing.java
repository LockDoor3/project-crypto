package com.sss.projectecrypto.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sss.projectecrypto.network.ExchangeWire.Allocation;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static com.sss.projectecrypto.client.ExchangeTheme.*;

final class PortfolioRing {
    private static final double TURN = 2 * Math.PI;
    private static final int STEPS = 96;
    private static final long REVEAL_NANOS = 700_000_000L, CHANGE_NANOS = 250_000_000L;

    record Segment(Allocation entry, double from, double to, double share, int baseColor, float[] x, float[] y) {
        BigDecimal percentage() { return BigDecimal.valueOf(share * 100).setScale(2, RoundingMode.HALF_UP); }
    }

    private record Weight(String name, BigDecimal value, double share) {}
    private record Blend(Weight from, Weight to) {}
    private List<Allocation> last = List.of();
    private BigDecimal lastTotal;
    private List<Weight> current = List.of();
    private List<Blend> transition = List.of();
    private List<Segment> segments = List.of();
    private BigDecimal totalFrom = BigDecimal.ZERO, currentTotal = BigDecimal.ZERO;
    private long updated;
    private double revealTime, changeTime = CHANGE_NANOS;

    void reset() {
        last = List.of();
        lastTotal = null;
        current = List.of();
        transition = List.of();
        segments = List.of();
        currentTotal = totalFrom = BigDecimal.ZERO;
        updated = 0;
        revealTime = 0;
        changeTime = CHANGE_NANOS;
    }

    BigDecimal total() { return currentTotal.multiply(BigDecimal.valueOf(reveal())); }

    List<Segment> update(List<Allocation> values, BigDecimal total, float speed) {
        if (total == null) return segments;
        long now = System.nanoTime();
        double elapsed = updated == 0 ? 0 : (now - updated) * (double) speed;
        updated = now;
        boolean animating = revealTime < REVEAL_NANOS || !transition.isEmpty();
        revealTime = Math.min(REVEAL_NANOS, revealTime + elapsed);

        if (!transition.isEmpty()) {
            changeTime = Math.min(CHANGE_NANOS, changeTime + elapsed);
            double progress = smooth(changeTime / CHANGE_NANOS);
            currentTotal = interpolate(totalFrom, lastTotal, progress);
            var weights = new ArrayList<Weight>();
            for (var item : transition) {
                BigDecimal value = interpolate(item.from().value(), item.to().value(), progress);
                double share = item.from().share() + (item.to().share() - item.from().share()) * progress;
                if (share > 0) weights.add(new Weight(item.to().name(), value, share));
            }
            current = List.copyOf(weights);
            if (changeTime >= CHANGE_NANOS) transition = List.of();
        }

        boolean changed = !values.equals(last) || lastTotal == null || total.compareTo(lastTotal) != 0;
        if (changed) {
            var next = weights(values, total);
            if (lastTotal == null) {
                current = next;
                currentTotal = total;
            } else {
                var byName = new java.util.TreeMap<String, Blend>(java.util.Comparator.comparingInt(PortfolioRing::order));
                for (var item : current) byName.put(item.name(), new Blend(item, empty(item.name())));
                for (var item : next) {
                    var existing = byName.get(item.name());
                    byName.put(item.name(), new Blend(existing == null ? empty(item.name()) : existing.from(), item));
                }
                transition = List.copyOf(byName.values());
                changeTime = 0;
                totalFrom = currentTotal;
                if (transition.isEmpty()) currentTotal = total;
            }
            last = values;
            lastTotal = total;
        }
        if (changed || animating) segments = geometry(current, reveal());
        return segments;
    }

    private static List<Weight> weights(List<Allocation> values, BigDecimal total) {
        if (total.signum() <= 0) return List.of();
        return values.stream().filter(item -> item.value().signum() > 0)
                .sorted(java.util.Comparator.comparingInt(item -> order(item.name())))
                .map(item -> new Weight(item.name(), item.value(), item.value().divide(total, 14, RoundingMode.HALF_EVEN).doubleValue()))
                .toList();
    }

    private static Weight empty(String name) { return new Weight(name, BigDecimal.ZERO, 0); }

    private static BigDecimal interpolate(BigDecimal from, BigDecimal to, double progress) {
        if (progress >= 1) return to;
        return from.add(to.subtract(from).multiply(BigDecimal.valueOf(progress)));
    }

    private static double smooth(double value) { return value * value * (3 - 2 * value); }

    private double reveal() { return smooth(revealTime / REVEAL_NANOS); }

    private static int color(String name) {
        return switch (name) {
            case "USDT" -> GREEN;
            case "futures" -> VIOLET;
            case "reserved" -> ORANGE;
            default -> java.awt.Color.HSBtoRGB((float) (order(name) * .61803398875 % 1), .64F, .96F);
        };
    }

    private static int order(String name) {
        return switch (name) {
            case "USDT" -> -1;
            case "futures" -> 20;
            case "reserved" -> 21;
            default -> com.sss.projectecrypto.economy.MarketAsset.valueOf(name).ordinal();
        };
    }

    private static List<Segment> geometry(List<Weight> values, double reveal) {
        var segments = new ArrayList<Segment>();
        double start = 0;
        BigDecimal progress = BigDecimal.valueOf(reveal);
        for (Weight value : values) {
            double end = Math.min(1, start + value.share());
            double shown = Math.max(start, Math.min(end, reveal));
            int count = shown <= start ? 0 : Math.max(1, (int) Math.ceil((shown - start) * STEPS));
            float[] x = new float[count + 1], y = new float[count + 1];
            for (int index = 0; index <= count && count > 0; index++) {
                double angle = (start + (shown - start) * index / count) * TURN;
                x[index] = (float) Math.sin(angle);
                y[index] = -(float) Math.cos(angle);
            }
            segments.add(new Segment(new Allocation(value.name(), value.value().multiply(progress)),
                    start, shown, value.share() * reveal, color(value.name()), x, y));
            start = end;
        }
        return List.copyOf(segments);
    }

    void render(GuiGraphics graphics, int x, int y, int radius) {
        if (segments.isEmpty() || radius < 8) return;
        graphics.flush();
        var matrix = graphics.pose().last().pose();
        var buffer = Tesselator.getInstance().getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float inner = radius * .75F;
        for (Segment segment : segments) {
            int color = themed(segment.baseColor());
            int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255;
            float[] xs = segment.x(), ys = segment.y();
            for (int i = 0; i < xs.length - 1; i++) {
                buffer.vertex(matrix, x + xs[i] * radius, y + ys[i] * radius, 0).color(r, g, b, 255).endVertex();
                buffer.vertex(matrix, x + xs[i] * inner, y + ys[i] * inner, 0).color(r, g, b, 255).endVertex();
                buffer.vertex(matrix, x + xs[i + 1] * inner, y + ys[i + 1] * inner, 0).color(r, g, b, 255).endVertex();
                buffer.vertex(matrix, x + xs[i + 1] * radius, y + ys[i + 1] * radius, 0).color(r, g, b, 255).endVertex();
            }
        }
        var data = buffer.endOrDiscardIfEmpty();
        if (data != null) BufferUploader.drawWithShader(data);
    }

    Segment hover(int x, int y, int radius, int mouseX, int mouseY) {
        double distance = Math.hypot(mouseX - x, mouseY - y);
        if (distance < radius * .75 || distance > radius) return null;
        double angle = (Math.atan2(mouseX - x, y - mouseY) / TURN + 1) % 1;
        for (Segment segment : segments) {
            if (angle >= segment.from() && angle < segment.to()) return segment;
        }
        return null;
    }
}
