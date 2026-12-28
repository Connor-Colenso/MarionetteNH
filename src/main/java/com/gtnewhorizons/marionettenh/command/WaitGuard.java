package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Lets a wait give up as soon as the thing it waits on has failed, rather than at its timeout: a new exception in the
 * game's log since the wait began, or a line matching --fail-log. A wait for a file or a value that never comes,
 * because the command behind it threw, otherwise sits out the whole timeout.
 * <p>
 * A pack logs some exceptions over and over. A problem already seen {@link #NOISE_REPEATS} times in the recent log
 * (the last few MB when the first wait started, and everything since) counts as noise and is left alone. One seen once
 * or twice still stops the wait, and one that a wait stopped on doesn't count towards that, so the same failure on
 * every
 * retry of a broken fix stops every wait.
 */
public final class WaitGuard {

    static final int NOISE_REPEATS = 3;
    private static final long POLL_MS = 250;
    private static final long PRIME_BYTES = 4L << 20;
    private static final int MAX_LINES = 20_000;
    private static final int MAX_STACK = 8;

    /** Problem counts per log file, kept between waits so each one only reads what's new. */
    private static final Map<String, Noise> NOISE = new HashMap<>();

    private static final class Noise {

        final LineFollower log;
        final Map<String, Long> counts = new HashMap<>();

        Noise(File file) {
            log = new LineFollower(file, 0);
        }
    }

    private static final class Followed {

        final LineFollower log;
        /** The lines a problem could still grow from, see trim. */
        final List<String> lines = new ArrayList<>();

        Followed(File file) {
            log = new LineFollower(file, file.length());
        }
    }

    private final List<Followed> files = new ArrayList<>();
    private final boolean problems;
    private final Pattern failLog;
    private final Pattern ignoreLog;
    private final java.util.Set<String> noise = new java.util.HashSet<>();
    /** Problems this wait stopped on, taken off the noise counts once each. */
    private final java.util.Set<String> reported = new java.util.HashSet<>();
    private long lastPoll;

    /**
     * Watches these logs from now on. With problems, new exceptions fail the wait. failLog and ignoreLog may be null.
     */
    public WaitGuard(List<File> logs, boolean problems, Pattern failLog, Pattern ignoreLog) {
        this.problems = problems;
        this.failLog = failLog;
        this.ignoreLog = ignoreLog;
        for (File log : logs) {
            if (problems) noise.addAll(noiseIn(log));
            files.add(new Followed(log));
        }
    }

    /** Whether this wait has anything to watch for. */
    public boolean active() {
        return problems || failLog != null;
    }

    /**
     * The failure to stop the wait with, or null to keep waiting. Cheap to call every frame, it only reads the logs a
     * few times a second. code says which kind: problem_logged or fail_log.
     */
    public Map<String, Object> poll() {
        if (!active()) return null;
        long now = System.currentTimeMillis();
        if (now - lastPoll < POLL_MS) return null;
        lastPoll = now;
        for (Followed followed : files) {
            int before = followed.lines.size();
            try {
                followed.lines.addAll(followed.log.read(1 << 20));
            } catch (IOException e) {
                // A log rotates at startup and can be briefly missing. The next poll tries again.
                continue;
            }
            if (followed.lines.size() == before) continue;
            if (failLog != null) {
                for (int i = before; i < followed.lines.size(); i++) {
                    String line = followed.lines.get(i);
                    if (failLog.matcher(line)
                        .find()) {
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("code", "fail_log");
                        out.put(
                            "file",
                            followed.log.file()
                                .getName());
                        out.put("line", line);
                        return out;
                    }
                }
            }
            if (problems) {
                Map<String, Object> problem = newProblem(followed);
                if (problem != null) {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("code", "problem_logged");
                    out.put(
                        "file",
                        followed.log.file()
                            .getName());
                    out.put("problem", problem);
                    return out;
                }
            }
            trim(followed.lines);
        }
        return null;
    }

    /** The message a wait fails with for a poll result. */
    public static String describe(Map<String, Object> failure) {
        if ("fail_log".equals(failure.get("code"))) return "a log line matched --fail-log: " + failure.get("line");
        Map<?, ?> problem = (Map<?, ?>) failure.get("problem");
        return "a new " + problem.get("level")
            + " was logged while waiting: "
            + problem.get("message")
            + ". Pass --ignore-log REGEX if it has nothing to do with this wait, or --fail-on-problems false";
    }

    private Map<String, Object> newProblem(Followed followed) {
        List<String> keys = new ArrayList<>();
        Map<String, Object> found = LogProblems
            .find(followed.lines, 1, false, null, Integer.MAX_VALUE, Collections.<String>emptySet(), keys);
        List<?> rows = (List<?>) found.get("problems");
        for (int i = 0; i < rows.size() && i < keys.size(); i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> row = (Map<String, Object>) rows.get(i);
            if (noise.contains(keys.get(i)) || !counts(row)) continue;
            if (ignoreLog != null && ignoreLog.matcher(String.valueOf(row.get("message")))
                .find()) continue;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("level", row.get("level"));
            out.put("logger", row.get("logger"));
            out.put("thread", row.get("thread"));
            out.put("message", row.get("message"));
            Object stack = row.get("stack");
            if (stack instanceof List) {
                List<?> frames = (List<?>) stack;
                out.put("stack", new ArrayList<Object>(frames.subList(0, Math.min(MAX_STACK, frames.size()))));
            }
            if (reported.add(keys.get(i))) uncount(followed.log.file(), keys.get(i));
            return out;
        }
        return null;
    }

    /**
     * An exception, not just an ERROR line: mods log plain errors all the time, a stack trace means something threw.
     */
    private static boolean counts(Map<String, Object> row) {
        Object level = row.get("level");
        if ("FATAL".equals(level) || "STDERR".equals(level)) return true;
        Object stack = row.get("stack");
        return stack instanceof List && !((List<?>) stack).isEmpty();
    }

    /**
     * Forgets the lines that hold no problem and never will, or a wait next to a chatty mod reads tens of thousands of
     * them again several times a second on the game's own thread. The last logged line stays with all that follows it,
     * since its stack trace may still be on the way.
     */
    private static void trim(List<String> lines) {
        lines.subList(0, Math.max(LogProblems.lastEntry(lines), lines.size() - MAX_LINES))
            .clear();
    }

    /** Keys of the problems that keep repeating in this log, read up to now. */
    static java.util.Set<String> noiseIn(File log) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (!log.isFile()) return out;
        String key = log.getAbsolutePath();
        synchronized (NOISE) {
            Noise noise = NOISE.get(key);
            long length = log.length();
            if (noise == null || length < noise.log.offset()) {
                noise = new Noise(log);
                NOISE.put(key, noise);
            }
            if (length - noise.log.offset() > PRIME_BYTES) noise.log.skipTo(length - PRIME_BYTES);
            try {
                List<String> lines = noise.log.read((int) PRIME_BYTES);
                List<String> keys = new ArrayList<>();
                Map<String, Object> found = LogProblems
                    .find(lines, 1, false, null, Integer.MAX_VALUE, Collections.<String>emptySet(), keys);
                List<?> rows = (List<?>) found.get("problems");
                for (int i = 0; i < rows.size() && i < keys.size(); i++) {
                    Object count = ((Map<?, ?>) rows.get(i)).get("count");
                    noise.counts.merge(keys.get(i), ((Number) count).longValue(), Long::sum);
                }
            } catch (IOException e) {
                // Nothing to learn from a log that can't be read right now.
            }
            for (Map.Entry<String, Long> entry : noise.counts.entrySet()) {
                if (entry.getValue() >= NOISE_REPEATS) out.add(entry.getKey());
            }
        }
        return out;
    }

    /**
     * Takes a problem a wait stopped on back off its log's count, since the next read counts it again. That's a real
     * failure, not something the pack logs on its own.
     */
    private static void uncount(File log, String problem) {
        synchronized (NOISE) {
            Noise noise = NOISE.get(log.getAbsolutePath());
            if (noise != null) noise.counts.merge(problem, -1L, Long::sum);
        }
    }

    /** For tests: forget what has been read. */
    static void forget() {
        synchronized (NOISE) {
            NOISE.clear();
        }
    }

    /** The guard a wait's arguments ask for. problemsByDefault is the wait kind's own default for fail-on-problems. */
    public static WaitGuard from(List<File> logs, Map<String, Object> args, boolean problemsByDefault) {
        Object asked = args.get("fail-on-problems");
        boolean problems = asked == null ? problemsByDefault : Boolean.TRUE.equals(asked);
        return new WaitGuard(logs, problems, compile(args, "fail-log"), compile(args, "ignore-log"));
    }

    /** Throws IllegalArgumentException for a regex that doesn't compile. */
    private static Pattern compile(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null || ((String) value).isEmpty()) return null;
        try {
            return Pattern.compile((String) value);
        } catch (java.util.regex.PatternSyntaxException e) {
            throw new IllegalArgumentException("bad --" + name + " regex: " + e.getDescription());
        }
    }
}
