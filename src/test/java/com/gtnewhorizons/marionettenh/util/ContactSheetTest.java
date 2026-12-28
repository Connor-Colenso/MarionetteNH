package com.gtnewhorizons.marionettenh.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

class ContactSheetTest {

    @Test
    void tilesGoLeftToRightThenDown() {
        ContactSheet sheet = new ContactSheet(3, 2, 100, 50);
        assertEquals(
            204,
            sheet.image()
                .getWidth());
        assertEquals(
            104,
            sheet.image()
                .getHeight());
        BufferedImage frame = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 100; y++) {
            for (int x = 0; x < 200; x++) frame.setRGB(x, y, x % 2 == 0 ? 0xFF0000 : 0x0000FF);
        }
        sheet.put(2, frame, 1234);
        assertEquals(
            0xFF7F007F,
            sheet.image()
                .getRGB(99, 103));
        // The 1 of the time has a dot in the middle of its top row
        assertEquals(
            0xFFFFFFFF,
            sheet.image()
                .getRGB(3 + 4, 54 + 4));
        assertEquals(
            0xFF000000,
            sheet.image()
                .getRGB(150, 25));
    }

    @Test
    void timesHaveOneDecimal() {
        assertEquals("0.0s", ContactSheet.label(49));
        assertEquals("12.3s", ContactSheet.label(12399));
    }
}
