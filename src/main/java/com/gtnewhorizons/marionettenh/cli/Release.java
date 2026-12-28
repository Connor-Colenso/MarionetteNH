package com.gtnewhorizons.marionettenh.cli;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.gtnewhorizons.marionettenh.cli.launch.Install;
import com.gtnewhorizons.marionettenh.util.Json;

/**
 * Where this CLI came from. bin/marionette runs a release: releases/<commit>/marionette.jar, built from master by
 * scripts/release.py next to the mod jars of the same commit. bin/marionette-dev runs build/cli/marionette.jar, built
 * from the working tree, whose mod jars are the newest in build/libs.
 */
public final class Release {

    static final String INFO = "release.json";

    private Release() {}

    /** The jar this CLI runs from, or null when it runs from classes (tests, an IDE). */
    public static File cliJar() {
        try {
            File file = new File(
                Release.class.getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI());
            return file.isFile() ? file : null;
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    /** The Marionette repo a CLI jar belongs to, two up from build/cli or from releases/<name>. Null otherwise. */
    public static File repoOf(File cliJar) {
        File dir = cliJar == null ? null : cliJar.getParentFile();
        if (dir == null || !(isRelease(dir) || "cli".equals(dir.getName()))) return null;
        File up = dir.getParentFile();
        return up == null ? null : up.getParentFile();
    }

    /** Where the mod jars that go with a CLI jar are: its release folder, or build/libs. Null otherwise. */
    public static File libsOf(File cliJar) {
        File dir = cliJar == null ? null : cliJar.getParentFile();
        if (dir == null) return null;
        if (isRelease(dir)) return dir;
        if ("cli".equals(dir.getName()) && dir.getParentFile() != null) return new File(dir.getParentFile(), "libs");
        return null;
    }

    public static boolean isRelease(File dir) {
        return new File(dir, INFO).isFile();
    }

    /** A CLI jar's release.json, or null when it's a working tree build. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> infoOf(File cliJar) {
        File dir = cliJar == null ? null : cliJar.getParentFile();
        if (dir == null || !isRelease(dir)) return null;
        try {
            Object parsed = Json
                .parse(new String(Files.readAllBytes(new File(dir, INFO).toPath()), StandardCharsets.UTF_8));
            return parsed instanceof Map ? (Map<String, Object>) parsed : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The reobfuscated jar a full pack launched from the Marionette repo should get, passed to its Gradle task as
     * -PfullPack.selfJar so the pack runs this release's mod rather than building the working tree. Null when this CLI
     * isn't a release, the launch isn't a full pack of the Marionette repo, or the Gradle arguments already say.
     */
    public static File selfJar(File project, File gameDir, String task, String gradleArgs) throws IOException {
        File cli = cliJar();
        Map<String, Object> info = infoOf(cli);
        File repo = repoOf(cli);
        if (info == null || repo == null || Install.wantsDevJar(gameDir, task)) return null;
        if (!repo.getCanonicalFile()
            .equals(project.getCanonicalFile())) return null;
        if (gradleArgs != null && gradleArgs.contains("fullPack.selfJar")) return null;
        Object name = info.get("jar");
        File jar = name == null ? null : new File(cli.getParentFile(), name.toString());
        return jar != null && jar.isFile() ? jar : null;
    }

    /** The version command: which build this CLI is, and whether master has moved on since. */
    static Map<String, Object> version() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        File cli = cliJar();
        Map<String, Object> info = infoOf(cli);
        File repo = repoOf(cli);
        out.put("cli", cli == null ? null : cli.getPath());
        if (info == null) {
            out.put("release", null);
            out.put(
                "note",
                "a build from the working tree, with whatever changes sat there uncommitted when it was built."
                    + " bin/marionette runs the release built from master.");
        } else {
            out.put("release", info.get("name"));
            out.put("commit", info.get("commit"));
            out.put("subject", info.get("subject"));
            out.put("built", info.get("built"));
        }
        if (repo == null) return out;
        String master = git(repo, "rev-parse", "refs/heads/master");
        out.put("master", master);
        if (info == null || master == null) return out;
        boolean upToDate = master.equals(info.get("commit"));
        out.put("upToDate", upToDate);
        if (upToDate) return out;
        File releases = new File(repo, "releases");
        String current = read(new File(releases, "current"));
        Map<String, Object> failed = readMap(new File(releases, "failed.json"));
        if (current != null && !current.trim()
            .equals(info.get("name"))) {
            out.put("current", current.trim());
            out.put("hint", "a newer release is current, the next bin/marionette call runs it");
        } else if (failed != null && master.equals(failed.get("commit"))) {
            out.put("failed", failed);
            out.put(
                "hint",
                "master's commit didn't build or failed its tests, so this release stays until one does. See the log,"
                    + " fix it on master, or python scripts/release.py --retry for a build that failed by chance.");
        } else if (new File(releases, "build.lock").isFile()) {
            out.put("building", Boolean.TRUE);
            out.put("hint", "master's release is building, bin/marionette moves to it once it passes its tests");
        } else {
            out.put("hint", "nothing is building master's release, run python scripts/release.py in " + repo);
        }
        return out;
    }

    private static String read(File file) {
        try {
            return file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readMap(File file) {
        String text = read(file);
        if (text == null) return null;
        try {
            Object parsed = Json.parse(text);
            return parsed instanceof Map ? (Map<String, Object>) parsed : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String git(File repo, String... args) {
        String[] command = new String[args.length + 3];
        command[0] = "git";
        command[1] = "-C";
        command[2] = repo.getPath();
        System.arraycopy(args, 0, command, 3, args.length);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .start();
            process.getOutputStream()
                .close();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) > 0;) bytes.write(buffer, 0, n);
            }
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) return null;
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            return null;
        }
    }
}
