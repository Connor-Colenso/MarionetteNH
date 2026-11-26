package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ControlFile;

/** Commands the CLI answers itself, because the game isn't there yet or is about to go away. */
final class Launcher {

    private static final long POLL_MS = 50;
    private static final long PROCESS_POLL_MS = 150;
    private static final int LOG_TAIL_LINES = 40;
    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");

    private Launcher() {}

    static Map<String, Object> run(CommandSpec spec, Map<String, Object> args, String explicitDir)
        throws IOException, InterruptedException {
        if ("launch".equals(spec.name)) return launch(args, explicitDir);
        if ("link-scan".equals(spec.name)) return LinkScan.run(args, explicitDir);
        return stop(args, Connection.findGameDir(explicitDir));
    }

    // ---- launch ----

    private static Map<String, Object> launch(Map<String, Object> args, String explicitDir)
        throws IOException, InterruptedException {
        File project = new File(args.containsKey("project") ? MsysPaths.toNative((String) args.get("project")) : ".")
            .getCanonicalFile();
        String task = (String) args.get("task");
        String command = (String) args.get("command");
        if (command != null && explicitDir == null) {
            return failure("bad_args", "--command needs --dir so I know which game folder to watch");
        }
        File gameDir = explicitDir != null ? new File(MsysPaths.toNative(explicitDir)).getCanonicalFile()
            : gameDirFor(project, task);
        if (isUp(gameDir)) {
            if (!Boolean.TRUE.equals(args.get("restart"))) {
                return failure("already_running", "a game is already running in " + gameDir + ", use --restart");
            }
            Map<String, Object> stopArgs = new LinkedHashMap<>();
            stopArgs.put("timeout", 30L);
            Map<String, Object> stopped = stop(stopArgs, gameDir);
            if (!Boolean.TRUE.equals(stopped.get("ok"))) return stopped;
        }
        if (isServerTask(task)) acceptEula(gameDir);
        // Whatever an earlier run left aside goes back first, so the pack starts out whole.
        List<String> leftOver = ModJars.restore(gameDir);
        List<String> withoutIds = splitIds((String) args.get("without-mod"));
        List<String> setAside = new ArrayList<>();
        if (!withoutIds.isEmpty()) {
            try {
                setAside.addAll(ModJars.setAside(gameDir, withoutIds));
            } catch (IOException e) {
                return failure("mod_not_found", e.getMessage());
            }
        }

        ProcessBuilder builder = new ProcessBuilder(launchCommand(project, task, command));
        builder.directory(project);
        File log = new File(new File(gameDir, "marionette"), "launch.log");
        log.getParentFile()
            .mkdirs();
        builder.redirectErrorStream(true);
        builder.redirectOutput(log);
        builder.redirectInput(new File(WINDOWS ? "NUL" : "/dev/null"));
        Map<String, String> env = builder.environment();
        env.remove(Utf8Args.ENV);
        if (command == null) {
            File jdk = jdkForGradle(env.get("JAVA_HOME"));
            if (jdk != null) env.put("JAVA_HOME", jdk.getPath());
        }
        if (args.containsKey("jvm")) {
            String existing = env.get("JAVA_TOOL_OPTIONS");
            env.put("JAVA_TOOL_OPTIONS", (existing == null ? "" : existing + " ") + args.get("jvm"));
        }
        // Read by InputLock in the game.
        env.put(INPUT_LOCK_ENV, String.valueOf(!Boolean.FALSE.equals(args.get("input-lock"))));
        // An environment variable rather than -D, since Java 8 splits JAVA_TOOL_OPTIONS on the space in Program Files.
        env.remove(RENDERDOC_ENV);
        if (args.containsKey("renderdoc")) {
            File library = renderDocLibrary((String) args.get("renderdoc"));
            if (library == null || !library.isFile()) {
                restoreQuietly(gameDir);
                return failure(
                    "renderdoc_not_found",
                    "no RenderDoc library at " + library
                        + ", pass --renderdoc <path to renderdoc.dll or librenderdoc.so>");
            }
            env.put(RENDERDOC_ENV, library.getAbsolutePath());
        }

        long started = System.currentTimeMillis();
        long limitMs = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        long deadline = started + limitMs;
        Process process = builder.start();

        // A pack task copies the mod under test back into mods/ just before the game starts, so sweep once more then.
        Runnable sweep = withoutIds.isEmpty() ? null : new Runnable() {

            private boolean done;

            @Override
            public void run() {
                if (done || !taskStarted(log, task, command)) return;
                done = true;
                try {
                    setAside.addAll(ModJars.sweep(gameDir, withoutIds));
                } catch (IOException e) {
                    // The check after loading says if it got in anyway.
                }
            }
        };
        Map<String, Object> ready = waitReady(gameDir, deadline, process, sweep);
        if (!Boolean.TRUE.equals(ready.get("ok"))) {
            return withRestore(describeFailure(ready, process, log, gameDir), gameDir);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ready", Boolean.TRUE);
        if (!leftOver.isEmpty()) result.put("restoredMods", leftOver);
        if (!withoutIds.isEmpty()) {
            result.put("withoutMods", setAside);
            List<String> loaded = loadedMods(gameDir, withoutIds);
            if (!loaded.isEmpty()) {
                return failure(
                    "still_loaded",
                    "set the jars aside but the game still loaded " + String.join(", ", loaded)
                        + ", it may come from the classpath (a dev run) rather than mods/");
            }
        }
        result.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
        result.put("gameDir", gameDir.getPath());
        result.put("log", log.getPath());
        try (Connection connection = open(gameDir)) {
            Map<String, Object> hello = connection.call("hello", new LinkedHashMap<String, Object>(), 5_000);
            result.put("hello", hello.get("result"));
            boolean dedicated = "server".equals(((Map<?, ?>) hello.get("result")).get("side"));
            Object world = args.get("world");
            if (world != null) {
                if (dedicated) {
                    result.put("world", "ignored, a dedicated server already has its world");
                } else {
                    Map<String, Object> entered = enterWorld(connection, (String) world, deadline);
                    if (!Boolean.TRUE.equals(entered.get("ok"))) {
                        return withRestore(describeFailure(entered, process, log, gameDir), gameDir);
                    }
                    result.put("world", world);
                    result.put("inWorldSeconds", (System.currentTimeMillis() - started) / 1000.0);
                }
            }
            Object server = args.get("server");
            if (server != null) {
                if (dedicated) {
                    result.put("server", "ignored, this is the server");
                } else {
                    Map<String, Object> joined = joinServer(connection, (String) server, deadline);
                    if (!Boolean.TRUE.equals(joined.get("ok"))) {
                        return withRestore(describeFailure(joined, process, log, gameDir), gameDir);
                    }
                    result.put("server", server);
                    result.put("inWorldSeconds", (System.currentTimeMillis() - started) / 1000.0);
                }
            }
        }
        return success(result);
    }

    static final String RENDERDOC_ENV = "MARIONETTE_RENDERDOC";
    static final String INPUT_LOCK_ENV = "MARIONETTE_INPUT_LOCK";

    static File renderDocLibrary(String value) {
        if (!"true".equalsIgnoreCase(value)) return new File(MsysPaths.toNative(value));
        if (WINDOWS) {
            String programFiles = System.getenv("ProgramFiles");
            return new File(programFiles == null ? "C:\\Program Files" : programFiles, "RenderDoc\\renderdoc.dll");
        }
        for (String path : new String[] { "/usr/lib/librenderdoc.so", "/usr/lib64/librenderdoc.so",
            "/usr/local/lib/librenderdoc.so", "/usr/lib/x86_64-linux-gnu/librenderdoc.so" }) {
            if (new File(path).isFile()) return new File(path);
        }
        return null;
    }

    private static void restoreQuietly(File gameDir) {
        try {
            ModJars.restore(gameDir);
        } catch (IOException e) {
            // The next launch or stop tries again.
        }
    }

    static List<String> splitIds(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String part : raw.split(",")) {
            if (!part.trim()
                .isEmpty()) out.add(part.trim());
        }
        return out;
    }

