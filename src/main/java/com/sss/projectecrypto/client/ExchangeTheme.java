package com.sss.projectecrypto.client;

import net.minecraft.client.gui.GuiGraphics;

final class ExchangeTheme {
    record Area(int x, int y, int width, int height) {
        int right() { return x + width; }
        int bottom() { return y + height; }
        boolean contains(double px, double py) { return px >= x && py >= y && px < right() && py < bottom(); }
        Area inset(int pad) { return new Area(x + pad, y + pad, width - pad * 2, height - pad * 2); }
    }

    static final int WINDOW = 0xff101124;
    static final int PANEL = 0xff14172b;
    static final int CHART = 0xff0d1122;
    static final int LINE = 0xff393355;
    static final int VIOLET = 0xffa46aff;
    static final int TEXT = 0xffe7f2ff;
    static final int MUTED = 0xff9fb6ce;
    static final int BLUE = 0xff49a9ff;
    static final int GREEN = 0xff45d9a3;
    static final int RED = 0xffff617d;
    static final int ORANGE = 0xffffad64;

    private static final double[][] CUTS = new double[9][];

    static {
        for (int radius = 1; radius < CUTS.length; radius++) {
            double[] cuts = new double[radius];
            for (int row = 0; row < radius; row++) {
                double dy = radius - row - .5;
                cuts[row] = radius - Math.sqrt(radius * radius - dy * dy);
            }
            CUTS[radius] = cuts;
        }
    }

    private ExchangeTheme() {}

    static void pixelButton(GuiGraphics graphics, Area box, boolean selected, boolean balance, double hover) {
        int frame = mix(0xff50436a, VIOLET, Math.max(hover * .72, selected ? .7 : 0));
        int face = mix(balance ? 0xff37304f : 0xff26223a, VIOLET, selected ? .27 + hover * .1 : hover * .15);
        pixelFrame(graphics, box, frame, face);
        if (box.width() > 8 && box.height() > 7) {
            graphics.fill(box.x() + 4, box.y() + 2, box.right() - 4, box.y() + 3, mix(face, TEXT, .2));
            graphics.fill(box.x() + 4, box.bottom() - 4, box.right() - 4, box.bottom() - 2, mix(face, WINDOW, .45));
        }
    }

    static void pixelFrame(GuiGraphics graphics, Area box, int frame, int face) {
        pixelShape(graphics, box, frame);
        pixelShape(graphics, box.inset(1), face);
    }

    private static void pixelShape(GuiGraphics graphics, Area box, int color) {
        if (box.width() <= 0 || box.height() <= 0) return;
        if (box.width() < 7 || box.height() < 5) {
            graphics.fill(box.x(), box.y(), box.right(), box.bottom(), color);
            return;
        }
        graphics.fill(box.x(), box.y() + 2, box.right(), box.bottom() - 2, color);
        graphics.fill(box.x() + 1, box.y() + 1, box.right() - 1, box.y() + 2, color);
        graphics.fill(box.x() + 1, box.bottom() - 2, box.right() - 1, box.bottom() - 1, color);
        graphics.fill(box.x() + 3, box.y(), box.right() - 3, box.y() + 1, color);
        graphics.fill(box.x() + 3, box.bottom() - 1, box.right() - 3, box.bottom(), color);
    }

    static void surface(GuiGraphics graphics, Area area, int color) {
        rounded(graphics, new Area(area.x() - 2, area.y() + 2, area.width() + 4, area.height() + 1), 8, 0x44000000);
        rounded(graphics, area, 7, LINE);
        rounded(graphics, area.inset(1), 6, color);
    }

    static void rounded(GuiGraphics graphics, Area box, int radius, int color) {
        if (box.width() <= 0 || box.height() <= 0) return;
        int r = Math.min(radius, Math.min(box.width(), box.height()) / 2);
        if (r == 0) {
            graphics.fill(box.x(), box.y(), box.right(), box.bottom(), color);
            return;
        }
        graphics.fill(box.x(), box.y() + r, box.right(), box.bottom() - r, color);
        for (int row = 0; row < r; row++) {
            double edge = CUTS[r][row];
            int cut = (int) Math.ceil(edge);
            int opacity = (int) ((color >>> 24) * (cut - edge));
            scan(graphics, box, cut, box.y() + row, color, opacity);
            scan(graphics, box, cut, box.bottom() - row - 1, color, opacity);
        }
    }

    private static void scan(GuiGraphics graphics, Area box, int cut, int y, int color, int opacity) {
        graphics.fill(box.x() + cut, y, box.right() - cut, y + 1, color);
        if (opacity > 0 && cut > 0) {
            int edge = tint(color, opacity);
            graphics.fill(box.x() + cut - 1, y, box.x() + cut, y + 1, edge);
            graphics.fill(box.right() - cut, y, box.right() - cut + 1, y + 1, edge);
        }
    }

    static int tint(int color, int alpha) {
        return color & 0xFFFFFF | alpha << 24;
    }

    static int mix(int from, int to, double weight) {
        int red = (int) ((from >> 16 & 255) * (1 - weight) + (to >> 16 & 255) * weight);
        int green = (int) ((from >> 8 & 255) * (1 - weight) + (to >> 8 & 255) * weight);
        int blue = (int) ((from & 255) * (1 - weight) + (to & 255) * weight);
        return 0xff000000 | red << 16 | green << 8 | blue;
    }
}
