package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

class AuditFixesTest {

    @Test
    void numbersMustBeFiniteAndInRange() {
        ArgSpec seconds = ArgSpec.number("seconds", "");
        assertThrows(ArgException.class, () -> seconds.coerce("NaN"));
        assertThrows(ArgException.class, () -> seconds.coerce("Infinity"));
        assertThrows(ArgException.class, () -> seconds.coerce(Double.POSITIVE_INFINITY));
        assertEquals(1.5, seconds.coerce(" 1.5 "));
        ArgSpec ranged = ArgSpec.number("scale", "")
            .range(0, 2);
        assertThrows(ArgException.class, () -> ranged.coerce("2.5"));
        assertThrows(ArgException.class, () -> ranged.coerce(-1L));
        assertEquals(2.0, ranged.coerce(2L));
    }

    @Test
    void ownWaitNeverOverflowsADeadline() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("timeout", 1e300);
        long wait = CommandTable.ownWaitMs(args);
        assertTrue(System.currentTimeMillis() + wait + 15_000 > System.currentTimeMillis());
    }

    @Test
    void badGlobalSecondsAreAJsonFailureNotAStackTrace() throws Exception {
        for (String flag : new String[] { "--timeout", "--stall" }) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int code = new Main(new PrintStream(bytes, true, "UTF-8"))
                .run(new ArrayList<>(Arrays.asList(flag, "soon", "state")));
            String printed = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            assertEquals(1, code, printed);
            assertTrue(printed.contains("\"bad_args\""), printed);
        }
        assertEquals(-1, Main.secondsToMs("-3"));
        assertEquals(-1, Main.secondsToMs("NaN"));
        assertEquals(2500, Main.secondsToMs("2.5"));
    }

    @Test
    void blankJvmOrGradleArgsAddNoEmptyWord() {
        assertEquals(Collections.emptyList(), Launcher.words("   "));
        assertEquals(Collections.emptyList(), Launcher.words(""));
        assertEquals(Arrays.asList("-Xmx4G", "-Dx=1"), Launcher.words(" -Xmx4G   -Dx=1 "));
    }

    @Test
    void underClaudeCodeARunFitsTheDefaultBashTimeout() {
        assertEquals(110_000, Budget.claudeCodeMs(null));
        assertEquals(110_000, Budget.claudeCodeMs("not a number"));
        assertEquals(290_000, Budget.claudeCodeMs("300000"));
        assertEquals(590_000, Budget.claudeCodeMs("3600000"));
        assertEquals(10_000, Budget.claudeCodeMs("5000"));
    }

    @Test
    void progressIsTheLastLogLinesWithoutTheirPrefix(@org.junit.jupiter.api.io.TempDir java.io.File dir)
        throws Exception {
        java.io.File log = new java.io.File(dir, "launch.log");
        java.nio.file.Files.write(
            log.toPath(),
            Arrays.asList(
                "> Task :compileJava",
                "",
                "[12:00:01] [Client thread/INFO] [FML]: Forge Mod Loader has identified 210 mods to load",
                "[12:00:09] [Client thread/INFO] [FML]: Processing ObjectHolder annotations"));
        assertEquals(
            Arrays.asList(
                "> Task :compileJava",
                "Forge Mod Loader has identified 210 mods to load",
                "Processing ObjectHolder annotations"),
            Launcher.progress(log));
        assertEquals(Collections.emptyList(), Launcher.progress(new java.io.File(dir, "missing.log")));
    }

    @Test
    void aThreadBusyWithAMarionetteCommandIsNotAStall() {
        Map<String, Object> busy = new LinkedHashMap<>();
        busy.put("clientThreadRunning", Boolean.TRUE);
        busy.put("lastFrameMsAgo", 400_000L);
        busy.put(
            "clientThreadStack",
            Arrays.asList(
                "gregtech.api.util.GTRecipe.toString(GTRecipe.java:10)",
                "com.gtnewhorizons.marionettenh.common.Dumps.recipes(Dumps.java:120)",
                "com.gtnewhorizons.marionettenh.server.Dispatcher.start(Dispatcher.java:146)",
                "com.gtnewhorizons.marionettenh.server.Dispatcher.pump(Dispatcher.java:101)"));
        assertEquals(null, Stall.check(busy, 0, 90_000));
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("lastTickMsAgo", 400_000L);
        server.put(
            "serverThreadStack",
            Arrays.asList("com.gtnewhorizons.marionettenh.server.Dispatcher.pump(Dispatcher.java:101)"));
        assertEquals(null, Stall.check(server, 0, 90_000));
        busy.put("clientThreadStack", Arrays.asList("java.lang.Object.wait(Native Method)"));
        assertTrue(Stall.check(busy, 0, 90_000) != null, "a thread stuck anywhere else still counts");
    }

    @Test
    void worldLeaveHasItsOwnTimeout() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("leave", Boolean.TRUE);
        Map<String, Object> args = CommandTable.get("world")
            .validate(raw);
        assertTrue(CommandTable.ownWaitMs(args) >= 120_000, "leave waits up to two minutes, past the 30s default");
    }

    @Test
    void aCrashBeforeTheWaitCarriesOnIsStillACrash(@org.junit.jupiter.api.io.TempDir java.io.File dir)
        throws Exception {
        java.io.File marionette = new java.io.File(dir, "marionette");
        java.io.File reports = new java.io.File(dir, "crash-reports");
        assertTrue(marionette.mkdirs() && reports.mkdirs());
        long now = System.currentTimeMillis();
        // launch started 60s ago and gave up with still_waiting, the game crashed, and only now comes its next command
        java.io.File started = new java.io.File(marionette, "launch.started");
        java.nio.file.Files.write(started.toPath(), new byte[0]);
        assertTrue(started.setLastModified(now - 60_000));
        java.nio.file.Files.write(new java.io.File(marionette, "launch.log").toPath(), new byte[0]);
        java.io.File crash = new java.io.File(reports, "crash-1-client.txt");
        java.nio.file.Files.write(crash.toPath(), new byte[0]);
        assertTrue(crash.setLastModified(now - 20_000));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("ready", "true");
        raw.put("timeout", "3");
        CommandSpec spec = CommandTable.get("wait-for");
        try (Targets targets = new Targets(dir.getPath(), 5_000)) {
            Map<String, Object> reply = targets.call(null, spec, spec.validate(raw));
            assertEquals("crashed", ((Map<?, ?>) reply.get("error")).get("code"), String.valueOf(reply));
        }
    }

    @Test
    void launchRefusesAWorldNameTheGameWould(@org.junit.jupiter.api.io.TempDir java.io.File dir) throws Exception {
        CommandSpec spec = CommandTable.get("launch");
        for (String name : new String[] { "../other", " padded ", "a/b" }) {
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("command", "exit 3");
            raw.put("world", name);
            raw.put("timeout", "20");
            try (Targets targets = new Targets(dir.getPath(), 5_000)) {
                Map<String, Object> reply = targets.call(null, spec, spec.validate(raw));
                assertEquals("bad_args", ((Map<?, ?>) reply.get("error")).get("code"), String.valueOf(reply));
            }
        }
        assertTrue(com.gtnewhorizons.marionettenh.command.WorldNames.valid("New World"));
        assertTrue(com.gtnewhorizons.marionettenh.command.WorldNames.valid("t"));
    }
}
