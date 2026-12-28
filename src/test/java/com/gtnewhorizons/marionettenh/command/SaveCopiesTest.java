package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SaveCopiesTest {

    private static void write(File file, String text) throws IOException {
        file.getParentFile()
            .mkdirs();
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    void snapshotAndRestoreRoundTripWithoutTheLock(@TempDir File game) throws IOException {
        File save = new File(game, "saves/w");
        write(new File(save, "level.dat"), "one");
        write(new File(save, "session.lock"), "lock");
        write(new File(save, "region/r.0.0.mca"), "chunks");
        SaveCopies.snapshot(game, "w", "base");
        write(new File(save, "level.dat"), "two");
        write(new File(save, "extra.dat"), "new");
        Map<String, Object> restored = SaveCopies.restore(game, "w", "base");
        assertEquals(2L, restored.get("files"));
        assertEquals("one", read(new File(save, "level.dat")));
        assertEquals("chunks", read(new File(save, "region/r.0.0.mca")));
        assertFalse(new File(save, "extra.dat").exists());
        assertFalse(new File(save, "session.lock").exists());
        assertEquals(
            1,
            SaveCopies.list(game)
                .size());
    }

    @Test
    void aFailedCopyLeavesTheOldSaveAlone(@TempDir File game) throws IOException {
        File save = new File(game, "saves/w");
        write(new File(save, "level.dat"), "keep me");
        // A snapshot that isn't a folder of files, so the copy fails part way
        assertThrows(IOException.class, () -> SaveCopies.restore(game, "w", "missing"));
        assertEquals("keep me", read(new File(save, "level.dat")));
        File from = new File(game, "not-there");
        assertThrows(IOException.class, () -> SaveCopies.replace(from, save));
        assertEquals("keep me", read(new File(save, "level.dat")));
        assertFalse(new File(game, "saves/w.marionette-new").exists());
        assertTrue(save.isDirectory());
    }

    @Test
    void aSaveKeptElsewhereThroughALinkIsCopiedWhole(@TempDir File game) throws IOException {
        File real = new File(game, "other-drive/w");
        write(new File(real, "level.dat"), "one");
        write(new File(real, "region/r.0.0.mca"), "chunks");
        File save = new File(game, "saves/w");
        save.getParentFile()
            .mkdirs();
        try {
            Files.createSymbolicLink(save.toPath(), real.toPath());
        } catch (IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "links aren't allowed here");
        }
        assertEquals(
            2L,
            SaveCopies.snapshot(game, "w", "base")
                .get("files"));
        write(new File(save, "level.dat"), "two");
        SaveCopies.restore(game, "w", "base");
        assertEquals("one", read(new File(save, "level.dat")));
        assertEquals("two", read(new File(real, "level.dat")));
    }

    @Test
    void worldSnapshotsGoAsideAndComeBack(@TempDir File game) throws Exception {
        File save = new File(game, "saves/test");
        new File(save, "region").mkdirs();
        Files.write(new File(save, "level.dat").toPath(), new byte[] { 1, 2, 3 });
        Files.write(new File(save, "session.lock").toPath(), new byte[] { 9 });
        Map<String, Object> made = SaveCopies.snapshot(game, "test", "built");
        assertEquals(1L, made.get("files"));
        Files.write(new File(save, "level.dat").toPath(), new byte[] { 7 });
        Files.write(new File(save, "junk.dat").toPath(), new byte[] { 7 });
        SaveCopies.restore(game, "test", "built");
        assertEquals(3, Files.readAllBytes(new File(save, "level.dat").toPath()).length);
        assertFalse(new File(save, "junk.dat").exists());
        assertEquals(
            1,
            SaveCopies.list(game)
                .size());
    }
}
