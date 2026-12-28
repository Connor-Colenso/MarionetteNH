package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MsysPathsTest {

    @Test
    void gitBashDrivePathsTurnIntoWindowsOnes() {
        assertEquals("C:/Users/x/run/fullpack/Server", MsysPaths.toNative("/c/Users/x/run/fullpack/Server", true));
        assertEquals("D:/", MsysPaths.toNative("/d", true));
        assertEquals("C:/Users/x", MsysPaths.toNative("C:/Users/x", true));
        assertEquals("run/client", MsysPaths.toNative("run/client", true));
        // Not Windows, so a slash path is already right.
        assertEquals("/c/Users/x", MsysPaths.toNative("/c/Users/x", false));
    }
}
