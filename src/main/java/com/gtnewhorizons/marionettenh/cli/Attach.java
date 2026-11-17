package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads this jar into a running game as a Java agent, which is what gives hotswap its Instrumentation. Uses the attach
 * API of the JVM the CLI runs on when it has one, and otherwise borrows a JDK that does.
 */
final class Attach {

    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");

    private Attach() {}

    /** Run as a child process on a JDK, when the CLI's own JVM is a bare JRE. */
    public static void main(String[] argv) {
        try {
            inProcess(Long.parseLong(argv[0]), argv[1]);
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
        File jdk = jdkWithAttach();
        if (jdk == null) {
            return "this Java has no attach API and no JDK was found under ~/.gradle/jdks, run the CLI on a JDK";
        }
        File tools = new File(jdk, "lib/tools.jar");
        String classpath = jar.getAbsolutePath() + (tools.isFile() ? File.pathSeparator + tools.getAbsolutePath() : "");
        Process child = new ProcessBuilder(
            new File(jdk, WINDOWS ? "bin/java.exe" : "bin/java").getAbsolutePath(),
            "-cp",
            classpath,
            Attach.class.getName(),
            Long.toString(pid),
            jar.getAbsolutePath()).redirectErrorStream(true)
                .start();
        StringBuilder output = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(child.getInputStream()))) {
            String line;
            while ((line = in.readLine()) != null) output.append(line)
                .append(' ');
        }
        return child.waitFor() == 0 ? null
            : output.toString()
                .trim();
    }

    private static boolean hasAttachApi() {
        try {
            Class.forName("com.sun.tools.attach.VirtualMachine");
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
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
        File[] installed = new File(System.getProperty("user.home"), ".gradle/jdks").listFiles(File::isDirectory);
        if (installed != null) {
            for (File jdk : installed) {
                candidates.add(jdk);
                File[] nested = jdk.listFiles(File::isDirectory);
                if (nested != null) for (File inner : nested) candidates.add(inner);
            }
        }
        for (File jdk : candidates) {
            boolean attach = new File(jdk, "lib/tools.jar").isFile() || new File(jdk, "jmods/jdk.attach.jmod").isFile();
            if (attach && new File(jdk, WINDOWS ? "bin/java.exe" : "bin/java").isFile()) return jdk;
        }
        return null;
    }
}
