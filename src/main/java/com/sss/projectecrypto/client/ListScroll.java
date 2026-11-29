package com.sss.projectecrypto.client;

import net.minecraft.client.gui.GuiGraphics;
import java.util.function.IntConsumer;

import static com.sss.projectecrypto.client.ExchangeTheme.*;

/** Shared row viewport and drag handle for the exchange lists. */
final class ListScroll {
    private Area area, track;
    private int row, count, maximum, target;
    private double position;
    private long updated;
    private boolean dragging;
    private double dragOffset;
    private IntConsumer change;

    Area update(Area box, int rows, int height, int requested, IntConsumer changed, float speed) {
        boolean newList = area == null || !area.equals(box) || row != height;
        area = box;
        count = rows;
        row = height;
        maximum = Math.max(0, rows - Math.max(1, box.height() / height));
        target = clamp(requested);
        change = changed;
        if (target != requested) change.accept(target);
        long now = System.nanoTime();
        if (newList || dragging) position = target;
        else position += (target - position) * Math.min(1, (now - updated) * speed / 70_000_000.0);
        if (Math.abs(position - target) < .02) position = target;
        position = Math.max(0, Math.min(maximum, position));
        updated = now;
        track = maximum == 0 ? null : new Area(box.right() - 6, box.y(), 5, box.height());
        return track == null ? box : new Area(box.x(), box.y(), box.width() - 9, box.height());
    }

    int first() { return (int) position; }
    int displacement() { return (int) ((position - first()) * row); }
    boolean contains(double x, double y) { return area != null && area.contains(x, y); }
    int indexAt(double y) {
        return area == null || row == 0 ? Integer.MAX_VALUE : first() + ((int) (y - area.y()) + displacement()) / row;
    }

    void render(GuiGraphics graphics, int mouseX, int mouseY) {
        if (track == null || track.height() <= 0) return;
        var thumb = thumb();
        if (track.contains(mouseX, mouseY) || dragging) {
            rounded(graphics, new Area(thumb.x() - 1, thumb.y(), thumb.width() + 2, thumb.height()), 3, tint(VIOLET, 65));
        }
        rounded(graphics, track, 2, LINE);
        rounded(graphics, thumb, 2, dragging || thumb.contains(mouseX, mouseY) ? TEXT : VIOLET);
    }

    boolean click(double x, double y) {
        if (track == null || !track.contains(x, y)) return false;
        var thumb = thumb();
        dragging = true;
        dragOffset = thumb.contains(x, y) ? y - thumb.y() : thumb.height() / 2.0;
        drag(y);
        return true;
    }

    boolean drag(double y) {
        if (!dragging || track == null) return false;
        int movement = Math.max(1, track.height() - thumb().height());
        move((int) Math.round((y - track.y() - dragOffset) * maximum / movement));
        position = target;
        return true;
    }

    void release() { dragging = false; }

    boolean wheel(double x, double y, double delta) {
        if (!contains(x, y)) return false;
        if (delta != 0) move(target + (delta < 0 ? 1 : -1));
        return true;
    }

    private void move(int value) {
        target = clamp(value);
        change.accept(target);
    }

    private int clamp(int value) { return Math.max(0, Math.min(maximum, value)); }

    private Area thumb() {
        int height = Math.min(track.height(), Math.max(9, track.height() * track.height() / Math.max(1, count * row)));
        int y = track.y() + (int) Math.round((track.height() - height) * position / Math.max(1, maximum));
        return new Area(track.x(), y, track.width(), height);
    }
}
