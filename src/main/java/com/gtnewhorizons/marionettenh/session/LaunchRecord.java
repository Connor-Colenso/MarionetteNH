package com.gtnewhorizons.marionettenh.session;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.util.Clock;
import com.gtnewhorizons.marionettenh.util.Json;

/**
 * How the game was started, written by the game itself on every launch: java, JVM arguments, classpath, main class and
 * program arguments. launch --username replays it into a second game folder for another player, and --java on
 * another JVM, without going through Gradle at all. Plain Java, read by the CLI.
 */
public final class LaunchRecord {

    private static final String FIRST_THREAD = "-XstartOnFirstThread";

    public final String java;
    public final int javaMajor;
    public final List<String> jvmArgs;
    public final String classpath;
    public final String main;
    public final List<String> args;
    public final String workingDir;

    private LaunchRecord(String java, int javaMajor, List<String> jvmArgs, String classpath, String main,
        List<String> args, String workingDir) {
        this.java = java;
        this.javaMajor = javaMajor;
        this.jvmArgs = jvmArgs;
        this.classpath = classpath;
        this.main = main;
        this.args = args;
        this.workingDir = workingDir;
    }

    public static File location(File gameDir) {
        return new File(new File(gameDir, "marionette"), "launch-command.json");
    }

    /** The JVM arguments launch added to a replay for one run, one a line. */
    public static final String EXTRA_JVM_ENV = "MARIONETTE_EXTRA_JVM";

    /**
     * Without the arguments launch added for this run only, which come last on the command line. One that was there
     * before as well keeps its earlier place.
     */
    static List<String> withoutExtras(List<String> jvmArgs, String extras) {
        List<String> out = new ArrayList<>(jvmArgs);
        if (extras == null) return out;
        for (String extra : extras.split("\n")) {
            int last = out.lastIndexOf(extra);
            if (last >= 0) out.remove(last);
        }
        return out;
    }

    /** Called by the game as it starts. Arguments that came from JAVA_TOOL_OPTIONS are left out, launch sets those. */
    public static void write(File gameDir) {
        try {
            List<String> jvm = new ArrayList<>(
                ManagementFactory.getRuntimeMXBean()
                    .getInputArguments());
            String toolOptions = System.getenv("JAVA_TOOL_OPTIONS");
            if (toolOptions != null) {
                for (String option : toolOptions.trim()
                    .split("\\s+")) jvm.remove(option);
            }
            // A replay has them on its own command line instead
            jvm = withoutExtras(jvm, System.getenv(EXTRA_JVM_ENV));
            if (startedOnFirstThread(System.getenv(), jvmPid())) jvm.add(FIRST_THREAD);
            String command = System.getProperty("sun.java.command", "");
            List<String> words = splitCommand(command);
            Map<String, Object> out = new LinkedHashMap<>();
            String exe = new File(new File(System.getProperty("java.home"), "bin"), isWindows() ? "java.exe" : "java")
                .getPath();
            out.put("java", exe);
            out.put("javaMajor", (long) Clock.javaMajor());
            out.put("jvmArgs", new ArrayList<Object>(jvm));
            out.put("classpath", System.getProperty("java.class.path", ""));
            out.put("main", words.isEmpty() ? "" : words.get(0));
            out.put("args", new ArrayList<Object>(words.subList(Math.min(1, words.size()), words.size())));
            out.put("workingDir", System.getProperty("user.dir"));
            File file = location(gameDir);
            file.getParentFile()
                .mkdirs();
            Path temp = file.toPath()
                .resolveSibling(file.getName() + ".tmp");
            Files.write(
                temp,
                Json.write(out)
                    .getBytes(StandardCharsets.UTF_8));
            Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            // Only needed for a second player or another JVM, never worth failing the game over.
        }
    }

    /**
     * macOS only opens a window from the process's first thread, which java gives up without this. Its launcher keeps
     * the option to itself, so it isn't among the JVM arguments, and leaves this variable behind instead. The pid is
     * in the name since a child process inherits its parent's.
     */
    static boolean startedOnFirstThread(Map<String, String> env, String pid) {
        return "1".equals(env.get("JAVA_STARTED_ON_FIRST_THREAD_" + pid));
    }

