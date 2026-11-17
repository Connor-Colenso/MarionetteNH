package com.gtnewhorizons.marionettenh.command;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** "Is the purple portal there": how many pixels in a box fall inside a colour range. */
public final class PixelCount {

    private PixelCount() {}

    /** Null when none of the counting arguments were given. */
    public static Spec spec(Map<String, Object> args) {
        String count = (String) args.get("count");
        String min = (String) args.get("rgb-min");
        String max = (String) args.get("rgb-max");
        if (count == null && min == null && max == null) return null;
        Spec spec = new Spec();
        spec.region = count == null ? null : ints(count, 4, "count", Integer.MIN_VALUE);
        spec.min = min == null ? new int[] { 0, 0, 0 } : ints(min, 3, "rgb-min", 255);
        spec.max = max == null ? new int[] { 255, 255, 255 } : ints(max, 3, "rgb-max", 255);
        for (int i = 0; i < 3; i++) {
            if (spec.min[i] > spec.max[i]) throw new IllegalArgumentException("rgb-min is above rgb-max");
        }
        return spec;
    }

    public static final class Spec {

        int[] region;
        int[] min;
        int[] max;
    }

    static int[] ints(String text, int n, String name, int cap) {
        String[] parts = text.split(",");
        if (parts.length != n) {
            throw new IllegalArgumentException(name + " needs " + n + " comma separated numbers, got " + text);
        }
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(name + " has a non number: " + parts[i]);
            }
            if (cap != Integer.MIN_VALUE && (out[i] < 0 || out[i] > cap)) {
                throw new IllegalArgumentException(name + " values go from 0 to " + cap);
            }
        }
        return out;
    }

    public static Map<String, Object> count(BufferedImage image, Spec spec) {
        int x0 = 0;
        int y0 = 0;
        int x1 = image.getWidth() - 1;
        int y1 = image.getHeight() - 1;
        if (spec.region != null) {
            x0 = Math.max(0, Math.min(spec.region[0], spec.region[2]));
            y0 = Math.max(0, Math.min(spec.region[1], spec.region[3]));
            x1 = Math.min(image.getWidth() - 1, Math.max(spec.region[0], spec.region[2]));
            y1 = Math.min(image.getHeight() - 1, Math.max(spec.region[1], spec.region[3]));
            if (x0 > x1 || y0 > y1) {
                throw new IllegalArgumentException(
                    "count region " + Arrays.toString(
                        spec.region) + " is outside the " + image.getWidth() + "x" + image.getHeight() + " image");
            }
        }
        long matched = 0;
        long sumR = 0;
        long sumG = 0;
        long sumB = 0;
        int width = x1 - x0 + 1;
        int[] row = new int[width];
        for (int y = y0; y <= y1; y++) {
            image.getRGB(x0, y, width, 1, row, 0, width);
            for (int rgb : row) {
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                sumR += r;
                sumG += g;
                sumB += b;
                if (r >= spec.min[0] && r <= spec.max[0]
                    && g >= spec.min[1]
                    && g <= spec.max[1]
                    && b >= spec.min[2]
                    && b <= spec.max[2]) matched++;
            }
        }
        long total = (long) width * (y1 - y0 + 1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("region", Arrays.asList((long) x0, (long) y0, (long) x1, (long) y1));
        out.put("rgbMin", Arrays.asList((long) spec.min[0], (long) spec.min[1], (long) spec.min[2]));
        out.put("rgbMax", Arrays.asList((long) spec.max[0], (long) spec.max[1], (long) spec.max[2]));
        out.put("total", total);
        out.put("matched", matched);
        out.put("fraction", total == 0 ? 0.0 : (double) matched / total);
        out.put("mean", Arrays.asList(sumR / total, sumG / total, sumB / total));
        return out;
    }
}
