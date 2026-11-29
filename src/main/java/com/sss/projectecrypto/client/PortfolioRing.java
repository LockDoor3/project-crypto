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
    record Segment(Allocation entry, double from, double to, int color, float[] x, float[] y) {
        BigDecimal percentage() { return BigDecimal.valueOf((to - from) * 100).setScale(2, RoundingMode.HALF_UP); }
    }

    private record Weight(Allocation entry, double share, int color) {}
    private record Blend(Weight current, double from, double to) {}
    private List<Allocation> last = List.of();
    private BigDecimal lastTotal;
    private List<Weight> current = List.of(), destination = List.of();
    private List<Blend> transition = List.of();
    private List<Segment> segments = List.of();
    private long transitionStarted;

    List<Segment> update(List<Allocation> values, BigDecimal total, float speed) {
        long now = System.nanoTime();
        if (!transition.isEmpty()) {
            double time = Math.min(1, (now - transitionStarted) * speed / 250_000_000.0);
            if (time >= 1) {
                transition = List.of();
                current = destination;
            } else {
                double ease = 1 - Math.pow(1 - time, 3);
                current = transition.stream().map(blend -> new Weight(blend.current().entry(),
                        blend.from() + (blend.to() - blend.from()) * ease, blend.current().color())).toList();
            }
            segments = geometry(current);
        }
        if (values.equals(last) && java.util.Objects.equals(total, lastTotal)) return segments;
        last = values;
        lastTotal = total;
        if (total == null || total.signum() <= 0) {
            transition = List.of();
            current = destination = List.of();
            return segments = List.of();
        }
        var next = new ArrayList<Weight>();
        for (Allocation item : values) {
            if (item.value().signum() <= 0) continue;
            double share = item.value().divide(total, 14, RoundingMode.HALF_EVEN).doubleValue();
            int color = switch (item.name()) {
                case "USDT" -> GREEN;
                case "futures" -> VIOLET;
                case "reserved" -> ORANGE;
                default -> java.awt.Color.HSBtoRGB((float) (order(item.name()) * .61803398875 % 1), .64F, .96F);
            };
            next.add(new Weight(item, share, color));
        }
        destination = List.copyOf(next);
        if (current.isEmpty()) {
            current = destination;
            return segments = geometry(current);
        }
        var byName = new java.util.TreeMap<String, Blend>(java.util.Comparator.comparingInt(PortfolioRing::order));
        for (Weight item : current) byName.put(item.entry().name(), new Blend(item, item.share(), 0));
        for (Weight item : destination) {
            var old = byName.get(item.entry().name());
            byName.put(item.entry().name(), new Blend(item, old == null ? 0 : old.from(), item.share()));
        }
        transition = List.copyOf(byName.values());
        if (transition.stream().noneMatch(item -> Math.abs(item.from() - item.to()) > .000000001)) {
            transition = List.of();
            current = destination;
            return segments = geometry(current);
        }
        transitionStarted = now;
        return segments;
    }

    private static int order(String name) {
        return switch (name) {
            case "USDT" -> -1;
            case "futures" -> 20;
            case "reserved" -> 21;
            default -> com.sss.projectecrypto.economy.MarketAsset.valueOf(name).ordinal();
        };
    }

    private static List<Segment> geometry(List<Weight> values) {
        var segments = new ArrayList<Segment>();
        double start = 0;
        for (Weight value : values) {
            if (value.share() <= 0) continue;
            double end = Math.min(1, start + value.share());
            if (end <= start) continue;
            int count = Math.max(1, (int) Math.ceil((end - start) * STEPS));
            float[] x = new float[count + 1], y = new float[count + 1];
            for (int index = 0; index <= count; index++) {
                double angle = (start + (end - start) * index / count) * TURN;
                x[index] = (float) Math.sin(angle);
                y[index] = -(float) Math.cos(angle);
            }
            segments.add(new Segment(value.entry(), start, end, value.color(), x, y));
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
            int color = segment.color();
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
