package com.gtnewhorizons.marionettenh.cli;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Reads a launching game's output for the lines that say Marionette will never answer, so launch can say so instead of
 * waiting out its timeout. Marionette opens its control socket in preInit, so two lines settle it: FML stopping before
 * any mod's preInit (duplicate mods, a missing dependency and the like, it then sits on its own error screen), and FML
 * or a dedicated server saying it has loaded with still no control file.
 */
final class LoadWatch {

    static final String CLIENT_LOADED = "Forge Mod Loader has successfully loaded";
    static final String SERVER_LOADED = "For help, type \"help\"";
    /**
     * FML once an earlier error means no mod gets a preInit. Its error screen comes next and the game goes no further.
     */
    static final String HALTED = "There were errors previously. Not beginning mod initialization phase";
    /** FML's own lines saying what that earlier error was. */
    private static final String[] REASONS = { "Found a duplicate mod", "does not wish to run in Minecraft version",
        "requires mods", "requires mod versions", "A dependency cycle was detected", "The first mod in the cycle is",
        "A custom exception was thrown by a mod" };
    private static final int MAX_REASONS = 10;
    /** What the mod logs when it's there but won't answer. */
    static final String DISABLED = "MarionetteNH disabled by -Dmarionette.disable=true";
    static final String NO_SOCKET = "Could not open the Marionette control socket";
    /** How long after the loaded line before it counts. The control file is long written by then if it's coming. */
    static final long GRACE_MS = 10_000;
    /** Leeway for comparing a process's start time with the launch's, which come from different clocks. */
    private static final long START_SLACK_MS = 2_000;
    private static final long READ_EVERY_MS = 1_000;
    private static final int MAX_READ = 4 << 20;
    private static final int MAX_CARRY = 4096;
    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase(Locale.ROOT)
        .contains("win");

    private final File log;
    /** When the launch started, so only a game it started counts as its own. */
    private final long since;
    private long offset;
    /** The unfinished last line of what was read so far. */
    private String carry = "";
    private long nextRead;
    private long loadedAt = -1;
    private String loadedLine;
    private boolean halted;
    private final List<String> reasons = new ArrayList<>();
    private boolean disabled;
    private boolean noSocket;

    LoadWatch(File log, long since) {
        this.log = log;
        this.since = since;
    }

    /** Reads what the log has gained since last time, at most once a second. */
    void poll(long now) {
        if (now < nextRead) return;
        nextRead = now + READ_EVERY_MS;
        try (RandomAccessFile in = new RandomAccessFile(log, "r")) {
            long length = in.length();
            if (length < offset) {
                offset = 0;
                carry = "";
            }
            if (length == offset) return;
            byte[] bytes = new byte[(int) Math.min(MAX_READ, length - offset)];
            in.seek(offset);
            in.readFully(bytes);
            offset += bytes.length;
            scan(carry + new String(bytes, StandardCharsets.ISO_8859_1), now);
        } catch (IOException e) {
            // Not there yet
        }
    }

    /** Looks at the whole lines in text and keeps the last, unfinished one for next time. */
    void scan(String text, long now) {
        int end = text.lastIndexOf('\n');
        String rest = text.substring(end + 1);
        carry = rest.length() > MAX_CARRY ? rest.substring(rest.length() - MAX_CARRY) : rest;
        if (end < 0) return;
        for (String line : text.substring(0, end)
            .split("\n")) {
            if (line.contains(DISABLED)) disabled = true;
            if (line.contains(NO_SOCKET)) noSocket = true;
            if (line.contains(HALTED)) halted = true;
            for (String reason : REASONS) {
                if (line.contains(reason) && reasons.size() < MAX_REASONS) reasons.add(message(line));
            }
            if (loadedAt < 0 && (line.contains(CLIENT_LOADED) || line.contains(SERVER_LOADED))) {
                loadedAt = now;
                loadedLine = line.trim();
            }
        }
    }

    /** A log4j line without its time, thread and logger, which are always the same here. */
    private static String message(String line) {
        int at = line.indexOf("]: ");
        return (at < 0 ? line : line.substring(at + 3)).trim();
    }

