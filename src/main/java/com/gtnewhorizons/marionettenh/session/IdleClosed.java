package com.gtnewhorizons.marionettenh.session;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.Durations;
import com.gtnewhorizons.marionettenh.util.Json;

/**
 * The note a game leaves when it closes itself for being idle, so the next command into that folder says so instead of
 * only that nothing is running, which reads like a crash.
 */
public final class IdleClosed {

    private IdleClosed() {}

    static File location(File gameDir) {
        return new File(gameDir, "marionette/idle-closed.json");
    }

    public static void write(File gameDir, long idleMs) {
        try {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("at", System.currentTimeMillis());
            json.put("idleMs", idleMs);
            Files.write(
                location(gameDir).toPath(),
                Json.write(json)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Only a nicer message lost
        }
    }

    /** Called as a game starts: whatever closed the last one says nothing about this one. */
    public static void clear(File gameDir) {
        location(gameDir).delete();
    }

    /** What to add to a "nothing is running" message, or null when the last game there ended some other way. */
    public static String describe(File gameDir) {
        File file = location(gameDir);
        if (!file.isFile()) return null;
        try {
            Object parsed = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            if (!(parsed instanceof Map<?, ?>json) || !(json.get("at") instanceof Number at)
                || !(json.get("idleMs") instanceof Number idle)) return null;
            return "it saved and closed itself at "
                + new SimpleDateFormat("HH:mm 'on' d MMM", java.util.Locale.UK).format(new Date(at.longValue()))
                + " after "
                + Durations.format(idle.longValue())
                + " with nothing using it. launch --replay starts it again, and keep --for 3h (or launch --keep 3h)"
                + " holds one open";
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
