package com.gtnewhorizons.marionettenh.session;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.util.Json;

/**
 * Every running game with Marionette in it, one small file each in the user's home folder, so the games command can
 * list them all whichever project or folder they were started from. The game writes its own, so one started by hand
 * is there too.
 */
public final class GameRegistry {

    /** Another folder to keep them in, for tests. */
    public static final String FOLDER_PROPERTY = "marionette.registry";

    /** What the game wrote about itself. */
    public static final class Entry {

        public final long pid;
        public final File gameDir;
        public final long started;
        public final File file;

        Entry(long pid, File gameDir, long started, File file) {
            this.pid = pid;
            this.gameDir = gameDir;
            this.started = started;
            this.file = file;
        }
    }

    private GameRegistry() {}

    public static File folder() {
        String set = System.getProperty(FOLDER_PROPERTY);
        if (set != null && !set.isEmpty()) return new File(set);
        return new File(new File(System.getProperty("user.home"), ".marionette"), "games");
    }

    /** Called by the game once its control socket is open. Its file goes again when the JVM shuts down. */
    public static void register(File gameDir, long pid) {
        try {
            File file = write(
                gameDir,
                pid,
                ManagementFactory.getRuntimeMXBean()
                    .getStartTime());
            Runtime.getRuntime()
                .addShutdownHook(new Thread(file::delete, "Marionette-unregister"));
        } catch (IOException | RuntimeException e) {
            // Only the games list goes without, never worth failing the game over
        }
    }

    static File write(File gameDir, long pid, long started) throws IOException {
        File folder = folder();
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IOException("could not create " + folder);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("pid", pid);
        json.put("gameDir", gameDir.getAbsolutePath());
        json.put("started", started);
        File file = new File(folder, pid + ".json");
        File temp = new File(folder, pid + ".json.tmp");
        Files.write(
            temp.toPath(),
            Json.write(json)
                .getBytes(StandardCharsets.UTF_8));
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return file;
    }

    /** Everything on file, games that were killed and never cleared theirs up included. */
    public static List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        File[] files = folder().listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return out;
        Arrays.sort(files);
        for (File file : files) {
            try {
                Object parsed = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                if (parsed instanceof Map<?, ?>json && json.get("pid") instanceof Number pid
                    && json.get("gameDir") instanceof String gameDir) {
                    long started = json.get("started") instanceof Number at ? at.longValue() : 0;
                    out.add(new Entry(pid.longValue(), new File(gameDir), started, file));
                }
            } catch (IOException | RuntimeException e) {
                // Being written or deleted right now
            }
        }
        return out;
    }
}
