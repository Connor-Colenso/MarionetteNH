package com.gtnewhorizons.marionettenh.cli.launch;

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

import com.gtnewhorizons.marionettenh.cli.MsysPaths;
import com.gtnewhorizons.marionettenh.cli.Owners;
import com.gtnewhorizons.marionettenh.session.LaunchRecord;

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
            // A dedicated server's save. Linked, two servers would write one world and wreck it
            "world",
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

    /**
     * The folder with the newest launch record among the base folder and the instance and player folders next to it,
     * or null when none has one. Games launched with --instance record into their own folder, so the base folder's
     * record falls behind once every session launches an instance of its own.
     */
    static File newestRecordFolder(File base) {
        File best = null;
        long bestTime = Long.MIN_VALUE;
        for (File folder : Owners.withSiblings(base.getPath())) {
            File record = LaunchRecord.location(folder);
            if (record.isFile() && record.lastModified() > bestTime) {
                best = folder;
                bestTime = record.lastModified();
            }
        }
        return best;
    }

    /**
     * The classpath with every jar from a project's build/libs swapped for the newest build of the same mod there. A
     * dev run's classpath names its mod's jar by version, so after a rebuild the record still points at the old one,
     * and a replay would quietly run old code. Swapped as from and to file names.
     */
    static String newestBuilds(String classpath, List<Map<String, Object>> swapped) {
        String[] parts = classpath.split(java.util.regex.Pattern.quote(File.pathSeparator), -1);
        for (int i = 0; i < parts.length; i++) {
            File jar = new File(parts[i]);
            if (!isBuildOutput(jar)) continue;
            File newest = newestBuild(jar);
            if (newest == null || newest.equals(jar)) continue;
            parts[i] = newest.getPath();
            Map<String, Object> swap = new LinkedHashMap<>();
            swap.put("from", jar.getName());
            swap.put("to", newest.getName());
            swapped.add(swap);
        }
        return String.join(File.pathSeparator, parts);
    }

    /** A jar Gradle built into a project's build/libs, the only classpath entries a rebuild leaves behind. */
    static boolean isBuildOutput(File jar) {
        File libs = jar.getParentFile();
        File build = libs == null ? null : libs.getParentFile();
        return jar.getName()
            .endsWith(".jar") && libs != null
            && "libs".equals(libs.getName())
            && build != null
            && "build".equals(build.getName());
    }

    /**
     * The newest jar next to this one of the same kind (-dev, -sources, plain and so on) and the same mod, by its
     * mcmod.info modids, or by the name before its first dash when the old jar is gone. Null when there's none.
     */
    static File newestBuild(File jar) {
        File[] inside = jar.getParentFile()
            .listFiles();
        if (inside == null) return null;
        String kind = kind(jar.getName());
        java.util.Set<String> ids = jar.isFile() ? ModJars.modIds(jar) : new HashSet<String>();
        String stem = stem(jar.getName());
        File best = jar.isFile() ? jar : null;
        long bestTime = best == null ? Long.MIN_VALUE : best.lastModified();
        for (File other : inside) {
            String name = other.getName();
            if (!other.isFile() || !name.endsWith(".jar") || other.lastModified() <= bestTime) continue;
            if (!kind(name).equals(kind)) continue;
            if (ids.isEmpty() ? !stem(name).equals(stem)
                : !ModJars.modIds(other)
                    .equals(ids))
                continue;
            best = other;
            bestTime = other.lastModified();
        }
        return best;
    }

    private static String kind(String name) {
        String bare = name.substring(0, name.length() - ".jar".length());
        for (String kind : new String[] { "-dev", "-sources", "-api", "-javadoc", "-deobf" }) {
            if (bare.endsWith(kind)) return kind;
        }
        return "";
    }

    private static String stem(String name) {
        int dash = name.indexOf('-');
        return (dash < 0 ? name : name.substring(0, dash)).toLowerCase(java.util.Locale.ROOT);
    }

    /** The second player's folder next to the first, made on first use. */
    static File cloneFolder(File base, String username) throws IOException {
        if (!username.matches("[A-Za-z0-9_]{1,16}")) {
            throw new IOException("a Minecraft name is 1 to 16 letters, digits or underscores: " + username);
        }
        if (base.getName()
            .endsWith("-" + username)
            && new File(
                base.getParentFile(),
                base.getName()
                    .substring(
                        0,
                        base.getName()
                            .length() - username.length()
                            - 1)).isDirectory()) {
            // Already that player's own folder, so a copy of it would be one nobody asked for
            return base;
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
        String level = serverLevel(base);
        for (File file : inside) {
            File dest = new File(clone, file.getName());
            if (Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            if (file.isDirectory()) {
                if (OWN_FOLDERS.contains(file.getName()) || file.getName()
                    .equals(level)) dest.mkdirs();
                else link(dest, file);
            } else {
                // options.txt, servers.dat and the like start as copies and are the second player's from then on.
                Files.copy(file.toPath(), dest.toPath());
            }
        }
        return clone;
    }

    /** A dedicated server's world folder when server.properties renames it from world, else null. */
    static String serverLevel(File base) {
        File properties = new File(base, "server.properties");
        if (!properties.isFile()) return null;
        java.util.Properties read = new java.util.Properties();
        try (java.io.InputStream in = new java.io.FileInputStream(properties)) {
            read.load(in);
        } catch (IOException e) {
            return null;
        }
        String level = read.getProperty("level-name");
        return level == null || level.trim()
            .isEmpty() ? null : level.trim();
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

    /**
     * A record from the folder of a --username player starts that player, so in the base game it gets the name and
     * uuid from the base's own record back.
     */
    static LaunchRecord asPlayerOf(File base, File recordDir, LaunchRecord record) throws IOException {
        if (recordDir.getCanonicalFile()
            .equals(base.getCanonicalFile())) return record;
        LaunchRecord own = LaunchRecord.read(base);
        if (own == null) return record;
        List<String> player = new ArrayList<>();
        for (String option : new String[] { "--username", "--uuid" }) {
            int at = own.args.indexOf(option);
            if (at < 0 || at + 1 >= own.args.size() || !record.args.contains(option)) continue;
            player.addAll(Arrays.asList(option, own.args.get(at + 1)));
        }
        return record.withArgs(player);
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
            File home = given.isDirectory() ? Jdks.home(given) : null;
            File exe = given.isDirectory() ? executable(home == null ? given : home) : given;
            if (!exe.isFile()) throw new IOException("no java at " + exe);
            return exe;
        }
        for (Jdks.Installed jdk : Jdks.installed(Jdks.folder())) {
            String name = jdk.name.toLowerCase();
            if (!(name.contains("jetbrains") || name.contains("jbr"))) continue;
            if (Launcher.majorVersion(jdk.home) == record.javaMajor && executable(jdk.home).isFile()) {
                return executable(jdk.home);
            }
        }
        throw new IOException(
            "no JetBrains Runtime " + record.javaMajor
                + " in ~/.gradle/jdks. A toolchain download with vendor = JETBRAINS puts one there");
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
