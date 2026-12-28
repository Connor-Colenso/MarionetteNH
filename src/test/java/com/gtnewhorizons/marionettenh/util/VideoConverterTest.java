package com.gtnewhorizons.marionettenh.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class VideoConverterTest {

    @TempDir
    Path dir;

    private File script(String body) throws IOException {
        Path file = dir.resolve("ffmpeg");
        Files.write(file, ("#!/bin/sh\n" + body).getBytes());
        assertTrue(
            file.toFile()
                .setExecutable(true));
        return file.toFile();
    }

    @Test
    void anFfmpegThatIsNamedButMissingIsNotSwappedForAnother() {
        assertNull(
            VideoConverter.find(
                dir.resolve("nope")
                    .toString(),
                System.getenv("PATH")));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void findsItOnThePath() throws IOException {
        script("exit 0");
        VideoConverter found = VideoConverter.find(null, "/nowhere" + File.pathSeparator + dir);
        assertNotNull(found);
        assertEquals("ffmpeg", found.name);
        assertEquals(
            dir.resolve("ffmpeg")
                .toString(),
            found.command(new File("a.mov"), new File("a.mp4"), 1280)
                .get(0));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void saysWhatWentWrongAndLeavesNothingBehind() throws IOException {
        VideoConverter bad = VideoConverter.find(script("echo no such codec\nexit 3").getPath(), null);
        File to = dir.resolve("out.mp4")
            .toFile();
        assertEquals("ffmpeg failed with 3: no such codec", bad.convert(new File("in.mov"), to, 1280, 10_000));
        assertEquals(
            1,
            dir.toFile()
                .list().length);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void givesUpOnOneThatHangs() throws IOException {
        VideoConverter slow = VideoConverter.find(script("exec sleep 30").getPath(), null);
        assertEquals(
            "ffmpeg took too long",
            slow.convert(
                new File("in.mov"),
                dir.resolve("out.mp4")
                    .toFile(),
                1280,
                300));
    }
}