    /**
     * launch's failure once Marionette can't answer any more, else null: fml_error as soon as FML stops before preInit,
     * loaded_without_marionette GRACE_MS after the game says it has loaded. gamePids are the game's processes, for
     * launch to close.
     */
    @SuppressWarnings("unchecked")
    Map<String, Object> failure(long now, File gameDir) {
        Map<String, Object> failed;
        if (halted) {
            String first = reasons.isEmpty() ? "the log says why" : reasons.get(0);
            String fix = "";
            for (String reason : reasons) {
                if (reason.startsWith("Found a duplicate mod marionettenh ")) {
                    fix = " Two Marionette jars are in mods/, and launch --install takes out every copy but its own.";
                } else if (fix.isEmpty() && reason.startsWith("Found a duplicate mod")) {
                    fix = " Take one of the two jars out of mods/.";
                }
            }
            failed = Launcher.failure(
                "fml_error",
                "FML stopped before any mod's preInit, so Marionette never started and the game is on FML's error"
                    + " screen: "
                    + first
                    + "."
                    + fix);
            ((Map<String, Object>) failed.get("error")).put("fmlErrors", new ArrayList<>(reasons));
        } else if (loadedAt >= 0 && now - loadedAt >= GRACE_MS) {
            String why = disabled ? "Marionette is in it, but -Dmarionette.disable=true switched it off"
                : noSocket ? "Marionette is in it, but it couldn't open its control socket (the log says why)"
                    : "Marionette isn't in it. For a dev run, launch --install puts this repo's -dev jar in mods/";
            failed = Launcher
                .failure("loaded_without_marionette", "the game has loaded but no control file came up. " + why + ".");
            ((Map<String, Object>) failed.get("error")).put("loadedLine", loadedLine);
        } else {
            return null;
        }
        ((Map<String, Object>) failed.get("error")).put("gamePids", gamePids(gameDir, since));
        return failed;
    }

    /**
     * The java processes started since then with --gameDir set to this folder, which is how RetroFuturaGradle, a
     * replay and a launcher all start the game. Best effort: empty when the OS won't say.
     */
    static List<Long> gamePids(File gameDir, long since) {
        List<Long> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        String listing = WINDOWS ? run(
            "powershell",
            "-NoProfile",
            "-NonInteractive",
            "-Command",
            "[Console]::OutputEncoding = [Text.Encoding]::UTF8; Get-CimInstance Win32_Process -Filter 'Name like ''java%'''"
                + " | ForEach-Object { $t = 0; if ($_.CreationDate) { $t = ([DateTimeOffset]$_.CreationDate)"
                + ".ToUnixTimeMilliseconds() }; [string]$_.ProcessId + [char]9 + $t + [char]9 + $_.CommandLine }")
            : run("ps", "axww", "-o", "pid=,etime=,args=");
        if (listing == null) return out;
        for (String line : listing.split("\r?\n")) {
            String[] parts = line.trim()
                .split("\\s+", 3);
            if (parts.length < 3 || !parts[0].matches("\\d+")) continue;
            long started = WINDOWS ? parseLong(parts[1]) : startedFromElapsed(parts[1], now);
            if (started <= 0 || started < since - START_SLACK_MS) continue;
            if (startsGame(parts[2], gameDir)) out.add(Long.parseLong(parts[0]));
        }
        return out;
    }

    /** ps's etime, [[dd-]hh:]mm:ss, as the time the process started, or -1. */
    static long startedFromElapsed(String etime, long now) {
        String[] dayAndTime = etime.split("-", 2);
        long seconds = 0;
        try {
            for (String part : dayAndTime[dayAndTime.length - 1].split(":"))
                seconds = seconds * 60 + Long.parseLong(part);
            if (dayAndTime.length == 2) seconds += Long.parseLong(dayAndTime[0]) * 86_400;
        } catch (NumberFormatException e) {
            return -1;
        }
        return now - seconds * 1000;
    }

    private static long parseLong(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Whether a command line has --gameDir followed by exactly this folder, not one whose name starts with it. */
    static boolean startsGame(String commandLine, File gameDir) {
        String line = normal(commandLine.replace("\"", ""));
        String flag = normal("--gameDir " + gameDir.getAbsolutePath());
        for (int at = line.indexOf(flag); at >= 0; at = line.indexOf(flag, at + 1)) {
            int after = at + flag.length();
            if (after < line.length() && line.charAt(after) == File.separatorChar) after++;
            if (after == line.length() || Character.isWhitespace(line.charAt(after))) return true;
        }
        return false;
    }

    private static String normal(String text) {
        return WINDOWS ? text.replace('/', '\\')
            .toLowerCase(Locale.ROOT) : text;
    }

    private static String run(String... command) {
        try {
            Process process = new ProcessBuilder(Arrays.asList(command)).redirectErrorStream(true)
                .redirectInput(new File(WINDOWS ? "NUL" : "/dev/null"))
                .start();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) bytes.write(buffer, 0, read);
            }
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            return null;
        }
    }
}
