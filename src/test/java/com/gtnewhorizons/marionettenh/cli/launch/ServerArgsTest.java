package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerArgsTest {

    @TempDir
    File dir;

    @Test
    void eachKindOfTaskGetsItsOwnOption() {
        assertEquals(
            Arrays.asList("--mcArgs=--port", "--mcArgs=25566"),
            Launcher.serverArgOptions("runServer", Arrays.asList("--port", "25566")));
        assertEquals(
            Collections.singletonList("--args=nogui --port 25566"),
            Launcher.serverArgOptions("runFullPackServer", Arrays.asList("--port", "25566")));
        assertEquals(
            Collections.emptyList(),
            Launcher.serverArgOptions("runFullPackServer", Collections.<String>emptyList()));
    }

    @Test
    void aTakenPortIsReadOutOfTheLog() {
        String start = "[Server thread/INFO]: Starting Minecraft server on *:25565\n";
        assertEquals("25565", Launcher.portInUse(start + "[Server thread/WARN]: **** FAILED TO BIND TO PORT!\n"));
        assertEquals("?", Launcher.portInUse("**** FAILED TO BIND TO PORT!"));
        assertNull(Launcher.portInUse(start));
    }

    @Test
    void aSecondPlayersOwnFolderIsntCopiedAgain() throws Exception {
        File base = new File(dir, "Client");
        base.mkdirs();
        File second = Replay.cloneFolder(base, "Developer");
        assertEquals("Client-Developer", second.getName());
        assertEquals(second, Replay.cloneFolder(second, "Developer"));
        assertNotEquals(second, Replay.cloneFolder(second, "Someone"));
    }
}
