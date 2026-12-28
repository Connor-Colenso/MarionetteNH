package com.gtnewhorizons.marionettenh.cli;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.cli.launch.Launcher;
import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.session.AgentHost;

/**
 * How long this run of the CLI may block. Most agents give up on a shell call after a while, and a call that is cut off
 * loses its reply. So under one that is known to (see AgentHost) every wait in one run fits inside its limit, less ten
 * seconds. One that runs out answers still_waiting with the command that carries on, rather than being killed.
 * MARIONETTE_MAX_BLOCK_SECONDS sets the limit under any other agent or script, or a different one, and 0 turns it off.
 */
public final class Budget {

    /** Kept back from the call's limit for the JVM to start and the reply to get out. */
    static final long HEADROOM_MS = 10_000;
    /** Kept back for the reply to get out. */
    static final long MARGIN_MS = 3_000;
    static final String ENV = "MARIONETTE_MAX_BLOCK_SECONDS";

    /** 0 until main starts the clock, so only a run from the command line has a limit. */
    private static long startedAt;
    private static Long forced;

    private Budget() {}

    /** Called first thing, so the time spent starting the JVM is the only time not counted. */
    static void start() {
        startedAt = System.currentTimeMillis();
    }

    /** For mcp, which lives as long as its client and isn't anyone's shell call. */
    static void stop() {
        startedAt = 0;
    }

    /** For tests. Null limit goes back to the environment. */
    static void set(Long limitMs, long started) {
        forced = limitMs;
        startedAt = started;
    }

    static long limitMs() {
        if (forced != null) return forced;
        String set = System.getenv(ENV);
        if (set != null && !set.trim()
            .isEmpty()) {
            try {
                return Math.max(0, (long) (Double.parseDouble(set.trim()) * 1000));
            } catch (NumberFormatException e) {
                // Not a number, so as if it weren't set
            }
        }
        return callMs(System.getenv());
    }

    /** What one run may block for when only the agent it runs under says so, 0 for as long as it likes. */
    static long callMs(Map<String, String> env) {
        long call = AgentHost.of(env)
            .callLimitMs(env);
        return call <= 0 ? 0 : Math.max(HEADROOM_MS, call - HEADROOM_MS);
    }

    static boolean limited() {
        return limitMs() > 0;
    }

    /** Milliseconds this run may still block for, Long.MAX_VALUE with no limit. */
    public static long roomMs() {
        long limit = limitMs();
        if (limit <= 0 || startedAt == 0) return Long.MAX_VALUE;
        return startedAt + limit - MARGIN_MS - System.currentTimeMillis();
    }

    public static long usedSeconds() {
        return Math.round((System.currentTimeMillis() - startedAt) / 1000.0);
    }

    /** Why there is a limit, for messages. */
    public static String why() {
        if (forced == null && System.getenv(ENV) != null) return ENV + " is " + System.getenv(ENV);
        return "a shell call here is given up on after " + (limitMs() + HEADROOM_MS) / 1000
            + "s unless it asks for longer. For one that does, set "
            + ENV
            + " to its limit less ten seconds, and to 0 in a background call to wait the whole time";
    }

    /** The command as you'd type it, with only the arguments that differ from their defaults. */
    static String commandLine(String target, CommandSpec spec, Map<String, Object> args) {
        StringBuilder out = new StringBuilder("marionette");
        if (target != null) out.append(' ')
            .append(target);
        out.append(' ')
            .append(spec.name);
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            ArgSpec arg = spec.arg(entry.getKey());
            Object value = entry.getValue();
            if (value == null || arg != null && value.equals(arg.defaultValue)) continue;
            out.append(" --")
                .append(entry.getKey());
            if (Boolean.TRUE.equals(value) && arg != null && arg.type == ArgSpec.Type.BOOL) continue;
            String text = value instanceof Double && (Double) value == Math.rint((Double) value)
                ? String.valueOf(((Double) value).longValue())
                : String.valueOf(value);
            out.append(' ')
                .append(quote(text));
        }
        return out.toString();
    }

    public static String quote(String text) {
        // Backslashes too, which a shell would eat from a Windows path
        if (!text.isEmpty() && text.matches("[\\w@.,:/+=-]+")) return text;
        // Inside double quotes a shell still reads $ and backticks, and a backslash before one of them, another
        // backslash or the closing quote. Single quotes keep all of it, a regex like \\$ included
        boolean special = text.matches("(?s).*([$`\"]|\\\\\\\\|\\\\$).*");
        if (!special) return '"' + text + '"';
        if (text.indexOf('\'') < 0) return "'" + text + "'";
        return '"' + text.replaceAll("[$`\"\\\\]", "\\\\$0") + '"';
    }

    /** The reply for a wait that ran out of this run's time rather than its own, with what runs next. */
    public static Map<String, Object> stillWaiting(String message, Object next, Map<String, Object> detail) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", "still_waiting");
        error.put("message", message);
        error.put("next", next);
        error.put("usedSeconds", usedSeconds());
        if (detail != null) {
            for (Map.Entry<String, Object> entry : detail.entrySet()) {
                if (!error.containsKey(entry.getKey())) error.put(entry.getKey(), entry.getValue());
            }
        }
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("ok", Boolean.FALSE);
        reply.put("error", error);
        return reply;
    }

    /** For a command that would block longer than this run has left, before it starts. */
    static Map<String, Object> tooLong(String command, long wantMs, long roomMs) {
        return Launcher.failure(
            "too_long",
            command + " could block for "
                + wantMs / 1000
                + "s and this run has "
                + Math.max(0, roomMs / 1000)
                + "s left ("
                + why()
                + "). Give it a shorter --timeout or --seconds, or run it in the background");
    }
}
