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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ControlFile;
import com.gtnewhorizons.marionettenh.command.Json;

/** One attached session with a running game. */
final class Connection implements Closeable {

    private final Socket socket;
    private final OutputStream out;
    private final BufferedReader in;
    private final String token;
    private long nextId = 1;
    private final List<Object> alerts = new ArrayList<>();
    private boolean leaveAlerts;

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
        if (leaveAlerts) request.put("alerts", false);
        out.write((Json.write(request) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        long wait = Math.max(timeoutMs, CommandTable.ownWaitMs(args));
        socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, wait + 15_000));
        String line = in.readLine();
        if (line == null) throw new IOException("the game closed the connection");
        Map<String, Object> reply = (Map<String, Object>) Json.parse(line);
        Object carried = reply.get("alerts");
        if (carried instanceof List) alerts.addAll((List<?>) carried);
        return reply;
    }

    /**
     * Asks the game to keep its alerts for the session driving it. For a connection that only watches, which would
     * otherwise take them from the replies they are meant for.
     */
    Connection leaveAlerts() {
        leaveAlerts = true;
        return this;
    }

    /**
     * Every alert the replies on this connection carried. The game hands each one out once, so a caller that keeps a
     * reply to itself passes these on.
     */
    List<Object> alerts() {
        return alerts;
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }

    private static final String[] USUAL_DIRS = { ".", "run/client", "run/fullpack/Client" };

    /**
     * Finds the game: --dir, then MARIONETTE_DIR, then a game this session launched in or next to the usual places
     * under the current folder, then the newest game in the usual places that no other session holds.
     */
    static File findGameDir(String explicit) {
        if (explicit != null) return new File(MsysPaths.toNative(explicit));
        String env = System.getenv("MARIONETTE_DIR");
        if (env != null && !env.isEmpty()) return new File(MsysPaths.toNative(env));
        String caller = Owners.caller();
        File own = Owners.ownedBy(caller, USUAL_DIRS);
        if (own != null) return own;
        File newest = null;
        for (String candidate : USUAL_DIRS) {
            File dir = new File(candidate);
            if (Owners.heldByOther(dir, caller)) continue;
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
