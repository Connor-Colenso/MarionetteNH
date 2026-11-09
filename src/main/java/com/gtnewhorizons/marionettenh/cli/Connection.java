package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ControlFile;
import com.gtnewhorizons.marionettenh.command.Json;

/** One attached session with a running game. */
final class Connection implements Closeable {

    private final Socket socket;
    private final OutputStream out;
    private final BufferedReader in;
    private final String token;
    private long nextId = 1;

    Connection(ControlFile control) throws IOException {
        token = control.token;
        socket = new Socket(InetAddress.getLoopbackAddress(), control.port);
        socket.setTcpNoDelay(true);
        out = socket.getOutputStream();
        in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    /** Sends a command and blocks for the reply. The socket read timeout backs up the server's own timeout. */
    @SuppressWarnings("unchecked")
    Map<String, Object> call(String command, Map<String, Object> args, long timeoutMs) throws IOException {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("id", nextId++);
        request.put("token", token);
        request.put("cmd", command);
        request.put("args", args);
        request.put("timeoutMs", timeoutMs);
        out.write((Json.write(request) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        long ownTimeout = 0;
        Object own = args.get("timeout");
        if (own instanceof Number) ownTimeout = (long) (((Number) own).doubleValue() * 1000);
        socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, Math.max(timeoutMs, ownTimeout) + 15_000));
        String line = in.readLine();
        if (line == null) throw new IOException("the game closed the connection");
        return (Map<String, Object>) Json.parse(line);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }

    /** Finds the game: --dir, then MARIONETTE_DIR, then the usual places under the current folder. */
    static File findGameDir(String explicit) {
        if (explicit != null) return new File(explicit);
        String env = System.getenv("MARIONETTE_DIR");
        if (env != null && !env.isEmpty()) return new File(env);
        File newest = null;
        for (String candidate : new String[] { ".", "run/client", "run/fullpack/Client" }) {
            File dir = new File(candidate);
            File control = ControlFile.location(dir);
            if (control.isFile() && (newest == null || control.lastModified() > ControlFile.location(newest)
                .lastModified())) {
                newest = dir;
            }
        }
        if (newest != null) return newest;
        for (String candidate : new String[] { "run/client", "run/fullpack/Client" }) {
            if (new File(candidate, "logs").isDirectory()) return new File(candidate);
        }
        return new File(".");
    }
}
