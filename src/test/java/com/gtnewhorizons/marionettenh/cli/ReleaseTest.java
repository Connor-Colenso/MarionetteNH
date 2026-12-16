package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Telling a release CLI from a working tree one, and finding the mod jars that go with each. */
class ReleaseTest {

    @TempDir
    Path temp;

    private File file(String path, String text) throws Exception {
        File file = new File(temp.toFile(), path);
        assertTrue(
            file.getParentFile()
                .isDirectory()
                || file.getParentFile()
                    .mkdirs());
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    @Test
    void aReleaseBringsItsOwnJars() throws Exception {
        File cli = file("repo/releases/862c946abc/marionette.jar", "");
        file(
            "repo/releases/862c946abc/release.json",
            "{\"name\":\"862c946abc\",\"commit\":\"862c946abcdef\",\"jar\":\"marionettenh-862c946.jar\"}");
        assertEquals(new File(temp.toFile(), "repo"), Release.repoOf(cli));
        assertEquals(cli.getParentFile(), Release.libsOf(cli));
        Map<String, Object> info = Release.infoOf(cli);
        assertEquals("862c946abcdef", info.get("commit"));
        assertEquals("marionettenh-862c946.jar", info.get("jar"));
    }

    @Test
    void aWorkingTreeBuildUsesBuildLibs() throws Exception {
        File cli = file("repo/build/cli/marionette.jar", "");
        assertEquals(new File(temp.toFile(), "repo"), Release.repoOf(cli));
        assertEquals(new File(temp.toFile(), "repo/build/libs"), Release.libsOf(cli));
        assertNull(Release.infoOf(cli));
    }

    @Test
    void aJarAnywhereElseBelongsToNoRepo() throws Exception {
        File cli = file("Downloads/marionette.jar", "");
        assertNull(Release.repoOf(cli));
        assertNull(Release.libsOf(cli));
        assertNull(Release.infoOf(cli));
        assertNull(Release.repoOf(null));
    }
}
