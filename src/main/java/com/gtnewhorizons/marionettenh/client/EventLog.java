package com.gtnewhorizons.marionettenh.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A ring buffer of things that happened, readable from a cursor. Sequence numbers start at 1 and never repeat. */
public final class EventLog {

    private static final int CAPACITY = 4096;

    private static final class Entry {

        final long seq;
        final long timeMs;
        final String type;
        final Map<String, Object> data;

        Entry(long seq, long timeMs, String type, Map<String, Object> data) {
            this.seq = seq;
            this.timeMs = timeMs;
            this.type = type;
            this.data = data;
        }
    }

    private final Deque<Entry> entries = new ArrayDeque<>();
    private long head;

    public synchronized long head() {
        return head;
    }

    public synchronized void add(String type, Map<String, Object> data) {
        head++;
        entries.addLast(new Entry(head, System.currentTimeMillis(), type, data));
        if (entries.size() > CAPACITY) entries.removeFirst();
    }

    /** The types of the events still held, in the order first seen. */
    public synchronized java.util.Set<String> types() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (Entry entry : entries) out.add(entry.type);
        return out;
    }

    /** True if an event of this type was recorded after the cursor. */
    public synchronized boolean any(String type, long since) {
        for (Entry entry : entries) {
            if (entry.seq > since && entry.type.equals(type)) return true;
        }
        return false;
    }

    /** The data of the newest event of this type from the last withinMs, or null. */
    public synchronized Map<String, Object> latest(String type, long withinMs) {
        long after = System.currentTimeMillis() - withinMs;
        for (java.util.Iterator<Entry> it = entries.descendingIterator(); it.hasNext();) {
            Entry entry = it.next();
            if (entry.timeMs < after) return null;
            if (entry.type.equals(type)) return entry.data;
        }
        return null;
    }

    /**
     * A cursor past the newest event, which only a cursor from before the game was relaunched can be, as 0: every
     * event of this run came after it. Otherwise the cursor itself.
     */
    public synchronized long fromCursor(long since) {
        return since > head ? 0 : since;
    }

    public synchronized Map<String, Object> read(long since, int limit, String type) {
        boolean ahead = since > head;
        since = fromCursor(since);
        List<Object> out = new ArrayList<>();
        long next = since;
        boolean dropped = !entries.isEmpty() && since + 1 < entries.peekFirst().seq;
        for (Entry entry : entries) {
            if (entry.seq <= since) continue;
            if (out.size() >= limit) break;
            next = entry.seq;
            if (type != null && !type.equals(entry.type)) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("seq", entry.seq);
            json.put("timeMs", entry.timeMs);
            json.put("type", entry.type);
            json.put("data", entry.data);
            out.add(json);
        }
        if (out.size() < limit) next = Math.max(next, head);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("events", out);
        result.put("next", next);
        result.put("dropped", dropped);
        if (ahead) {
            // Silently returning nothing from it again and again would miss everything this run does
            result.put(
                "cursorReset",
                "the cursor was past the newest event, so it is from before the game was relaunched. Read from the"
                    + " start of this run instead");
        }
        return result;
    }
}
