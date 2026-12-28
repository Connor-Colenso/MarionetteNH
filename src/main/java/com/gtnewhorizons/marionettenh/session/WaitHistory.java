package com.gtnewhorizons.marionettenh.session;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.util.Json;

/**
 * How long waits have taken before in a game folder, so a timeout can say whether it was a hang or just slower than
 * the wait allowed. A world load that usually takes 90 seconds looks hung at 60. No game classes.
 */
public final class WaitHistory {

    private static final int KEEP = 10;

    private WaitHistory() {}

    /** Which wait this is, so a screen wait and a world wait don't share a history. */
    public static String key(Map<String, Object> args) {
        for (String name : new String[] { "ready", "screen", "world", "ticks", "event", "item", "log", "peek" }) {
            Object value = args.get(name);
            if (value != null) return name + ":" + value;
        }
        return "other";
    }

    static File file(File gameDir) {
        return new File(new File(gameDir, "marionette"), "wait-history.json");
    }

    public static synchronized void record(File gameDir, String key, long ms) {
        File file = file(gameDir);
        Map<String, Object> all = read(file);
        List<Object> times = all.get(key) instanceof List ? new ArrayList<>((List<?>) all.get(key)) : new ArrayList<>();
        times.add(ms);
        while (times.size() > KEEP) times.remove(0);
        all.put(key, times);
        try {
            file.getParentFile()
                .mkdirs();
            Files.write(
                file.toPath(),
                Json.write(all)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Only ever a hint, never worth failing a command over.
        }
    }

    /** The median of the last few, or null when this has never finished here. */
    public static synchronized Long usualMs(File gameDir, String key) {
        Object raw = read(file(gameDir)).get(key);
        if (!(raw instanceof List) || ((List<?>) raw).isEmpty()) return null;
        List<Long> times = new ArrayList<>();
        for (Object value : (List<?>) raw) {
            if (value instanceof Number) times.add(((Number) value).longValue());
        }
        if (times.isEmpty()) return null;
        Collections.sort(times);
        return times.get(times.size() / 2);
    }

    /** ", it usually takes about 12.3s here" or nothing. */
    public static String hint(File gameDir, String key) {
        Long usual = usualMs(gameDir, key);
        return usual == null ? "" : ", it usually takes about " + Math.round(usual / 100.0) / 10.0 + "s here";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> read(File file) {
        if (!file.isFile()) return new LinkedHashMap<>();
        try {
            Object parsed = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            if (parsed instanceof Map) return new LinkedHashMap<>((Map<String, Object>) parsed);
        } catch (IOException | RuntimeException e) {
            // A broken file just means no history.
        }
        return new LinkedHashMap<>();
    }
}
