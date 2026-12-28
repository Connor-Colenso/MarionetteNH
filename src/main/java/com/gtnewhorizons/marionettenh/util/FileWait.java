package com.gtnewhorizons.marionettenh.util;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * wait-for --file: a file a command writes when it's done, such as a report. Replaces shell loops that sleep until
 * the file shows up after a chat command.
 * <p>
 * By default the file has to be written after the wait starts, so last run's copy doesn't count, and then left alone
 * for {@link #SETTLE_MS} so a half written file isn't taken. With exists an old file counts too. With matches the wait
 * holds on the first line that matches instead, for a file written bit by bit.
 */
public final class FileWait {

    public static final long SETTLE_MS = 500;
    private static final long POLL_MS = 100;

    private final File file;
    private final boolean anyCopy;
    private final Pattern matches;
    private final long startLength;
    private final long startModified;
    private final boolean existedAtStart;
    /** When the wait counts as started, now or the since it was picked back up with. */
    private final long startedAt;
    /** A copy written since then counts, for a wait picked back up after still_waiting. */
    private final boolean writtenSince;
    private long lastLength = -1;
    private long lastModified = -1;
    private long unchangedSince;
    /** When the file last changed during the wait, 0 until it has. */
    private long lastChange;
    private long lastPoll;
    private long readOffset;
    /** The bytes after the last newline read so far, kept as bytes so a character split across reads isn't garbled. */
    private byte[] partial = new byte[0];
    private String matchedLine;

    public FileWait(File file, boolean anyCopy, Pattern matches) {
        this(file, anyCopy, matches, 0, -1);
    }

    /**
     * since (epoch ms, 0 for now) and fromByte (-1 for none) pick up a wait that stopped with still_waiting, so a file
     * written in between still counts and lines already read aren't read again.
     */
    public FileWait(File file, boolean anyCopy, Pattern matches, long since, long fromByte) {
        this.file = file;
        this.anyCopy = anyCopy;
        this.matches = matches;
        existedAtStart = file.isFile();
        startLength = existedAtStart ? file.length() : -1;
        startModified = existedAtStart ? file.lastModified() : -1;
        lastLength = startLength;
        lastModified = startModified;
        unchangedSince = System.currentTimeMillis();
        startedAt = since > 0 ? since : unchangedSince;
        writtenSince = since > 0 && existedAtStart && startModified >= since;
        if (fromByte >= 0) {
            // Shorter than that means it was written again from the start
            readOffset = startLength >= fromByte ? fromByte : 0;
        } else {
            // Lines already there only count when an old copy does, or it was written since the wait began.
            readOffset = anyCopy || writtenSince || !existedAtStart ? 0 : startLength;
        }
    }

    /** What to pick this wait back up with: since, and with --matches the byte it has read up to. */
    public Map<String, Object> resume() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("since", startedAt);
        if (matches != null) {
            out.put("from-byte", readOffset - partial.length);
        }
        return out;
    }

    /** True once the file is there as asked. */
    public boolean poll() {
        long now = System.currentTimeMillis();
        if (now - lastPoll < POLL_MS) return false;
        lastPoll = now;
        boolean there = file.isFile();
        long length = there ? file.length() : -1;
        long modified = there ? file.lastModified() : -1;
        if (length != lastLength || modified != lastModified) {
            // Created, written, replaced or deleted since the last look.
            lastChange = now;
            unchangedSince = now;
            lastLength = length;
            lastModified = modified;
        }
        if (!there) return false;
        if (matches != null) return scan();
        boolean fresh = anyCopy || writtenSince || lastChange != 0;
        return fresh && length > 0 && now - unchangedSince >= SETTLE_MS;
    }

    /** Milliseconds since the file last changed, once it has changed at all during the wait, else -1. */
    public long quietMs() {
        return lastChange == 0 ? -1 : System.currentTimeMillis() - lastChange;
    }

    private boolean scan() {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            if (length < readOffset) {
                // Written again from the start.
                readOffset = 0;
                partial = new byte[0];
            }
            while (readOffset < length && matchedLine == null) {
                int size = (int) Math.min(1 << 20, length - readOffset);
                byte[] bytes = new byte[partial.length + size];
                System.arraycopy(partial, 0, bytes, 0, partial.length);
                in.seek(readOffset);
                in.readFully(bytes, partial.length, size);
                readOffset += size;
                // Only whole lines are decoded, so a UTF-8 character cut by the 1 MB read stays in one piece.
                int end = bytes.length - 1;
                while (end >= 0 && bytes[end] != '\n') end--;
                partial = java.util.Arrays.copyOfRange(bytes, end + 1, bytes.length);
                if (end < 0) continue;
                String text = new String(bytes, 0, end, StandardCharsets.UTF_8);
                if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
                String[] lines = text.split("\r?\n", -1);
                for (int i = 0; i < lines.length && matchedLine == null; i++) {
                    if (matches.matcher(lines[i])
                        .find()) matchedLine = lines[i];
                }
            }
            // A last line without its newline yet counts once the file has been left alone.
            String last = new String(partial, StandardCharsets.UTF_8);
            if (matchedLine == null && !last.isEmpty()
                && System.currentTimeMillis() - unchangedSince >= SETTLE_MS
                && matches.matcher(last)
                    .find())
                matchedLine = last;
        } catch (IOException e) {
            // Being written or replaced, the next poll reads it.
        }
        return matchedLine != null;
    }

    /** What the reply says about the file, with its last show lines. */
    public Map<String, Object> result(int show) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", file.getPath());
        out.put("bytes", file.length());
        out.put("modified", file.lastModified());
        if (matchedLine != null) out.put("line", matchedLine);
        if (show > 0) out.put("tail", tail(file, show));
        return out;
    }

    /** What the file looks like now, for a timeout's message. */
    public String describe() {
        if (!file.isFile()) return file.getPath() + " is not there";
        if (matches != null) return file.getPath() + " has no line matching " + matches.pattern();
        if (!anyCopy && !writtenSince && lastChange == 0) {
            return file.getPath() + " is still the copy from before the wait (pass --exists to accept it)";
        }
        return file.getPath() + " is " + file.length() + " bytes";
    }

    static List<String> tail(File file, int count) {
        List<String> out = new ArrayList<>();
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            long start = Math.max(0, length - 64L * 1024);
            byte[] bytes = new byte[(int) (length - start)];
            in.seek(start);
            in.readFully(bytes);
            String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\r?\n");
            int from = Math.max(start > 0 ? 1 : 0, lines.length - count);
            for (int i = from; i < lines.length; i++) out.add(lines[i]);
        } catch (IOException e) {
            out.add("(could not read: " + e.getMessage() + ")");
        }
        return out;
    }
}
