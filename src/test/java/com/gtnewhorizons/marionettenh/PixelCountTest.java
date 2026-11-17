package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.PixelCount;

class PixelCountTest {

    private static final int PURPLE = 0x8020C0;
    private static final int GREY = 0x606060;

    /** 10x10 grey with a 4x3 purple box at 2,5 to 5,7. */
    private static BufferedImage image() {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 10; y++) {
            for (int x = 0; x < 10; x++) {
                image.setRGB(x, y, x >= 2 && x <= 5 && y >= 5 && y <= 7 ? PURPLE : GREY);
            }
        }
        return image;
    }

    private static Map<String, Object> args(String count, String min, String max) {
        Map<String, Object> args = new HashMap<>();
        if (count != null) args.put("count", count);
        if (min != null) args.put("rgb-min", min);
        if (max != null) args.put("rgb-max", max);
        return args;
    }

    @Test
    void countsOnlyPixelsInsideTheColourRange() {
        Map<String, Object> out = PixelCount.count(image(), PixelCount.spec(args(null, "100,0,150", "160,80,255")));
        assertEquals(12L, out.get("matched"));
        assertEquals(100L, out.get("total"));
        assertEquals(0.12, (Double) out.get("fraction"), 1e-9);
    }

    @Test
    void theRegionIncludesBothEndsAndIsClippedToTheImage() {
        Map<String, Object> out = PixelCount
            .count(image(), PixelCount.spec(args("4,6,30,30", "100,0,150", "160,80,255")));
        assertEquals(Arrays.asList(4L, 6L, 9L, 9L), out.get("region"));
        // x 4..5, y 6..7 of the box
        assertEquals(4L, out.get("matched"));
        assertEquals(24L, out.get("total"));
    }

    @Test
    void theMeanIsOverTheWholeRegion() {
        Map<String, Object> out = PixelCount.count(image(), PixelCount.spec(args("0,0,1,1", null, null)));
        assertEquals(Arrays.asList(0x60L, 0x60L, 0x60L), out.get("mean"));
        assertEquals(4L, out.get("matched"));
    }

    @Test
    void noCountingArgumentsMeansNoCount() {
        assertNull(PixelCount.spec(new HashMap<>()));
    }

    @Test
    void badArgumentsSayWhatIsWrong() {
        assertThrows(IllegalArgumentException.class, () -> PixelCount.spec(args("1,2,3", null, null)));
        assertThrows(IllegalArgumentException.class, () -> PixelCount.spec(args(null, "0,0,300", null)));
        assertThrows(IllegalArgumentException.class, () -> PixelCount.spec(args(null, "200,0,0", "100,255,255")));
        assertThrows(
            IllegalArgumentException.class,
            () -> PixelCount.count(image(), PixelCount.spec(args("50,50,60,60", null, null))));
    }
}
