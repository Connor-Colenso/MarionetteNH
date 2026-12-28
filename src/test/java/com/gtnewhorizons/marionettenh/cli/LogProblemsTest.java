package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.LogProblems;
import com.gtnewhorizons.marionettenh.command.LogReader;

class LogProblemsTest {

    // ---- logs --problems ----

    private static final List<String> LOG = Arrays.asList(
        "[19:04:51] [main/INFO] [FML/]: Forge Mod Loader loading",
        "[19:04:54] [main/ERROR] [FML/]: Could not load chunk 12",
        "java.lang.IllegalStateException: boom",
        "\tat com.example.Thing.run(Thing.java:12) ~[Thing.class:?]",
        "\tat com.example.Other.go(Other.java:3) ~[Other.class:?]",
        "[19:04:55] [Client thread/WARN] [mymod/]: something odd",
        "[19:04:56] [main/ERROR] [FML/]: Could not load chunk 13",
        "java.lang.IllegalStateException: boom",
        "[19:04:57] [Client thread/INFO] [STDERR/]: [com.example.A:b:82]: SLF4J: Failed to load class",
        "[19:04:58] [Client thread/INFO] [STDERR/]: [com.example.A:b:9]: java.lang.NullPointerException: oops",
        "[19:04:58] [Client thread/INFO] [STDERR/]: [com.example.A:b:9]: \tat com.example.A.b(A.java:9)",
        "[19:04:59] [Client thread/INFO]: all fine");

    @SuppressWarnings("unchecked")
    @Test
    void errorsAreGroupedWithTheirStacks() {
        Map<String, Object> found = LogProblems.find(LOG, 100, false, null, 50);
        List<Map<String, Object>> problems = (List<Map<String, Object>>) found.get("problems");
        assertEquals(2L, found.get("distinct"));
        assertEquals(3L, found.get("occurrences"));
        Map<String, Object> chunk = problems.get(0);
        assertEquals("ERROR", chunk.get("level"));
        assertEquals(2L, chunk.get("count"));
        assertEquals(101L, chunk.get("line"));
        assertEquals(106L, chunk.get("lastLine"));
        assertEquals(3, ((List<?>) chunk.get("stack")).size());
        Map<String, Object> stderr = problems.get(1);
        assertEquals("STDERR", stderr.get("level"));
        assertEquals("java.lang.NullPointerException: oops", stderr.get("message"));
        assertEquals(Arrays.asList("at com.example.A.b(A.java:9)"), stderr.get("stack"));
    }

    @Test
    void warningsOnlyCountWhenAsked() {
        assertEquals(
            3L,
            LogProblems.find(LOG, 1, true, null, 50)
                .get("distinct"));
    }

    @Test
    void theCursorOnlyShowsWhatCameAfter(@TempDir File game) throws Exception {
        File log = new File(game, "logs/latest.log");
        log.getParentFile()
            .mkdirs();
        String first = "[19:04:51] [main/INFO]: hello\n[19:04:54] [main/ERROR]: first failure\n";
        Files.write(log.toPath(), first.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("problems", "true");
        raw.put("source", "latest");
        Map<String, Object> before = LogReader.read(
            game,
            CommandTable.get("logs")
                .validate(raw));
        assertEquals(1L, before.get("distinct"));
        Object cursor = before.get("cursor");
        assertEquals((long) first.length(), cursor);

        // Half a line still being written is left for the next call.
        Files.write(
            log.toPath(),
            (first + "[19:05:00] [main/ERROR]: second failure\n[19:05:01] [main/ERR").getBytes(StandardCharsets.UTF_8));
        raw.put("cursor", cursor);
        Map<String, Object> after = LogReader.read(
            game,
            CommandTable.get("logs")
                .validate(raw));
        assertEquals(1L, after.get("distinct"));
        assertEquals(3L, after.get("fromLine"));
        assertTrue(
            after.get("problems")
                .toString()
                .contains("second failure"));
        assertNotNull(after.get("cursor"));
        assertEquals(
            (long) (first.length() + "[19:05:00] [main/ERROR]: second failure\n".length()),
            after.get("cursor"));
    }

    @Test
    void aBaselineLeavesOutWhatALoadAlwaysLogs() {
        List<String> lines = Arrays.asList(
            "[10:00:00] [Client thread/ERROR] [Mod]: Old problem 12",
            "[10:00:01] [Client thread/ERROR] [Mod]: New problem");
        List<String> keys = new java.util.ArrayList<>();
        Map<String, Object> all = LogProblems.find(lines, 1, false, null, 50, Collections.<String>emptySet(), keys);
        assertEquals(2L, all.get("distinct"));
        Map<String, Object> fresh = LogProblems
            .find(lines, 1, false, null, 50, new HashSet<>(keys.subList(0, 1)), null);
        assertEquals(1L, fresh.get("distinct"));
        assertEquals(1L, fresh.get("inBaseline"));
    }
}
