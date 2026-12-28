package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.session.LaunchRecord;

class ReplayTest {

    @TempDir
    Path temp;

    private long clock = 1_700_000_000_000L;

    private File record(String folder) throws IOException {
        File file = LaunchRecord.location(new File(temp.toFile(), folder));
        file.getParentFile()
            .mkdirs();
        Files.write(file.toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        file.setLastModified(clock += 60_000);
        return file;
    }

    private File jar(File libs, String name, String modid) throws IOException {
        libs.mkdirs();
        File jar = new File(libs, name);
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("mcmod.info"));
            zip.write(("[{\"modid\": \"" + modid + "\", \"name\": \"x\"}]").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        jar.setLastModified(clock += 60_000);
        return jar;
    }

    @Test
    void theRecordedCommandSplitsBackIntoOptions() {
        List<String> words = LaunchRecord.splitCommand(
            "net.minecraft.launchwrapper.Launch --username Developer --gameDir C:\\Games\\My Pack\\Client --tweakClass a.B");
        assertEquals(
            Arrays.asList(
                "net.minecraft.launchwrapper.Launch",
                "--username",
                "Developer",
                "--gameDir",
                "C:\\Games\\My Pack\\Client",
                "--tweakClass",
                "a.B"),
            words);
        assertEquals(Collections.emptyList(), LaunchRecord.splitCommand(""));
    }

    @Test
    void replayUsesTheNewestRecordOfTheFamily() throws Exception {
        File base = new File(temp.toFile(), "Client");
        assertNull(Replay.newestRecordFolder(base), "no record anywhere");
        record("Client");
        record("Client-a");
        record("Client-b").setLastModified(clock - 10 * 60_000);
        // A different pack that only starts with the same name
        record("Client17");
        assertEquals(
            new File(temp.toFile(), "Client-a").getName(),
            Replay.newestRecordFolder(base)
                .getName());
    }

    @Test
    void theBaseGameKeepsItsOwnPlayer() throws Exception {
        File base = new File(temp.toFile(), "Client");
        File bob = new File(temp.toFile(), "Client-Bob");
        write(base, "Developer", "11");
        write(bob, "Bob", "22");
        LaunchRecord asBase = Replay.asPlayerOf(base, bob, LaunchRecord.read(bob));
        assertEquals(Arrays.asList("--username", "Developer", "--uuid", "11"), asBase.args);
    }

    private static void write(File dir, String name, String uuid) throws Exception {
        File file = LaunchRecord.location(dir);
        file.getParentFile()
            .mkdirs();
        Files.write(
            file.toPath(),
            Collections.singletonList(
                "{\"javaMajor\":21,\"args\":[\"--username\",\"" + name + "\",\"--uuid\",\"" + uuid + "\"]}"));
    }

    @Test
    void aStaleBuildIsSwappedForTheNewestOfTheSameMod() throws Exception {
        File libs = new File(temp.toFile(), "mymod/build/libs");
        File old = jar(libs, "mymod-1.0-dev.jar", "mymod");
        File current = jar(libs, "mymod-1.1-master+abc-dirty-dev.jar", "mymod");
        jar(libs, "mymod-1.1-master+abc-dirty-sources.jar", "mymod");
        jar(libs, "mymod-1.1-master+abc-dirty.jar", "mymod");
        jar(libs, "addon-9.9-dev.jar", "myaddon");
        File dependency = jar(new File(temp.toFile(), "gradle/caches"), "dep-2.0.jar", "dep");
        String classpath = String.join(File.pathSeparator, dependency.getPath(), old.getPath(), "classes/java/main");
        List<Map<String, Object>> swapped = new ArrayList<>();
        String now = Replay.newestBuilds(classpath, swapped);
        assertEquals(
            String.join(File.pathSeparator, dependency.getPath(), current.getPath(), "classes/java/main"),
            now);
        assertEquals(1, swapped.size());
        assertEquals(
            "mymod-1.0-dev.jar",
            swapped.get(0)
                .get("from"));
        assertEquals(
            current.getName(),
            swapped.get(0)
                .get("to"));

        List<Map<String, Object>> none = new ArrayList<>();
        assertEquals(now, Replay.newestBuilds(now, none), "already the newest");
        assertTrue(none.isEmpty());
    }

    @Test
    void aDeletedBuildIsFoundByName() throws Exception {
        File libs = new File(temp.toFile(), "mymod/build/libs");
        File current = jar(libs, "mymod-1.1-dev.jar", "mymod");
        jar(libs, "other-2.0-dev.jar", "other");
        current.setLastModified(clock += 60_000);
        File gone = new File(libs, "mymod-1.0-dev.jar");
        List<Map<String, Object>> swapped = new ArrayList<>();
        assertEquals(current.getPath(), Replay.newestBuilds(gone.getPath(), swapped));
    }
}
