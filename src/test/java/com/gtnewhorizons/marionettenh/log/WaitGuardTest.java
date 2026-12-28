package com.gtnewhorizons.marionettenh.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.util.FileWait;

class WaitGuardTest {

    private static final String THROWN = "[10:00:00] [Server thread/ERROR] [FML]: Couldn't process command: 'boom'\n"
        + "java.lang.IllegalStateException: boom\n"
        + "\tat a.B.c(B.java:1)\n"
        + "\tat a.B.d(B.java:2)\n";

    @BeforeEach
    void forget() {
        WaitGuard.forget();
    }

    private static void append(File file, String text) throws IOException {
        Files.write(
            file.toPath(),
            text.getBytes(StandardCharsets.UTF_8),
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND);
    }

    private static Map<String, Object> pollSoon(WaitGuard guard) throws InterruptedException {
        Thread.sleep(300);
        return guard.poll();
    }

    @Test
    void aNewStackTraceStopsTheWait(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml-client-latest.log");
        append(log, "[09:59:59] [Client thread/INFO] [FML]: loaded\n");
        WaitGuard guard = new WaitGuard(Collections.singletonList(log), true, null, null);
        assertNull(guard.poll());
        append(log, THROWN);
        Map<String, Object> failure = pollSoon(guard);
        assertNotNull(failure);
        assertEquals("problem_logged", failure.get("code"));
        Map<?, ?> problem = (Map<?, ?>) failure.get("problem");
        assertEquals("Couldn't process command: 'boom'", problem.get("message"));
        assertEquals("java.lang.IllegalStateException: boom", ((List<?>) problem.get("stack")).get(0));
        assertTrue(
            WaitGuard.describe(failure)
                .contains("--ignore-log"));
    }

    @Test
    void plainErrorLinesAndOldOnesDoNot(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml-client-latest.log");
        // Before the wait: an exception that came once, the last try's failure.
        append(log, THROWN);
        WaitGuard guard = new WaitGuard(Collections.singletonList(log), true, null, null);
        append(log, "[10:00:01] [Client thread/ERROR] [SomeMod]: texture missing\n");
        assertNull(pollSoon(guard));
        // The same failure again on this try still counts, it only came once before.
        append(log, THROWN);
        assertNotNull(pollSoon(guard));
    }

    @Test
    void problemsThatKeepRepeatingAreNoise(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml-client-latest.log");
        for (int i = 0; i < WaitGuard.NOISE_REPEATS; i++) append(log, THROWN);
        WaitGuard guard = new WaitGuard(Collections.singletonList(log), true, null, null);
        append(log, THROWN);
        assertNull(pollSoon(guard));
        append(log, THROWN.replace("boom", "bang"));
        assertNotNull(pollSoon(guard));
    }

    @Test
    void theSameFailureOnEveryRetryStopsEveryWait(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml-client-latest.log");
        append(log, "");
        for (int retry = 0; retry < WaitGuard.NOISE_REPEATS + 2; retry++) {
            WaitGuard guard = new WaitGuard(Collections.singletonList(log), true, null, null);
            append(log, THROWN);
            assertNotNull(pollSoon(guard), "retry " + retry);
        }
    }

    @Test
    void ignoreLogAndFailLog(@TempDir File dir) throws Exception {
        File log = new File(dir, "latest.log");
        append(log, "");
        WaitGuard ignoring = new WaitGuard(
            Collections.singletonList(log),
            true,
            Pattern.compile("Report done: FAILED"),
            Pattern.compile("process command"));
        append(log, THROWN);
        assertNull(pollSoon(ignoring));
        append(log, "[10:00:02] [Server thread/INFO] [Calc]: Report done: FAILED 3\n");
        Map<String, Object> failure = pollSoon(ignoring);
        assertEquals("fail_log", failure.get("code"));
        assertTrue(((String) failure.get("line")).endsWith("FAILED 3"));
    }

