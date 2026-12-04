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
import com.gtnewhorizons.marionettenh.command.LaunchRecord;
import com.gtnewhorizons.marionettenh.command.LogReader;
import com.gtnewhorizons.marionettenh.command.WaitHistory;

/** Commands the CLI answers itself, because the game isn't there yet or is about to go away. */
final class Launcher {

    private static final long POLL_MS = 50;
    private static final long PROCESS_POLL_MS = 150;
    private static final int LOG_TAIL_LINES = 40;
    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");

    private Launcher() {}

    static Map<String, Object> run(CommandSpec spec, Map<String, Object> args, String explicitDir, boolean takeOver)
        throws IOException, InterruptedException {
        if ("launch".equals(spec.name)) {
            try (Owners.Claim claim = new Owners.Claim(Owners.caller())) {
                return launch(args, explicitDir, claim, takeOver);
            }
        }
        if ("link-scan".equals(spec.name)) return LinkScan.run(args, explicitDir);
        if ("stop".equals(spec.name)) return stop(args, Connection.findGameDir(explicitDir));
        return failure("internal", spec.name + " has no CLI handler here");
    }

    // ---- launch ----

    private static Map<String, Object> launch(Map<String, Object> args, String explicitDir, Owners.Claim claim,
        boolean takeOver) throws IOException, InterruptedException {
        File project = new File(args.containsKey("project") ? MsysPaths.toNative((String) args.get("project")) : ".")
            .getCanonicalFile();
        String task = (String) args.get("task");
        String command = (String) args.get("command");
        String username = (String) args.get("username");
        String instance = (String) args.get("instance");
        boolean replay = Boolean.TRUE.equals(args.get("replay")) || username != null || args.get("java") != null;
        boolean structural = Boolean.TRUE.equals(args.get("structural"));
        if (command != null && explicitDir == null) {
            return failure("bad_args", "--command needs --dir so I know which game folder to watch");
        }
        if (command != null && replay) {
            return failure("bad_args", "replay, username and java start the recorded command, not --command");
        }
        if (command != null && instance != null) {
            return failure("bad_args", "--instance moves a Gradle run or a replay, not --command");
        }
        File baseDir = explicitDir != null ? new File(MsysPaths.toNative(explicitDir)).getCanonicalFile()
            : gameDirFor(project, task);
        LaunchRecord record = null;
        if (replay) {
            record = LaunchRecord.read(baseDir);
            if (record == null) {
                return failure(
                    "no_record",
                    "no " + LaunchRecord.location(baseDir)
                        + ". Launch that game once with Marionette in it first, it writes how it was started every time");
            }
        }
        // Looked up before anything is stopped, so a missing JVM doesn't cost the running game.
        File java = null;
        if (replay) {
            try {
                java = Replay.java((String) args.get("java"), record);
            } catch (IOException e) {
                return failure("no_java", e.getMessage());
            }
        }
        File gameDir;
        try {
            if (instance != null) gameDir = Replay.cloneInstance(baseDir, instance)
                .getCanonicalFile();
            else if (username != null) gameDir = Replay.cloneFolder(baseDir, username)
                .getCanonicalFile();
            else gameDir = baseDir;
        } catch (IOException e) {
            return failure("bad_args", e.getMessage());
        }
        // Before anything is stopped, so another session's game is never the one --restart takes down
        Map<String, Object> refused = claim.take(gameDir, takeOver);
        if (refused != null) return refused;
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

        Map<String, Object> installed = null;
        if (Boolean.TRUE.equals(args.get("install"))) {
            try {
                installed = Install.run(gameDir, task, project);
            } catch (IOException e) {
                restoreQuietly(gameDir);
                return failure("install_failed", e.getMessage());
            }
        }
        List<String> moreJvm = new ArrayList<>();
        // Java 8 won't start with an option it doesn't know when it comes through JAVA_TOOL_OPTIONS, whatever
        // IgnoreUnrecognizedVMOptions says, and it takes new private static methods without being asked anyway.
        int gameJava = java != null ? majorVersion(
            java.getAbsoluteFile()
                .getParentFile()
                .getParentFile())
            : record != null ? record.javaMajor : gameJavaMajor(baseDir, task);
        Object structuralResult = null;
        if (structural) {
            if (gameJava <= 8) {
                structuralResult = "nothing to add on Java 8, it takes new private static methods already";
            } else {
                moreJvm.addAll(STRUCTURAL_FLAGS);
                structuralResult = STRUCTURAL_FLAGS;
            }
        }
        if (args.containsKey("jvm")) moreJvm.addAll(
            Arrays.asList(
                ((String) args.get("jvm")).trim()
                    .split("\\s+")));
        ProcessBuilder builder;
        if (replay) {
            builder = Replay.builder(record, gameDir, username, java, moreJvm);
        } else {
            List<String> gradle = launchCommand(project, task, command);
            if (instance != null) gradle.addAll(1 + gradle.indexOf("--console=plain"), instanceArgs(gameDir, task));
            builder = new ProcessBuilder(gradle);
            builder.directory(project);
        }
        File log = new File(new File(gameDir, "marionette"), "launch.log");
        log.getParentFile()
            .mkdirs();
        builder.redirectErrorStream(true);
        builder.redirectOutput(log);
        builder.redirectInput(new File(WINDOWS ? "NUL" : "/dev/null"));
        Map<String, String> env = builder.environment();
        env.remove(Utf8Args.ENV);
        if (command == null && !replay) {
            File jdk = jdkForGradle(env.get("JAVA_HOME"));
            if (jdk != null) env.put("JAVA_HOME", jdk.getPath());
        }
        // A replay puts them on its own command line, after the recorded ones so they win.
        if (!replay && !moreJvm.isEmpty()) {
            String existing = env.get("JAVA_TOOL_OPTIONS");
            env.put("JAVA_TOOL_OPTIONS", (existing == null ? "" : existing + " ") + String.join(" ", moreJvm));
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

        String historyKey = "launch:" + (replay ? "replay" : command != null ? "command" : task);
        Long usualMs = WaitHistory.usualMs(gameDir, historyKey);
        long started = System.currentTimeMillis();
        long limitMs = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        long deadline = started + limitMs;
        Process process = builder.start();
        String startedFrom = replay ? "replay" : command;

        // A pack task copies the mod under test back into mods/ just before the game starts, so sweep once more then.
        Runnable sweep = withoutIds.isEmpty() ? null : new Runnable() {

            private boolean done;

            @Override
            public void run() {
                if (done || !taskStarted(log, task, startedFrom)) return;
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
            Map<String, Object> failed = describeFailure(ready, process, log, gameDir);
            @SuppressWarnings("unchecked")
            Map<String, Object> error = (Map<String, Object>) failed.get("error");
            if (usualMs != null) error.put("usualSeconds", usualMs / 1000.0);
            if (installed != null) error.put("installed", installed);
            return withRestore(failed, gameDir);
        }
        claim.launched(gameDir);
        long readyMs = System.currentTimeMillis() - started;
        WaitHistory.record(gameDir, historyKey, readyMs);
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
        result.put("seconds", readyMs / 1000.0);
        if (usualMs != null) result.put("usualSeconds", usualMs / 1000.0);
        result.put("gameDir", gameDir.getPath());
        result.put("log", log.getPath());
        // Everything logged from here on is this session's, so logs --problems --cursor this skips the load.
        result.put("logCursor", LogReader.cursor(gameDir));
        if (installed != null) result.put("installed", installed);
        if (replay) result.put(
            "replayed",
            builder.command()
                .get(0));
        if (username != null) result.put("username", username);
        if (instance != null) result.put("instance", instance);
        if (instance != null || username != null) {
            String folder = instance != null ? instance : username;
            result.put("target", isServerTask(task) ? "@" + gameDir.getPath() : "@client:" + folder);
        }
        try (Connection connection = open(gameDir)) {
            Map<String, Object> hello = connection.call("hello", new LinkedHashMap<String, Object>(), 5_000);
            result.put("hello", hello.get("result"));
            if (structural && hello.get("result") instanceof Map) {
                result.put("structural", structuralResult);
                result.put("redefinition", ((Map<?, ?>) hello.get("result")).get("redefinition"));
            }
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

    /**
     * What launch --structural adds on Java 9+. The first makes a JVM that lacks one of the others ignore it rather
     * than refuse to start, so the same flags work on a stock Java 17+ and a JetBrains Runtime. Java 8 gets none, it
     * refuses an unknown option from JAVA_TOOL_OPTIONS however it's asked.
     */
    static final List<String> STRUCTURAL_FLAGS = Arrays.asList(
        "-XX:+IgnoreUnrecognizedVMOptions",
        "-XX:+AllowRedefinitionToAddDeleteMethods",
        "-XX:+AllowEnhancedClassRedefinition");

    /**
     * The Java version a game folder runs on: what it recorded last time, or failing that what the task's name says.
     * The full pack server runs on 21, other full pack and plain run tasks on 8 unless their name has a version.
     */
    static int gameJavaMajor(File gameDir, String task) {
        try {
            LaunchRecord record = LaunchRecord.read(gameDir);
            if (record != null) return record.javaMajor;
        } catch (IOException e) {
            // fall back to the task name
        }
        String name = task == null ? "" : task.toLowerCase();
        java.util.regex.Matcher version = java.util.regex.Pattern.compile("(\\d{2})$")
            .matcher(name);
        if (version.find()) return Integer.parseInt(version.group(1));
        if (name.contains("fullpack") && name.contains("server")) return 21;
        return 8;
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

    /**
     * Gradle arguments that run the task in an instance folder instead of its usual one. RetroFuturaGradle reads the
     * working folder when the task starts and passes it on as --gameDir, so moving it before then is enough.
     */
    private static List<String> instanceArgs(File gameDir, String task) throws IOException {
        File script = new File(new File(gameDir, "marionette"), "instance.init.gradle");
        script.getParentFile()
            .mkdirs();
        String folder = groovyString(gameDir.getAbsolutePath());
        String name = groovyString(task);
        String text = String.join(
            "\n",
            "// Written by marionette launch --instance, rewritten on every launch",
            "gradle.taskGraph.whenReady { graph ->",
            "    def moved = graph.allTasks.findAll { (it.name == " + name
                + " || it.path == "
                + name
                + ") && it instanceof JavaExec }",
            "    if (moved.isEmpty()) throw new GradleException('marionette launch --instance: no JavaExec task called ' + "
                + name
                + ")",
            "    moved.each { it.workingDir = new File(" + folder + ") }",
            "}",
            "");
        Files.write(script.toPath(), text.getBytes(StandardCharsets.UTF_8));
        // The configuration cache would hand back the task as it was set up without the script
        return new ArrayList<>(Arrays.asList("--init-script", script.getAbsolutePath(), "--no-configuration-cache"));
    }

    static String groovyString(String value) {
        return "'" + value.replace("\\", "/")
            .replace("'", "\\'") + "'";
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

    static int majorVersion(File jdk) {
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
    static boolean isJavaProcess(long pid) throws IOException, InterruptedException {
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
