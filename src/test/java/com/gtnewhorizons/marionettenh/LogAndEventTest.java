package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.client.EventLog;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ConfigDump;
import com.gtnewhorizons.marionettenh.command.LogReader;

class LogAndEventTest {

    @TempDir
    Path temp;

    private Map<String, Object> args(String source, long lines, String grep) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("source", source);
        raw.put("lines", lines);
        if (grep != null) raw.put("grep", grep);
        return CommandTable.get("logs")
            .validate(raw);
    }

    private File log(String name) {
        File dir = temp.resolve("logs")
            .toFile();
        dir.mkdirs();
        return new File(dir, name);
    }

    @Test
    void tailsAndGreps() throws Exception {
        Files.write(log("latest.log").toPath(), Arrays.asList("one", "two ERROR", "three", "four ERROR"));
        Map<String, Object> tail = LogReader.read(temp.toFile(), args("latest", 2, null));
        assertEquals(Arrays.asList("three", "four ERROR"), tail.get("lines"));
        assertEquals(4L, tail.get("total"));
        Map<String, Object> grep = LogReader.read(temp.toFile(), args("latest", 100, "ERROR"));
        assertEquals(Arrays.asList("two ERROR", "four ERROR"), grep.get("lines"));
    }

    @Test
    void cp1252LogIsDecodedProperly() throws Exception {
        byte[] bytes = "§cHot café\n".getBytes(Charset.forName("windows-1252"));
        Files.write(log("latest.log").toPath(), bytes);
        Map<String, Object> out = LogReader.read(temp.toFile(), args("latest", 10, null));
        assertEquals(Collections.singletonList("§cHot café"), out.get("lines"));
        assertEquals("windows-1252", out.get("charset"));
    }

    @Test
    void utf8LogIsDecodedProperly() throws Exception {
        Files.write(log("latest.log").toPath(), "温度 §c\n".getBytes(StandardCharsets.UTF_8));
        Map<String, Object> out = LogReader.read(temp.toFile(), args("latest", 10, null));
        assertEquals(Collections.singletonList("温度 §c"), out.get("lines"));
        assertEquals("UTF-8", out.get("charset"));
    }

    @Test
    void aCursorFromBeforeARelaunchReadsThisRunFromTheStart() {
        EventLog log = new EventLog();
        log.add("chat", Collections.singletonMap("text", "a"));
        log.add("chat", Collections.singletonMap("text", "b"));
        // 5000 came from the last run of the game, whose log went further than this one has yet
        Map<String, Object> out = log.read(5000, 10, null);
        assertEquals(2, ((java.util.List<?>) out.get("events")).size(), String.valueOf(out));
        assertEquals(2L, out.get("next"));
        assertTrue(out.containsKey("cursorReset"));
        assertEquals(0L, log.fromCursor(5000));
        assertEquals(1L, log.fromCursor(1));
        assertFalse(
            log.read(1, 10, null)
                .containsKey("cursorReset"));
    }

    @Test
    void typesListsWhatWasRecordedOnce() {
        EventLog log = new EventLog();
        log.add("chat", Collections.emptyMap());
        log.add("gui_open", Collections.emptyMap());
        log.add("chat", Collections.emptyMap());
        assertEquals(Arrays.asList("chat", "gui_open"), new java.util.ArrayList<>(log.types()));
    }

    @Test
    void newestCrashReportWinsAndIsReadFromTheTop() throws Exception {
        File dir = temp.resolve("crash-reports")
            .toFile();
        dir.mkdirs();
        File older = new File(dir, "crash-1-client.txt");
        File newer = new File(dir, "crash-2-client.txt");
        Files.write(older.toPath(), Collections.singletonList("old"));
        Files.write(newer.toPath(), Arrays.asList("---- Minecraft Crash Report ----", "line2", "line3"));
        older.setLastModified(1000);
        newer.setLastModified(2000000);
        Map<String, Object> out = LogReader.read(temp.toFile(), args("crash", 2, null));
        assertEquals(Arrays.asList("---- Minecraft Crash Report ----", "line2"), out.get("lines"));
        assertTrue(((String) out.get("path")).endsWith("crash-2-client.txt"));
    }

    @Test
    void noCrashReportsIsNotAnError() throws Exception {
        Map<String, Object> out = LogReader.read(temp.toFile(), args("crash", 10, null));
        assertEquals(Collections.emptyList(), out.get("lines"));
    }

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

    @Test
    void eventCursorResumes() {
        EventLog log = new EventLog();
        for (int i = 0; i < 5; i++) log.add("a", new LinkedHashMap<>());
        Map<String, Object> first = log.read(0, 2, null);
        assertEquals(2, ((List<?>) first.get("events")).size());
        assertEquals(2L, first.get("next"));
        Map<String, Object> second = log.read((Long) first.get("next"), 100, null);
        assertEquals(3, ((List<?>) second.get("events")).size());
        assertEquals(5L, second.get("next"));
        assertEquals(Boolean.FALSE, second.get("dropped"));
    }

    @Test
    void eventTypeFilterStillAdvancesTheCursor() {
        EventLog log = new EventLog();
        log.add("a", new LinkedHashMap<>());
        log.add("b", new LinkedHashMap<>());
        Map<String, Object> out = log.read(0, 100, "b");
        assertEquals(1, ((List<?>) out.get("events")).size());
        assertEquals(2L, out.get("next"));
    }

    @Test
    void overrunCursorSaysEventsWereDropped() {
        EventLog log = new EventLog();
        for (int i = 0; i < 5000; i++) log.add("a", new LinkedHashMap<>());
        assertEquals(
            Boolean.TRUE,
            log.read(0, 10, null)
                .get("dropped"));
        assertFalse(
            (Boolean) log.read(log.head(), 10, null)
                .get("dropped"));
    }

    @Test
    void uniqueStampsNeverRepeat() {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (int i = 0; i < 1000; i++) {
            assertTrue(seen.add(com.gtnewhorizons.marionettenh.common.CommonCommands.uniqueStamp()));
        }
    }
}