    /** Gradle prints this line once the run task itself starts, after any pack task has finished copying jars. */
    private static boolean taskStarted(File log, String task, String command) {
        if (command != null) return true;
        try {
            String text = new String(Files.readAllBytes(log.toPath()), StandardCharsets.ISO_8859_1);
            return text.contains("> Task :" + task);
        } catch (IOException e) {
            return false;
        }
    }

    /** A failed launch with the game dead puts the jars straight back. A live game keeps them aside until stop. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withRestore(Map<String, Object> reply, File gameDir) {
        Map<String, Object> error = (Map<String, Object>) reply.get("error");
        if (error == null || !Boolean.FALSE.equals(error.get("processAlive"))) return reply;
        try {
            List<String> restored = ModJars.restore(gameDir);
            if (!restored.isEmpty() && error != null) error.put("restoredMods", restored);
        } catch (IOException e) {
            if (error != null) error.put("restoreFailed", e.toString());
        }
        return reply;
    }

    private static List<String> loadedMods(File gameDir, List<String> ids) {
        List<String> loaded = new ArrayList<>();
        try (Connection connection = open(gameDir)) {
            Map<String, Object> reply = connection.call(
                "mods",
                CommandTable.get("mods")
                    .validate(new LinkedHashMap<String, Object>()),
                30_000);
            Object result = reply.get("result");
            if (!(result instanceof Map)) return loaded;
            for (Object row : (List<?>) ((Map<?, ?>) result).get("mods")) {
                Object modid = ((Map<?, ?>) row).get("modid");
                for (String id : ids) {
                    if (id.equalsIgnoreCase(String.valueOf(modid))) loaded.add(String.valueOf(modid));
                }
            }
        } catch (IOException | RuntimeException e) {
            // Can't tell, so don't claim it loaded.
        }
        return loaded;
    }

    private static Connection open(File gameDir) throws IOException {
        return new Connection(ControlFile.read(ControlFile.location(gameDir)));
    }

    private static Map<String, Object> enterWorld(Connection connection, String name, long deadline)
        throws IOException {
        Map<String, Object> worldArgs = new LinkedHashMap<>();
        worldArgs.put("name", name);
        Map<String, Object> reply = connection.call(
            "world",
            CommandTable.get("world")
                .validate(worldArgs),
            30_000);
        if (!Boolean.TRUE.equals(reply.get("ok"))) return reply;
        Map<String, Object> inWorld = new LinkedHashMap<>();
        inWorld.put("world", Boolean.TRUE);
        inWorld.put("timeout", Math.max(1L, (deadline - System.currentTimeMillis()) / 1000));
        reply = connection.call(
            "wait-for",
            CommandTable.get("wait-for")
                .validate(inWorld),
            30_000);
        if (!Boolean.TRUE.equals(reply.get("ok"))) return reply;
        Map<String, Object> noScreen = new LinkedHashMap<>();
        noScreen.put("screen", "none");
        noScreen.put("timeout", Math.max(1L, (deadline - System.currentTimeMillis()) / 1000));
        return connection.call(
            "wait-for",
            CommandTable.get("wait-for")
                .validate(noScreen),
            30_000);
    }

    private static Map<String, Object> joinServer(Connection connection, String address, long deadline)
        throws IOException {
        Map<String, Object> connectArgs = new LinkedHashMap<>();
        connectArgs.put("address", address);
        connectArgs.put("timeout", Math.max(1L, (deadline - System.currentTimeMillis()) / 1000));
        Map<String, Object> reply = connection.call(
            "connect",
            CommandTable.get("connect")
                .validate(connectArgs),
            30_000);
        if (!Boolean.TRUE.equals(reply.get("ok"))) return reply;
        Map<String, Object> noScreen = new LinkedHashMap<>();
        noScreen.put("screen", "none");
        noScreen.put("timeout", Math.max(1L, (deadline - System.currentTimeMillis()) / 1000));
        return connection.call(
            "wait-for",
            CommandTable.get("wait-for")
                .validate(noScreen),
            30_000);
    }

    private static List<String> launchCommand(File project, String task, String command) {
        if (command != null) {
            return WINDOWS ? Arrays.asList("cmd", "/c", command) : Arrays.asList("sh", "-c", command);
        }
        List<String> out = new ArrayList<>();
        if (WINDOWS) {
            // A full path because cmd skips the current folder when NoDefaultCurrentDirectoryInExePath is set.
            out.addAll(Arrays.asList("cmd", "/c", new File(project, "gradlew.bat").getPath()));
        } else {
            out.add(new File(project, "gradlew").getPath());
        }
        out.add("--console=plain");
        // The pack's own setup rewrites eula.txt, so it needs telling through its flag as well.
        if (isServerTask(task) && task.toLowerCase()
            .contains("fullpack")) out.add("-PfullPack.acceptEula=true");
        out.add(task);
        return out;
    }

    private static boolean isServerTask(String task) {
        return task != null && task.toLowerCase()
            .contains("server");
    }

    /** The folders RetroFuturaGradle and the full pack tasks run in. */
    static File gameDirFor(File project, String task) {
        String lower = task.toLowerCase();
        if (lower.contains("fullpack")) {
            String side = lower.contains("server") ? "Server" : lower.contains("17") ? "Client17" : "Client";
            return new File(new File(new File(project, "run"), "fullpack"), side);
        }
        return new File(new File(project, "run"), lower.contains("server") ? "server" : "client");
    }

