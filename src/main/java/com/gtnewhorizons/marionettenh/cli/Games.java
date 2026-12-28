package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.cli.launch.Launcher;
import com.gtnewhorizons.marionettenh.cli.launch.SharedMods;
import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.Durations;
import com.gtnewhorizons.marionettenh.session.ControlFile;
import com.gtnewhorizons.marionettenh.session.GameRegistry;
import com.gtnewhorizons.marionettenh.session.IdleTimer;

/**
 * Every game with Marionette in it running on this machine, whichever session, project or folder it belongs to, and a
 * way to close the ones nobody uses. A dedicated server has no window, so before this a forgotten one only showed up
 * as a java process holding a few gigabytes.
 */
final class Games {

    private static final long HELLO_MS = 3_000;
    /** How long to wait for one game to save and go. */
    private static final long STOP_MS = 40_000;
    private static final long POLL_MS = 250;

    private Games() {}

    static Map<String, Object> run(Map<String, Object> args) throws IOException, InterruptedException {
        long atLeast;
        try {
            atLeast = Durations.parse((String) args.get("idle-for"));
        } catch (ArgException e) {
            return Launcher.failure("bad_args", "--idle-for: " + e.getMessage());
        }
        Map<Long, Long> memory = javaMemory();
        List<Map<String, Object>> games = list(memory);
        Map<String, Object> result = new LinkedHashMap<>();
        long total = 0;
        for (Map<String, Object> game : games) {
            if (game.get("ramMb") instanceof Number mb) total += mb.longValue();
        }
        result.put("games", games);
        result.put("ramMb", total);
        if (Boolean.TRUE.equals(args.get("stop-idle"))) stopIdle(games, atLeast, result);
        return Launcher.success(result);
    }

