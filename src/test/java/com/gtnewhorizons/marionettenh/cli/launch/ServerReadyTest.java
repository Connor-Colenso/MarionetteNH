package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.session.ControlFile;
import com.gtnewhorizons.marionettenh.util.Json;

/**
 * A dedicated server says serverThreadRunning in hello, not clientThreadRunning. The ready wait used to look only at
 * the client field, so launch and wait-for --ready never asked a running server whether it was ready.
 */
class ServerReadyTest {

    @TempDir
    Path dir;

    @Test
    void eitherThreadFieldCounts() {
        Map<String, Object> client = new LinkedHashMap<>();
        client.put("clientThreadRunning", true);
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("side", "server");
        server.put("serverThreadRunning", true);
        Map<String, Object> loading = new LinkedHashMap<>();
        loading.put("serverThreadRunning", false);
        assertTrue(Launcher.gameThreadRunning(client));
        assertTrue(Launcher.gameThreadRunning(server));
        assertFalse(Launcher.gameThreadRunning(loading));
        assertFalse(Launcher.gameThreadRunning(null));
    }

    @Test
    void aRunningDedicatedServerIsReady() throws Exception {
        File gameDir = dir.toFile();
        List<String> asked = new ArrayList<>();
        try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread game = new Thread(() -> serve(socket, asked));
            game.setDaemon(true);
            game.start();
            new ControlFile(socket.getLocalPort(), "token", gameDir).write();

            long started = System.currentTimeMillis();
            Map<String, Object> reply = Launcher.waitReady(gameDir, started + 10_000, null);
            long took = System.currentTimeMillis() - started;

            assertEquals(Boolean.TRUE, reply.get("ok"), String.valueOf(reply));
            assertTrue(took < 5_000, "took " + took);
            synchronized (asked) {
                assertTrue(asked.contains("wait-for"), "it asked the server, not just hello: " + asked);
            }
        }
    }

    /** Answers like a loaded dedicated server: hello with serverThreadRunning, wait-for matched at once. */
    @SuppressWarnings("unchecked")
    private static void serve(ServerSocket server, List<String> asked) {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = s.getOutputStream();
                String line;
                while ((line = in.readLine()) != null) {
                    Map<String, Object> request = (Map<String, Object>) Json.parse(line);
                    String cmd = (String) request.get("cmd");
                    synchronized (asked) {
                        asked.add(cmd);
                    }
                    Map<String, Object> result = new LinkedHashMap<>();
                    if ("hello".equals(cmd)) {
                        result.put("side", "server");
                        result.put("serverThreadRunning", true);
                        result.put("lastTickMsAgo", 10L);
                    } else {
                        result.put("matched", true);
                    }
                    Map<String, Object> reply = new LinkedHashMap<>();
                    reply.put("id", request.get("id"));
                    reply.put("ok", true);
                    reply.put("result", result);
                    out.write((Json.write(reply) + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            } catch (Exception ignored) {}
        }
    }
}
