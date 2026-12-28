package com.gtnewhorizons.marionettenh.command;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The whole lines a log gains, a read at a time. The unfinished last line is kept as bytes until the rest of it comes,
 * so a character cut in half by a read is never decoded as two wrong ones.
 */
public final class LineFollower {

    private final File file;
    private long offset;
    private boolean skipFirst;
    private ByteArrayOutputStream partial = new ByteArrayOutputStream();

    /** From this byte on. */
    public LineFollower(File file, long offset) {
        this.file = file;
        this.offset = offset;
    }

    public File file() {
        return file;
    }

    /** Where the next read starts. */
    public long offset() {
        return offset;
    }

    /** Carries on from here instead, at the next line to start. */
    public void skipTo(long to) {
        offset = to;
        skipFirst = to > 0;
        partial = new ByteArrayOutputStream();
    }

    /**
     * The lines finished since last time, from at most this many new bytes. A file that got shorter is a new log, read
     * from its top. Empty when there's nothing new or no file.
     */
    public List<String> read(int maxBytes) throws IOException {
        List<String> out = new ArrayList<>();
        if (!file.isFile()) return out;
        byte[] bytes;
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            if (length < offset) skipTo(0);
            if (length == offset) return out;
            bytes = new byte[(int) Math.min(maxBytes, length - offset)];
            in.seek(offset);
            in.readFully(bytes);
            offset += bytes.length;
        }
        int start = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] != '\n') continue;
            partial.write(bytes, start, i - start);
            start = i + 1;
            if (skipFirst) skipFirst = false;
            else out.add(decode(partial.toByteArray()));
            partial.reset();
        }
        partial.write(bytes, start, bytes.length - start);
        return out;
    }

    /** A log is in whatever charset its game ran with, so each line is UTF-8 when it can be, as LogReader reads it. */
    static String decode(byte[] line) {
        int end = line.length;
        if (end > 0 && line[end - 1] == '\r') end--;
        boolean ascii = true;
        for (int i = 0; i < end && ascii; i++) ascii = line[i] >= 0;
        if (ascii) return new String(line, 0, end, StandardCharsets.US_ASCII);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(line, 0, end))
                .toString();
        } catch (CharacterCodingException e) {
            return new String(line, 0, end, LogReader.FALLBACK);
        }
    }
}
