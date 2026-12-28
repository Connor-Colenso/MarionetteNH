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
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.network.ControlServer;
import com.gtnewhorizons.marionettenh.network.Dispatcher;

class InstancesTest {

    @TempDir
    Path temp;

    private File base() throws Exception {
        File base = new File(temp.toFile(), "Client");
        assertTrue(new File(base, "mods").mkdirs());
        assertTrue(new File(base, "config").mkdirs());
        assertTrue(new File(base, "saves").mkdirs());
        Files.write(new File(base, "mods/gregtech.jar").toPath(), "jar".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(base, "config/gt.cfg").toPath(), "cfg".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(base, "options.txt").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        return base;
    }

    private static Map<String, Object> args(String remove) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (remove != null) args.put("remove", remove);
        return args;
    }

    @Test
    void removingAnInstanceLeavesTheBaseAlone() throws Exception {
        File base = base();
        File instance = Replay.cloneInstance(base, "second");
        assertTrue(Instances.isLink(new File(instance, "mods").toPath()), "mods is a link");
        assertFalse(Instances.isLink(new File(instance, "saves").toPath()), "saves is its own");
        Files.write(new File(instance, "saves/world.dat").toPath(), "save".getBytes(StandardCharsets.UTF_8));

        Map<String, Object> reply = Instances.run(args("second"), base);
        assertEquals(Boolean.TRUE, reply.get("ok"), String.valueOf(reply));
        assertFalse(instance.exists(), "the instance is gone");
        assertTrue(new File(base, "mods/gregtech.jar").isFile(), "the base's mods are untouched");
        assertTrue(new File(base, "config/gt.cfg").isFile(), "and its config");
        assertTrue(new File(base, "options.txt").isFile());
    }

    @Test
    void aServerInstanceGetsAWorldOfItsOwn() throws Exception {
        File base = base();
        new File(base, "world/region").mkdirs();
        new File(base, "testlevel").mkdirs();
        File instance = Replay.cloneInstance(base, "second");
        assertFalse(Instances.isLink(new File(instance, "world").toPath()), "world is its own");
        Files.write(
            new File(base, "server.properties").toPath(),
            "level-name=testlevel\n".getBytes(StandardCharsets.UTF_8));
        File third = Replay.cloneInstance(base, "third");
        assertFalse(Instances.isLink(new File(third, "testlevel").toPath()), "a renamed level is its own too");
    }

    @Test
    void listsInstancesFromTheBaseOrFromAnInstance() throws Exception {
        File base = base();
        File instance = Replay.cloneInstance(base, "second");
        Replay.cloneInstance(base, "third");
        assertEquals(
            base.getName(),
            Instances.baseOf(instance)
                .getName());
        for (File from : new File[] { base, instance }) {
            Map<?, ?> result = (Map<?, ?>) Instances.run(args(null), from)
                .get("result");
            List<?> rows = (List<?>) result.get("instances");
            assertEquals(2, rows.size(), String.valueOf(rows));
            assertEquals("second", ((Map<?, ?>) rows.get(0)).get("name"));
            assertEquals(Boolean.FALSE, ((Map<?, ?>) rows.get(0)).get("live"));
        }
    }

    @Test
    void refusesAFolderThatIsntAnInstance() throws Exception {
        File base = base();
        File lookalike = new File(temp.toFile(), "Client-backup");
        assertTrue(new File(lookalike, "mods").mkdirs());
        Map<String, Object> reply = Instances.run(args("backup"), base);
        assertEquals(Boolean.FALSE, reply.get("ok"));
        assertTrue(lookalike.isDirectory(), "a real folder of its own stays");
    }

    @Test
    void refusesARunningGame() throws Exception {
        File base = base();
        File instance = Replay.cloneInstance(base, "second");
        ControlServer server = new ControlServer(
            new Dispatcher(new HashMap<>()),
            () -> Collections.singletonMap("mod", "test"),
            instance);
        server.start(0);
        try {
            Map<String, Object> reply = Instances.run(args("second"), base);
            assertEquals(Boolean.FALSE, reply.get("ok"));
            assertTrue(
                String.valueOf(reply)
                    .contains("a game is running"),
                String.valueOf(reply));
            assertTrue(instance.isDirectory());
        } finally {
            server.stop();
        }
    }

    @Test
    void aSecondPlayerGetsTheOfflineIdTheServerWillGiveThem() {
        // UUID.nameUUIDFromBytes("OfflinePlayer:Developer"), what any offline 1.7.10 server computes.
        assertEquals(
            32,
            Replay.offlineUuid("Other")
                .length());
        assertFalse(
            Replay.offlineUuid("Other")
                .equals(Replay.offlineUuid("other")));
    }

    @Test
    void aSecondPlayerSharesFoldersButNotSavesOrLogs(@TempDir File root) throws Exception {
        File base = new File(root, "Client");
        new File(base, "mods").mkdirs();
        new File(base, "saves/world").mkdirs();
        new File(base, "logs").mkdirs();
        Files.write(new File(base, "options.txt").toPath(), "guiScale:2".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(base, "mods/a.jar").toPath(), new byte[] { 1 });
        File clone = Replay.cloneFolder(base, "Other");
        assertEquals("Client-Other", clone.getName());
        assertTrue(new File(clone, "mods/a.jar").isFile(), "mods is shared");
        assertTrue(new File(clone, "saves").isDirectory());
        assertFalse(new File(clone, "saves/world").exists(), "saves are the second player's own");
        assertEquals(
            "guiScale:2",
            new String(Files.readAllBytes(new File(clone, "options.txt").toPath()), StandardCharsets.UTF_8));
        // Doing it again leaves what is there.
        Replay.cloneFolder(base, "Other");
    }
}
