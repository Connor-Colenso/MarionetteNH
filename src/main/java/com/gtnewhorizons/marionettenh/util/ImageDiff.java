package com.gtnewhorizons.marionettenh.util;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ArgSpec;

/** "Did the change move any pixels": two screenshots compared, without reading either PNG back by hand. */
public final class ImageDiff {

    private ImageDiff() {}

    /**
     * Compares two images pixel by pixel. A pixel differs when any channel is more than tolerance apart. When marked is
     * given and has the first image's size, differing pixels are painted magenta on a dimmed copy of the first.
     */
    public static Map<String, Object> compare(BufferedImage now, BufferedImage before, int tolerance,
        BufferedImage marked) {
        return compare(now, before, tolerance, marked, java.util.Collections.<int[]>emptyList(), null);
    }

    /** x0,y0,x1,y1 boxes separated by ;, ends included. Empty for null. */
    public static List<int[]> boxes(String text, String name) {
        List<int[]> out = new ArrayList<>();
        if (text == null) return out;
        for (String part : text.split(";")) {
            if (part.trim()
                .isEmpty()) continue;
            try {
                out.add(PixelCount.ints(part.trim(), 4, name, Integer.MIN_VALUE));
            } catch (IllegalArgumentException e) {
                throw new ArgSpec.ArgException(e.getMessage());
            }
        }
        if (out.isEmpty()) throw new ArgSpec.ArgException(name + " has no x0,y0,x1,y1 box in it");
        return out;
    }

    private static boolean inside(int[] box, int x, int y) {
        return x >= Math.min(box[0], box[2]) && x <= Math.max(box[0], box[2])
            && y >= Math.min(box[1], box[3])
            && y <= Math.max(box[1], box[3]);
    }

    /**
     * As above, leaving out the pixels in any of ignore and, when only is given, everything outside it. Left out
     * pixels count towards nothing and show dark blue in marked.
     */
    public static Map<String, Object> compare(BufferedImage now, BufferedImage before, int tolerance,
        BufferedImage marked, List<int[]> ignore, int[] only) {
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
        long skipped = 0;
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
                boolean leftOut = only != null && !inside(only, x, y);
                for (int[] box : ignore) {
                    if (leftOut) break;
                    leftOut = inside(box, x, y);
                }
                if (leftOut) {
                    skipped++;
                    if (marked != null) marked.setRGB(x, y, 0xFF101040);
                    continue;
                }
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
        long total = (long) width * height - skipped;
        out.put("same", different == 0);
        out.put("total", total);
        out.put("different", different);
        out.put("fraction", total == 0 ? 0.0 : (double) different / total);
        out.put("maxDelta", (long) max);
        out.put("meanDelta", total == 0 ? 0.0 : Math.round(sum * 1000.0 / total) / 1000.0);
        out.put("tolerance", (long) tolerance);
        if (skipped > 0) out.put("leftOut", skipped);
        if (different > 0) out.put("box", Arrays.asList((long) x0, (long) y0, (long) x1, (long) y1));
        return out;
    }
}
