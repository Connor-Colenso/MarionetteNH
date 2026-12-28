package com.gtnewhorizons.marionettenh.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MovWriterTest {

    @TempDir
    Path dir;

    /** Where the inside of the box at this path starts, looking into the nth track. */
    private static int find(ByteBuffer file, int track, String... path) {
        int from = 0;
        int to = file.capacity();
        for (String name : path) {
            int skip = name.equals("trak") ? track : 0;
            int found = -1;
            for (int at = from; at < to;) {
                long size = file.getInt(at) & 0xFFFFFFFFL;
                if (size == 1) size = file.getLong(at + 8);
                assertTrue(size >= 8 && at + size <= to, "box at " + at + " has size " + size);
                if (name(file, at).equals(name) && skip-- == 0) {
                    found = at;
                    to = (int) (at + size);
                    break;
                }
                at += (int) size;
            }
            if (found < 0) return -1;
            from = found + 8;
        }
        return from;
    }

    private static String name(ByteBuffer file, int at) {
        byte[] name = new byte[4];
        for (int i = 0; i < 4; i++) name[i] = file.get(at + 4 + i);
        return new String(name, StandardCharsets.US_ASCII);
    }

    private static List<String> topLevel(ByteBuffer file) {
        List<String> names = new ArrayList<>();
        for (int at = 0; at < file.capacity();) {
            names.add(name(file, at));
            long size = file.getInt(at) & 0xFFFFFFFFL;
            at += (int) (size == 1 ? file.getLong(at + 8) : size);
        }
        return names;
    }

    private ByteBuffer read(File file) throws IOException {
        return ByteBuffer.wrap(Files.readAllBytes(file.toPath()));
    }

    private static final String[] STBL = { "moov", "trak", "mdia", "minf", "stbl" };

    private static int table(ByteBuffer file, int track, String name) {
        String[] path = java.util.Arrays.copyOf(STBL, STBL.length + 1);
        path[STBL.length] = name;
        return find(file, track, path);
    }

    @Test
    void framesKeepTheirTimesAndBytes() throws IOException {
        File file = dir.resolve("a.mov")
            .toFile();
        MovWriter writer = new MovWriter(file, 320, 180, false, 100, 10);
        assertTrue(writer.frame(new byte[] { 1, 2, 3, 9 }, 3, 0));
        assertTrue(writer.frame(new byte[] { 4, 5 }, 2, 40));
        assertTrue(writer.frame(new byte[] { 6 }, 1, 140));
        writer.finish(200);
        ByteBuffer mov = read(file);
        assertEquals(java.util.Arrays.asList("ftyp", "moov", "free", "mdat"), topLevel(mov));

        int stts = table(mov, 0, "stts");
        assertEquals(3, mov.getInt(stts + 4));
        int[] runs = new int[6];
        for (int i = 0; i < 6; i++) runs[i] = mov.getInt(stts + 8 + 4 * i);
        assertArrayEquals(new int[] { 1, 40, 1, 100, 1, 60 }, runs);
        int stsz = table(mov, 0, "stsz");
        assertEquals(3, mov.getInt(stsz + 12));
        int co64 = table(mov, 0, "co64");
        long second = mov.getLong(co64 + 8 + 8);
        assertEquals(4, mov.get((int) second));
        assertArrayEquals(new byte[] { 4, 5 }, writer.frame(file, 1));
        assertEquals(-1, table(mov, 1, "stsz"));
    }

    @Test
    void framesThatLastEquallyLongShareARow() throws IOException {
        File file = dir.resolve("b.mov")
            .toFile();
        MovWriter writer = new MovWriter(file, 320, 180, false, 100, 10);
        for (int i = 0; i < 10; i++) writer.frame(new byte[] { 1 }, 1, i * 50L);
        writer.finish(500);
        ByteBuffer mov = read(file);
        int stts = table(mov, 0, "stts");
        assertEquals(1, mov.getInt(stts + 4));
        assertEquals(10, mov.getInt(stts + 8));
        assertEquals(50, mov.getInt(stts + 12));
    }

    @Test
    void soundGoesInTheSecondTrack() throws IOException {
        File file = dir.resolve("c.mov")
            .toFile();
        MovWriter writer = new MovWriter(file, 320, 180, true, 100, 10);
        writer.frame(new byte[] { 1 }, 1, 0);
        byte[] pcm = new byte[MovWriter.AUDIO_RATE * 4];
        pcm[0] = 42;
        writer.audio(pcm, pcm.length);
        writer.audio(pcm, 400);
        writer.finish(1000);
        ByteBuffer mov = read(file);
        int stsz = table(mov, 1, "stsz");
        assertEquals(4, mov.getInt(stsz + 4));
        assertEquals(MovWriter.AUDIO_RATE + 100, mov.getInt(stsz + 8));
        int co64 = table(mov, 1, "co64");
        assertEquals(5, mov.getInt(co64 + 4));
        assertEquals(42, mov.get((int) mov.getLong(co64 + 8)));
        // Four pieces the same length and a short one
        int stsc = table(mov, 1, "stsc");
        assertEquals(2, mov.getInt(stsc + 4));
        assertEquals(5, mov.getInt(stsc + 8 + 12));
        assertEquals(100, mov.getInt(stsc + 8 + 16));
    }

    @Test
    void aFileNobodyFinishedHasWhatItHadAtTheCheckpoint() throws IOException {
        File file = dir.resolve("d.mov")
            .toFile();
        MovWriter writer = new MovWriter(file, 320, 180, false, 100, 10);
        writer.frame(new byte[] { 1 }, 1, 0);
        writer.frame(new byte[] { 2 }, 1, 50);
        writer.checkpoint();
        writer.frame(new byte[] { 3 }, 1, 100);
        writer.close();
        ByteBuffer mov = read(file);
        assertEquals(2, mov.getInt(table(mov, 0, "stsz") + 8));
        assertFalse(writer.frame(new byte[] { 4 }, 1, 150));
    }

    @Test
    void aFullIndexTakesNoMore() throws IOException {
        File file = dir.resolve("e.mov")
            .toFile();
        MovWriter writer = new MovWriter(file, 320, 180, true, 3, 1);
        for (int i = 0; i < 3; i++) assertTrue(writer.frame(new byte[] { 1 }, 1, i * i * 10L));
        assertFalse(writer.frame(new byte[] { 1 }, 1, 200));
        byte[] pcm = new byte[MovWriter.AUDIO_RATE * 4 * 20];
        writer.audio(pcm, pcm.length);
        writer.finish(300);
        assertEquals(3, writer.frames());
        assertEquals(java.util.Arrays.asList("ftyp", "moov", "free", "mdat"), topLevel(read(file)));
    }
}
