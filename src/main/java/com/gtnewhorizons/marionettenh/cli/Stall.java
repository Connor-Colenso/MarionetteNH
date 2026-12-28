package com.gtnewhorizons.marionettenh.cli;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Whether a game has hung while a call waits on it. A hung client thread never runs the command or its timeout, so
 * without this the CLI sits out the whole socket timeout, minutes for a long wait, and learns nothing about why.
 */
final class Stall {

    private Stall() {}

    /**
     * What's wrong, or null while the game is fine. hello is null when the game didn't answer it, and noAnswerMs how
     * long it hasn't. A game still loading is never stalled: it runs no frames yet.
     */
    static Map<String, Object> check(Map<String, Object> hello, long noAnswerMs, long limitMs) {
        if (limitMs <= 0) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        if (hello == null) {
            if (noAnswerMs < limitMs) return null;
            out.put("noAnswerMs", noAnswerMs);
            out.put(
                "message",
                "the game hasn't answered at all for " + seconds(noAnswerMs)
                    + ", stopped waiting. The JVM may be frozen in a long garbage collection or out of memory");
            return out;
        }
        String field;
        String what;
        if (Boolean.TRUE.equals(hello.get("clientThreadRunning")) && hello.get("lastFrameMsAgo") instanceof Number) {
            field = "lastFrameMsAgo";
            what = "the game's client thread hasn't run a frame";
        } else if (hello.get("lastTickMsAgo") instanceof Number
            && ((Number) hello.get("lastTickMsAgo")).longValue() >= 0) {
                field = "lastTickMsAgo";
                what = "the server hasn't run a tick";
            } else {
                return null;
            }
        long age = ((Number) hello.get(field)).longValue();
        Object rawStack = hello.get("clientThreadStack") != null ? hello.get("clientThreadStack")
            : hello.get("serverThreadStack");
        List<?> stack = rawStack instanceof List ? (List<?>) rawStack : null;
        // A thread inside one of Marionette's own commands, a dump or a profile say, is busy rather than hung, and the
        // game's socket thread answers that command's own timeout whatever the game thread is doing.
        if (ownCommand(stack)) return null;
        boolean slow = Connection.slowFrame(stack);
        long limit = slow ? Math.max(limitMs, Connection.SLOW_STALL_MS) : limitMs;
        if (age < limit) return null;
        out.put(field, age);
        out.put("limitMs", limit);
        if (slow) out.put("slowWork", "loading a world or reloading resources, which gets a longer limit");
        out.put("message", what + " for " + seconds(age) + ", stopped waiting");
        return out;
    }

    /**
     * The error a call returns once the game has stalled: what check found, and where the client and server threads
     * are stuck, which works on a hung game because threads runs on the game's socket thread.
     */
    static Map<String, Object> reply(Map<String, Object> stalled, String command,
        BiFunction<String, Map<String, Object>, Map<String, Object>> probe) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", "stalled");
        error.put(
            "message",
            stalled.get("message") + " for "
                + command
                + ". The command may still run if the game comes back. The stuck threads are in threads,"
                + " and `marionette threads` shows the rest.");
        for (Map.Entry<String, Object> entry : stalled.entrySet()) {
            if (!"message".equals(entry.getKey())) error.put(entry.getKey(), entry.getValue());
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("filter", "^(Client thread|Server thread)$");
        args.put("frames", 40L);
        Map<String, Object> threads = probe.apply("threads", args);
        if (threads != null) error.put("threads", threads.get("threads"));
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("ok", false);
        reply.put("error", error);
        return reply;
    }

    private static final String[] PUMP_FRAMES = { "com.gtnewhorizons.marionettenh.network.Dispatcher.pump(",
        "com.gtnewhorizons.marionettenh.network.Dispatcher.start(" };

    /** Whether a game thread's stack is running a Marionette command, which has a timeout of its own. */
    static boolean ownCommand(List<?> stack) {
        if (stack == null) return false;
        for (Object frame : stack) {
            String text = String.valueOf(frame);
            for (String pump : PUMP_FRAMES) {
                if (text.startsWith(pump)) return true;
            }
        }
        return false;
    }

    private static String seconds(long ms) {
        return Math.round(ms / 1000.0) + "s";
    }
}
