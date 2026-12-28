package com.gtnewhorizons.marionettenh.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GameRegistryTest {

    @TempDir
    File temp;

    @AfterEach
    void usualFolder() {
        System.clearProperty(GameRegistry.FOLDER_PROPERTY);
    }

    @Test
    void aGameIsOnTheListUntilItsFileGoes() throws Exception {
        System.setProperty(GameRegistry.FOLDER_PROPERTY, new File(temp, "games").getPath());
        assertTrue(
            GameRegistry.list()
                .isEmpty());
        File game = new File(temp, "server");
        File file = GameRegistry.write(game, 42, 1234);
        assertEquals(
            1,
            GameRegistry.list()
                .size());
        GameRegistry.Entry entry = GameRegistry.list()
            .get(0);
        assertEquals(42, entry.pid);
        assertEquals(1234, entry.started);
        assertEquals(game.getAbsoluteFile(), entry.gameDir);
        java.nio.file.Files.write(new File(temp, "games/43.json").toPath(), new byte[] { '{' });
        assertEquals(
            1,
            GameRegistry.list()
                .size(),
            "half a file is skipped");
        assertTrue(file.delete());
        assertTrue(
            GameRegistry.list()
                .isEmpty());
    }
}
