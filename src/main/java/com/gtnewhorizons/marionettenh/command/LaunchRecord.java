package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How the game was started, written by the game itself on every launch: java, JVM arguments, classpath, main class and
 * program arguments. launch --username replays it into a second game folder for another player, and --java on
 * another JVM, without going through Gradle at all. Plain Java, read by the CLI.
 */
public final class LaunchRecord {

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
            Files.write(
                file.toPath(),
                Json.write(out)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            // Only needed for a second player or another JVM, never worth failing the game over.
        }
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
        Object parsed = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        if (!(parsed instanceof Map)) return null;
        Map<String, Object> map = (Map<String, Object>) parsed;
        return new LaunchRecord(
            (String) map.get("java"),
            map.get("javaMajor") instanceof Number ? ((Number) map.get("javaMajor")).intValue() : 8,
            strings(map.get("jvmArgs")),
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

    static boolean isWindows() {
        return System.getProperty("os.name", "")
            .toLowerCase()
            .contains("win");
    }
}
