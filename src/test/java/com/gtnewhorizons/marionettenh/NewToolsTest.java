package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.LogTail;
import com.gtnewhorizons.marionettenh.common.ServerRuntime;

class NewToolsTest {

    @Test
    void theDedicatedFlagsMatchWhatADedicatedServerAnswers() {
        Set<String> expected = new HashSet<>();
        for (CommandSpec spec : CommandTable.ALL) {
            if (spec.onDedicated && !spec.socketThread) expected.add(spec.name);
        }
        assertEquals(
            expected,
            new ServerRuntime(new File(".")).handlers()
                .keySet());
    }

    @Test
    void cliOnlyCommandsAreNeverGameHandlers() {
        assertTrue(CommandTable.get("launch").cliOnly);
        assertTrue(CommandTable.get("stop").cliOnly);
        assertFalse(CommandTable.get("launch").onDedicated);
    }

    @Test
    void logTailOnlyReportsLinesWrittenAfterItStarted(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml.log");
        Files.write(log.toPath(), "old match line\n".getBytes(StandardCharsets.UTF_8));
        LogTail tail = new LogTail(Collections.singletonList(log), Pattern.compile("match"), false);
        tail.poll();
        assertFalse(tail.poll());
        Thread.sleep(150);
        Files.write(log.toPath(), "old match line\nnew match line\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(tail.poll());
        assertEquals("new match line", tail.matched());
    }

    @Test
    void logTailCanSearchFromTheStartAndWaitsForAWholeLine(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml.log");
        Files.write(log.toPath(), "half a mat".getBytes(StandardCharsets.UTF_8));
        LogTail tail = new LogTail(Collections.singletonList(log), Pattern.compile("match"), true);
        assertFalse(tail.poll());
        Thread.sleep(150);
        Files.write(log.toPath(), "half a match\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(tail.poll());
        assertEquals("half a match", tail.matched());
    }

    @Test
    void peekPathsSplitOnTopLevelDotsOnly() throws Exception {
        java.lang.reflect.Method split = Class.forName("com.gtnewhorizons.marionettenh.common.Peek")
            .getDeclaredMethod("split", String.class);
        split.setAccessible(true);
        assertEquals(
            Arrays.asList("a", "b[0.5]", "c(\"x.y\",1)", "d"),
            (List<?>) split.invoke(null, "a.b[0.5].c(\"x.y\",1).d"));
    }
}
