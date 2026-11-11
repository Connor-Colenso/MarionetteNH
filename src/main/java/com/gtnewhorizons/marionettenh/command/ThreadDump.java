package com.gtnewhorizons.marionettenh.command;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Stacks of the JVM's threads, for working out what a stuck game is stuck on. Touches no game state. */
public final class ThreadDump {

    private ThreadDump() {}

    /** Throws PatternSyntaxException if filter isn't a valid regex. */
    public static Map<String, Object> dump(String filter, int maxFrames) {
        Pattern pattern = filter == null ? null : Pattern.compile(filter);
        List<Map.Entry<Thread, StackTraceElement[]>> entries = new ArrayList<>(
            Thread.getAllStackTraces()
                .entrySet());
        entries.sort(
            (a, b) -> a.getKey()
                .getName()
                .compareTo(
                    b.getKey()
                        .getName()));

        List<Object> threads = new ArrayList<>();
        for (Map.Entry<Thread, StackTraceElement[]> entry : entries) {
            Thread thread = entry.getKey();
            if (pattern != null && !pattern.matcher(thread.getName())
                .find()) continue;

            List<Object> stack = new ArrayList<>();
            StackTraceElement[] frames = entry.getValue();
            for (int i = 0; i < Math.min(maxFrames, frames.length); i++) {
                stack.add(frames[i].toString());
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", thread.getName());
            row.put(
                "state",
                thread.getState()
                    .name());
            row.put("daemon", thread.isDaemon());
            row.put("stack", stack);
            threads.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", (long) threads.size());
        out.put("threads", threads);
        return out;
    }
}
