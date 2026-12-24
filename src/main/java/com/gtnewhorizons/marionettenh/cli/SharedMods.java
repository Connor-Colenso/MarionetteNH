package com.gtnewhorizons.marionettenh.cli;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ControlFile;

/**
 * Games made by launch --instance and --username load their mods from the base folder's mods/ through a link, so a jar
 * changed there changes under every game loading from it. A JVM whose jar is rewritten under it fails on the next class
 * it loads from that jar, sometimes much later, so nothing may change jars while another game is using the folder.
 * Moving a jar out is no better: the other game's next launch goes without it.
 */
final class SharedMods {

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
        File self = canonical(gameDir);
        File parent = self.getParentFile();
        File[] folders = parent == null ? null : parent.listFiles(File::isDirectory);
        if (folders == null) return out;
        String caller = Owners.caller();
        for (File folder : folders) {
            boolean own = canonical(folder).equals(self);
            if (own && !withOwn) continue;
            if (!mods.equals(realMods(folder))) continue;
            Map<String, Object> game = liveGame(folder);
            if (game == null) continue;
            Owners.Owner owner = Owners.read(folder);
            game.put("mine", owner != null && owner.is(caller));
            out.add(game);
        }
        return out;
    }

    /** The game running or loading in that folder, or null when there's none. */
    private static Map<String, Object> liveGame(File folder) {
        Owners.Owner owner = Owners.read(folder);
        ControlFile control = Targets.readControl(folder);
        boolean live = owner != null ? Owners.active(folder, owner) : control != null && Owners.listening(control.port);
        if (!live) return null;
        Map<String, Object> game = new LinkedHashMap<>();
        game.put("dir", folder.getPath());
        game.put("session", owner == null ? null : owner.session);
        long pid = control != null ? control.pid : owner.gamePid;
        if (pid > 0) game.put("pid", pid);
        if (owner != null && owner.launching && (control == null || !Owners.listening(control.port))) {
            game.put("loading", true);
        }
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
    static Map<String, Object> report(File gameDir) {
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
