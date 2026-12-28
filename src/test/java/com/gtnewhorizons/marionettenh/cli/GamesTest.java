package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.CommandTable;

class GamesTest {

    private static final long TEN_MINUTES = 600_000L;

    /** What a server that has sat unused for a while says about itself. */
    private static Map<String, Object> server(long idleSeconds) {
        Map<String, Object> idle = new LinkedHashMap<>();
        idle.put("idleSeconds", idleSeconds);
        idle.put("limitSeconds", 1800L);
        idle.put("keptSeconds", 0L);
        idle.put("closesInSeconds", 1800 - idleSeconds);
        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("side", "server");
        hello.put("players", 0L);
        hello.put("idle", idle);
        return hello;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> idle(Map<String, Object> hello) {
        return (Map<String, Object>) hello.get("idle");
    }

    @Test
    void stopIdleOnlyTakesGamesNobodyUses() {
        assertNull(Games.whyNot(server(900), TEN_MINUTES));
        assertNotNull(Games.whyNot(server(599), TEN_MINUTES));

        Map<String, Object> kept = server(900);
        idle(kept).put("keptSeconds", 60L);
        assertTrue(
            Games.whyNot(kept, TEN_MINUTES)
                .contains("kept open for another 1m"));

        Map<String, Object> played = server(900);
        played.put("players", 1L);
        assertEquals("1 player is on it", Games.whyNot(played, TEN_MINUTES));

        Map<String, Object> someones = server(900);
        idle(someones).put("closesInSeconds", null);
        assertNotNull(Games.whyNot(someones, TEN_MINUTES), "a game no session started");

        Map<String, Object> old = server(900);
        old.remove("idle");
        assertNotNull(Games.whyNot(old, TEN_MINUTES), "a Marionette with no idle timer");
    }

    @Test
    void stopIdleLeavesAClientSomeoneMayBeLookingAt() {
        Map<String, Object> client = server(900);
        client.remove("players");
        client.put("inputLocked", true);
        assertNull(Games.whyNot(client, TEN_MINUTES));
        client.put("inputLocked", false);
        assertNotNull(Games.whyNot(client, TEN_MINUTES));
        idle(client).put("idleSeconds", 7200L);
        assertNull(Games.whyNot(client, TEN_MINUTES));
    }

    @Test
    void readsWhatTheSystemSaysAboutMemory() {
        Map<Long, Long> memory = new LinkedHashMap<>();
        Games.addTasklistRow("\"java.exe\",\"79756\",\"Console\",\"1\",\"2,745,312 K\"", memory);
        Games.addTasklistRow("\"javaw.exe\",\"12\",\"Console\",\"1\",\"1.048.576 K\"", memory);
        Games.addTasklistRow("INFO: No tasks are running which match the specified criteria.", memory);
        Games.addPsRow("  345 2048000 /usr/lib/jvm/java-21/bin/java", memory);
        Games.addPsRow("  346 2048 bash", memory);
        Map<Long, Long> expected = new LinkedHashMap<>();
        expected.put(79756L, 2680L);
        expected.put(12L, 1024L);
        expected.put(345L, 2000L);
        assertEquals(expected, memory);
    }

    @Test
    void aBadLengthOfTimeIsRefused() throws Exception {
        Map<String, Object> args = CommandTable.get("games")
            .validate(new HashMap<>(java.util.Collections.singletonMap("idle-for", "10")));
        assertFalse(
            (Boolean) Games.run(args)
                .get("ok"));
    }

    @Test
    void aGameWhoseControlFileIsGoneIsStillListed(@org.junit.jupiter.api.io.TempDir java.io.File dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            Games.javaMemory()
                .containsKey(Owners.currentPid()));
        String before = System.getProperty("marionette.registry");
        java.io.File registry = new java.io.File(dir, "games");
        registry.mkdirs();
        // A second game in its folder took over the control file, then quit and deleted it
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("pid", Owners.currentPid());
        entry.put("gameDir", new java.io.File(dir, "client").getPath());
        entry.put("started", 1L);
        java.nio.file.Files.write(
            new java.io.File(registry, Owners.currentPid() + ".json").toPath(),
            com.gtnewhorizons.marionettenh.command.Json.write(entry)
                .getBytes("UTF-8"));
        System.setProperty("marionette.registry", registry.getPath());
        try {
            Map<String, Object> reply = Games.run(
                CommandTable.get("games")
                    .validate(new HashMap<>()));
            boolean listed = false;
            for (Object game : (java.util.List<?>) ((Map<?, ?>) reply.get("result")).get("games")) {
                listed |= Long.valueOf(Owners.currentPid())
                    .equals(((Map<?, ?>) game).get("pid"));
            }
            assertTrue(listed, String.valueOf(reply));
        } finally {
            if (before == null) System.clearProperty("marionette.registry");
            else System.setProperty("marionette.registry", before);
        }
    }
}
