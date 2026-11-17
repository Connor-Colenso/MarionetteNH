package com.gtnewhorizons.marionettenh.command;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** "Did the change move any pixels": two screenshots compared, without reading either PNG back by hand. */
public final class ImageDiff {

    private ImageDiff() {}

    /**
     * Compares two images pixel by pixel. A pixel differs when any channel is more than tolerance apart. When marked is
     * given and has the first image's size, differing pixels are painted magenta on a dimmed copy of the first.
     */
    public static Map<String, Object> compare(BufferedImage now, BufferedImage before, int tolerance,
        BufferedImage marked) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean sameSize = now.getWidth() == before.getWidth() && now.getHeight() == before.getHeight();
        out.put("sameSize", sameSize);
        if (!sameSize) {
            out.put("size", Arrays.asList((long) now.getWidth(), (long) now.getHeight()));
            out.put("otherSize", Arrays.asList((long) before.getWidth(), (long) before.getHeight()));
            out.put("same", Boolean.FALSE);
            return out;
        }
        int width = now.getWidth();
        int height = now.getHeight();
        int[] a = new int[width];
        int[] b = new int[width];
        long different = 0;
        long sum = 0;
        int max = 0;
        int x0 = Integer.MAX_VALUE;
        int y0 = Integer.MAX_VALUE;
        int x1 = -1;
        int y1 = -1;
        for (int y = 0; y < height; y++) {
            now.getRGB(0, y, width, 1, a, 0, width);
            before.getRGB(0, y, width, 1, b, 0, width);
            for (int x = 0; x < width; x++) {
                int delta = Math.max(
                    Math.abs(((a[x] >> 16) & 0xFF) - ((b[x] >> 16) & 0xFF)),
                    Math.max(
                        Math.abs(((a[x] >> 8) & 0xFF) - ((b[x] >> 8) & 0xFF)),
                        Math.abs((a[x] & 0xFF) - (b[x] & 0xFF))));
                sum += delta;
                if (delta > max) max = delta;
                boolean differs = delta > tolerance;
                if (differs) {
                    different++;
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                }
                if (marked != null) {
                    int grey = (((a[x] >> 16) & 0xFF) + ((a[x] >> 8) & 0xFF) + (a[x] & 0xFF)) / 6;
                    marked.setRGB(x, y, differs ? 0xFFFF00FF : 0xFF000000 | grey << 16 | grey << 8 | grey);
                }
            }
        }
        long total = (long) width * height;
        out.put("same", different == 0);
        out.put("total", total);
        out.put("different", different);
        out.put("fraction", total == 0 ? 0.0 : (double) different / total);
        out.put("maxDelta", (long) max);
        out.put("meanDelta", total == 0 ? 0.0 : Math.round(sum * 1000.0 / total) / 1000.0);
        out.put("tolerance", (long) tolerance);
        if (different > 0) out.put("box", Arrays.asList((long) x0, (long) y0, (long) x1, (long) y1));
        return out;
    }
}
