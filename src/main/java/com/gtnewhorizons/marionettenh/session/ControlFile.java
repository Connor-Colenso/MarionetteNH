package com.gtnewhorizons.marionettenh.session;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.util.Json;

/** The file a running game writes so a CLI on the same machine can find its port and token. */
public final class ControlFile {

    public static final String RELATIVE_PATH = "marionette/control.json";

    public final int port;
    public final String token;
    public final File gameDir;
    /** The game's process, so a hung game can still be killed. -1 if the file doesn't say. */
    public final long pid;

    public ControlFile(int port, String token, File gameDir) {
        this(port, token, gameDir, currentPid());
    }

    private ControlFile(int port, String token, File gameDir, long pid) {
        this.port = port;
        this.token = token;
        this.gameDir = gameDir;
        this.pid = pid;
    }

    private static long currentPid() {
        String name = ManagementFactory.getRuntimeMXBean()
            .getName();
        int at = name.indexOf('@');
        try {
            return Long.parseLong(at < 0 ? name : name.substring(0, at));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static File location(File gameDir) {
        return new File(gameDir, RELATIVE_PATH);
    }

    public void write() throws IOException {
        File file = location(gameDir);
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("could not create " + parent);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("port", (long) port);
        json.put("token", token);
        json.put("gameDir", gameDir.getAbsolutePath());
        json.put("pid", pid);
        File temp = new File(parent, "control.json.tmp");
        // The token is effectively the power to run commands as this user, so keep it owner-only where the OS allows.
        temp.delete();
        temp.createNewFile();
        temp.setReadable(false, false);
        temp.setWritable(false, false);
        temp.setReadable(true, true);
        temp.setWritable(true, true);
        Files.write(
            temp.toPath(),
            Json.write(json)
                .getBytes(StandardCharsets.UTF_8));
        Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    @SuppressWarnings("unchecked")
    public static ControlFile read(File file) throws IOException {
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        Map<String, Object> json = (Map<String, Object>) Json.parse(text);
        Object pid = json.get("pid");
        return new ControlFile(
            ((Number) json.get("port")).intValue(),
            (String) json.get("token"),
            new File((String) json.get("gameDir")),
            pid instanceof Number ? ((Number) pid).longValue() : -1);
    }
}
