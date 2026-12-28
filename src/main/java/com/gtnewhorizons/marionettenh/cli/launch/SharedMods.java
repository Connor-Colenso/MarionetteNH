package com.gtnewhorizons.marionettenh.cli.launch;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.cli.Owners;
import com.gtnewhorizons.marionettenh.cli.Targets;
import com.gtnewhorizons.marionettenh.session.ControlFile;

/**
 * Games made by launch --instance and --username load their mods from the base folder's mods/ through a link, so a jar
 * changed there changes under every game loading from it. A JVM whose jar is rewritten under it fails on the next class
 * it loads from that jar, sometimes much later, so nothing may change jars while another game is using the folder.
 * Moving a jar out is no better: the other game's next launch goes without it.
 */
public final class SharedMods {

    private SharedMods() {}

    /** The folder mods/ really is, links followed, or null when there isn't one. */
    static Path realMods(File gameDir) {
        File mods = new File(gameDir, "mods");
        if (!mods.exists()) return null;
        try {
            return mods.toPath()
                .toRealPath();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Every live game loading its mods from the same folder as the game in gameDir would, gameDir's own game included
     * when withOwn is set. Only folders next to gameDir can link to the same mods/, which is where launch puts them.
     */
    static List<Map<String, Object>> liveUsers(File gameDir, boolean withOwn) {
        List<Map<String, Object>> out = new ArrayList<>();
        Path mods = realMods(gameDir);
        if (mods == null) return out;
        String caller = Owners.caller();
        List<File> folders = sharing(gameDir);
        for (File folder : withOwn ? folders : folders.subList(1, folders.size())) {
            Map<String, Object> game = liveGame(folder);
            if (game == null) continue;
            Owners.Owner owner = Owners.read(folder);
            game.put("mine", owner != null && owner.is(caller));
            out.add(game);
        }
        return out;
    }

    /** What restore did: the jars it put back, or the ones it had to leave and the games that are why. */
    public static final class Restored {

        final List<String> jars = new ArrayList<>();
        final List<String> waiting = new ArrayList<>();
        final List<Object> inUseBy = new ArrayList<>();

        public void report(Map<String, Object> out) {
            if (!jars.isEmpty()) out.put("restoredMods", jars);
            if (waiting.isEmpty()) return;
            Map<String, Object> left = new LinkedHashMap<>();
            left.put("jars", waiting);
            left.put("inUseBy", inUseBy);
            left.put(
                "note",
                "mods/ still has the jars an earlier launch swapped, since a live game loads from it. The next stop or"
                    + " launch with no other game on it puts them back");
            out.put("modsNotRestored", left);
        }
    }

    /**
     * Puts back every jar launch --with-mod or --without-mod swapped in this mods/, by the game in gameDir or in any
     * other folder sharing it, since a game that quit by itself leaves its swap for everyone. Not while another live
     * game loads from there: a jar changed under a running game breaks it.
     */
    public static Restored restore(File gameDir) throws IOException {
        Restored out = new Restored();
        List<File> swapped = new ArrayList<>();
        for (File folder : sharing(gameDir)) {
            List<String> waiting = ModJars.waiting(folder);
            if (waiting.isEmpty()) continue;
            swapped.add(folder);
            out.waiting.addAll(waiting);
        }
        if (swapped.isEmpty()) return out;
        for (Map<String, Object> user : liveUsers(gameDir, false)) out.inUseBy.add(user.get("dir"));
        if (!out.inUseBy.isEmpty()) return out;
        out.waiting.clear();
        for (File folder : swapped) out.jars.addAll(ModJars.restore(folder));
        return out;
    }

    /** gameDir, then the folders next to it whose mods/ is the same one. */
    private static List<File> sharing(File gameDir) {
        List<File> out = new ArrayList<>();
        out.add(gameDir);
        Path mods = realMods(gameDir);
        File self = canonical(gameDir);
        File[] folders = self.getParentFile() == null ? null
            : self.getParentFile()
                .listFiles(File::isDirectory);
        if (mods == null || folders == null) return out;
        for (File folder : folders) {
            if (!canonical(folder).equals(self) && mods.equals(realMods(folder))) out.add(folder);
        }
        return out;
    }

    /** The game running or loading in that folder, or null when there's none. */
    static Map<String, Object> liveGame(File folder) {
        Owners.Owner owner = Owners.read(folder);
        ControlFile control = Targets.readControl(folder);
        boolean up = Owners.listening(control);
        // A launch from a plain terminal has no owner to say it's under way, only its lock
        boolean loading = !up && Owners.loading(folder);
        if (!up && !loading) return null;
        Map<String, Object> game = new LinkedHashMap<>();
        game.put("dir", folder.getPath());
        game.put("session", owner == null ? null : owner.session);
        if (up) game.put("pid", control.pid);
        if (loading) game.put("loading", true);
        return game;
    }

    /**
     * What a launch is about to do to the jars in mods/, or null when it leaves them alone. A Gradle full pack task
     * deletes, moves and copies jars there every run, and a pack update replaces the whole folder.
     */
    static String change(String task, boolean replay, String command, boolean installChanges,
        List<String> withoutMods) {
        if (command == null && !replay
            && task != null
            && task.toLowerCase()
                .contains("fullpack")) {
            return "the Gradle task " + task + " puts the pack's jars in place again";
        }
        if (!withoutMods.isEmpty()) return "--without-mod would move " + String.join(", ", withoutMods) + " out";
        if (installChanges) return "--install would replace the Marionette jar";
        return null;
    }

    /** The launch failure for changing mods/ while others use it. */
    static Map<String, Object> refusal(File gameDir, String change, List<Map<String, Object>> users) {
        List<String> whose = new ArrayList<>();
        for (Map<String, Object> game : users) {
            Object session = game.get("session");
            whose.add(
                game.get("dir") + (Boolean.TRUE.equals(game.get("mine")) ? " (yours)"
                    : session != null ? " (session " + session + ")" : ""));
        }
        Map<String, Object> failed = Launcher.failure(
            "mods_in_use",
            change + ", but mods in "
                + gameDir
                + " is the same folder another live game loads from: "
                + String.join(", ", whose)
                + ". Changing a jar under a running game breaks it. Use launch --replay without --install or"
                + " --without-mod for another game next to it, wait for that game to stop, or use a separate copy"
                + " of the pack.");
        ((Map<String, Object>) failed.get("error")).put("sharedWith", users);
        return failed;
    }

    /** mods-in-use: who loads from a folder's mods/ right now, for a check before copying a jar in by hand. */
    public static Map<String, Object> report(File gameDir) {
        Map<String, Object> result = new LinkedHashMap<>();
        Path mods = realMods(gameDir);
        result.put("mods", mods == null ? null : mods.toString());
        List<Map<String, Object>> users = liveUsers(gameDir, true);
        result.put("games", users);
        result.put("free", users.isEmpty());
        return Launcher.success(result);
    }

    private static File canonical(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            return file.getAbsoluteFile();
        }
    }
}
