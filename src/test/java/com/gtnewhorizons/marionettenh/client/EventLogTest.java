package com.gtnewhorizons.marionettenh.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EventLogTest {

    @TempDir
    Path temp;

    private File log(String name) {
        File dir = temp.resolve("logs")
            .toFile();
        dir.mkdirs();
        return new File(dir, name);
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
            assertTrue(seen.add(com.gtnewhorizons.marionettenh.common.command.CommonCommands.uniqueStamp()));
        }
    }
}
