package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.cli.launch.Launcher;
import com.gtnewhorizons.marionettenh.command.Expect;

class ExpectationsTest {

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    @Test
    void checksCompareTextNumbersAndJson() {
        assertNull(Expect.check(20L, args("equals", "20")));
        assertNull(Expect.check(20.0, args("equals", "20")));
        assertNull(Expect.check("creative", args("equals", "creative")));
        assertNull(Expect.check(Arrays.asList(1L, 2L), args("equals", "[1, 2]")));
        assertNull(Expect.check(5L, args("min", 1.0, "max", 5.0)));
        assertTrue(
            Expect.check(6L, args("max", 5.0))
                .contains("above"));
        assertTrue(
            Expect.check("survival", args("equals", "creative"))
                .contains("not creative"));
        assertNull(Expect.check(Arrays.asList("a", "b"), args("contains", "b")));
        assertTrue(
            Expect.check(Expect.MISSING, args("exists", Boolean.TRUE))
                .contains("isn't there"));
        assertNull(Expect.check("Tier 1 - LV", args("matches", "^Tier \\d")));
    }

    @Test
    void expectReadsTheReplyBeforeIt() {
        Map<String, Object> last = Launcher.success(args("player", args("gameMode", "creative")));
        assertEquals(
            Boolean.TRUE,
            Expectations.check(last, args("path", "player.gameMode", "equals", "creative"))
                .get("ok"));
        Map<String, Object> failed = Expectations
            .check(last, args("path", "player.gameMode", "equals", "survival", "label", "mode"));
        assertEquals(Boolean.FALSE, failed.get("ok"));
        assertTrue(
            String.valueOf(((Map<?, ?>) failed.get("error")).get("message"))
                .startsWith("mode: player.gameMode"));
        assertEquals(
            Boolean.TRUE,
            Expectations.check(last, args("path", "ok", "equals", "true"))
                .get("ok"));
        assertEquals(
            Boolean.FALSE,
            Expectations.check(last, args("ok", Boolean.FALSE))
                .get("ok"));
        assertEquals(
            "no_reply",
            ((Map<?, ?>) Expectations.check(null, args())
                .get("error")).get("code"));
        // Nothing to check but a path that isn't there still fails.
        assertEquals(
            Boolean.FALSE,
            Expectations.check(last, args("path", "player.health"))
                .get("ok"));
    }
}
