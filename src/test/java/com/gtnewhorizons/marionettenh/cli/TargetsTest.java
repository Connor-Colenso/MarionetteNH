package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.CommandTable;

class TargetsTest {

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    @Test
    void localPathsAreMadeAbsoluteBeforeTheGameSeesThem() {
        Map<String, Object> sent = Targets
            .withLocalPaths(CommandTable.get("quest-save"), args("to", "some/folder", "timeout", 120.0));
        assertTrue(new File((String) sent.get("to")).isAbsolute());
        Map<String, Object> untouched = Targets
            .withLocalPaths(CommandTable.get("sqlite"), args("file", "World/logs.db"));
        assertEquals("World/logs.db", untouched.get("file"), "sqlite's file is relative to the game folder");
    }

    @Test
    void targetsPickTheRightFolder() {
        Targets targets = new Targets("explicit", 100);
        assertEquals("explicit", targets.dirFor(null));
        assertEquals("some/game", targets.dirFor("@some/game"));
        assertTrue(Targets.isTarget("@server"));
        assertTrue(!Targets.isTarget("@") && !Targets.isTarget("server") && !Targets.isTarget(null));
    }
}
