package com.gtnewhorizons.marionettenh.common.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class WatchTest {

    @Test
    void watchLinesStayOnOneLine() {
        assertEquals("120 heat 540", Watch.line(120, "heat", "540"));
        assertFalse(
            Watch.line(5, "w1", "a\nb\rc")
                .contains("\n"));
    }
}
