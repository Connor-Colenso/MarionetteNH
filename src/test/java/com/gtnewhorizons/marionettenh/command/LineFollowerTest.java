package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LineFollowerTest {

    @TempDir
    File dir;
    private File log;

    @BeforeEach
    void anEmptyLog() throws IOException {
        log = new File(dir, "latest.log");
        write("");
    }

    private void write(String text) throws IOException {
        Files.write(log.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private void append(byte[] bytes) throws IOException {
        Files.write(log.toPath(), bytes, StandardOpenOption.APPEND);
    }

    @Test
    void aCharacterCutInHalfComesOutWhole() throws Exception {
        LineFollower follower = new LineFollower(log, 0);
        byte[] line = "§cTempérature 温度\r\nnext".getBytes(StandardCharsets.UTF_8);
        append(Arrays.copyOf(line, 1));
        assertEquals(Collections.emptyList(), follower.read(1 << 20));
        append(Arrays.copyOfRange(line, 1, line.length));
        assertEquals(Collections.singletonList("§cTempérature 温度"), follower.read(1 << 20));
        append("\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(Collections.singletonList("next"), follower.read(1 << 20));
    }

    @Test
    void oneLineInAnotherCharsetDoesNotSpoilTheRest() throws Exception {
        append("温度\n".getBytes(StandardCharsets.UTF_8));
        append("café\n".getBytes(Charset.forName("windows-1252")));
        assertEquals(Arrays.asList("温度", "café"), new LineFollower(log, 0).read(1 << 20));
    }

    @Test
    void aShorterFileIsANewLog() throws Exception {
        write("a long first line\nhalf");
        LineFollower follower = new LineFollower(log, 0);
        assertEquals(Collections.singletonList("a long first line"), follower.read(1 << 20));
        write("new\n");
        assertEquals(Collections.singletonList("new"), follower.read(1 << 20), "without the old log's half line");
    }

    @Test
    void skippingAheadStartsAtTheNextWholeLine() throws Exception {
        write("one\ntwo\nthree\n");
        LineFollower follower = new LineFollower(log, 0);
        follower.skipTo(5);
        assertEquals(Collections.singletonList("three"), follower.read(1 << 20));
    }

    @Test
    void waitForLogMatchesWhatTheLogReallySays() throws Exception {
        LogTail tail = new LogTail(Collections.singletonList(log), Pattern.compile("温度 is §c\\d+"), false);
        append("[10:00:00] [Server thread/INFO] [Mod]: 温度 is §c300\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(tail.poll());
        assertTrue(
            tail.matched()
                .endsWith("温度 is §c300"),
            tail.matched());
    }

    @Test
    void aNewLogDoesNotContinueTheOldOnesLastLine() throws Exception {
        LogTail tail = new LogTail(Collections.singletonList(log), Pattern.compile("^ready$"), false);
        append("cut off when the game was kill".getBytes(StandardCharsets.UTF_8));
        assertFalse(tail.poll());
        write("ready\n");
        Thread.sleep(150);
        assertTrue(tail.poll());
    }
}
