package com.sss.projectecrypto.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/** Java SansSerif rendered at 2× in a bounded client-only glyph atlas. */
final class ModernExchangeFont implements AutoCloseable {
    private static final int SIZE = 1024;
    private static final int CELL = 32;
    private static final int CAPACITY = (SIZE / CELL) * (SIZE / CELL);
    private record Glyph(int u, int v, int width, int height, int left, int top, float advance) {}
    private record TextWidth(String value, boolean bold) {}

    private final TextureManager manager;
    private final Map<Integer, Glyph> glyphs = new HashMap<>();
    private final java.util.LinkedHashMap<TextWidth, Integer> widths = new java.util.LinkedHashMap<>(128, .75F, true);
    private DynamicTexture texture;
    private ResourceLocation location;
    private java.awt.Font normal;
    private java.awt.Font bold;
    private FontRenderContext context;
    private int count;
    private boolean dirty;
    private boolean unavailable;
    private float baseline;

    ModernExchangeFont(TextureManager manager) {
        this.manager = manager;
    }

    private void initialize() {
        if (texture != null || unavailable) return;
        try {
            normal = new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 20);
            bold = normal.deriveFont(java.awt.Font.BOLD);
            context = new FontRenderContext(new AffineTransform(), true, true);
            var metrics = normal.getLineMetrics("Ag", context);
            baseline = 4.5F + (metrics.getAscent() - metrics.getDescent()) / 4F;
            texture = new DynamicTexture(new NativeImage(SIZE, SIZE, true));
            texture.setFilter(true, false);
            location = manager.register("projecte_crypto_glyphs", texture);
            for (int character : "0123456789.,$%+-−".codePoints().toArray()) {
                glyph(character, false);
                glyph(character, true);
            }
        } catch (RuntimeException | LinkageError unavailableFont) {
            unavailable = true;
            close();
        }
    }

    int width(Font fallback, String value, boolean weight) {
        initialize();
        if (unavailable) return fallback.width(value);
        var key = new TextWidth(value, weight);
        Integer known = widths.get(key);
        if (known != null) return known;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            glyph(character, weight);
            index += Character.charCount(character);
        }
        int width = (int) Math.ceil(measure(fallback, value, weight));
        if (widths.size() >= 512) widths.remove(widths.keySet().iterator().next());
        widths.put(key, width);
        return width;
    }

    record VerticalBounds(float top, float height) {}

    VerticalBounds verticalBounds(Font fallback, String value, boolean weight) {
        initialize();
        if (unavailable) return new VerticalBounds(0, fallback.lineHeight);
        float top = Float.POSITIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            glyph(character, weight);
            var shape = glyphs.get(key(character, weight));
            index += Character.charCount(character);
            if (shape == null) {
                top = Math.min(top, 0);
                bottom = Math.max(bottom, fallback.lineHeight);
            } else if (shape.height() > 0) {
                float offset = baseline + shape.top() * .5F;
                top = Math.min(top, offset);
                bottom = Math.max(bottom, offset + shape.height() * .5F);
            }
        }
        return bottom > top ? new VerticalBounds(top, bottom - top) : new VerticalBounds(0, fallback.lineHeight);
    }

    boolean draw(GuiGraphics graphics, Font fallback, String value, int x, int y, int max, int color, boolean weight) {
        initialize();
        if (unavailable) return false;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            glyph(character, weight);
            index += Character.charCount(character);
        }
        glyph(0x2026, weight);
        if (dirty) {
            texture.upload();
            texture.setFilter(true, false);
            dirty = false;
        }
        float width = measure(fallback, value, weight);
        boolean trimmed = width > max;
        float right = max - (trimmed ? advance(fallback, 0x2026, weight) : 0);
        graphics.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, location);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        float pen = 0;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            float advance = advance(fallback, character, weight);
            if (pen + advance > right) break;
            quad(graphics, buffer, character, x + Math.round(pen), y, color, weight);
            pen += advance;
            index += Character.charCount(character);
        }
        if (trimmed && max >= advance(fallback, 0x2026, weight)) {
            quad(graphics, buffer, 0x2026, x + Math.round(pen), y, color, weight);
        }
        var rendered = buffer.endOrDiscardIfEmpty();
        if (rendered != null) BufferUploader.drawWithShader(rendered);
        RenderSystem.disableBlend();

        pen = 0;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            float advance = advance(fallback, character, weight);
            if (pen + advance > right) break;
            drawFallback(graphics, fallback, character, x + Math.round(pen), y, color, weight);
            pen += advance;
            index += Character.charCount(character);
        }
        if (trimmed && max >= advance(fallback, 0x2026, weight)) {
            drawFallback(graphics, fallback, 0x2026, x + Math.round(pen), y, color, weight);
        }
        return true;
    }

    private float measure(Font fallback, String value, boolean weight) {
        float width = 0;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            width += advance(fallback, character, weight);
            index += Character.charCount(character);
        }
        return width;
    }

    private float advance(Font fallback, int character, boolean weight) {
        Glyph glyph = glyphs.get(key(character, weight));
        return glyph == null ? fallback.width(new String(Character.toChars(character))) : glyph.advance();
    }

    private void drawFallback(GuiGraphics graphics, Font fallback, int character, int x, int y, int color, boolean weight) {
        if (glyphs.get(key(character, weight)) == null) {
            graphics.drawString(fallback, new String(Character.toChars(character)), x, y, color, false);
        }
    }

    private void quad(GuiGraphics graphics, BufferBuilder buffer, int character, int x, int y, int color, boolean weight) {
        Glyph glyph = glyphs.get(key(character, weight));
        if (glyph == null || glyph.width() == 0 || glyph.height() == 0) return;
        var matrix = graphics.pose().last().pose();
        float left = x + glyph.left() * .5F, top = y + baseline + glyph.top() * .5F;
        float right = left + glyph.width() * .5F, bottom = top + glyph.height() * .5F;
        float u = glyph.u() / (float) SIZE, v = glyph.v() / (float) SIZE;
        float maxU = (glyph.u() + glyph.width()) / (float) SIZE, maxV = (glyph.v() + glyph.height()) / (float) SIZE;
        int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255, a = color >>> 24;
        buffer.vertex(matrix, left, top, 0).uv(u, v).color(r, g, b, a).endVertex();
        buffer.vertex(matrix, left, bottom, 0).uv(u, maxV).color(r, g, b, a).endVertex();
        buffer.vertex(matrix, right, bottom, 0).uv(maxU, maxV).color(r, g, b, a).endVertex();
        buffer.vertex(matrix, right, top, 0).uv(maxU, v).color(r, g, b, a).endVertex();
    }

    private void glyph(int character, boolean weight) {
        int key = key(character, weight);
        if (glyphs.containsKey(key) || glyphs.size() >= CAPACITY * 2 || count >= CAPACITY) return;
        var face = weight ? bold : normal;
        if (!face.canDisplay(character)) {
            glyphs.put(key, null);
            return;
        }
        String value = new String(Character.toChars(character));
        var vector = face.createGlyphVector(context, value);
        var bounds = vector.getPixelBounds(context, 0, 0);
        float advance = (float) vector.getGlyphPosition(vector.getNumGlyphs()).getX() / 2;
        if (bounds.width <= 0 || bounds.height <= 0) {
            glyphs.put(key, new Glyph(0, 0, 0, 0, 0, 0, advance));
            return;
        }
        if (bounds.width >= CELL || bounds.height >= CELL) {
            glyphs.put(key, null);
            return;
        }
        var raster = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_ARGB);
        var canvas = raster.createGraphics();
        try {
            canvas.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            canvas.setColor(Color.WHITE);
            canvas.drawGlyphVector(vector, -bounds.x, -bounds.y);
        } finally {
            canvas.dispose();
        }
        int u = count % (SIZE / CELL) * CELL;
        int v = count / (SIZE / CELL) * CELL;
        count++;
        for (int yy = 0; yy < bounds.height; yy++) {
            for (int xx = 0; xx < bounds.width; xx++) {
                int alpha = raster.getRGB(xx, yy) & 0xff000000;
                texture.getPixels().setPixelRGBA(u + xx, v + yy, alpha | 0x00ffffff);
            }
        }
        glyphs.put(key, new Glyph(u, v, bounds.width, bounds.height, bounds.x, bounds.y, advance));
        dirty = true;
    }

    private static int key(int codePoint, boolean weight) { return codePoint * 2 + (weight ? 1 : 0); }

    @Override public void close() {
        if (location != null) manager.release(location);
        else if (texture != null) texture.close();
        location = null;
        texture = null;
        glyphs.clear();
        widths.clear();
        count = 0;
    }
}
