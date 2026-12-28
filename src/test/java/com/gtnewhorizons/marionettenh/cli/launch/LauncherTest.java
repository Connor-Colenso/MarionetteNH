package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.cli.Targets;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

class LauncherTest {

    @Test
    void theTasksOwnJavaWinsOverWhatRanThereLast(@org.junit.jupiter.api.io.TempDir java.io.File dir) throws Exception {
        java.io.File record = com.gtnewhorizons.marionettenh.session.LaunchRecord.location(dir);
        record.getParentFile()
            .mkdirs();
        java.nio.file.Files.write(record.toPath(), Collections.singletonList("{\"javaMajor\":21,\"args\":[]}"));
        assertEquals(8, Launcher.gameJavaMajor(dir, "runClient"));
        assertEquals(17, Launcher.gameJavaMajor(dir, "runClient17"));
        assertEquals(21, Launcher.gameJavaMajor(dir, null));
        // Cut off halfway by a kill
        java.nio.file.Files.write(record.toPath(), Collections.singletonList("{\"javaMajor\":21,\"ar"));
        assertEquals(8, Launcher.gameJavaMajor(dir, null));
    }

    @Test
    void blankJvmOrGradleArgsAddNoEmptyWord() {
        assertEquals(Collections.emptyList(), Launcher.words("   "));
        assertEquals(Collections.emptyList(), Launcher.words(""));
        assertEquals(Arrays.asList("-Xmx4G", "-Dx=1"), Launcher.words(" -Xmx4G   -Dx=1 "));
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
        assertTrue(com.gtnewhorizons.marionettenh.util.WorldNames.valid("New World"));
        assertTrue(com.gtnewhorizons.marionettenh.util.WorldNames.valid("t"));
    }
}
