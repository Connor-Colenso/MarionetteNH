package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.ImageDiff;

class ImageDiffTest {

    private static BufferedImage image(int width, int height, int rgb) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, rgb);
        }
        return image;
    }

    // ---- screenshot --diff ----

    @Test
    void identicalImagesAreTheSame() {
        BufferedImage a = image(8, 6, 0x102030);
        Map<String, Object> diff = ImageDiff.compare(a, image(8, 6, 0x102030), 0, null);
        assertEquals(Boolean.TRUE, diff.get("same"));
        assertEquals(0L, diff.get("different"));
        assertFalse(diff.containsKey("box"));
    }

    @Test
    void changedPixelsAreCountedBoxedAndMarked() {
        BufferedImage before = image(10, 10, 0x000000);
        BufferedImage now = image(10, 10, 0x000000);
        now.setRGB(2, 3, 0x0000FF);
        now.setRGB(5, 7, 0x050000);
        BufferedImage marked = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        Map<String, Object> diff = ImageDiff.compare(now, before, 0, marked);
        assertEquals(Boolean.FALSE, diff.get("same"));
        assertEquals(2L, diff.get("different"));
        assertEquals(255L, diff.get("maxDelta"));
        assertEquals(Arrays.asList(2L, 3L, 5L, 7L), diff.get("box"));
        assertEquals(0xFF00FF, marked.getRGB(2, 3) & 0xFFFFFF);
        // A tolerance lets the faint one through.
        assertEquals(
            1L,
            ImageDiff.compare(now, before, 8, null)
                .get("different"));
    }

    @Test
    void differentSizesAreNotCompared() {
        Map<String, Object> diff = ImageDiff.compare(image(4, 4, 0), image(5, 4, 0), 0, null);
        assertEquals(Boolean.FALSE, diff.get("sameSize"));
        assertEquals(Boolean.FALSE, diff.get("same"));
    }

    @Test
    void imageDiffLeavesOutIgnoredRegions() {
        BufferedImage a = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        BufferedImage b = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        b.setRGB(1, 1, 0xFFFFFF);
        b.setRGB(8, 8, 0xFFFFFF);
        assertEquals(
            2L,
            ImageDiff.compare(a, b, 0, null)
                .get("different"));
        Map<String, Object> ignored = ImageDiff.compare(a, b, 0, null, ImageDiff.boxes("0,0,2,2", "ignore"), null);
        assertEquals(1L, ignored.get("different"));
        assertEquals(9L, ignored.get("leftOut"));
        Map<String, Object> only = ImageDiff
            .compare(a, b, 0, null, Collections.<int[]>emptyList(), new int[] { 5, 5, 9, 9 });
        assertEquals(1L, only.get("different"));
        assertEquals(25L, only.get("total"));
    }
}
