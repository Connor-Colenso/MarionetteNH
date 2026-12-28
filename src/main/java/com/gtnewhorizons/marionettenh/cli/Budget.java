package com.gtnewhorizons.marionettenh.cli;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.cli.launch.Launcher;
import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.CommandSpec;

/**
 * How long this run of the CLI may block. At its timeout Claude Code gives up on a Bash call (it carries on in the
 * background, where nobody reads its reply until it ends). That timeout is 120 seconds unless the call asks for more
 * (600 at most), and the CLI can't see
 * what the call asked for, so under Claude Code every wait in one run fits inside the default: 110 seconds all told,
 * or BASH_DEFAULT_TIMEOUT_MS less ten seconds when Claude Code is set up with another default. One that runs out
 * answers still_waiting with the command that carries on, rather than being killed or sitting for ten minutes.
 * MARIONETTE_MAX_BLOCK_SECONDS sets another limit (540 for a call with the longest timeout), 0 turns it off.
 */
public final class Budget {

    /** Claude Code's timeout for a Bash call that asks for none, unless BASH_DEFAULT_TIMEOUT_MS says otherwise. */
    static final long CLAUDE_CODE_BASH_MS = 120_000;
    /** The longest a Bash call can ask for. */
    static final long CLAUDE_CODE_MAX_BASH_MS = 600_000;
    /** Kept back from the Bash call's timeout for the JVM to start and the reply to get out. */
    static final long CLAUDE_CODE_HEADROOM_MS = 10_000;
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

    /** For mcp, which lives as long as its client and isn't anyone's Bash call. */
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
        boolean claudeCode = System.getenv("CLAUDECODE") != null || System.getenv("CLAUDE_CODE_SESSION_ID") != null;
        return claudeCode ? claudeCodeMs(System.getenv("BASH_DEFAULT_TIMEOUT_MS")) : 0;
    }

    /** What one run may block for under Claude Code, given its BASH_DEFAULT_TIMEOUT_MS (null when not set). */
    static long claudeCodeMs(String bashDefault) {
        long bash = CLAUDE_CODE_BASH_MS;
        if (bashDefault != null && !bashDefault.trim()
            .isEmpty()) {
            try {
                bash = Math.min(CLAUDE_CODE_MAX_BASH_MS, Long.parseLong(bashDefault.trim()));
            } catch (NumberFormatException e) {
                // Not a number, so Claude Code's own default
            }
        }
        return Math.max(CLAUDE_CODE_HEADROOM_MS, bash - CLAUDE_CODE_HEADROOM_MS);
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
        return "Claude Code stops waiting for a Bash call at its timeout, " + CLAUDE_CODE_BASH_MS / 1000
            + "s by default. With a longer Bash timeout set "
            + ENV
            + " to match, less ten seconds (540 for 600s), and in a background call "
            + ENV
            + "=0 waits the whole time";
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
