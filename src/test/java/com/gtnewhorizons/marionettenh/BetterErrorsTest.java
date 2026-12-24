package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.common.ServerCommands;

class BetterErrorsTest {

    @Test
    void anUnknownArgumentListsTheRealOnes() {
        String items = CommandTable.get("items")
            .unknownArgument("query");
        assertTrue(items.startsWith("unknown argument --query for items"), items);
        assertTrue(items.contains("--search"), items);
        String key = CommandTable.get("key")
            .unknownArgument("ticks");
        assertTrue(key.contains("did you mean --hold-ticks?"), key);
        assertEquals(
            "unknown argument --x for hello, which takes none",
            CommandTable.get("hello")
                .unknownArgument("x"));
    }

    @Test
    void vanillaTpWarnsOnlyWhenItAddsHalfABlock() {
        String warning = ServerCommands.tpWarning("/tp Developer 10 4 -3");
        assertTrue(warning.contains("y 4.5"), warning);
        assertTrue(warning.contains("tp --player Developer --x 10.5 --y 4 --z -2.5"), warning);
        assertTrue(
            ServerCommands.tpWarning("tp 1.5 70 2")
                .contains("tp --x 1.5"));
        assertNull(ServerCommands.tpWarning("tp Developer 10 4.0 -3"));
        assertNull(ServerCommands.tpWarning("tp Developer 10 ~2 -3"));
        assertNull(ServerCommands.tpWarning("tp Developer Bob"));
        assertNull(ServerCommands.tpWarning("say tp 1 2 3"));
    }
}
