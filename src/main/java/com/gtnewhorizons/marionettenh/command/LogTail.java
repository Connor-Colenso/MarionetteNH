package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Follows log files from a point onwards and reports the first line that matches. */
public final class LogTail {

    private static final long POLL_MS = 100;
    private static final int MAX_READ = 1 << 20;

    private final List<LineFollower> files = new ArrayList<>();
    private final Pattern pattern;
    private long lastPoll;
    private String matched;

    /** From the start of the files when fromStart is set, otherwise only what gets written from now on. */
    public LogTail(List<File> files, Pattern pattern, boolean fromStart) {
        for (File file : files) {
            this.files.add(new LineFollower(file, fromStart ? 0 : file.length()));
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
        for (LineFollower followed : files) {
            try {
                read(followed);
            } catch (IOException e) {
                // A log rotates at startup and can be briefly missing. The next poll tries again.
            }
            if (matched != null) return true;
        }
        return false;
    }

    private void read(LineFollower followed) throws IOException {
        while (true) {
            long before = followed.offset();
            for (String line : followed.read(MAX_READ)) {
                if (pattern.matcher(line)
                    .find()) {
                    matched = line;
                    return;
                }
            }
            if (followed.offset() == before) return;
        }
    }
}
