package com.sss.projectecrypto.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import static com.sss.projectecrypto.client.ExchangeTheme.*;

/** Minecraft edits the value. The exchange measures and draws its own text, caret and selection. */
final class ExchangeField extends EditBox {
    private final Font font;
    private final Component hint;
    private final boolean modernStyle;
    private final Supplier<ModernExchangeFont> modernFont;
    private final DoubleSupplier speed;
    private long updated = System.nanoTime();
    private long caretSince = updated;
    private double highlight;
    private int highlightPosition, scroll, mouseAnchor;
    private String unit = "";
    private boolean information;
    private java.util.function.BooleanSupplier invalid = () -> false;
    private String observedValue;

    ExchangeField(Font font, Area box, Component hint, boolean modernStyle,
                  Supplier<ModernExchangeFont> modernFont, DoubleSupplier speed) {
        super(font, box.x(), box.y(), box.width(), box.height(), hint);
        this.font = font;
        this.hint = hint;
        this.modernStyle = modernStyle;
        this.modernFont = modernFont;
        this.speed = speed;
        setBordered(false);
    }

    @Override public void setResponder(Consumer<String> responder) {
        observedValue = getValue();
        super.setResponder(responder == null ? null : unused -> {
            String current = getValue();
            if (current.equals(observedValue)) return;
            observedValue = current;
            responder.accept(current);
        });
    }

    @Override public void setHighlightPos(int position) {
        super.setHighlightPos(position);
        highlightPosition = Math.max(0, Math.min(getValue().length(), position));
        caretSince = System.nanoTime();
    }

    @Override public void setCursorPosition(int position) {
        super.setCursorPosition(position);
        caretSince = System.nanoTime();
    }

    @Override public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        var box = new Area(getX(), getY(), getWidth(), getHeight());
        boolean error = invalid.getAsBoolean();
        int valueColor = error ? RED : TEXT;
        if (error) pixelFrame(graphics, box, RED, modernStyle ? CHART : 0xff000000);
        else if (information) {
            rounded(graphics, box, 5, LINE);
            rounded(graphics, box.inset(1), 4, 0xff171b31);
        } else if (modernStyle) frame(graphics, box);
        else {
            graphics.fill(box.x(), box.y(), box.right(), box.bottom(), isFocused() ? TEXT : 0xffa0a0a0);
            graphics.fill(box.x() + 1, box.y() + 1, box.right() - 1, box.bottom() - 1, 0xff000000);
        }

        int y = box.y() + (box.height() - 9) / 2;
        int x = box.x() + 5;
        int inner = getInnerWidth();
        if (inner <= 0) return;
        String value = getValue();
        int cursor = Math.min(value.length(), getCursorPosition());
        updateScroll(value, cursor, inner);
        ModernExchangeFont face = modernFont.get();
        if (!unit.isEmpty()) {
            int width = measure(face, unit);
            draw(graphics, face, unit, box.right() - width - 5, y, width + 1, MUTED);
        }
        graphics.enableScissor(x, box.y() + 1, x + inner, box.bottom() - 1);
        try {
            if (value.isEmpty()) draw(graphics, face, hint.getString(), x, y, inner, MUTED);
            else {
                int end = lastVisible(value, inner, face);
                int mark = Math.max(scroll, Math.min(end, highlightPosition));
                int caret = Math.max(scroll, Math.min(end, cursor));
                if (mark != caret && isFocused()) {
                    int first = x + measure(face, value.substring(scroll, Math.min(mark, caret)));
                    int last = x + measure(face, value.substring(scroll, Math.max(mark, caret)));
                    graphics.fill(first, y - 1, Math.max(first + 1, last), y + 10, 0xff483474);
                }
                draw(graphics, face, value.substring(scroll, end), x, y, inner + 1, valueColor);
            }
            if (!information && isFocused() && ((System.nanoTime() - caretSince) / 500_000_000L & 1L) == 0) {
                int caret = Math.min(x + inner - 1, x + measure(face, value.substring(scroll, cursor)));
                graphics.fill(caret, y - 1, caret + 1, y + 10, TEXT);
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private void frame(GuiGraphics graphics, Area box) {
        long now = System.nanoTime();
        double step = Math.min(1, (now - updated) * speed.getAsDouble() / 150_000_000.0);
        updated = now;
        highlight = isFocused() || isHovered() ? Math.min(1, highlight + step) : Math.max(0, highlight - step);
        if (highlight > 0) rounded(graphics, new Area(box.x() - 1, box.y() - 1, box.width() + 2, box.height() + 2),
                6, tint(VIOLET, (int) (highlight * (isFocused() ? 68 : 32))));
        rounded(graphics, box, 5, mix(LINE, VIOLET, highlight * (isFocused() ? .8 : .38)));
        rounded(graphics, box.inset(1), 4, CHART);
    }

    @Override public void onClick(double x, double y) {
        int target = positionAt(x);
        if (!hasShift()) setHighlightPos(target);
        mouseAnchor = highlightPosition;
        setCursorPosition(target);
    }

    @Override protected void onDrag(double x, double y, double dx, double dy) {
        setCursorPosition(positionAt(x));
        setHighlightPos(mouseAnchor);
    }

    private static boolean hasShift() {
        return net.minecraft.client.gui.screens.Screen.hasShiftDown();
    }

    private int positionAt(double coordinate) {
        String value = getValue();
        ModernExchangeFont face = modernFont.get();
        updateScroll(value, getCursorPosition(), getInnerWidth());
        double relative = coordinate - getX() - 5;
        int end = lastVisible(value, getInnerWidth(), face);
        int position = scroll, previous = 0;
        while (position < end) {
            int next = value.offsetByCodePoints(position, 1);
            int width = measure(face, value.substring(scroll, next));
            if (relative < (previous + width) / 2.0) break;
            position = next;
            previous = width;
        }
        return position;
    }

    private void updateScroll(String value, int cursor, int width) {
        scroll = Math.min(scroll, Math.min(cursor, value.length()));
        ModernExchangeFont face = modernFont.get();
        while (scroll < cursor && measure(face, value.substring(scroll, cursor)) >= width) {
            scroll = Math.min(cursor, value.offsetByCodePoints(scroll, 1));
        }
    }

    private int lastVisible(String value, int width, ModernExchangeFont face) {
        int end = scroll;
        while (end < value.length()) {
            int next = value.offsetByCodePoints(end, 1);
            if (measure(face, value.substring(scroll, next)) > width) break;
            end = next;
        }
        return end;
    }

    private int measure(ModernExchangeFont face, String value) {
        return face == null ? font.width(value) : face.width(font, value, false);
    }

    private void draw(GuiGraphics graphics, ModernExchangeFont face, String value, int x, int y, int width, int color) {
        if (face != null && face.draw(graphics, font, value, x, y, width, color, false)) return;
        graphics.drawString(font, font.plainSubstrByWidth(value, width), x, y, color, false);
    }

    void setUnit(String unit) { this.unit = unit; }

    void setInvalid(java.util.function.BooleanSupplier invalid) { this.invalid = invalid; }

    void setInformation() {
        information = true;
        setEditable(false);
    }

    @Override public int getInnerWidth() {
        int suffix = unit == null || unit.isEmpty() ? 0 : measure(modernFont.get(), unit) + 6;
        return Math.max(1, getWidth() - 10 - suffix);
    }
}
