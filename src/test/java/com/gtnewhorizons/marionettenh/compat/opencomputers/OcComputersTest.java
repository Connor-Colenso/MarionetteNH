package com.gtnewhorizons.marionettenh.compat.opencomputers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.network.CommandException;

class OcComputersTest {

    @Test
    void aScriptGoesInAsPlainAscii() {
        assertEquals("\"a\\0101 \\034\\092 \\194\\1671\"", OcComputers.literal("a\n1 \"\\ \u00a71"));
    }

    @Test
    void argumentsBecomeLuaValues() {
        assertEquals("{n=0}", OcComputers.arguments(null));
        assertEquals(
            "{n=4, 1, nil, {\"a\", true, }, {[\"b\"] = 2.5, }}",
            OcComputers.arguments("[1, null, [\"a\", true], {\"b\": 2.5}]"));
        assertThrows(CommandException.class, () -> OcComputers.arguments("{}"));
    }

    @Test
    void keysAreWhereLwjglHasThem() {
        assertEquals(30, OcComputers.keyCode('a'));
        assertEquals(30, OcComputers.keyCode('A'));
        assertEquals(50, OcComputers.keyCode('m'));
        assertEquals(53, OcComputers.keyCode('/'));
        assertEquals(28, OcComputers.keyCode('\r'));
        assertEquals(40, OcComputers.keyCode('"'));
        assertEquals(0, OcComputers.keyCode('\u00e9'));
    }
}