    /** Standing permission from the user, for every Minecraft mod repo. */
    private static void acceptEula(File gameDir) throws IOException {
        gameDir.mkdirs();
        Files.write(new File(gameDir, "eula.txt").toPath(), "eula=true\n".getBytes(StandardCharsets.UTF_8));
    }

    /** Gradle 9 needs Java 17 or newer and PATH often has something older. Null means leave JAVA_HOME alone. */
    static File jdkForGradle(String javaHome) {
        if (javaHome != null && majorVersion(new File(javaHome)) >= 17) return null;
        File[] installed = new File(System.getProperty("user.home"), ".gradle/jdks").listFiles(File::isDirectory);
        if (installed == null) return null;
        File best = null;
        int bestMajor = 0;
        for (File jdk : installed) {
            int major = majorVersion(jdk);
            // 21 is what this workspace's Gradle runs on, anything else 17+ is only a fallback.
            if (major == 21) return jdk;
            if (major >= 17 && (best == null || major < bestMajor)) {
                best = jdk;
                bestMajor = major;
            }
        }
        return best;
    }

    private static int majorVersion(File jdk) {
        File release = new File(jdk, "release");
        if (!release.isFile()) return 0;
        try {
            for (String line : Files.readAllLines(release.toPath(), StandardCharsets.ISO_8859_1)) {
                if (!line.startsWith("JAVA_VERSION=")) continue;
                String version = line.substring(line.indexOf('"') + 1);
                if (version.startsWith("1.")) return Integer.parseInt(version.substring(2, 3));
                int end = 0;
                while (end < version.length() && Character.isDigit(version.charAt(end))) end++;
                return end == 0 ? 0 : Integer.parseInt(version.substring(0, end));
            }
        } catch (IOException | NumberFormatException e) {
            return 0;
        }
        return 0;
    }

