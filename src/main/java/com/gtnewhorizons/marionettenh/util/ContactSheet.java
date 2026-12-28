package com.gtnewhorizons.marionettenh.util;

import java.awt.image.BufferedImage;

/**
 * Frames of a video side by side in one picture, each with its time on it, for whoever can look at a picture but not
 * play a video. Drawn by hand, since asking AWT for a Graphics starts AppKit on macOS and hangs a game that owns the
 * main thread.
 */
public final class ContactSheet {

    private static final int GAP = 4;
    private static final int SCALE = 3;
    /** 3 by 5 dots each, a row to an octal digit. */
    private static final String DIGITS = "0123456789.s";
    private static final int[] DOTS = { 075557, 026227, 071747, 071717, 055711, 074717, 074757, 071111, 075757, 075717,
        000002, 034216 };

    private final BufferedImage image;
    private final int columns;
    private final int tileWidth;
    private final int tileHeight;

    public ContactSheet(int tiles, int columns, int tileWidth, int tileHeight) {
        this.columns = Math.min(columns, tiles);
        this.tileWidth = tileWidth;
        this.tileHeight = tileHeight;
        int rows = (tiles + this.columns - 1) / this.columns;
        image = new BufferedImage(
            this.columns * (tileWidth + GAP) - GAP,
            rows * (tileHeight + GAP) - GAP,
            BufferedImage.TYPE_INT_RGB);
    }

    public BufferedImage image() {
        return image;
    }

    /** Puts a frame in, each pixel the mean of the ones it stands for. */
    public void put(int tile, BufferedImage frame, long ms) {
        int left = tile % columns * (tileWidth + GAP);
        int top = tile / columns * (tileHeight + GAP);
        int width = frame.getWidth();
        int height = frame.getHeight();
        int[] pixels = frame.getRGB(0, 0, width, height, null, 0, width);
        for (int y = 0; y < tileHeight; y++) {
            int y0 = y * height / tileHeight;
            int y1 = Math.max(y0 + 1, (y + 1) * height / tileHeight);
            for (int x = 0; x < tileWidth; x++) {
                int x0 = x * width / tileWidth;
                int x1 = Math.max(x0 + 1, (x + 1) * width / tileWidth);
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int sy = y0; sy < y1; sy++) {
                    for (int sx = x0; sx < x1; sx++) {
                        int rgb = pixels[sy * width + sx];
                        red += rgb >> 16 & 0xFF;
                        green += rgb >> 8 & 0xFF;
                        blue += rgb & 0xFF;
                    }
                }
                int count = (y1 - y0) * (x1 - x0);
                image.setRGB(left + x, top + y, red / count << 16 | green / count << 8 | blue / count);
            }
        }
        label(left, top, label(ms));
    }

    static String label(long ms) {
        return ms / 1000 + "." + ms % 1000 / 100 + "s";
    }

    private void label(int left, int top, String text) {
        for (int y = 0; y < 7 * SCALE; y++) {
            for (int x = 0; x < (text.length() * 4 + 1) * SCALE; x++) set(left + x, top + y, 0);
        }
        for (int i = 0; i < text.length(); i++) {
            int dots = DOTS[DIGITS.indexOf(text.charAt(i))];
            for (int y = 0; y < 5 * SCALE; y++) {
                for (int x = 0; x < 3 * SCALE; x++) {
                    int bit = 14 - (y / SCALE * 3 + x / SCALE);
                    if ((dots >> bit & 1) != 0) set(left + (1 + i * 4) * SCALE + x, top + SCALE + y, 0xFFFFFF);
                }
            }
        }
    }

    private void set(int x, int y, int rgb) {
        if (x < image.getWidth() && y < image.getHeight()) image.setRGB(x, y, rgb);
    }
}