    private static void stopIdle(List<Map<String, Object>> games, long atLeast, Map<String, Object> result)
        throws IOException, InterruptedException {
        List<Object> stopped = new ArrayList<>();
        List<Object> left = new ArrayList<>();
        for (Map<String, Object> game : games) {
            File dir = new File((String) game.get("dir"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("dir", game.get("dir"));
            row.put("pid", game.get("pid"));
            // Asked again right before, since stopping the ones above took a while
            Map<?, ?> hello = hello(dir);
            String why = hello == null ? "it doesn't answer, marionette --dir " + dir + " stop closes it"
                : whyNot(hello, atLeast);
            if (why == null && Budget.roomMs() < STOP_MS) why = "this run has no time left to stop it, run it again";
            if (why != null) {
                row.put("reason", why);
                left.add(row);
                continue;
            }
            long started = System.currentTimeMillis();
            why = quit(dir, ((Number) hello.get("pid")).longValue());
            if (why != null) {
                row.put("reason", why);
                left.add(row);
                continue;
            }
            row.put("ramMb", game.get("ramMb"));
            row.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
            SharedMods.restore(dir)
                .report(row);
            stopped.add(row);
        }
        result.put("stopped", stopped);
        result.put("leftOpen", left);
    }

    /** Asks and waits, but never kills it as stop would: it may be another session's game, halfway through a save. */
    private static String quit(File dir, long pid) throws IOException, InterruptedException {
        ControlFile control = Targets.readControl(dir);
        if (control == null) return "it closed by itself just now";
        try (Connection connection = new Connection(control)) {
            connection.call("quit", new LinkedHashMap<String, Object>(), 5_000);
        } catch (IOException | RuntimeException e) {
            // Already closing, or hung, and the wait tells which
        }
        for (long until = System.currentTimeMillis() + STOP_MS; System.currentTimeMillis() < until;) {
            if (!Launcher.processAlive(pid)) return null;
            Thread.sleep(POLL_MS);
        }
        return "it was asked to close and is still saving, or hung";
    }

    /** Why --stop-idle must leave this game alone, or null when nobody is using it. */
    static String whyNot(Map<?, ?> hello, long atLeast) {
        if (!(hello.get("idle") instanceof Map<?, ?>idle)) {
            return "its Marionette is too old to say how long it has been idle, launch --install updates it";
        }
        if (idle.get("closesInSeconds") == null) return "its idle timer is off, or no session started it";
        long kept = ms(idle.get("keptSeconds"));
        if (kept > 0) return "it's being kept open for another " + Durations.format(kept);
        if (hello.get("players") instanceof Number players && players.longValue() > 0) {
            return players + " player" + (players.longValue() == 1 ? " is" : "s are") + " on it";
        }
        long idleMs = ms(idle.get("idleSeconds"));
        if (idleMs < atLeast) return "it was used " + Durations.format(idleMs) + " ago";
        if (Boolean.FALSE.equals(hello.get("inputLocked")) && idleMs < IdleTimer.HANDED_OVER_LIMIT_MS) {
            return "its mouse and keyboard are unlocked, so someone may be looking at it";
        }
        return null;
    }

    private static long ms(Object seconds) {
        return seconds instanceof Number number ? number.longValue() * 1000 : 0;
    }

    /** The largest first, since that's the one worth asking about. */
    private static List<Map<String, Object>> list(Map<Long, Long> memory) {
        Map<String, GameRegistry.Entry> registered = new LinkedHashMap<>();
        Map<String, File> folders = new LinkedHashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (GameRegistry.Entry entry : GameRegistry.list()) {
            // Killed, so it never took its file away. Only when the process list could be read at all
            if (!memory.isEmpty() && !memory.containsKey(entry.pid)) {
                entry.file.delete();
                continue;
            }
            String key = key(entry.gameDir);
            ControlFile control = Targets.readControl(entry.gameDir);
            if (control == null ? memory.containsKey(entry.pid) : control.pid != entry.pid) {
                // A newer game in the same folder took over its control file, so nothing can reach this one, not even
                // once that game has quit and taken the file with it
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("dir", entry.gameDir.getPath());
                row.put("pid", entry.pid);
                row.put("answering", Boolean.FALSE);
                row.put("ramMb", memory.get(entry.pid));
                out.add(row);
                continue;
            }
            registered.put(key, entry);
            folders.put(key, entry.gameDir);
        }
        for (File folder : usualFolders()) folders.putIfAbsent(key(folder), folder);
        String caller = Owners.caller();
        for (Map.Entry<String, File> at : folders.entrySet()) {
            Map<String, Object> row = describe(at.getValue(), registered.get(at.getKey()), memory, caller);
            if (row != null) out.add(row);
        }
        out.sort((a, b) -> Long.compare(mb(b), mb(a)));
        return out;
    }

    private static long mb(Map<String, Object> row) {
        return row.get("ramMb") instanceof Number mb ? mb.longValue() : 0;
    }

    private static Map<String, Object> describe(File dir, GameRegistry.Entry entry, Map<Long, Long> memory,
        String caller) {
        ControlFile control = Targets.readControl(dir);
        if (control == null || !Owners.listening(control)) return null;
        Map<?, ?> hello = hello(dir);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dir", dir.getPath());
        if (hello == null) {
            row.put("pid", control.pid);
            row.put("answering", Boolean.FALSE);
        } else {
            row.put("side", hello.get("side"));
            row.put("pid", hello.get("pid"));
            if (hello.get("label") != null) row.put("label", hello.get("label"));
        }
        long pid = row.get("pid") instanceof Number number ? number.longValue() : control.pid;
        Owners.Owner owner = Owners.read(dir);
        if (owner != null && owner.gamePid != pid && !owner.launching) owner = null;
        row.put("session", owner == null ? null : owner.session);
        row.put("mine", owner != null && owner.is(caller));
        if (owner != null && owner.byHand) row.put("byHand", Boolean.TRUE);
        row.put("ramMb", memory.get(pid));
        if (entry != null && entry.started > 0) {
            row.put("upSeconds", (System.currentTimeMillis() - entry.started) / 1000);
        }
        if (hello == null) return row;
        if (hello.get("players") != null) row.put("players", hello.get("players"));
        if (!Launcher.gameThreadRunning(hello)) row.put("loading", Boolean.TRUE);
        if (hello.get("trouble") != null) row.put("trouble", hello.get("trouble"));
        if (Boolean.FALSE.equals(hello.get("inputLocked"))) row.put("inputLocked", Boolean.FALSE);
        if (hello.get("idle") instanceof Map<?, ?>idle) {
            for (String name : new String[] { "idleSeconds", "keptSeconds", "closesInSeconds" }) {
                row.put(name, idle.get(name));
            }
        } else {
            row.put("idleTimer", "none, its Marionette is too old");
        }
        return row;
    }

    private static Map<?, ?> hello(File dir) {
        ControlFile control = Targets.readControl(dir);
        if (control == null) return null;
        try (Connection connection = new Connection(control).leaveAlerts()) {
            Map<String, Object> reply = connection.call("hello", new LinkedHashMap<String, Object>(), HELLO_MS);
            return reply.get("result") instanceof Map<?, ?>hello ? hello : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The folder of the dedicated server on this machine that players join on that port, or null. */
    static File serverOn(long port) {
        for (GameRegistry.Entry entry : GameRegistry.list()) {
            Map<?, ?> hello = hello(entry.gameDir);
            if (hello != null && hello.get("serverPort") instanceof Number number && number.longValue() == port) {
                return entry.gameDir;
            }
        }
        return null;
    }

    private static String key(File folder) {
        try {
            return folder.getCanonicalPath();
        } catch (IOException e) {
            return folder.getAbsolutePath();
        }
    }

    /**
     * The game folders under run/ here and in Marionette's own checkout, where the full packs are. Only for games with
     * a Marionette from before they registered themselves.
     */
    private static Collection<File> usualFolders() {
        List<File> out = new ArrayList<>();
        List<File> roots = new ArrayList<>();
        roots.add(new File("."));
        File repo = Release.repoOf(Release.cliJar());
        if (repo != null) roots.add(repo);
        for (File root : roots) {
            addIfGame(out, root);
            for (File folder : folders(new File(root, "run"))) {
                addIfGame(out, folder);
                for (File inner : folders(folder)) addIfGame(out, inner);
            }
        }
        return out;
    }

    private static File[] folders(File parent) {
        File[] found = parent.listFiles(File::isDirectory);
        return found == null ? new File[0] : found;
    }

    private static void addIfGame(List<File> out, File folder) {
        if (ControlFile.location(folder)
            .isFile())
            out.add(
                folder.toPath()
                    .toAbsolutePath()
                    .normalize()
                    .toFile());
    }

    /** What each java process holds in memory, in MB by pid. Empty when the system won't say. */
    static Map<Long, Long> javaMemory() throws InterruptedException {
        boolean windows = File.separatorChar == '\\';
        ProcessBuilder builder = windows
            ? new ProcessBuilder("tasklist", "/FI", "IMAGENAME eq java*", "/FO", "CSV", "/NH")
            : new ProcessBuilder("ps", "-eo", "pid=,rss=,comm=");
        Map<Long, Long> out = new LinkedHashMap<>();
        try {
            Process process = builder.redirectErrorStream(true)
                .start();
            process.getOutputStream()
                .close();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                for (String line; (line = in.readLine()) != null;) {
                    if (windows) addTasklistRow(line, out);
                    else addPsRow(line, out);
                }
            }
            process.waitFor();
        } catch (IOException e) {
            // Only the RAM column goes without
        }
        return out;
    }

    /** "java.exe","1234","Console","1","2,745,312 K", with whatever the system puts between thousands. */
    static void addTasklistRow(String line, Map<Long, Long> out) {
        String[] cells = line.split("\",\"");
        if (cells.length != 5) return;
        String kb = cells[4].replaceAll("[^0-9]", "");
        if (!cells[1].matches("\\d+") || kb.isEmpty()) return;
        out.put(Long.parseLong(cells[1]), Long.parseLong(kb) / 1024);
    }

    static void addPsRow(String line, Map<Long, Long> out) {
        String[] cells = line.trim()
            .split("\\s+", 3);
        if (cells.length != 3 || !cells[2].contains("java") || !cells[0].matches("\\d+") || !cells[1].matches("\\d+"))
            return;
        out.put(Long.parseLong(cells[0]), Long.parseLong(cells[1]) / 1024);
    }
}
