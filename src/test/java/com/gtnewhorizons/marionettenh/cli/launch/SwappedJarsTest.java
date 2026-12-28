package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.cli.Targets;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.network.ControlServer;
import com.gtnewhorizons.marionettenh.network.Dispatcher;
import com.gtnewhorizons.marionettenh.util.Json;

/** A jar launch --with-mod swapped lives in a mods/ every instance shares, so who puts it back, and when, matters. */
class SwappedJarsTest {

    private static final String STAND_IN = "marionette-with-foo-pr.jar";

    @TempDir
    Path temp;
    private File base;
    private File first;
    private File second;

    @BeforeEach
    void aPackWithTwoInstances() throws Exception {
        base = new File(temp.toFile(), "Client");
        assertTrue(new File(base, "mods").mkdirs());
        jar(new File(base, "mods/foo-pack.jar"));
        jar(new File(temp.toFile(), "foo-pr.jar"));
        first = Replay.cloneInstance(base, "first");
        second = Replay.cloneInstance(base, "second");
    }

    private static void jar(File file) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            zip.putNextEntry(new ZipEntry("mcmod.info"));
            zip.write("[{\"modid\": \"foo\"}]".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private void swapIn(File gameDir) throws Exception {
        ModJars.swapIn(gameDir, Collections.singletonList(new File(temp.toFile(), "foo-pr.jar")));
        assertFalse(packJar().exists());
    }

    private File packJar() {
        return new File(base, "mods/foo-pack.jar");
    }

    private File standIn() {
        return new File(base, "mods/" + STAND_IN);
    }

    private static ControlServer game(File gameDir) throws Exception {
        ControlServer server = new ControlServer(
            new Dispatcher(new HashMap<>()),
            () -> Collections.singletonMap("mod", "test"),
            gameDir);
        server.start(0);
        return server;
    }

    private static Map<String, Object> stop(File gameDir) throws Exception {
        CommandSpec stop = CommandTable.get("stop");
        try (Targets targets = new Targets(gameDir.getPath(), 30_000)) {
            return targets.call(null, stop, stop.validate(new LinkedHashMap<>()));
        }
    }

    @Test
    void stopLeavesTheJarsWhileAnotherInstanceRuns() throws Exception {
        swapIn(first);
        ControlServer other = game(second);
        try {
            Map<String, Object> reply = stop(first);
            assertEquals(Boolean.TRUE, reply.get("ok"), Json.write(reply));
            assertTrue(standIn().isFile(), "the other game loads its classes from this jar");
            assertFalse(packJar().exists());
            Map<?, ?> left = (Map<?, ?>) ((Map<?, ?>) reply.get("result")).get("modsNotRestored");
            assertTrue(
                Json.write(left)
                    .contains(second.getName()),
                Json.write(reply));
        } finally {
            other.stop();
        }
        stop(first);
        assertTrue(packJar().isFile(), "with the other game gone they go back");
        assertFalse(standIn().exists());
    }

    @Test
    void anyGameOfThePackPutsBackWhatAnotherLeft() throws Exception {
        // The first instance quit from its menu, so nothing of its own ever undid the swap
        swapIn(first);
        Map<String, Object> reply = stop(second);
        assertTrue(packJar().isFile(), Json.write(reply));
        assertFalse(standIn().exists());
    }

    @Test
    void removingAnInstanceNeverTakesThePacksJarsWithIt() throws Exception {
        swapIn(first);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("remove", "first");
        ControlServer other = game(second);
        try {
            Map<String, Object> reply = Instances.run(args, base);
            assertEquals(Boolean.FALSE, reply.get("ok"), Json.write(reply));
            assertTrue(new File(first, "marionette/without-mods/foo-pack.jar").isFile(), "the only copy there is");
        } finally {
            other.stop();
        }
        Map<String, Object> reply = Instances.run(args, base);
        assertEquals(Boolean.TRUE, reply.get("ok"), Json.write(reply));
        assertFalse(first.exists());
        assertTrue(packJar().isFile());
        assertFalse(standIn().exists());
    }

    @Test
    void aStandInSetAsideByAnotherSwapIsNotAPackJar() throws Exception {
        swapIn(first);
        // An older Marionette let a second swap set the first one's stand-in aside
        File aside = new File(second, "marionette/without-mods/" + STAND_IN);
        assertTrue(
            aside.getParentFile()
                .mkdirs());
        jar(aside);
        stop(second);
        assertTrue(packJar().isFile());
        assertFalse(standIn().exists());
        assertFalse(aside.exists());
    }
}
