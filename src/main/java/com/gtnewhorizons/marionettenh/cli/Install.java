package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * launch --install: puts the Marionette mod jar from this CLI's own repo into the game's mods/, the -dev one for a dev
 * run and the reobfuscated one for a pack, and takes out any other Marionette jar there so an old copy can't load.
 */
final class Install {

    private Install() {}

    /** The repo this CLI was built in, from build/cli/marionette.jar. Null when run some other way. */
    static File repo() {
        try {
            File jar = new File(
                Install.class.getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI());
            File cli = jar.getParentFile();
            if (cli == null || !"cli".equals(cli.getName())) return null;
            return cli.getParentFile()
                .getParentFile();
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    /** A full pack runs reobfuscated mods, anything else from a Gradle run is a dev run. */
    static boolean wantsDevJar(File gameDir, String task) {
        String where = (gameDir.getPath() + " " + (task == null ? "" : task)).toLowerCase();
        return !where.contains("fullpack");
    }

    /**
     * Why run leaves mods/ alone, or null when it installs. The Marionette repo's own Gradle runs put the jar in
     * themselves, and its dev runs load Marionette from the classpath, so there only a full pack replay needs it.
     */
    private static String skipped(File repo, File project, File gameDir, String task, boolean replay)
        throws IOException {
        if (!repo.getCanonicalFile()
            .equals(project.getCanonicalFile())) return null;
        if (!replay) return "this is the Marionette repo, its own run tasks put the jar in";
        if (wantsDevJar(gameDir, task)) return "this is the Marionette repo, its dev runs load it from the classpath";
        return null;
    }

    /** Whether run would change anything in mods/: a different jar to copy, or an old one to take out. */
    static boolean wouldChange(File gameDir, String task, File project, boolean replay) throws IOException {
        File repo = repo();
        if (repo == null || skipped(repo, project, gameDir, task, replay) != null) return false;
        File jar = newest(new File(repo, "build/libs"), wantsDevJar(gameDir, task));
        // run fails on its own before touching anything
        if (jar == null) return false;
        File[] inside = new File(gameDir, "mods").listFiles();
        if (inside != null) {
            for (File old : inside) {
                if (isOtherMarionette(old, jar)) return true;
            }
        }
        return !sameBytes(jar, new File(new File(gameDir, "mods"), jar.getName()));
    }

    private static boolean isOtherMarionette(File file, File jar) {
        String name = file.getName()
            .toLowerCase();
        return name.startsWith("marionettenh") && name.endsWith(".jar")
            && !file.getName()
                .equals(jar.getName());
    }

    static boolean sameBytes(File a, File b) throws IOException {
        if (!a.isFile() || !b.isFile() || a.length() != b.length()) return false;
        return Arrays.equals(Files.readAllBytes(a.toPath()), Files.readAllBytes(b.toPath()));
    }

    static Map<String, Object> run(File gameDir, String task, File project, boolean replay) throws IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        File repo = repo();
        if (repo == null)
            throw new IOException("can't tell which repo this CLI came from, run it as build/cli/marionette.jar");
        String skip = skipped(repo, project, gameDir, task, replay);
        if (skip != null) {
            out.put("skipped", skip);
            return out;
        }
        boolean dev = wantsDevJar(gameDir, task);
        File jar = newest(new File(repo, "build/libs"), dev);
        if (jar == null) {
            throw new IOException(
                "no " + (dev ? "-dev " : "reobfuscated ")
                    + "Marionette jar in "
                    + new File(repo, "build/libs")
                    + ", run gradlew build in "
                    + repo);
        }
        File mods = new File(gameDir, "mods");
        mods.mkdirs();
        List<Object> replaced = new ArrayList<>();
        File[] inside = mods.listFiles();
        if (inside != null) {
            for (File old : inside) {
                if (!isOtherMarionette(old, jar)) continue;
                Files.delete(old.toPath());
                replaced.add(old.getName());
            }
        }
        File dest = new File(mods, jar.getName());
        if (sameBytes(jar, dest)) {
            // Not even rewritten with the same bytes, another game may be reading it
            out.put("unchanged", true);
        } else {
            Files.copy(
                jar.toPath(),
                dest.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.COPY_ATTRIBUTES);
        }
        out.put("jar", jar.getName());
        out.put("flavour", dev ? "dev" : "reobfuscated");
        out.put("mods", mods.getPath());
        if (!replaced.isEmpty()) out.put("replaced", replaced);
        return out;
    }

    static File newest(File libs, boolean dev) {
        File[] files = libs.listFiles();
        if (files == null) return null;
        File newest = null;
        for (File file : files) {
            String name = file.getName();
            if (!name.endsWith(".jar") || name.endsWith("-sources.jar") || name.endsWith("-api.jar")) continue;
            if (name.endsWith("-dev.jar") != dev) continue;
            if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
        }
        return newest;
    }
}
