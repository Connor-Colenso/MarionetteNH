package com.gtnewhorizons.marionettenh.cli.launch;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.cli.Owners;

/**
 * The folders launch --instance and --username make next to a game folder, and removing them. Most of such a folder
 * is links into the base folder (mods, config and the rest), so deleting it by hand risks deleting through a link into
 * the base. Removing one here takes the links away first and only then deletes what's left, which is its own.
 */
final class Instances {

    private Instances() {}

    static Map<String, Object> run(Map<String, Object> args, File gameDir) throws IOException {
        // From inside the game folder it's just ".", which has no name or neighbours
        File base = baseOf(
            gameDir.toPath()
                .toAbsolutePath()
                .normalize()
                .toFile());
        String remove = (String) args.get("remove");
        if (remove != null) return remove(base, remove, Boolean.TRUE.equals(args.get("force")));
        List<Object> rows = new ArrayList<>();
        List<File> folders = Owners.withSiblings(base.getPath());
        for (File folder : folders.subList(1, folders.size())) rows.add(describe(base, folder));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("base", base.getPath());
        out.put("instances", rows);
        return Launcher.success(out);
    }

    /** The base folder for a folder that may itself be an instance: the folder its mods link points into. */
    static File baseOf(File gameDir) throws IOException {
        Path mods = gameDir.toPath()
            .resolve("mods");
        if (Files.isDirectory(mods) && isLink(mods)) {
            File target = mods.toRealPath()
                .getParent()
                .toFile();
            String name = gameDir.getAbsoluteFile()
                .getName();
            if (name.startsWith(target.getName() + "-")) return new File(gameDir.getParentFile(), target.getName());
        }
        return gameDir;
    }

    private static Map<String, Object> describe(File base, File folder) throws IOException {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put(
            "name",
            folder.getName()
                .substring(
                    base.getName()
                        .length() + 1));
        row.put("dir", folder.getPath());
        Owners.Owner owner = Owners.read(folder);
        if (owner != null) {
            row.put("session", owner.session);
            row.put("mine", owner.is(Owners.caller()));
        }
        Map<String, Object> live = live(folder);
        row.put("live", live != null);
        if (live != null && live.get("pid") != null) row.put("pid", live.get("pid"));
        row.put("lastUsed", lastUsed(folder));
        row.put("ownBytes", ownBytes(folder.toPath()));
        return row;
    }

    private static Map<String, Object> remove(File base, String names, boolean force) throws IOException {
        List<Object> removed = new ArrayList<>();
        List<Object> refused = new ArrayList<>();
        for (String name : names.split(",")) {
            name = name.trim();
            if (name.isEmpty()) continue;
            File folder = new File(base.getParentFile(), base.getName() + "-" + name);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", name);
            row.put("dir", folder.getPath());
            String why = whyNot(base, folder, force);
            if (why != null) {
                row.put("reason", why);
                refused.add(row);
                continue;
            }
            // Jars its last launch swapped out are the base's own, and would go with the folder
            SharedMods.Restored restored = SharedMods.restore(folder);
            if (!restored.waiting.isEmpty()) {
                row.put(
                    "reason",
                    folder + " still holds jars launch took out of the shared mods/ ("
                        + String.join(", ", restored.waiting)
                        + "), which can't go back while "
                        + restored.inUseBy
                        + " loads from it. Stop that game first");
                refused.add(row);
                continue;
            }
            restored.report(row);
            row.put("freedBytes", ownBytes(folder.toPath()));
            delete(folder.toPath());
            removed.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (!refused.isEmpty() && removed.isEmpty()) {
            out.put("ok", false);
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", "refused");
            error.put("message", "removed nothing: " + ((Map<?, ?>) refused.get(0)).get("reason"));
            error.put("refused", refused);
            out.put("error", error);
            return out;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("base", base.getPath());
        result.put("removed", removed);
        if (!refused.isEmpty()) result.put("refused", refused);
        out.put("ok", true);
        out.put("result", result);
        return out;
    }

    /** Why that folder mustn't go, or null when it may. */
    private static String whyNot(File base, File folder, boolean force) throws IOException {
        if (!folder.isDirectory()) return "there's no instance folder " + folder;
        if (!isInstanceOf(base, folder)) {
            return folder + " has no links into " + base + ", so it isn't an instance folder made by launch";
        }
        if (live(folder) != null) return "a game is running in " + folder + ", stop it first";
        Owners.Owner owner = Owners.read(folder);
        if (owner != null && !owner.is(Owners.caller()) && !force) {
            return folder + " was last launched by session "
                + owner.session
                + ", whose saves it holds. --force removes it anyway";
        }
        return null;
    }

    /** An instance folder has its mods folder, or failing that any folder, linked into the base. */
    static boolean isInstanceOf(File base, File folder) throws IOException {
        Path real = base.toPath()
            .toRealPath();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder.toPath())) {
            for (Path entry : entries) {
                if (isLink(entry) && entry.toRealPath()
                    .startsWith(real)) return true;
            }
        }
        return false;
    }

    private static Map<String, Object> live(File folder) {
        return SharedMods.liveGame(folder);
    }

    /**
     * Whether a path is a link of any kind: a symbolic link, or a Windows junction, which Java doesn't report as a
     * link. Its real path isn't its parent's real path plus its own name.
     */
    static boolean isLink(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) return true;
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return false;
        Path parent = path.toAbsolutePath()
            .getParent();
        if (parent == null) return false;
        try {
            return !path.toRealPath()
                .equals(
                    parent.toRealPath()
                        .resolve(path.getFileName()));
        } catch (IOException e) {
            // A link whose target has gone
            return true;
        }
    }

    /** Deletes a folder without ever following a link: each link is taken away on its own, its target untouched. */
    static void delete(Path path) throws IOException {
        if (isLink(path)) {
            Files.delete(path);
            return;
        }
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            List<Path> children = new ArrayList<>();
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(path)) {
                for (Path entry : entries) children.add(entry);
            }
            for (Path child : children) delete(child);
        }
        Files.delete(path);
    }

    /** Bytes in the folder's own files, not counting anything behind a link. */
    private static long ownBytes(Path path) throws IOException {
        if (isLink(path)) return 0;
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return Files.size(path);
        long total = 0;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(path)) {
            for (Path entry : entries) total += ownBytes(entry);
        }
        return total;
    }

    private static long lastUsed(File folder) {
        long newest = 0;
        for (String name : new String[] { "logs", "marionette", "saves", "options.txt" }) {
            File file = new File(folder, name);
            if (file.exists()) newest = Math.max(newest, file.lastModified());
        }
        return newest;
    }
}
