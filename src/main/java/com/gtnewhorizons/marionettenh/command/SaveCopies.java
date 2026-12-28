package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Whole world saves copied aside and back, for world --snapshot and --restore. A known starting state in seconds, so a
 * test that needs a built multiblock doesn't rebuild it every run and a failing setup can be kept. Only ever while the
 * world is not loaded. No game classes.
 */
public final class SaveCopies {

    private SaveCopies() {}

    public static File folder(File gameDir) {
        return new File(new File(gameDir, "marionette"), "world-snapshots");
    }

    public static Map<String, Object> snapshot(File gameDir, String world, String name) throws IOException {
        File save = new File(new File(gameDir, "saves"), world);
        if (!save.isDirectory()) throw new IOException("there is no save called " + world);
        File target = new File(folder(gameDir), name);
        long[] copied = replace(save, target);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("snapshot", name);
        out.put("world", world);
        out.put("files", copied[0]);
        out.put("bytes", copied[1]);
        out.put("path", target.getPath());
        return out;
    }

    public static Map<String, Object> restore(File gameDir, String world, String name) throws IOException {
        File source = new File(folder(gameDir), name);
        if (!source.isDirectory()) throw new IOException("there is no snapshot called " + name);
        File save = new File(new File(gameDir, "saves"), world);
        long[] copied = replace(source, save);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("restored", name);
        out.put("world", world);
        out.put("files", copied[0]);
        out.put("bytes", copied[1]);
        return out;
    }

    public static List<Object> list(File gameDir) {
        List<Object> out = new ArrayList<>();
        // Not a copy that a failed replace left half done
        File[] all = folder(gameDir).listFiles(
            file -> file.isDirectory() && !file.getName()
                .contains(".marionette-"));
        if (all == null) return out;
        List<File> sorted = new ArrayList<>();
        Collections.addAll(sorted, all);
        sorted.sort(
            (a, b) -> a.getName()
                .compareTo(b.getName()));
        for (File snapshot : sorted) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("snapshot", snapshot.getName());
            row.put("modifiedMs", snapshot.lastModified());
            out.add(row);
        }
        return out;
    }

    /** session.lock belongs to whoever has the world open, the copy should never carry one. */
    private static long[] copy(File from, File to) throws IOException {
        long[] out = new long[2];
        Path root = from.toPath();
        // Through links, as the game reads it. A save or region folder kept on another drive came out empty
        try (Stream<Path> paths = Files.walk(root, FileVisitOption.FOLLOW_LINKS)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                if (path.getFileName()
                    .toString()
                    .equals("session.lock")) continue;
                Path dest = to.toPath()
                    .resolve(root.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
                    out[0]++;
                    out[1] += Files.size(path);
                }
            }
        }
        return out;
    }

    /**
     * Makes target a copy of from without ever leaving it half done. The copy goes into a folder beside target first
     * and only then takes its place, so a full disk or a locked file part way through leaves the old save or snapshot
     * as it was, rather than deleted with half a copy in its place.
     */
    static long[] replace(File from, File target) throws IOException {
        File parent = target.getAbsoluteFile()
            .getParentFile();
        File fresh = new File(parent, target.getName() + ".marionette-new");
        File old = new File(parent, target.getName() + ".marionette-old");
        delete(fresh);
        long[] copied;
        try {
            copied = copy(from, fresh);
        } catch (IOException | RuntimeException e) {
            try {
                delete(fresh);
            } catch (IOException ignored) {
                // The error that matters is the copy's
            }
            throw e;
        }
        delete(old);
        if (target.exists()) Files.move(target.toPath(), old.toPath());
        try {
            Files.move(fresh.toPath(), target.toPath());
        } catch (IOException e) {
            // Put the old one back, so the folder is never missing
            if (old.exists() && !target.exists()) Files.move(old.toPath(), target.toPath());
            throw e;
        }
        delete(old);
        return copied;
    }

    private static void delete(File dir) throws IOException {
        if (!dir.exists()) return;
        try (Stream<Path> paths = Files.walk(dir.toPath())) {
            List<Path> all = new ArrayList<>();
            paths.forEach(all::add);
            Collections.reverse(all);
            for (Path path : all) Files.delete(path);
        }
    }
}
