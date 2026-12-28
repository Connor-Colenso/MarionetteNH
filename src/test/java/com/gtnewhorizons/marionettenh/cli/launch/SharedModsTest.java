package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.network.ControlServer;
import com.gtnewhorizons.marionettenh.network.Dispatcher;

class SharedModsTest {

    @TempDir
    Path temp;

    @Test
    void whatALaunchWouldChangeInMods() {
        List<String> none = Collections.emptyList();
        assertNotNull(SharedMods.change("runFullPackClient", false, null, false, none));
        assertNull(SharedMods.change("runFullPackClient", true, null, false, none), "a replay runs no Gradle task");
        assertNull(SharedMods.change(null, false, "java -jar game.jar", false, none));
        assertNull(SharedMods.change("runClient", false, null, false, none), "a dev run's mod is on the classpath");
        assertNotNull(SharedMods.change(null, true, null, false, Arrays.asList("tempora")));
        assertNotNull(SharedMods.change(null, true, null, true, none));
    }

    @Test
    void anInstanceSeesTheBaseGameThroughItsLinkedMods() throws Exception {
        File base = new File(temp.toFile(), "Client");
        assertTrue(new File(base, "mods").mkdirs());
        File instance = Replay.cloneInstance(base, "second");
        File other = new File(temp.toFile(), "Other");
        assertTrue(new File(other, "mods").mkdirs());
        ControlServer server = new ControlServer(
            new Dispatcher(new HashMap<>()),
            () -> Collections.singletonMap("mod", "test"),
            base);
        server.start(0);
        try {
            List<Map<String, Object>> fromInstance = SharedMods.liveUsers(instance, false);
            assertEquals(1, fromInstance.size(), "the base game, through the link");
            assertEquals(
                base.getCanonicalFile(),
                new File(
                    (String) fromInstance.get(0)
                        .get("dir")).getCanonicalFile());
            assertEquals(
                ProcessHandleless.pid(),
                fromInstance.get(0)
                    .get("pid"));
            assertTrue(
                SharedMods.liveUsers(base, false)
                    .isEmpty(),
                "nothing runs in the instance");
            assertEquals(
                1,
                SharedMods.liveUsers(base, true)
                    .size(),
                "with its own game");
            assertTrue(
                SharedMods.liveUsers(other, true)
                    .isEmpty(),
                "a folder with mods of its own");
            assertFalse(
                (Boolean) ((Map<?, ?>) SharedMods.report(instance)
                    .get("result")).get("free"));
        } finally {
            server.stop();
        }
        assertTrue(
            SharedMods.liveUsers(instance, false)
                .isEmpty(),
            "the game stopped");
    }

    @Test
    void installLeavesAnIdenticalJarAlone() throws Exception {
        File a = temp.resolve("a.jar")
            .toFile();
        File b = temp.resolve("b.jar")
            .toFile();
        Files.write(a.toPath(), "same".getBytes(StandardCharsets.UTF_8));
        Files.write(b.toPath(), "same".getBytes(StandardCharsets.UTF_8));
        assertTrue(Install.sameBytes(a, b));
        Files.write(b.toPath(), "diff".getBytes(StandardCharsets.UTF_8));
        assertFalse(Install.sameBytes(a, b));
        assertFalse(
            Install.sameBytes(
                a,
                temp.resolve("missing.jar")
                    .toFile()));
    }

    /** The test JVM's pid, which the control file records, without ProcessHandle for Java 8. */
    private static final class ProcessHandleless {

        static long pid() {
            String name = java.lang.management.ManagementFactory.getRuntimeMXBean()
                .getName();
            return Long.parseLong(name.substring(0, name.indexOf('@')));
        }
    }
}
