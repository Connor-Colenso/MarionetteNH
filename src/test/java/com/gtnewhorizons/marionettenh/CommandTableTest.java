package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.client.GameCommands;
import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Docs;

class CommandTableTest {

    private static File projectFile(String relative) {
        for (File dir = new File("").getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            File candidate = new File(dir, relative);
            if (candidate.isFile()) return candidate;
        }
        throw new AssertionError("could not find " + relative + " above " + new File("").getAbsolutePath());
    }

    @Test
    void generatedDocsAreUpToDate() throws Exception {
        String onDisk = new String(Files.readAllBytes(projectFile("docs/commands.md").toPath()), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
        assertEquals(Docs.markdown(), onDisk, "docs/commands.md is stale, run gradlew generateDocs");
    }

    @Test
    void everyGameCommandHasAHandlerAndNoHandlerIsOrphaned() {
        Set<String> expected = new HashSet<>();
        for (CommandSpec spec : CommandTable.ALL) {
            if (!spec.socketThread && !spec.cliOnly) expected.add(spec.name);
        }
        assertEquals(
            expected,
            new GameCommands(null).handlers()
                .keySet());
    }

    @Test
    void everyCommandIsDocumented() {
        for (CommandSpec spec : CommandTable.ALL) {
            assertFalse(spec.summary.isEmpty(), spec.name);
            assertFalse(spec.returns.isEmpty(), spec.name + " does not say what it returns");
        }
    }

    @Test
    void argsAreCoercedAndDefaulted() {
        CommandSpec spec = CommandTable.get("click-slot");
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("slot", "9");
        Map<String, Object> args = spec.validate(raw);
        assertEquals(9L, args.get("slot"));
        assertEquals("left", args.get("button"));
        assertEquals(Boolean.FALSE, args.get("shift"));
    }

    @Test
    void badArgsAreRejected() {
        CommandSpec spec = CommandTable.get("click-slot");
        assertThrows(ArgException.class, () -> spec.validate(new LinkedHashMap<>()));
        Map<String, Object> notNumber = new LinkedHashMap<>();
        notNumber.put("slot", "nine");
        assertThrows(ArgException.class, () -> spec.validate(notNumber));
        Map<String, Object> unknown = new LinkedHashMap<>();
        unknown.put("slot", 1L);
        unknown.put("nope", 1L);
        assertThrows(ArgException.class, () -> spec.validate(unknown));
        Map<String, Object> badChoice = new LinkedHashMap<>();
        badChoice.put("slot", 1L);
        badChoice.put("button", "side");
        assertThrows(ArgException.class, () -> spec.validate(badChoice));
    }

    @Test
    void oneOfIsEnforced() {
        CommandSpec spec = CommandTable.get("wait-for");
        assertThrows(ArgException.class, () -> spec.validate(new LinkedHashMap<>()));
        Map<String, Object> both = new LinkedHashMap<>();
        both.put("screen", "none");
        both.put("ticks", 1L);
        assertThrows(ArgException.class, () -> spec.validate(both));
    }

    @Test
    void schemaComesFromTheTable() {
        Map<String, Object> schema = CommandTable.get("click-slot")
            .inputSchema();
        assertNotNull(((Map<?, ?>) schema.get("properties")).get("slot"));
        assertTrue(
            schema.get("required")
                .toString()
                .contains("slot"));
    }
}
