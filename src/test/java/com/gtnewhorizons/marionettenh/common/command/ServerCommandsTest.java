package com.gtnewhorizons.marionettenh.common.command;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ServerCommandsTest {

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