    private static String jvmPid() {
        return ManagementFactory.getRuntimeMXBean()
            .getName()
            .split("@")[0];
    }

    /** A record from before the option was kept, whose main class can't do without it. */
    static List<String> withFirstThread(List<String> jvmArgs, String main, boolean mac) {
        if (!mac || main == null || !main.endsWith(".MainStartOnFirstThread") || jvmArgs.contains(FIRST_THREAD)) {
            return jvmArgs;
        }
        List<String> out = new ArrayList<>(jvmArgs);
        out.add(FIRST_THREAD);
        return out;
    }

    /**
     * sun.java.command is the main class and its arguments joined with spaces, so a value with a space in it comes
     * back in pieces. Every option here is a --name, so anything else joins the value before it.
     */
    public static List<String> splitCommand(String command) {
        List<String> out = new ArrayList<>();
        String[] parts = command.trim()
            .split(" ");
        if (parts.length == 0 || parts[0].isEmpty()) return out;
        out.add(parts[0]);
        boolean valueOpen = false;
        for (int i = 1; i < parts.length; i++) {
            String part = parts[i];
            if (part.startsWith("--")) {
                out.add(part);
                valueOpen = false;
            } else if (valueOpen) {
                int last = out.size() - 1;
                out.set(last, out.get(last) + " " + part);
            } else {
                out.add(part);
                valueOpen = out.size() > 1 && out.get(out.size() - 2)
                    .startsWith("--");
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static LaunchRecord read(File gameDir) throws IOException {
        File file = location(gameDir);
        if (!file.isFile()) return null;
        Object parsed;
        try {
            parsed = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (RuntimeException broken) {
            // Cut off by a kill or a full disk. The next launch through Gradle writes it again
            return null;
        }
        if (!(parsed instanceof Map)) return null;
        Map<String, Object> map = (Map<String, Object>) parsed;
        return new LaunchRecord(
            (String) map.get("java"),
            map.get("javaMajor") instanceof Number ? ((Number) map.get("javaMajor")).intValue() : 8,
            withFirstThread(
                strings(map.get("jvmArgs")),
                (String) map.get("main"),
                System.getProperty("os.name", "")
                    .startsWith("Mac")),
            (String) map.get("classpath"),
            (String) map.get("main"),
            strings(map.get("args")),
            (String) map.get("workingDir"));
    }

    private static List<String> strings(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) out.add(String.valueOf(item));
        }
        return out;
    }

    /** The same command on another classpath. */
    public LaunchRecord withClasspath(String classpath) {
        return new LaunchRecord(java, javaMajor, jvmArgs, classpath, main, args, workingDir);
    }

    /** The program arguments with options replaced, added when missing. */
    public List<String> argsWith(Map<String, String> replace) {
        List<String> out = new ArrayList<>(args);
        for (Map.Entry<String, String> e : replace.entrySet()) {
            int at = out.indexOf(e.getKey());
            if (at >= 0 && at + 1 < out.size()) out.set(at + 1, e.getValue());
            else out.addAll(Arrays.asList(e.getKey(), e.getValue()));
        }
        return out;
    }

    /** This record with more game arguments. An option that is there already gets the new value. */
    public LaunchRecord withArgs(List<String> more) {
        if (more.isEmpty()) return this;
        List<String> out = new ArrayList<>(args);
        for (int i = 0; i < more.size(); i++) {
            String arg = more.get(i);
            boolean hasValue = arg.startsWith("--") && i + 1 < more.size()
                && !more.get(i + 1)
                    .startsWith("--")
                && !"nogui".equals(more.get(i + 1));
            int at = out.indexOf(arg);
            if (!hasValue) {
                if (at < 0) out.add(arg);
                continue;
            }
            String value = more.get(++i);
            if (at >= 0 && at + 1 < out.size()) out.set(at + 1, value);
            else out.addAll(Arrays.asList(arg, value));
        }
        return new LaunchRecord(java, javaMajor, jvmArgs, classpath, main, out, workingDir);
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "")
            .toLowerCase()
            .contains("win");
    }
}
