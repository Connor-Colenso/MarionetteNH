package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.IdleClosed;

class IdleClosedTest {

    @TempDir
    File temp;

    @Test
    @SuppressWarnings("unchecked")
    void aCommandToAGameThatClosedItselfSaysSo() throws Exception {
        assertTrue(new File(temp, "marionette").mkdirs());
        IdleClosed.write(temp, 1_800_000);
        try (Targets targets = new Targets(temp.getPath(), 1000, false, null)) {
            Map<String, Object> reply = targets.call(null, CommandTable.get("state"), new LinkedHashMap<>());
            Map<String, Object> error = (Map<String, Object>) reply.get("error");
            assertEquals("not_running", error.get("code"));
            assertTrue(
                String.valueOf(error.get("message"))
                    .contains("closed itself"),
                String.valueOf(error.get("message")));
        }
    }
}
