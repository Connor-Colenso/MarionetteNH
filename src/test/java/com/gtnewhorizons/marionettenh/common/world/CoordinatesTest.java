package com.gtnewhorizons.marionettenh.common.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.network.CommandException;

class CoordinatesTest {

    private static int block(long value) {
        return Coordinates.block(Collections.singletonMap("x", value), "x");
    }

    @Test
    void anythingPastTheEdgeIsRefusedNotWrapped() {
        assertEquals(-30_000_000, block(-30_000_000));
        for (long value : new long[] { 30_000_001, Integer.MIN_VALUE, 1L << 32, Long.MIN_VALUE, Long.MAX_VALUE }) {
            assertEquals("bad_args", assertThrows(CommandException.class, () -> block(value)).code);
        }
    }

    @Test
    void theBiggestBoxDoesNotOverflow() {
        int edge = 30_000_000;
        assertEquals(60_000_001L * 256 * 60_000_001L, Coordinates.volume(-edge, 0, -edge, edge, 255, edge));
        assertEquals(1, Coordinates.volume(5, 5, 5, 5, 5, 5));
    }

    @Test
    void aHugeYawIsStillAnAngle() {
        assertEquals(-90f, Coordinates.yaw(-90));
        assertEquals(10f, Coordinates.yaw(730));
        assertTrue(Math.abs(Coordinates.yaw(Long.MIN_VALUE)) < 360);
    }
}
