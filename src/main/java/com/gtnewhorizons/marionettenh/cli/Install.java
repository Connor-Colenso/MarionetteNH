package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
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

    static Map<String, Object> run(File gameDir, String task, File project) throws IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        File repo = repo();
        if (repo == null)
            throw new IOException("can't tell which repo this CLI came from, run it as build/cli/marionette.jar");
        if (repo.getCanonicalFile()
            .equals(project.getCanonicalFile())) {
            out.put("skipped", "this is the Marionette repo, its own run tasks put the jar in");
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
                String name = old.getName()
                    .toLowerCase();
                if (!name.startsWith("marionettenh") || !name.endsWith(".jar")
                    || old.getName()
                        .equals(jar.getName()))
                    continue;
                Files.delete(old.toPath());
                replaced.add(old.getName());
            }
        }
        Files.copy(
            jar.toPath(),
            new File(mods, jar.getName()).toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.COPY_ATTRIBUTES);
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
