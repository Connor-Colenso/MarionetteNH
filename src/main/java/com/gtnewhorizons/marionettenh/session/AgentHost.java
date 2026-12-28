package com.gtnewhorizons.marionettenh.session;

import java.util.Map;

/**
 * The agent program a command runs under, told from the environment it gives its commands. The one place that knows any
 * agent by name. Everything else goes by MARIONETTE_SESSION and MARIONETTE_MAX_BLOCK_SECONDS, which any agent, script
 * or person can set.
 */
public enum AgentHost {

    /**
     * Claude Code. It stops waiting for a shell call at a timeout of 120 seconds, unless BASH_DEFAULT_TIMEOUT_MS sets
     * another or the call asks for more (600 at most), which a command can't see.
     */
    CLAUDE_CODE("Claude", "CLAUDE_CODE_SESSION_ID") {

        @Override
        public long callLimitMs(Map<String, String> env) {
            try {
                String set = env.get("BASH_DEFAULT_TIMEOUT_MS");
                if (set != null) return Math.min(600_000, Long.parseLong(set.trim()));
            } catch (NumberFormatException e) {
                // Not a number, so its own default
            }
            return 120_000;
        }

        @Override
        boolean runs(Map<String, String> env) {
            return env.containsKey("CLAUDECODE") || super.runs(env);
        }
    },

    /** Anyone else, a person at a terminal included. */
    OTHER("Agent", null);

    /** What a window title calls it. */
    public final String title;
    private final String sessionEnv;

    AgentHost(String title, String sessionEnv) {
        this.title = title;
        this.sessionEnv = sessionEnv;
    }

    public static AgentHost of(Map<String, String> env) {
        for (AgentHost host : values()) {
            if (host.runs(env)) return host;
        }
        return OTHER;
    }

    /** The session id the program gives its commands by itself, or null when it gives none. */
    public static String session(Map<String, String> env) {
        String variable = of(env).sessionEnv;
        String value = variable == null ? null : env.get(variable);
        return value == null || value.trim()
            .isEmpty() ? null : value.trim();
    }

    /** How long it waits for one shell call before giving up on it, or 0 when that isn't known. */
    public long callLimitMs(Map<String, String> env) {
        return 0;
    }

    boolean runs(Map<String, String> env) {
        return sessionEnv != null && env.containsKey(sessionEnv);
    }
}