    @Test
    void offMeansOff(@TempDir File dir) throws Exception {
        File log = new File(dir, "latest.log");
        append(log, "");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("fail-on-problems", Boolean.FALSE);
        WaitGuard guard = WaitGuard.from(Collections.singletonList(log), args, true);
        assertFalse(guard.active());
        append(log, THROWN);
        assertNull(pollSoon(guard));
        // A wait kind that's off by default can be asked to watch.
        args.put("fail-on-problems", Boolean.TRUE);
        assertTrue(
            WaitGuard.from(Collections.singletonList(log), args, false)
                .active());
    }

    @Test
    void aFileWrittenAfterTheWaitStarts(@TempDir File dir) throws Exception {
        File report = new File(dir, "report.log");
        append(report, "old run\n");
        FileWait fresh = new FileWait(report, false, null);
        FileWait any = new FileWait(report, true, null);
        Thread.sleep(FileWait.SETTLE_MS + 150);
        assertFalse(fresh.poll(), "last run's copy doesn't count");
        assertTrue(any.poll(), "with exists it does");
        assertEquals(-1, fresh.quietMs());
        assertTrue(
            fresh.describe()
                .contains("--exists"));
        Files.write(report.toPath(), "new run\nChecked 12 cases\n".getBytes(StandardCharsets.UTF_8));
        Thread.sleep(150);
        assertFalse(fresh.poll(), "not until it has been left alone a moment");
        Thread.sleep(FileWait.SETTLE_MS + 150);
        assertTrue(fresh.poll());
        assertEquals(
            Collections.singletonList("Checked 12 cases"),
            fresh.result(1)
                .get("tail"));
    }

    @Test
    void aLineInAFileWrittenBitByBit(@TempDir File dir) throws Exception {
        File report = new File(dir, "progress.log");
        append(report, "Checked 1 cases\n");
        FileWait wait = new FileWait(report, false, Pattern.compile("^Done: \\d+"));
        Thread.sleep(150);
        assertFalse(wait.poll());
        append(report, "Checked 2 cases\nDo");
        Thread.sleep(150);
        assertFalse(wait.poll());
        append(report, "ne: 2\nafter\n");
        Thread.sleep(150);
        assertTrue(wait.poll());
        assertEquals(
            "Done: 2",
            wait.result(0)
                .get("line"));
        assertTrue(wait.quietMs() >= 0);
    }

    @Test
    void aFileThatIsNotThere(@TempDir File dir) {
        FileWait wait = new FileWait(new File(dir, "none.log"), false, null);
        assertFalse(wait.poll());
        assertTrue(
            wait.describe()
                .endsWith("is not there"));
    }

    @Test
    void aStackTraceLoggedInPiecesIsOneProblem(@TempDir File dir) throws Exception {
        File log = new File(dir, "fml-client-latest.log");
        append(log, "");
        WaitGuard guard = new WaitGuard(Collections.singletonList(log), true, null, null);
        append(log, "[10:00:00] [Server thread/INFO] [A]: chatter\n");
        append(log, THROWN.substring(0, THROWN.indexOf('\n') + 1));
        assertNull(pollSoon(guard), "no exception yet, only an error line");
        append(log, THROWN.substring(THROWN.indexOf('\n') + 1));
        Map<String, Object> failure = pollSoon(guard);
        assertNotNull(failure);
        assertEquals("Couldn't process command: 'boom'", ((Map<?, ?>) failure.get("problem")).get("message"));
    }

    @Test
    void anIgnoredTracesCauseIsNotAProblemOfItsOwn(@TempDir File dir) throws Exception {
        String at = "[10:00:00] [Server thread/INFO] [STDERR]: [java.lang.Throwable:print:1]: ";
        File log = new File(dir, "fml-client-latest.log");
        append(log, "");
        WaitGuard guard = new WaitGuard(
            Collections.singletonList(log),
            true,
            null,
            Pattern.compile("IllegalStateException: known"));
        append(log, at + "java.lang.IllegalStateException: known\n" + at + "\tat a.B.c(B.java:1)\n");
        assertNull(pollSoon(guard));
        append(log, at + "Caused by: java.lang.RuntimeException: inner\n");
        assertNull(pollSoon(guard));
        append(log, at + "java.lang.RuntimeException: another\n");
        assertNotNull(pollSoon(guard));
    }
}
