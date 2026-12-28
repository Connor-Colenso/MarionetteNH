package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Json;
import com.gtnewhorizons.marionettenh.server.ControlServer;
import com.gtnewhorizons.marionettenh.server.Dispatcher;

@Timeout(40)
class MonitorTest {

    @TempDir
    File dir;
    private final List<Map<String, Object>> lines = Collections.synchronizedList(new ArrayList<>());

    /** Stands in for a launch: its JVM is the pid the claim names. */
    public static void main(String[] args) throws Exception {
        System.out.println(Owners.currentPid());
        Thread.sleep(60_000);
    }

    private CompletableFuture<Void> monitor(String... args) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i += 2) raw.put(args[i], args[i + 1]);
        return CompletableFuture.runAsync(() -> {
            try {
                Monitor.run(
                    CommandTable.get("monitor")
                        .validate(raw),
                    dir,
                    lines::add);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private Map<String, Object> waitFor(String type) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            synchronized (lines) {
                for (Map<String, Object> line : lines) if (type.equals(line.get("type"))) return line;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no " + type + " line in " + lines);
    }

    @Test
    void aLaunchThatDiesBeforeItsGameIsUpIsSaidSo() throws Exception {
        boolean windows = File.separatorChar == '\\';
        Process launch = new ProcessBuilder(
            new File(System.getProperty("java.home"), windows ? "bin/java.exe" : "bin/java").getPath(),
            "-cp",
            System.getProperty("java.class.path"),
            MonitorTest.class.getName()).start();
        try {
            long pid = Long.parseLong(
                new java.io.BufferedReader(new java.io.InputStreamReader(launch.getInputStream())).readLine());
            Map<String, Object> claim = new LinkedHashMap<>();
            claim.put("session", "s");
            claim.put("launching", true);
            claim.put("launcherPid", pid);
            File owner = Owners.location(dir);
            owner.getParentFile()
                .mkdirs();
            Files.write(
                owner.toPath(),
                Json.write(claim)
                    .getBytes(StandardCharsets.UTF_8));
            Files.write(
                new File(owner.getParentFile(), "launch.log").toPath(),
                "No available video device\n".getBytes(StandardCharsets.UTF_8));
            CompletableFuture<Void> run = monitor("until", "exited", "timeout", "20");
            waitFor("waiting");
            Thread.sleep(2_500);
            assertTrue(!run.isDone(), "still loading: " + lines);
            launch.destroyForcibly()
                .waitFor();
            run.get(10, TimeUnit.SECONDS);
            Map<String, Object> exited = waitFor("exited");
            assertTrue(
                String.valueOf(exited.get("logTail"))
                    .contains("video device"),
                exited.toString());
        } finally {
            launch.destroyForcibly();
        }
    }

    @Test
    void aGameNobodyUsesIsSaidOnceAndNotWhileSomeonePlays() throws Exception {
        AtomicBoolean locked = new AtomicBoolean(false);
        Map<String, Dispatcher.Handler> handlers = new LinkedHashMap<>();
        handlers.put("state", args -> Collections.singletonMap("eventCursor", 0L));
        handlers.put("events", args -> Collections.singletonMap("events", new ArrayList<>()));
        Dispatcher dispatcher = new Dispatcher(handlers);
        Supplier<Map<String, Object>> hello = () -> {
            Map<String, Object> out = new LinkedHashMap<>();
            Map<String, Object> idle = new LinkedHashMap<>();
            idle.put("idleSeconds", 90L);
            out.put("clientThreadRunning", true);
            out.put("lastFrameMsAgo", 0L);
            out.put("inputLocked", locked.get());
            out.put("idle", idle);
            return out;
        };
        Thread pump = new Thread(() -> {
            while (!Thread.interrupted()) {
                dispatcher.pump(Dispatcher.Phase.CLIENT_END);
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        pump.setDaemon(true);
        pump.start();
        ControlServer server = new ControlServer(dispatcher, hello, dir);
        server.start(0);
        try {
            CompletableFuture<Void> run = monitor("timeout", "6");
            Thread.sleep(2_000);
            assertTrue(
                lines.stream()
                    .noneMatch(line -> "idle".equals(line.get("type"))),
                "someone may be playing: " + lines);
            locked.set(true);
            assertEquals(90L, ((Number) waitFor("idle").get("idleSeconds")).longValue());
            run.get(10, TimeUnit.SECONDS);
            assertEquals(
                1,
                lines.stream()
                    .filter(line -> "idle".equals(line.get("type")))
                    .count());
        } finally {
            pump.interrupt();
            server.stop();
        }
    }
}
