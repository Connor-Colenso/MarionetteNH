package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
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
        delete(target);
        long[] copied = copy(save, target);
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
        delete(save);
        long[] copied = copy(source, save);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("restored", name);
        out.put("world", world);
        out.put("files", copied[0]);
        out.put("bytes", copied[1]);
        return out;
    }

    public static List<Object> list(File gameDir) {
        List<Object> out = new ArrayList<>();
        File[] all = folder(gameDir).listFiles(File::isDirectory);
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
        try (Stream<Path> paths = Files.walk(root)) {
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