    // ---- attaching ----

    /** Blocks until the game says it has loaded. A dead process fails right away instead of running out the clock. */
    static Map<String, Object> waitReady(File gameDir, long deadline, Process process) throws InterruptedException {
        return waitReady(gameDir, deadline, process, null);
    }

    static Map<String, Object> waitReady(File gameDir, long deadline, Process process, Runnable eachPoll)
        throws InterruptedException {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("ready", Boolean.TRUE);
        String why = "no control file in " + gameDir;
        while (System.currentTimeMillis() < deadline) {
            if (process != null && !process.isAlive()) {
                return failure("exited", "the launch process ended before the game was ready");
            }
            if (eachPoll != null) eachPoll.run();
            File file = ControlFile.location(gameDir);
            if (file.isFile()) {
                long remainingMs = Math.max(1000, deadline - System.currentTimeMillis());
                args.put("timeout", remainingMs / 1000.0);
                try (Connection connection = new Connection(ControlFile.read(file))) {
                    Map<String, Object> reply = connection.call("wait-for", args, remainingMs);
                    if (Boolean.TRUE.equals(reply.get("ok"))) return reply;
                    Map<?, ?> error = (Map<?, ?>) reply.get("error");
                    // A token mismatch is a stale file from a game that was killed, and its replacement is on the way.
                    if (!"unauthorized".equals(error.get("code"))) return reply;
                    why = "the control file is stale";
                } catch (ConnectException e) {
                    why = "the game is not listening yet";
                } catch (IOException | RuntimeException e) {
                    // The game went away mid-wait or is still writing its file, the process check above sorts out
                    // which.
                    why = String.valueOf(e);
                }
            }
            Thread.sleep(POLL_MS);
        }
        return failure("not_running", why);
    }

