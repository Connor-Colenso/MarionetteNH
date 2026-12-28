package com.gtnewhorizons.marionettenh.session;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.util.Json;

/**
 * marionette/owner.json, which session a game belongs to. launch writes it, and so does the game itself as it starts,
 * from the session in its own environment. Without that a game started by hand belonged to nobody, and nobody
 * remembered to stop it.
 */
public final class OwnerFile {

    public static final String RELATIVE_PATH = "marionette/owner.json";
    public static final String SESSION_ENV = "MARIONETTE_SESSION";
    public static final String CLAUDE_SESSION_ENV = "CLAUDE_CODE_SESSION_ID";
    /** launch sets this for the game it starts, so the game can tell it wasn't started by hand. */
    public static final String LAUNCHED_ENV = "MARIONETTE_LAUNCHED";

    private OwnerFile() {}

    public static File location(File gameDir) {
        return new File(gameDir, RELATIVE_PATH);
    }

    /** The session an environment names, or null for a person at a terminal. */
    public static String session(Map<String, String> env) {
        String named = value(env, SESSION_ENV);
        return named != null ? named : value(env, CLAUDE_SESSION_ENV);
    }

    private static String value(Map<String, String> env, String name) {
        String value = env.get(name);
        return value == null || value.trim()
            .isEmpty() ? null : value.trim();
    }

    /**
     * Called by the game once its control socket is open. Returns the session it belongs to, null when none started it.
     * A launch writes the same owner again when it sees the game is up, unless it was killed or ran out of time first,
     * which used to leave the game ownerless too.
     */
    public static String claimForGame(File gameDir, Map<String, String> env, long pid) {
        String session = session(env);
        if (session == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("session", session);
        json.put("launcherPid", -1L);
        json.put("launching", Boolean.FALSE);
        json.put("gamePid", pid);
        json.put("since", System.currentTimeMillis());
        if (!"true".equals(env.get(LAUNCHED_ENV))) {
            json.put("byHand", Boolean.TRUE);
            // A script that names its session for the CLI often forgets to for a plain java command
            String claude = value(env, CLAUDE_SESSION_ENV);
            if (claude != null) json.put("claudeSession", claude);
        }
        try {
            write(gameDir, json);
        } catch (IOException e) {
            // Ownerless then, as it was before
        }
        return session;
    }

    public static void write(File gameDir, Map<String, Object> json) throws IOException {
        File file = location(gameDir);
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("could not create " + parent);
        File temp = new File(parent, "owner.json.tmp");
        Files.write(
            temp.toPath(),
            Json.write(json)
                .getBytes(StandardCharsets.UTF_8));
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
