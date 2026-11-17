package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Sets mod jars aside for one launch and puts them back afterwards, for "a client without the mod joins the modded
 * server" tests. The jars wait in marionette/without-mods, so a crash or a quit from the game can't lose them, and the
 * next launch or stop puts them back.
 */
final class ModJars {

    private static final Pattern MODID = Pattern.compile("\"modid\"\\s*:\\s*\"([^\"]+)\"");

    private ModJars() {}

    static File asideDir(File gameDir) {
        return new File(new File(gameDir, "marionette"), "without-mods");
    }

    /** Moves the jars of these modids out of mods/. Fails without moving anything when one isn't there. */
    static List<String> setAside(File gameDir, Collection<String> modIds) throws IOException {
        File mods = new File(gameDir, "mods");
        List<File> jars = new ArrayList<>();
        Set<String> missing = new LinkedHashSet<>();
        for (String raw : modIds) {
            String wanted = raw.trim()
                .toLowerCase(Locale.ROOT);
            if (wanted.isEmpty()) continue;
            List<File> found = find(mods, wanted);
            if (found.isEmpty()) missing.add(raw.trim());
            for (File jar : found) {
                if (!jars.contains(jar)) jars.add(jar);
            }
        }
        if (!missing.isEmpty()) {
            throw new IOException("no jar in " + mods + " has modid " + String.join(", ", missing));
        }
        return move(jars, mods, asideDir(gameDir));
    }

    /** Sweeps again for jars a Gradle task copied back in after the first move. */
    static List<String> sweep(File gameDir, Collection<String> modIds) throws IOException {
        File mods = new File(gameDir, "mods");
        List<File> jars = new ArrayList<>();
        for (String raw : modIds) {
            String wanted = raw.trim()
                .toLowerCase(Locale.ROOT);
            if (!wanted.isEmpty()) jars.addAll(find(mods, wanted));
        }
        return move(jars, mods, asideDir(gameDir));
    }

    /** Puts back whatever is waiting. A jar already back in mods/ (the pack task copied it) wins. */
    static List<String> restore(File gameDir) throws IOException {
        File aside = asideDir(gameDir);
        List<String> restored = new ArrayList<>();
        if (!aside.isDirectory()) return restored;
        File mods = new File(gameDir, "mods");
        for (File jar : files(aside)) {
            String relative = aside.toPath()
                .relativize(jar.toPath())
                .toString();
            File dest = new File(mods, relative);
            dest.getParentFile()
                .mkdirs();
            if (dest.exists()) {
                Files.delete(jar.toPath());
            } else {
                Files.move(jar.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
            }
            restored.add(relative.replace('\\', '/'));
        }
        deleteEmpty(aside);
        return restored;
    }

    private static List<String> move(List<File> jars, File mods, File aside) throws IOException {
        List<String> moved = new ArrayList<>();
        for (File jar : jars) {
            String relative = mods.toPath()
                .relativize(jar.toPath())
                .toString();
            File dest = new File(aside, relative);
            dest.getParentFile()
                .mkdirs();
            Files.move(jar.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
            moved.add(relative.replace('\\', '/'));
        }
        return moved;
    }

    private static List<File> find(File mods, String modId) {
        List<File> out = new ArrayList<>();
        for (File jar : files(mods)) {
            String name = jar.getName()
                .toLowerCase(Locale.ROOT);
            if (!name.endsWith(".jar")) continue;
            if (modIds(jar).contains(modId)) out.add(jar);
        }
        return out;
    }

    static Set<String> modIds(File jar) {
        Set<String> ids = new LinkedHashSet<>();
        try (ZipFile zip = new ZipFile(jar)) {
            ZipEntry info = zip.getEntry("mcmod.info");
            if (info == null) return ids;
            byte[] bytes;
            try (InputStream in = zip.getInputStream(info)) {
                bytes = readAll(in);
            }
            Matcher m = MODID.matcher(new String(bytes, StandardCharsets.UTF_8));
            while (m.find()) ids.add(
                m.group(1)
                    .toLowerCase(Locale.ROOT));
        } catch (IOException e) {
            // Not a zip we can read, so not a mod we can match.
        }
        return ids;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static List<File> files(File dir) {
        List<File> out = new ArrayList<>();
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File child : children) {
            if (child.isDirectory()) out.addAll(files(child));
            else out.add(child);
        }
        return out;
    }

    private static void deleteEmpty(File dir) {
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) deleteEmpty(child);
            }
        }
        children = dir.listFiles();
        if (children != null && children.length == 0) dir.delete();
    }
}