    private static boolean isUp(File gameDir) {
        File file = ControlFile.location(gameDir);
        if (!file.isFile()) return false;
        try (Connection connection = new Connection(ControlFile.read(file))) {
            return Boolean.TRUE.equals(
                connection.call("hello", new LinkedHashMap<String, Object>(), 3_000)
                    .get("ok"));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static Map<String, Object> describeFailure(Map<String, Object> reply, Process process, File log,
        File gameDir) {
        Map<?, ?> error = (Map<?, ?>) reply.get("error");
        Map<String, Object> out = failure(String.valueOf(error.get("code")), String.valueOf(error.get("message")));
        Map<String, Object> detail = (Map<String, Object>) out.get("error");
        detail.put("processAlive", process.isAlive());
        if (!process.isAlive()) detail.put("exitCode", (long) process.exitValue());
        detail.put("log", log.getPath());
        detail.put("logTail", tail(log));
        File crash = newestCrash(gameDir);
        if (crash != null) detail.put("newestCrashReport", crash.getPath());
        return out;
    }

    private static List<String> tail(File log) {
        try {
            List<String> lines = Files.readAllLines(log.toPath(), StandardCharsets.ISO_8859_1);
            return new ArrayList<>(lines.subList(Math.max(0, lines.size() - LOG_TAIL_LINES), lines.size()));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    private static File newestCrash(File gameDir) {
        File[] reports = new File(gameDir, "crash-reports").listFiles();
        if (reports == null) return null;
        File newest = null;
        for (File report : reports) {
            if (newest == null || report.lastModified() > newest.lastModified()) newest = report;
        }
        return newest;
    }

    // ---- stop ----

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stop(Map<String, Object> args, File gameDir)
        throws IOException, InterruptedException {
        Map<String, Object> reply = stopGame(args, gameDir);
        // Jars set aside by launch --without-mod go back once the game is gone, and only then.
        Object result = reply.get("result");
        if (Boolean.TRUE.equals(reply.get("ok")) && result instanceof Map) {
            List<String> restored = ModJars.restore(gameDir);
            if (!restored.isEmpty()) ((Map<String, Object>) result).put("restoredMods", restored);
        }
        return reply;
    }

    private static Map<String, Object> stopGame(Map<String, Object> args, File gameDir)
        throws IOException, InterruptedException {
        long limitMs = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("gameDir", gameDir.getPath());
        long started = System.currentTimeMillis();
        if (!isUp(gameDir)) {
            // Not answering but still there, so hung. Give it the timeout in case it's only slow
            long hungPid = recordedPid(gameDir);
            if (!isJavaProcess(hungPid)) {
                result.put("stopped", Boolean.FALSE);
                result.put("reason", "nothing is listening in that folder");
                return success(result);
            }
            while (!isUp(gameDir)) {
                boolean alive = isJavaProcess(hungPid);
                if (alive && System.currentTimeMillis() - started <= limitMs) {
                    Thread.sleep(POLL_MS);
                    continue;
                }
                if (alive) kill(hungPid);
                result.put("stopped", Boolean.TRUE);
                result.put("forced", alive);
                if (alive) result.put("reason", "it stopped answering");
                result.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
                return success(result);
            }
        }
        Long pid = null;
        try (Connection connection = open(gameDir)) {
            Object raw = ((Map<?, ?>) connection.call("hello", new LinkedHashMap<String, Object>(), 3_000)
                .get("result")).get("pid");
            if (raw instanceof Number) pid = ((Number) raw).longValue();
            connection.call("quit", new LinkedHashMap<String, Object>(), 5_000);
        } catch (IOException e) {
            // Either it's already closing or the client thread is hung. Waiting below tells which.
        }
        boolean forced = false;
        while (isUp(gameDir)) {
            if (System.currentTimeMillis() - started > limitMs) {
                if (pid == null) return failure("still_running", "it did not quit and I have no pid to kill");
                kill(pid);
                forced = true;
                break;
            }
            Thread.sleep(POLL_MS);
        }
        // The socket closes well before the world has finished saving, and a relaunch can't start until the process is
        // gone.
        while (pid != null && processAlive(pid)) {
            if (System.currentTimeMillis() - started > limitMs) {
                kill(pid);
                forced = true;
                break;
            }
            Thread.sleep(PROCESS_POLL_MS);
        }
        result.put("stopped", Boolean.TRUE);
        result.put("forced", forced);
        result.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
        return success(result);
    }

    private static long recordedPid(File gameDir) {
        File file = ControlFile.location(gameDir);
        if (!file.isFile()) return -1;
        try {
            return ControlFile.read(file).pid;
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    // A stale control file's pid can belong to something else by now, so only ever touch a JVM
    private static boolean isJavaProcess(long pid) throws IOException, InterruptedException {
        if (pid <= 0) return false;
        ProcessBuilder builder = WINDOWS ? new ProcessBuilder("tasklist", "/FI", "PID eq " + pid, "/NH")
            : new ProcessBuilder("ps", "-p", Long.toString(pid), "-o", "comm=");
        Process list = builder.redirectErrorStream(true)
            .start();
        StringBuilder text = new StringBuilder();
        try (java.io.BufferedReader in = new java.io.BufferedReader(
            new java.io.InputStreamReader(list.getInputStream()))) {
            String line;
            while ((line = in.readLine()) != null) text.append(line);
        }
        list.waitFor();
        return text.toString()
            .toLowerCase()
            .contains("java");
    }

    private static boolean processAlive(long pid) throws IOException, InterruptedException {
        if (!WINDOWS) {
            return new ProcessBuilder("kill", "-0", Long.toString(pid)).redirectErrorStream(true)
                .start()
                .waitFor() == 0;
        }
        Process list = new ProcessBuilder("tasklist", "/FI", "PID eq " + pid, "/NH").redirectErrorStream(true)
            .start();
        StringBuilder text = new StringBuilder();
        try (java.io.BufferedReader in = new java.io.BufferedReader(
            new java.io.InputStreamReader(list.getInputStream()))) {
            String line;
            while ((line = in.readLine()) != null) text.append(line);
        }
        list.waitFor();
        return text.toString()
            .contains(Long.toString(pid));
    }

    private static void kill(long pid) throws IOException, InterruptedException {
        List<String> command = WINDOWS ? Arrays.asList("taskkill", "/F", "/PID", Long.toString(pid))
            : Arrays.asList("kill", "-9", Long.toString(pid));
        new ProcessBuilder(command).redirectErrorStream(true)
            .start()
            .waitFor();
    }

    static Map<String, Object> success(Map<String, Object> result) {
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("ok", Boolean.TRUE);
        reply.put("result", result);
        return reply;
    }

    static Map<String, Object> failure(String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("ok", Boolean.FALSE);
        reply.put("error", error);
        return reply;
    }
}
