package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WantedListTest {

    @Test
    void gitBashDrivePathsTurnIntoWindowsOnes() {
        assertEquals("C:/Users/x/run/fullpack/Server", MsysPaths.toNative("/c/Users/x/run/fullpack/Server", true));
        assertEquals("D:/", MsysPaths.toNative("/d", true));
        assertEquals("C:/Users/x", MsysPaths.toNative("C:/Users/x", true));
        assertEquals("run/client", MsysPaths.toNative("run/client", true));
        // Not Windows, so a slash path is already right.
        assertEquals("/c/Users/x", MsysPaths.toNative("/c/Users/x", false));
    }

    @Test
    void withoutModSetsTheMatchingJarAsideAndRestorePutsItBack(@TempDir File game) throws IOException {
        File mods = new File(game, "mods");
        File nested = new File(mods, "1.7.10");
        nested.mkdirs();
        File tempora = jar(new File(mods, "Tempora-1.2.jar"), "tempora");
        File other = jar(new File(nested, "other-1.0.jar"), "othermod");

        List<String> moved = ModJars.setAside(game, Collections.singletonList("Tempora"));
        assertEquals(Collections.singletonList("Tempora-1.2.jar"), moved);
        assertFalse(tempora.exists());
        assertTrue(other.exists());

        // A pack task copying it back in before the game starts gets swept up too.
        jar(tempora, "tempora");
        ModJars.sweep(game, Collections.singletonList("tempora"));
        assertFalse(tempora.exists());

        assertEquals(Collections.singletonList("Tempora-1.2.jar"), ModJars.restore(game));
        assertTrue(tempora.exists());
        assertFalse(
            ModJars.asideDir(game)
                .exists());
        assertEquals(Collections.emptyList(), ModJars.restore(game));
    }

    @Test
    void withoutModFailsWithoutMovingAnythingWhenAModidIsMissing(@TempDir File game) throws IOException {
        File mods = new File(game, "mods");
        mods.mkdirs();
        File tempora = jar(new File(mods, "Tempora-1.2.jar"), "tempora");
        IOException e = assertThrows(
            IOException.class,
            () -> ModJars.setAside(game, Arrays.asList("tempora", "nosuchmod")));
        assertTrue(
            e.getMessage()
                .contains("nosuchmod"));
        assertTrue(tempora.exists());
    }

    @Test
    void withModStandsInForThePacksJarUntilRestore(@TempDir File game) throws IOException {
        File mods = new File(game, "mods");
        mods.mkdirs();
        File shipped = jar(new File(mods, "Tempora-1.2.jar"), "tempora");
        File other = jar(new File(mods, "other-1.0.jar"), "othermod");
        // The same file name as the pack's, which a build of the same version has
        File build = jar(new File(new File(game, "built"), "Tempora-1.2.jar"), "tempora");

        List<ModJars.Swap> swaps = ModJars.swapIn(game, Collections.singletonList(build));
        assertEquals(Collections.singletonList("Tempora-1.2.jar"), swaps.get(0).replaced);
        assertFalse(shipped.exists());
        assertTrue(other.exists());
        File standIn = new File(mods, swaps.get(0).name);
        assertTrue(standIn.exists());

        assertEquals(Collections.singletonList("Tempora-1.2.jar"), ModJars.restore(game));
        assertTrue(shipped.exists());
        assertFalse(standIn.exists());
        assertTrue(build.exists());
        assertEquals(2, mods.list().length);
        assertEquals(Collections.emptyList(), ModJars.restore(game));
    }

    @Test
    void withModTouchesNothingWhenAJarIsWrong(@TempDir File game) throws IOException {
        File mods = new File(game, "mods");
        mods.mkdirs();
        File shipped = jar(new File(mods, "Tempora-1.2.jar"), "tempora");
        File build = jar(new File(new File(game, "built"), "Tempora-1.3.jar"), "tempora");
        assertThrows(
            IOException.class,
            () -> ModJars.swapIn(game, Arrays.asList(build, new File(game, "missing.jar"))));
        assertTrue(shipped.exists());
        assertEquals(1, mods.list().length);
    }

    @Test
    void modIdListsSplitOnCommas() {
        assertEquals(Arrays.asList("a", "b"), Launcher.splitIds(" a, ,b "));
        assertEquals(Collections.emptyList(), Launcher.splitIds(null));
    }

    private static File jar(File file, String modid) throws IOException {
        file.getParentFile()
            .mkdirs();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("mcmod.info"));
            zip.write(("[{\"modid\": \"" + modid + "\", \"name\": \"x\"}]").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }
}
