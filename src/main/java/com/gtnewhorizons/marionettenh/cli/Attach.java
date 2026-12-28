package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.gtnewhorizons.marionettenh.cli.launch.Jdks;

/**
 * Loads this jar into a running game as a Java agent, which is what gives hotswap its Instrumentation. Uses the attach
 * API of the JVM the CLI runs on when it has one, and otherwise borrows a JDK that does.
 */
final class Attach {

    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");

    private Attach() {}

    /** Run as a child process on a JDK, when the CLI's own JVM is a bare JRE. Without a jar it prints the port. */
    public static void main(String[] argv) {
        try {
            if (argv.length > 1) inProcess(Long.parseLong(argv[0]), argv[1]);
            else System.out.println(debuggerAddress(Long.parseLong(argv[0])));
        } catch (Throwable t) {
            System.err.println(describe(t));
            System.exit(1);
        }
    }

    /** The jar the CLI is running from. It doubles as the agent jar. */
    static File ownJar() throws IOException {
        try {
            File jar = new File(
                Attach.class.getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI());
            if (!jar.isFile()) throw new IOException("the CLI is not running from a jar, build it with gradlew cliJar");
            return jar;
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
    }

    /** Null when the agent went in, otherwise why it didn't. */
    static String load(long pid) throws IOException, InterruptedException {
        File jar = ownJar();
        if (hasAttachApi()) {
            try {
                inProcess(pid, jar.getAbsolutePath());
                return null;
            } catch (Throwable t) {
                return describe(t);
            }
        }
        StringBuilder output = new StringBuilder();
        Integer exit = child(output, Long.toString(pid), jar.getAbsolutePath());
        if (exit == null) {
            return "this Java has no attach API and no JDK was found under ~/.gradle/jdks, run the CLI on a JDK";
        }
        return exit == 0 ? null
            : output.toString()
                .trim();
    }

    /** The port the game's JVM is listening for a debugger on right now, or null. */
    static Integer debuggerPort(long pid) throws IOException, InterruptedException {
        String address;
        if (hasAttachApi()) {
            try {
                address = debuggerAddress(pid);
            } catch (Throwable t) {
                return null;
            }
        } else {
            StringBuilder output = new StringBuilder();
            Integer exit = child(output, Long.toString(pid));
            address = exit == null || exit != 0 ? null : output.toString();
        }
        return port(address);
    }

    /** From dt_socket:50560, or with a host before the port. */
    static Integer port(String address) {
        if (address == null) return null;
        Matcher matcher = Pattern.compile("dt_socket:(?:\\S*:)?(\\d+)")
            .matcher(address);
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    /** Runs main on a JDK that can attach. Its exit code, or null when there's no such JDK. */
    private static Integer child(StringBuilder output, String... args) throws IOException, InterruptedException {
        File jdk = jdkWithAttach();
        if (jdk == null) return null;
        File tools = new File(jdk, "lib/tools.jar");
        String classpath = ownJar().getAbsolutePath()
            + (tools.isFile() ? File.pathSeparator + tools.getAbsolutePath() : "");
        List<String> command = new ArrayList<>();
        command.add(new File(jdk, WINDOWS ? "bin/java.exe" : "bin/java").getAbsolutePath());
        command.add("-cp");
        command.add(classpath);
        command.add(Attach.class.getName());
        command.addAll(Arrays.asList(args));
        Process child = new ProcessBuilder(command).redirectErrorStream(true)
            .start();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(child.getInputStream()))) {
            String line;
            while ((line = in.readLine()) != null) output.append(line)
                .append(' ');
        }
        return child.waitFor();
    }

    private static boolean hasAttachApi() {
        try {
            Class.forName("com.sun.tools.attach.VirtualMachine");
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static String debuggerAddress(long pid) throws Throwable {
        Class<?> vmClass = Class.forName("com.sun.tools.attach.VirtualMachine");
        Object vm;
        try {
            vm = vmClass.getMethod("attach", String.class)
                .invoke(null, Long.toString(pid));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        try {
            Properties properties = (Properties) vmClass.getMethod("getAgentProperties")
                .invoke(vm);
            return properties.getProperty("sun.jdwp.listenerAddress");
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            vmClass.getMethod("detach")
                .invoke(vm);
        }
    }

    private static void inProcess(long pid, String jar) throws Throwable {
        Class<?> vmClass = Class.forName("com.sun.tools.attach.VirtualMachine");
        Method attach = vmClass.getMethod("attach", String.class);
        Object vm;
        try {
            vm = attach.invoke(null, Long.toString(pid));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        try {
            vmClass.getMethod("loadAgent", String.class)
                .invoke(vm, jar);
        } catch (InvocationTargetException e) {
            // A Java 9+ attacher reads a Java 8 game's plain "0" for success as an error. The agent is in.
            Throwable cause = e.getCause();
            boolean fine = cause.getClass()
                .getSimpleName()
                .equals("AgentLoadException") && "0".equals(cause.getMessage());
            if (!fine) throw cause;
        } finally {
            vmClass.getMethod("detach")
                .invoke(vm);
        }
    }

    private static String describe(Throwable t) {
        return t.getClass()
            .getSimpleName() + ": "
            + t.getMessage();
    }

    /** A JDK from the CLI's own Java or Gradle's toolchains: one with tools.jar (8) or the jdk.attach module (9+). */
    static File jdkWithAttach() {
        List<File> candidates = new ArrayList<>();
        File home = new File(System.getProperty("java.home"));
        candidates.add(home);
        // A Java 8 JDK runs from its jre folder.
        if (home.getParentFile() != null) candidates.add(home.getParentFile());
        for (Jdks.Installed jdk : Jdks.installed(Jdks.folder())) candidates.add(jdk.home);
        for (File jdk : candidates) {
            boolean attach = new File(jdk, "lib/tools.jar").isFile() || new File(jdk, "jmods/jdk.attach.jmod").isFile();
            if (attach && new File(jdk, WINDOWS ? "bin/java.exe" : "bin/java").isFile()) return jdk;
        }
        return null;
    }
}
