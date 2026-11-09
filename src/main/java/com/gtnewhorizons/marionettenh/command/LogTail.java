package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Follows log files from a point onwards and reports the first line that matches. */
public final class LogTail {

    private static final long POLL_MS = 100;
    private static final int MAX_READ = 1 << 20;

    private static final class Followed {

        final File file;
        long offset;
        String partial = "";

        Followed(File file, boolean fromStart) {
            this.file = file;
            offset = fromStart ? 0 : file.length();
        }
    }

    private final List<Followed> files = new ArrayList<>();
    private final Pattern pattern;
    private long lastPoll;
    private String matched;

    /** From the start of the files when fromStart is set, otherwise only what gets written from now on. */
    public LogTail(List<File> files, Pattern pattern, boolean fromStart) {
        for (File file : files) {
            this.files.add(new Followed(file, fromStart));
        }
        this.pattern = pattern;
    }

    public String matched() {
        return matched;
    }

    /** True once a line has matched. Cheap to call every frame, it only reads the files a few times a second. */
    public boolean poll() {
        if (matched != null) return true;
        long now = System.currentTimeMillis();
        if (now - lastPoll < POLL_MS) return false;
        lastPoll = now;
        for (Followed followed : files) {
            try {
                read(followed);
            } catch (IOException e) {
                // A log rotates at startup and can be briefly missing. The next poll tries again.
            }
            if (matched != null) return true;
        }
        return false;
    }

    private void read(Followed followed) throws IOException {
        if (!followed.file.isFile()) return;
        try (RandomAccessFile in = new RandomAccessFile(followed.file, "r")) {
            long length = in.length();
            if (length < followed.offset) followed.offset = 0;
            while (followed.offset < length && matched == null) {
                int size = (int) Math.min(MAX_READ, length - followed.offset);
                byte[] bytes = new byte[size];
                in.seek(followed.offset);
                in.readFully(bytes);
                followed.offset += size;
                consume(followed, new String(bytes, StandardCharsets.ISO_8859_1));
            }
        }
    }

    private void consume(Followed followed, String text) {
        String[] lines = (followed.partial + text).split("\r?\n", -1);
        followed.partial = lines[lines.length - 1];
        for (int i = 0; i < lines.length - 1; i++) {
            if (pattern.matcher(lines[i])
                .find()) {
                matched = lines[i];
                return;
            }
        }
    }
}
