package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigDumpTest {

    @TempDir
    Path temp;

    @Test
    void configDumpFlattensForgeConfigs() throws Exception {
        File config = temp.resolve("config")
            .toFile();
        config.mkdirs();
        Files.write(
            new File(config, "mod.cfg").toPath(),
            Arrays.asList(
                "# Configuration file",
                "general {",
                "    # a comment",
                "    B:enabled=true",
                "    S:\"quoted name\"=hello",
                "    nested {",
                "        I:level=4",
                "    }",
                "    S:names <",
                "        one",
                "        two",
                "     >",
                "}"));
        Files.write(new File(config, "other.json").toPath(), Collections.singletonList("{}"));
        Map<String, Object> byKey = new LinkedHashMap<>();
        for (Map<String, Object> row : ConfigDump.dump(config, null)) {
            byKey.put((String) row.get("key"), row.get("value") != null ? row.get("value") : row.get("sha256"));
        }
        assertEquals("true", byKey.get("mod.cfg#general.enabled"));
        assertEquals("hello", byKey.get("mod.cfg#general.quoted name"));
        assertEquals("4", byKey.get("mod.cfg#general.nested.level"));
        assertEquals(Arrays.asList("one", "two"), byKey.get("mod.cfg#general.names"));
        assertTrue(byKey.containsKey("other.json"));
        assertTrue(byKey.containsKey("mod.cfg"));
    }
}
