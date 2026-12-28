package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** launch refusing a dev run with no Marionette, and noticing a game that loaded without it. */
class MissingMarionetteTest {

    @TempDir
    Path temp;

    private File project() {
        File project = new File(temp.toFile(), "SomeMod");
        assertTrue(new File(project, "run/client/mods/1.7.10").mkdirs());
        return project;
    }

    private static void jar(File file, String entry) throws Exception {
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            out.putNextEntry(new ZipEntry(entry));
            out.closeEntry();
        }
    }

    @Test
    void aFreshCloneHasNone() throws Exception {
        File project = project();
        File game = new File(project, "run/client");
        Files.write(
            new File(project, "dependencies.gradle").toPath(),
            "dependencies {}".getBytes(StandardCharsets.UTF_8));
        jar(new File(game, "mods/ic2.jar"), "ic2/Core.class");
        assertFalse(Install.devRunHasIt(game, project, null));
        assertFalse(Install.devRunHasIt(new File(project, "run/nothing-yet"), project, null), "no run folder at all");
        Map<String, Object> refused = Install.missing(game, "runClient");
        assertEquals(Boolean.FALSE, refused.get("ok"));
        Map<?, ?> error = (Map<?, ?>) refused.get("error");
        assertEquals("no_marionette", error.get("code"));
        assertTrue(
            String.valueOf(error.get("message"))
                .contains("--install"));
    }

    @Test
    void aJarInModsByNameOrByWhatIsInIt() throws Exception {
        File project = project();
        File game = new File(project, "run/client");
        jar(new File(game, "mods/marionettenh-1.0-dev.jar"), "x.class");
        assertTrue(Install.devRunHasIt(game, project, null));
        assertTrue(new File(game, "mods/marionettenh-1.0-dev.jar").delete());
        jar(new File(game, "mods/1.7.10/renamed.jar"), "com/gtnewhorizons/marionettenh/MarionetteNH.class");
        assertNotNull(Install.findInMods(game));
        assertTrue(Install.devRunHasIt(game, project, null));
    }

    @Test
    void theBuildCanPutItOnTheClasspath() throws Exception {
        File project = project();
        File game = new File(project, "run/client");
        assertTrue(Install.devRunHasIt(game, project, "-PfullPack.extraMods=../MarionetteNH/build/libs/m.jar"));
        Files.write(
            new File(project, "dependencies.gradle").toPath(),
            "runtimeOnlyNonPublishable(\"com.github.GTNewHorizons:MarionetteNH:1.0:dev\")"
                .getBytes(StandardCharsets.UTF_8));
        assertTrue(Install.devRunHasIt(game, project, null));
    }

    @Test
    void theLoadedLineCountsOnceTheGraceIsUp() throws Exception {
        File log = new File(temp.toFile(), "launch.log");
        LoadWatch watch = new LoadWatch(log, 0);
        File game = new File(temp.toFile(), "nowhere");
        String first = "[00:49:43] [Sound Library Loader/INFO]: Sound engine started\n[00:49:49] [Client thread/INFO]"
            + " [FML]: Forge Mod Loader has success";
        Files.write(log.toPath(), first.getBytes(StandardCharsets.ISO_8859_1));
        watch.poll(1_000);
        assertNull(watch.failure(1_000_000, game), "the line isn't finished yet");
        Files.write(log.toPath(), (first + "fully loaded 67 mods\n").getBytes(StandardCharsets.ISO_8859_1));
        watch.poll(2_000);
        assertNull(watch.failure(2_000 + LoadWatch.GRACE_MS - 1, game));
        Map<String, Object> failed = watch.failure(2_000 + LoadWatch.GRACE_MS, game);
        assertNotNull(failed);
        Map<?, ?> error = (Map<?, ?>) failed.get("error");
        assertEquals("loaded_without_marionette", error.get("code"));
        assertTrue(
            String.valueOf(error.get("loadedLine"))
                .endsWith("Forge Mod Loader has successfully loaded 67 mods"));
    }

    @Test
    void aDedicatedServerCountsAsLoadedToo() {
        LoadWatch watch = new LoadWatch(new File(temp.toFile(), "launch.log"), 0);
        watch.scan(
            Arrays.asList(
                ("[12:00:01] [Server thread/INFO]: Done (0.330s)! For help, type \"help\" or \"?\"\n").split("\n")),
            0);
        assertNotNull(watch.failure(LoadWatch.GRACE_MS, new File(temp.toFile(), "nowhere")));
    }

    @Test
    void readsTheLogAsItGrows() throws Exception {
        File log = new File(temp.toFile(), "launch.log");
        LoadWatch watch = new LoadWatch(log, 0);
        watch.poll(0);
        Files.write(log.toPath(), "> Task :runClient\n".getBytes(StandardCharsets.ISO_8859_1));
        watch.poll(5_000);
        assertNull(watch.failure(100_000, temp.toFile()));
        Files.write(
            log.toPath(),
            "> Task :runClient\n[FML]: Forge Mod Loader has successfully loaded 3 mods\n"
                .getBytes(StandardCharsets.ISO_8859_1));
        watch.poll(5_500);
        assertNull(watch.failure(100_000, temp.toFile()), "read at most once a second");
        watch.poll(6_000);
        assertNotNull(watch.failure(6_000 + LoadWatch.GRACE_MS, temp.toFile()));
    }

    @Test
    void theGameDirFlagMatchesOnlyThatFolder() {
        File game = new File(temp.toFile(), "run/client");
        String path = game.getAbsolutePath();
        assertTrue(LoadWatch.startsGame("java -cp x GradleStart --gameDir " + path + " --assetsDir y", game));
        assertTrue(LoadWatch.startsGame("java GradleStart --gameDir \"" + path + "\"", game));
        assertTrue(LoadWatch.startsGame("java GradleStart --gameDir " + path + File.separator, game));
        assertFalse(LoadWatch.startsGame("java GradleStart --gameDir " + path + "-b --assetsDir y", game));
        assertFalse(LoadWatch.startsGame("java -jar marionette.jar --dir " + path + " launch", game));
    }

    @Test
    void fmlStoppingBeforePreInitFailsAtOnce() {
        LoadWatch watch = new LoadWatch(new File(temp.toFile(), "launch.log"), 0);
        watch.scan(
            Arrays.asList(
                ("[01:03:26] [Client thread/ERROR] [FML]: Found a duplicate mod marionettenh at [C:\\run\\client\\mods\\"
                    + "marionettenh-1.0-dev.jar, C:\\run\\client\\mods\\marionette-dev.jar]\n"
                    + "[01:03:26] [Client thread/WARN] [FML]: There were errors previously. Not beginning mod initialization"
                    + " phase\n").split("\n")),
            1_000);
        Map<String, Object> failed = watch.failure(1_000, new File(temp.toFile(), "nowhere"));
        assertNotNull(failed, "no grace, preInit is never coming");
        Map<?, ?> error = (Map<?, ?>) failed.get("error");
        assertEquals("fml_error", error.get("code"));
        assertTrue(
            String.valueOf(error.get("message"))
                .contains("--install takes out every copy"));
        assertTrue(
            String.valueOf(((List<?>) error.get("fmlErrors")).get(0))
                .startsWith("Found a duplicate mod marionettenh at"));
    }

    @Test
    void aMissingDependencySaysWhich() {
        LoadWatch watch = new LoadWatch(new File(temp.toFile(), "launch.log"), 0);
        watch.scan(
            Arrays.asList(
                ("[10:00:00] [Client thread/ERROR] [FML]: The mod tempora (Tempora) requires mods [gtnhlib] to be available\n"
                    + "[10:00:00] [Client thread/WARN] [FML]: There were errors previously. Not beginning mod initialization"
                    + " phase\n").split("\n")),
            0);
        Map<?, ?> error = (Map<?, ?>) watch.failure(0, new File(temp.toFile(), "nowhere"))
            .get("error");
        assertTrue(
            String.valueOf(error.get("message"))
                .contains("The mod tempora (Tempora) requires mods [gtnhlib] to be available"));
    }

    @Test
    void installFindsRenamedCopiesByWhatIsInThem() throws Exception {
        File mods = new File(project(), "run/client/mods");
        File keep = new File(mods, "marionettenh-2.0-dev.jar");
        jar(keep, "com/gtnewhorizons/marionettenh/MarionetteNH.class");
        jar(new File(mods, "marionette-dev.jar"), "com/gtnewhorizons/marionettenh/MarionetteNH.class");
        jar(new File(mods, "1.7.10/old.jar"), "com/gtnewhorizons/marionettenh/MarionetteNH.class");
        jar(new File(mods, "marionette-fan-addon.jar"), "fan/Addon.class");
        jar(new File(mods, "ic2.jar"), "ic2/Core.class");
        List<File> others = Install.otherCopies(mods, keep);
        assertEquals(2, others.size(), String.valueOf(others));
        assertTrue(others.contains(new File(mods, "marionette-dev.jar")));
        assertTrue(others.contains(new File(mods, "1.7.10/old.jar")));
    }

    @Test
    void onlyTheGameFolderSaysItIsAPack() throws Exception {
        // A checkout under a folder with fullpack in its name is still a dev run
        File checkout = new File(temp.toFile(), "uie-fullpack/SomeMod");
        File dev = new File(checkout, "run/client");
        assertTrue(dev.mkdirs());
        assertTrue(Install.wantsDevJar(dev, "runClient"));
        assertTrue(Install.wantsDevJar(dev, null));
        assertFalse(Install.wantsDevJar(dev, "runFullPackClient17"));

        // The usual pack folders, before and after their first run, and an instance next to one
        File pack = new File(checkout, "run/fullpack/Client17");
        assertFalse(Install.wantsDevJar(pack, "runClient"), "replay and --command keep the default task");
        File other = new File(temp.toFile(), "packs/Client17-alt");
        assertTrue(new File(other, ".fullpack").mkdirs());
        assertFalse(Install.wantsDevJar(other, "runClient"));
        assertFalse(Install.wantsDevJar(new File(temp.toFile(), "gtnh-fullpack"), "runClient"));
    }

    @Test
    void psElapsedTimeBecomesAStartTime() {
        assertEquals(1_000_000 - 307_000, LoadWatch.startedFromElapsed("05:07", 1_000_000));
        assertEquals(10_000_000 - 3_723_000, LoadWatch.startedFromElapsed("1:02:03", 10_000_000));
        assertEquals(
            1_000_000_000L - (2 * 86_400 + 3_600) * 1000L,
            LoadWatch.startedFromElapsed("2-01:00:00", 1_000_000_000L));
        assertEquals(-1, LoadWatch.startedFromElapsed("soon", 0));
    }
}
