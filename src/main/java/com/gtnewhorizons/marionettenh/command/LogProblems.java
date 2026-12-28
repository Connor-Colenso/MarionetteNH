package com.gtnewhorizons.marionettenh.command;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Did that log anything bad": the errors, fatals and stack traces in a stretch of log, with repeats folded together.
 * A full pack logs hundreds of lines a second, so reading the tail by eye misses them.
 */
public final class LogProblems {

    private static final Pattern LINE = Pattern
        .compile("^\\[[^\\]]*\\] \\[([^\\]]*)/(TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\]:? ?(?:\\[([^\\]]*)\\]:? ?)?(.*)$");
    private static final Pattern THROWABLE = Pattern
        .compile("^(?:Caused by: )?([\\w$]+\\.)+[\\w$]*(Exception|Error|Throwable)\\b.*");
    private static final Pattern FRAME = Pattern.compile("^\\s*(at |\\.\\.\\. \\d+ more|Caused by: ).*");
    private static final int MAX_STACK = 12;

    private LogProblems() {}

    /**
     * Where the last logged entry starts, 0 when there's none: everything before it is complete. A trace printed to
     * STDERR is one entry, though each of its frames is logged as a line of its own.
     */
    static int lastEntry(List<String> lines) {
        for (int i = lines.size() - 1; i > 0; i--) {
            Matcher m = LINE.matcher(lines.get(i));
            if (!m.matches()) continue;
            boolean stderr = m.group(3) != null && m.group(3)
                .startsWith("STDERR");
            if (stderr && FRAME.matcher(stderrText(m.group(4)))
                .matches()) continue;
            return i;
        }
        return 0;
    }

    private static String stderrText(String message) {
        return message.replaceFirst("^\\[[^\\]]*\\]: ?", "");
    }

    private static final class Problem {

        final String level;
        final String thread;
        final String logger;
        final String message;
        final long firstLine;
        final List<String> stack = new ArrayList<>();
        long count = 1;
        long lastLine;

        Problem(String level, String thread, String logger, String message, long line) {
            this.level = level;
            this.thread = thread;
            this.logger = logger;
            this.message = message;
            this.firstLine = line;
            this.lastLine = line;
        }
    }

    /**
     * Groups the problem lines. Line numbers count from firstLine. With warnings, WARN lines count too. STDERR output
     * only counts when it is a stack trace, mods print all sorts there.
     */
    public static Map<String, Object> find(List<String> lines, long firstLine, boolean warnings, Pattern grep,
        int limit) {
        return find(lines, firstLine, warnings, grep, limit, java.util.Collections.<String>emptySet(), null);
    }

    /**
     * As above, leaving out problems whose key is in skip, a baseline from an earlier run. keys, when given, gets the
     * key of every problem found, for saving as the next baseline.
     */
    public static Map<String, Object> find(List<String> lines, long firstLine, boolean warnings, Pattern grep,
        int limit, java.util.Set<String> skip, List<String> keys) {
        long skipped = 0;
        Map<String, Problem> byKey = new LinkedHashMap<>();
        Problem open = null;
        boolean openIsStderr = false;
        long number = firstLine - 1;
        for (String line : lines) {
            number++;
            Matcher m = LINE.matcher(line);
            if (!m.matches()) {
                // A continuation: the stack trace under a logged exception.
                if (open != null && open.stack.size() < MAX_STACK
                    && !line.trim()
                        .isEmpty())
                    open.stack.add(line.trim());
                continue;
            }
            String thread = m.group(1);
            String level = m.group(2);
            String logger = m.group(3) == null ? "" : m.group(3);
            String message = m.group(4);
            boolean stderr = logger.startsWith("STDERR");
            if (stderr) {
                // printStackTrace arrives one log line per frame.
                String text = stderrText(message);
                if (open != null && openIsStderr
                    && FRAME.matcher(text)
                        .matches()) {
                    if (open.stack.size() < MAX_STACK) open.stack.add(text.trim());
                    continue;
                }
                if (!THROWABLE.matcher(text)
                    .matches()) {
                    open = null;
                    continue;
                }
                level = "STDERR";
                message = text;
            } else if (!(level.equals("ERROR") || level.equals("FATAL") || warnings && level.equals("WARN"))) {
                open = null;
                continue;
            }
            if (grep != null && !grep.matcher(line)
                .find()) {
                open = null;
                continue;
            }
            String key = level + "|" + logger + "|" + normalise(message);
            if (skip.contains(key)) {
                skipped++;
                // Its stack trace lines still have to go somewhere, or they'd turn up as problems of their own.
                open = new Problem(level, thread, logger, message, number);
                openIsStderr = stderr;
                continue;
            }
            Problem known = byKey.get(key);
            if (known != null) {
                known.count++;
                known.lastLine = number;
                // Its trace is already recorded, so the lines under this repeat go nowhere.
                open = new Problem(level, thread, logger, message, number);
            } else {
                open = new Problem(level, thread, logger, message, number);
                byKey.put(key, open);
            }
            openIsStderr = stderr;
        }
        List<Object> rows = new ArrayList<>();
        long occurrences = 0;
        for (Problem problem : byKey.values()) {
            occurrences += problem.count;
            if (rows.size() >= limit) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("level", problem.level);
            row.put("logger", problem.logger);
            row.put("thread", problem.thread);
            row.put("message", problem.message);
            row.put("count", problem.count);
            row.put("line", problem.firstLine);
            if (problem.count > 1) row.put("lastLine", problem.lastLine);
            if (!problem.stack.isEmpty()) row.put("stack", problem.stack);
            rows.add(row);
        }
        if (keys != null) keys.addAll(byKey.keySet());
        Map<String, Object> out = new LinkedHashMap<>();
        if (!skip.isEmpty()) out.put("inBaseline", skipped);
        out.put("distinct", (long) byKey.size());
        out.put("occurrences", occurrences);
        out.put("problems", rows);
        return out;
    }

    /** Numbers and hex ids vary between repeats of the same problem, so they don't count towards telling them apart. */
    static String normalise(String message) {
        return message.replaceAll("0x[0-9a-fA-F]+|@[0-9a-f]{5,}|-?\\d+(\\.\\d+)?", "#");
    }
}
