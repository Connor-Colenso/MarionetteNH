package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Git Bash paths such as /c/Users/x on Windows. bin/marionette turns path conversion off so /give survives, which also
 * leaves --dir and @/c/... targets in the MSYS form that Java can't open.
 */
public final class MsysPaths {

    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");
    private static final Pattern DRIVE = Pattern.compile("^/([a-zA-Z])(/.*)?$");

    private MsysPaths() {}

    public static String toNative(String path) {
        return toNative(path, WINDOWS);
    }

    public static String toNative(String path, boolean windows) {
        if (!windows || path == null || !path.startsWith("/") || path.startsWith("//")) return path;
        Matcher drive = DRIVE.matcher(path);
        if (drive.matches()) {
            String rest = drive.group(2);
            return drive.group(1)
                .toUpperCase() + ":"
                + (rest == null ? "/" : rest);
        }
        // /tmp, /home and the like only Git Bash knows, so ask it.
        String converted = cygpath(path);
        return converted != null ? converted : path;
    }

    private static String cygpath(String path) {
        try {
            Process process = new ProcessBuilder("cygpath", "-w", path).redirectErrorStream(true)
                .start();
            String line;
            try (BufferedReader in = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                line = in.readLine();
            }
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0 || line == null) return null;
            return new File(line.trim()).getPath();
        } catch (Exception e) {
            return null;
        }
    }
}
