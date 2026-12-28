package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.WaitHistory;

class WaitHistoryTest {

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    @Test
    void waitHistoryRemembersTheMedian(@TempDir File game) {
        assertNull(WaitHistory.usualMs(game, "world:true"));
        assertEquals("", WaitHistory.hint(game, "world:true"));
        for (long ms : new long[] { 1000, 90000, 3000 }) WaitHistory.record(game, "world:true", ms);
        assertEquals(3000L, WaitHistory.usualMs(game, "world:true"));
        assertTrue(
            WaitHistory.hint(game, "world:true")
                .contains("3.0s"));
        assertEquals("screen:GuiMainMenu", WaitHistory.key(args("screen", "GuiMainMenu", "timeout", 30.0)));
    }
}
