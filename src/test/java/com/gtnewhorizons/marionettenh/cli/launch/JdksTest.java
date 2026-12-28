package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JdksTest {

    @Test
    void findsTheHomeInEveryLayoutGradleLeaves(@TempDir File jdks) throws Exception {
        List<String> homes = Arrays.asList(
            "a-flat",
            "b-nested/jdk-21.0.9",
            "c-mac/Contents/Home",
            // JetBrains Runtimes on a Mac
            "d-jetbrains/jbrsdk_jcef-21.0.9-osx-aarch64-b895.149/Contents/Home");
        for (String home : homes) {
            File folder = new File(jdks, home);
            folder.mkdirs();
            new File(folder, "release").createNewFile();
        }
        new File(jdks, "e-half-downloaded").mkdirs();
        List<String> found = new ArrayList<>();
        for (Jdks.Installed jdk : Jdks.installed(jdks)) {
            assertEquals(
                jdk.name,
                jdks.toPath()
                    .relativize(jdk.home.toPath())
                    .getName(0)
                    .toString());
            found.add(
                jdks.toPath()
                    .relativize(jdk.home.toPath())
                    .toString()
                    .replace('\\', '/'));
        }
        assertEquals(homes, found);
    }
}
