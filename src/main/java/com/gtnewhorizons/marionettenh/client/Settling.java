package com.gtnewhorizons.marionettenh.client;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;

/**
 * Knows whether anything has been changed since the server and this client last caught up with each other. A click made
 * before then can be lost without a word: the client doesn't have the block a fill just placed, or one slow server
 * tick takes both the click that places a GT machine and the one that opens it, and GT ignores a click on a machine
 * that hasn't ticked yet. Game thread only.
 */
public final class Settling {

    /** Outside the groups for looking and sessions, but these change nothing a click could miss either. */
    private static final Set<String> ONLY_LOOK = new HashSet<>(
        Arrays.asList("sync", "look", "block", "scan", "items", "recipes", "mods", "class-info", "gt-machine", "f3"));

    /** Starts out unsettled, since the first click may come straight after joining a world. */
    private long changes = 1;
    private long settled;

    /** Counts every command that may change something. One that only looks, or drives the session, doesn't. */
    Map<String, Handler> counting(Map<String, Handler> handlers) {
        Map<String, Handler> out = new LinkedHashMap<>();
        for (Map.Entry<String, Handler> entry : handlers.entrySet()) {
            Handler handler = entry.getValue();
            out.put(entry.getKey(), !changes(CommandTable.get(entry.getKey())) ? handler : args -> {
                // After it has started, so a click can still see whether what came before it has settled
                try {
                    return handler.run(args);
                } finally {
                    changes++;
                }
            });
        }
        return out;
    }

    static boolean changes(CommandSpec spec) {
        return spec == null || !CommandTable.OBSERVE.equals(spec.group) && !CommandTable.SESSION.equals(spec.group)
            && !ONLY_LOOK.contains(spec.name);
    }

    /** Hand it to settled once the server has answered. Anything changed after this still counts as unsettled. */
    public long mark() {
        return changes;
    }

    public void settled(long mark) {
        settled = Math.max(settled, mark);
    }

    public boolean needed() {
        return settled < changes;
    }
}
