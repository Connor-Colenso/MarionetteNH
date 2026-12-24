package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.gtnewhorizons.marionettenh.command.ControlFile;
import com.gtnewhorizons.marionettenh.command.IdleClosed;
import com.gtnewhorizons.marionettenh.command.LogReader;

/**
 * monitor: one JSON line for each thing worth knowing about a game, the moment it happens. Made for Claude Code's
 * Monitor tool, which turns each line into a notification, or for a background run with --until that ends on the first
 * trouble. It only reads: hello and events on its own connection, the crash-reports folder and, with --log, the log.
 * Its requests ask the game to leave alerts alone, so monitoring never takes them from whoever drives the game.
 */
final class Monitor {

    /** Event log types passed on as they are. The rest (clicks, chat, every screen) would bury them. */
    static final Set<String> GAME_EVENTS = new HashSet<>(
        Arrays.asList("trouble", "world_load", "world_unload", "connected", "disconnected"));
    /** Types --until can stop at. */
    static final Set<String> TYPES = new HashSet<>(
        Arrays.asList(
            "trouble",
            "ready",
            "world_load",
            "world_unload",
            "connected",
            "disconnected",
            "crash_report",
            "stalled",
            "closing_soon",
            "log",
            "exited"));

    private static final long POLL_MS = 500;
    private static final long STALL_MS = 10_000;
    /** How long the game has to stay unreachable before it counts as gone. */
    private static final long GONE_MS = 5_000;
    private static final int LOG_READ_LIMIT = 1 << 20;

    private final File gameDir;
    private final Consumer<Map<String, Object>> sink;
    private final Set<String> until;
    private final Set<String> passOn = new HashSet<>(GAME_EVENTS);
    private final Pattern logPattern;
    private final long started = System.currentTimeMillis();
    private int lines;
    private String stoppedBy;

    private Connection connection;
    private boolean everConnected;
    private long unreachableSince;
    private boolean saidWaiting;
    private boolean running;
    private boolean stalled;
    private boolean saidClosing;
    private long cursor = -1;
    private long crashSeen;
    private long logOffset = -1;
    private String logPartial = "";

    private Monitor(File gameDir, Map<String, Object> args, Consumer<Map<String, Object>> sink) {
        this.gameDir = gameDir;
        this.sink = sink;
        until = split((String) args.get("until"));
        passOn.addAll(split((String) args.get("events")));
        String log = (String) args.get("log");
        logPattern = log == null ? null : Pattern.compile(log);
        File newest = LogReader.newestCrashReport(gameDir);
        crashSeen = newest == null ? 0 : newest.lastModified();
    }

