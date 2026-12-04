package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.gtnewhorizons.marionettenh.command.LaunchRecord;

/**
 * Starts the game straight from the command it recorded on its last launch, without Gradle. That is how a second
 * player gets a client of their own against the same server, and how the game gets to run on another JVM.
 */
final class Replay {

    /**
     * Folders a second player keeps to themselves. Everything else in the game folder is shared with the first one
     * through a link, so the second client costs no disk and runs the same mods and config.
     */
    private static final Set<String> OWN_FOLDERS = new HashSet<>(
        Arrays.asList(
            "saves",
            "logs",
            "crash-reports",
            "marionette",
            "screenshots",
            "backups",
            "journeymap",
            "visualprospecting",
            "TCNodeTracker",
            ".fullpack",
            "serverutilities",
            "schematics"));
    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");

    private Replay() {}

    /** The second player's folder next to the first, made on first use. */
    static File cloneFolder(File base, String username) throws IOException {
        if (!username.matches("[A-Za-z0-9_]{1,16}")) {
            throw new IOException("a Minecraft name is 1 to 16 letters, digits or underscores: " + username);
        }
        return clone(base, username);
    }

    /** Another game of the same kind next to the first, for a second session to drive, made on first use. */
    static File cloneInstance(File base, String instance) throws IOException {
        if (!instance.matches("[A-Za-z0-9_]{1,32}")) {
            throw new IOException("an instance name is 1 to 32 letters, digits or underscores: " + instance);
        }
        return clone(base, instance);
    }

    private static File clone(File base, String name) throws IOException {
        if (!base.isDirectory()) throw new IOException("no game folder " + base + " to share with " + name);
        File clone = new File(base.getParentFile(), base.getName() + "-" + name);
        clone.mkdirs();
        File[] inside = base.listFiles();
        if (inside == null) return clone;
        for (File file : inside) {
            File dest = new File(clone, file.getName());
            if (Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            if (file.isDirectory()) {
                if (OWN_FOLDERS.contains(file.getName())) dest.mkdirs();
                else link(dest, file);
            } else {
                // options.txt, servers.dat and the like start as copies and are the second player's from then on.
                Files.copy(file.toPath(), dest.toPath());
            }
        }
        return clone;
    }

    /** A junction on Windows, which needs no admin rights unlike a symbolic link. */
    private static void link(File link, File target) throws IOException {
        if (!WINDOWS) {
            Files.createSymbolicLink(
                link.toPath(),
                target.getAbsoluteFile()
                    .toPath());
            return;
        }
        Process process = new ProcessBuilder(
            "cmd",
            "/c",
            "mklink",
            "/J",
            link.getAbsolutePath(),
            target.getAbsolutePath()).redirectErrorStream(true)
                .start();
        String output = new String(readAll(process), StandardCharsets.UTF_8).trim();
        try {
            if (process.waitFor() != 0) throw new IOException("mklink /J failed for " + link + ": " + output);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            throw new IOException("interrupted making " + link);
        }
    }

    private static byte[] readAll(Process process) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = process.getInputStream()
            .read(buffer)) > 0) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    /** What an offline server gives a player of that name, so the client's own id matches. */
    static String offlineUuid(String username) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8))
            .toString()
            .replace("-", "");
    }

    /** The recorded launch, as another player, in another folder, on another JVM, with more JVM arguments last. */
    static ProcessBuilder builder(LaunchRecord record, File gameDir, String username, File java, List<String> moreJvm)
        throws IOException {
        List<String> jvm = new ArrayList<>(record.jvmArgs);
        jvm.addAll(moreJvm);
        List<String> rest = new ArrayList<>();
        boolean jar = record.main.endsWith(".jar");
        if (jar) rest.add("-jar");
        rest.add(record.main);
        Map<String, String> replace = new LinkedHashMap<>();
        if (username != null) {
            replace.put("--username", username);
            replace.put("--uuid", offlineUuid(username));
        }
        if (record.args.contains("--gameDir")) replace.put("--gameDir", gameDir.getAbsolutePath());
        rest.addAll(record.argsWith(replace));

        List<String> command = new ArrayList<>();
        command.add(java == null ? record.java : java.getPath());
        int major = java == null ? record.javaMajor : Launcher.majorVersion(jdkHome(java));
        if (major >= 9) {
            // A Java 9+ classpath can be longer than Windows lets a command line be, so it all goes in a file.
            List<String> all = new ArrayList<>(jvm);
            if (!jar) all.addAll(Arrays.asList("-cp", record.classpath));
            all.addAll(rest);
            File argFile = new File(new File(gameDir, "marionette"), "replay-args.txt");
            argFile.getParentFile()
                .mkdirs();
            StringBuilder text = new StringBuilder();
            for (String arg : all) {
                text.append('"')
                    .append(
                        arg.replace("\\", "\\\\")
                            .replace("\"", "\\\""))
                    .append("\"\n");
            }
            Files.write(
                argFile.toPath(),
                text.toString()
                    .getBytes(StandardCharsets.UTF_8));
            command.add("@" + argFile.getAbsolutePath());
        } else {
            command.addAll(jvm);
            if (!jar) command.addAll(Arrays.asList("-cp", record.classpath));
            command.addAll(rest);
        }
        return new ProcessBuilder(command).directory(gameDir);
    }

    /**
     * --java: a JDK folder, its java executable, or jbr for a JetBrains Runtime from ~/.gradle/jdks of the Java version
     * the game ran on, which is the JVM that takes any class change in a hot swap.
     */
    static File java(String wanted, LaunchRecord record) throws IOException {
        if (wanted == null) return null;
        if (!"jbr".equalsIgnoreCase(wanted)) {
            File given = new File(MsysPaths.toNative(wanted));
            File exe = given.isDirectory() ? executable(given) : given;
            if (!exe.isFile()) throw new IOException("no java at " + exe);
            return exe;
        }
        File[] jdks = new File(System.getProperty("user.home"), ".gradle/jdks").listFiles(File::isDirectory);
        if (jdks != null) {
            for (File jdk : jdks) {
                String name = jdk.getName()
                    .toLowerCase();
                if (!(name.contains("jetbrains") || name.contains("jbr"))) continue;
                File home = homeInside(jdk);
                if (home != null && Launcher.majorVersion(home) == record.javaMajor && executable(home).isFile()) {
                    return executable(home);
                }
            }
        }
        throw new IOException(
            "no JetBrains Runtime " + record.javaMajor
                + " in ~/.gradle/jdks. A toolchain download with vendor = JETBRAINS puts one there");
    }

    /** Some Gradle JDK folders hold the JDK one level down. */
    private static File homeInside(File folder) {
        if (new File(folder, "release").isFile()) return folder;
        File[] inside = folder.listFiles(File::isDirectory);
        if (inside != null) {
            for (File child : inside) {
                if (new File(child, "release").isFile()) return child;
            }
        }
        return null;
    }

    private static File executable(File home) {
        return new File(new File(home, "bin"), WINDOWS ? "java.exe" : "java");
    }

    private static File jdkHome(File java) {
        return java.getAbsoluteFile()
            .getParentFile()
            .getParentFile();
    }
}
