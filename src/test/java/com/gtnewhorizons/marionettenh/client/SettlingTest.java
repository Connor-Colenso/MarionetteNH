package com.gtnewhorizons.marionettenh.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;

class SettlingTest {

    private final Settling settling = new Settling();
    private final Map<String, Handler> handlers = new LinkedHashMap<>();

    private Object run(String name) throws Exception {
        return settling.counting(handlers)
            .get(name)
            .run(new LinkedHashMap<>());
    }

    @Test
    void theFirstClickInAWorldWaits() {
        assertTrue(settling.needed());
    }

    @Test
    void changingSomethingNeedsItAgainAndLookingDoesNot() throws Exception {
        handlers.put("fill", args -> "done");
        handlers.put("state", args -> "done");
        settling.settled(settling.mark());
        assertEquals("done", run("state"));
        assertFalse(settling.needed());
        assertEquals("done", run("fill"));
        assertTrue(settling.needed());
        settling.settled(settling.mark());
        assertFalse(settling.needed());
    }

    @Test
    void aClickSeesWhatCameBeforeItAndNotItself() throws Exception {
        boolean[] needed = new boolean[1];
        handlers.put("use", args -> needed[0] = settling.needed());
        settling.settled(settling.mark());
        run("use");
        assertFalse(needed[0]);
        run("use");
        assertTrue(needed[0]);
    }

    @Test
    void aChangeMadeDuringAWaitStillCounts() throws Exception {
        handlers.put("give", args -> "done");
        long mark = settling.mark();
        run("give");
        settling.settled(mark);
        assertTrue(settling.needed());
    }

    @Test
    void aCommandThatFailedMayHaveDoneHalfOfIt() {
        handlers.put("fill", args -> { throw new IllegalStateException("half way"); });
        settling.settled(settling.mark());
        assertThrows(IllegalStateException.class, () -> run("fill"));
        assertTrue(settling.needed());
    }

    @Test
    void whatChangesTheWorldIsCounted() {
        for (String name : new String[] { "fill", "give", "tp", "use", "attack", "world", "connect", "key" }) {
            assertTrue(Settling.changes(CommandTable.get(name)), name);
        }
        for (String name : new String[] { "state", "player", "sync", "block" }) {
            assertFalse(Settling.changes(CommandTable.get(name)), name);
        }
    }
}
