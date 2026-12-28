package com.gtnewhorizons.marionettenh.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CoordsTest {

    /** The maths GuiScreen.handleMouseInput does, so the test checks against the game's own rounding. */
    private static int guiXFromRaw(int raw, int guiWidth, int displayWidth) {
        return raw * guiWidth / displayWidth;
    }

    private static int guiYFromRaw(int raw, int guiHeight, int displayHeight) {
        return guiHeight - raw * guiHeight / displayHeight - 1;
    }

    @Test
    void rawCoordinatesLandBackOnTheSameGuiPoint() {
        int[][] displays = { { 854, 480 }, { 1920, 1080 }, { 1001, 677 }, { 2560, 1440 }, { 3840, 2160 } };
        for (int[] display : displays) {
            for (int scale = 1; scale <= 4; scale++) {
                int guiWidth = (int) Math.ceil(display[0] / (double) scale);
                int guiHeight = (int) Math.ceil(display[1] / (double) scale);
                for (int x = 0; x < guiWidth; x++) {
                    int raw = Coords.rawX(x, guiWidth, display[0]);
                    assertEquals(x, guiXFromRaw(raw, guiWidth, display[0]));
                    assertTrue(raw >= 0 && raw < display[0]);
                }
                for (int y = 0; y < guiHeight; y++) {
                    int raw = Coords.rawY(y, guiHeight, display[1]);
                    assertEquals(y, guiYFromRaw(raw, guiHeight, display[1]));
                    assertTrue(raw >= 0 && raw < display[1]);
                }
            }
        }
    }

    @Test
    void farOffTheScreenIsItsEdge() {
        assertEquals(0, guiXFromRaw(Coords.rawX(-5, 427, 1708), 427, 1708));
        assertEquals(426, guiXFromRaw(Coords.rawX(600_000_000, 427, 1708), 427, 1708));
        assertEquals(426, guiXFromRaw(Coords.rawX(Integer.MAX_VALUE, 427, 1708), 427, 1708));
        assertEquals(0, guiXFromRaw(Coords.rawX(Integer.MIN_VALUE, 427, 1708), 427, 1708));
    }
}