    /**
     * Runs until an --until type is seen, the game goes away or the timeout passes. Lines go to sink as they happen,
     * or into the result's lines when sink is null (MCP, which can't take a stream).
     */
    static Map<String, Object> run(Map<String, Object> args, File gameDir, Consumer<Map<String, Object>> sink)
        throws InterruptedException {
        Set<String> until = split((String) args.get("until"));
        for (String type : until) {
            if (!TYPES.contains(type)) {
                return Launcher.failure("bad_args", "can't stop at " + type + ", it is one of " + TYPES);
            }
        }
        if (args.get("log") != null) {
            try {
                Pattern.compile((String) args.get("log"));
            } catch (PatternSyntaxException e) {
                return Launcher.failure("bad_args", "bad log regex: " + e.getDescription());
            }
        }
        List<Object> collected = sink == null ? new ArrayList<>() : null;
        Monitor monitor = new Monitor(gameDir, args, sink != null ? sink : collected::add);
        double timeout = ((Number) args.get("timeout")).doubleValue();
        long deadline = timeout <= 0 ? Long.MAX_VALUE : monitor.started + (long) (timeout * 1000);
        try {
            monitor.loop(deadline);
        } finally {
            monitor.disconnect();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stopped", monitor.stoppedBy);
        result.put("lines", (long) monitor.lines);
        result.put("seconds", (System.currentTimeMillis() - monitor.started) / 1000.0);
        if (collected != null) result.put("events", collected);
        return Launcher.success(result);
    }

    private void loop(long deadline) throws InterruptedException {
        Map<String, Object> first = line("monitoring");
        first.put("gameDir", gameDir.getPath());
        if (!until.isEmpty()) first.put("until", new ArrayList<>(until));
        emit(first);
        while (stoppedBy == null) {
            if (System.currentTimeMillis() >= deadline) {
                stoppedBy = "timeout";
                break;
            }
            pollGame();
            if (stoppedBy == null) pollCrashReports();
            if (stoppedBy == null && logPattern != null) pollLog();
            if (stoppedBy == null) Thread.sleep(POLL_MS);
        }
    }

    // ---- the game ----

    private void pollGame() {
        try {
            if (connection == null) {
                ControlFile control = Targets.readControl(gameDir);
                if (control == null) throw new IOException("the game closed");
                connection = new Connection(control).leaveAlerts();
            }
            Map<String, Object> hello = connection.call("hello", new LinkedHashMap<String, Object>(), 5_000);
            if (!Boolean.TRUE.equals(hello.get("ok"))) throw new IOException(String.valueOf(hello.get("error")));
            unreachableSince = 0;
            Map<?, ?> state = (Map<?, ?>) hello.get("result");
            if (!everConnected) {
                everConnected = true;
                Map<String, Object> found = line("connected_to_game");
                found.put("pid", state.get("pid"));
                found.put("label", state.get("label"));
                found.put("loaded", Launcher.gameThreadRunning(state));
                if (state.get("trouble") != null) found.put("trouble", state.get("trouble"));
                emit(found);
                // Loaded already: only what happens from now on. Still loading: everything once it is up.
                if (Launcher.gameThreadRunning(state)) {
                    running = true;
                    cursor = eventCursor();
                }
            }
            boolean nowRunning = Launcher.gameThreadRunning(state);
            if (nowRunning && !running) {
                running = true;
                Map<String, Object> ready = line("ready");
                ready.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
                emit(ready);
                if (stoppedBy != null) return;
                cursor = 0;
            }
            if (!running) return;
            long frameAge = state.get("lastFrameMsAgo") instanceof Number
                ? ((Number) state.get("lastFrameMsAgo")).longValue()
                : 0;
            if (frameAge > STALL_MS && !stalled) {
                stalled = true;
                Map<String, Object> stall = line("stalled");
                stall.put("lastFrameMsAgo", frameAge);
                if (state.get("clientThreadStack") != null)
                    stall.put("clientThreadStack", state.get("clientThreadStack"));
                emit(stall);
                return;
            }
            if (frameAge <= STALL_MS && stalled) {
                stalled = false;
                emit(line("recovered"));
            }
            sayClosingSoon(state.get("idle"));
            // events runs on the client thread, so not while it is stuck
            if (!stalled && stoppedBy == null) pollEvents();
        } catch (IOException | RuntimeException e) {
            disconnect();
            unreachable(e);
        }
    }

    /** Once each time an idle game starts counting down, so a long test nobody sends commands to can keep it. */
    private void sayClosingSoon(Object idle) {
        boolean soon = idle instanceof Map<?, ?>timer && Boolean.TRUE.equals(timer.get("closingSoon"));
        if (soon && !saidClosing) {
            Map<String, Object> closing = line("closing_soon");
            closing.put("closesInSeconds", ((Map<?, ?>) idle).get("closesInSeconds"));
            closing.put("hint", "nothing is using this game. keep --for 1h holds it open, monitoring it doesn't");
            emit(closing);
        }
        saidClosing = soon;
    }

    private long eventCursor() throws IOException {
        Map<String, Object> args = new LinkedHashMap<>();
        Map<String, Object> reply = connection.call("state", args, 5_000);
        if (!Boolean.TRUE.equals(reply.get("ok"))) return 0;
        Object cursor = ((Map<?, ?>) reply.get("result")).get("eventCursor");
        return cursor instanceof Number ? ((Number) cursor).longValue() : 0;
    }

    @SuppressWarnings("unchecked")
    private void pollEvents() throws IOException {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("since", Math.max(0, cursor));
        args.put("limit", 200L);
        Map<String, Object> reply = connection.call("events", args, 5_000);
        if (!Boolean.TRUE.equals(reply.get("ok"))) return;
        Map<String, Object> result = (Map<String, Object>) reply.get("result");
        for (Object item : (List<Object>) result.get("events")) {
            Map<String, Object> event = (Map<String, Object>) item;
            String type = String.valueOf(event.get("type"));
            if (!passOn.contains(type)) continue;
            Map<String, Object> out = line(type);
            out.put("seq", event.get("seq"));
            out.put("timeMs", event.get("timeMs"));
            if (event.get("data") instanceof Map) {
                for (Map.Entry<String, Object> entry : ((Map<String, Object>) event.get("data")).entrySet()) {
                    out.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }
            emit(out);
            if (stoppedBy != null) break;
        }
        Object next = result.get("next");
        if (next instanceof Number) cursor = ((Number) next).longValue();
    }

    private void unreachable(Exception why) {
        long now = System.currentTimeMillis();
        if (!everConnected) {
            if (!saidWaiting) {
                saidWaiting = true;
                Map<String, Object> waiting = line("waiting");
                waiting.put("why", "no game listening in " + gameDir + " yet");
                emit(waiting);
            }
            return;
        }
        if (unreachableSince == 0) unreachableSince = now;
        if (now - unreachableSince < GONE_MS) return;
        Map<String, Object> exited = line("exited");
        String idle = IdleClosed.describe(gameDir);
        exited.put("why", idle != null ? idle : String.valueOf(why.getMessage()));
        File newest = LogReader.newestCrashReport(gameDir);
        if (newest != null && newest.lastModified() >= started) exited.put("crashReport", newest.getPath());
        emit(exited);
        stoppedBy = "exited";
    }

    private void disconnect() {
        if (connection == null) return;
        try {
            connection.close();
        } catch (IOException e) {
            // going anyway
        }
        connection = null;
    }

    // ---- files ----

    private void pollCrashReports() {
        File newest = LogReader.newestCrashReport(gameDir);
        if (newest == null || newest.lastModified() <= crashSeen) return;
        crashSeen = newest.lastModified();
        Map<String, Object> report = line("crash_report");
        report.put("path", newest.getPath());
        emit(report);
    }

    /** Every new line of the FML log, which has all mods' lines, that matches --log. */
    private void pollLog() {
        File log = LogReader.liveLogs(gameDir)
            .get(0);
        if (!log.isFile()) return;
        try (RandomAccessFile in = new RandomAccessFile(log, "r")) {
            long length = in.length();
            // From now on only, and from the top again when the game starts a fresh log
            if (logOffset < 0 || length < logOffset) {
                logOffset = logOffset < 0 ? length : 0;
                logPartial = "";
            }
            if (length == logOffset) return;
            int size = (int) Math.min(LOG_READ_LIMIT, length - logOffset);
            byte[] bytes = new byte[size];
            in.seek(logOffset);
            in.readFully(bytes);
            logOffset += size;
            String[] split = (logPartial + new String(bytes, StandardCharsets.ISO_8859_1)).split("\r?\n", -1);
            logPartial = split[split.length - 1];
            for (int i = 0; i < split.length - 1 && stoppedBy == null; i++) {
                if (!logPattern.matcher(split[i])
                    .find()) continue;
                Map<String, Object> matched = line("log");
                matched.put("line", split[i]);
                emit(matched);
            }
        } catch (IOException e) {
            // Rotating at startup, the next poll reads it.
        }
    }

    // ---- output ----

    private static Map<String, Object> line(String type) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        return out;
    }

    private void emit(Map<String, Object> line) {
        line.putIfAbsent("atSeconds", (System.currentTimeMillis() - started) / 1000.0);
        lines++;
        sink.accept(line);
        if (until.contains(String.valueOf(line.get("type")))) stoppedBy = String.valueOf(line.get("type"));
    }

    static Set<String> split(String list) {
        Set<String> out = new HashSet<>();
        if (list == null) return out;
        for (String part : list.split(",")) {
            if (!part.trim()
                .isEmpty())
                out.add(
                    part.trim()
                        .toLowerCase());
        }
        return out;
    }
}
