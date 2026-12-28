package com.gtnewhorizons.marionettenh.util;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Turns a recording into an H.264 mp4, which plays anywhere and is a tenth of the size, with a program that's already
 * on the machine: ffmpeg, or the avconvert every Mac has. Nothing is downloaded.
 */
public final class VideoConverter {

    /** Where ffmpeg is, when it isn't on the PATH. */
    public static final String FFMPEG = "MARIONETTE_FFMPEG";

    public final String name;
    private final File program;

    private VideoConverter(String name, File program) {
        this.name = name;
        this.program = program;
    }

    /** The one to use, or null when there is none. */
    public static VideoConverter find(String ffmpeg, String path) {
        if (ffmpeg != null && !ffmpeg.isEmpty()) {
            File file = new File(ffmpeg);
            return file.canExecute() ? new VideoConverter("ffmpeg", file) : null;
        }
        boolean windows = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("win") && File.separatorChar == '\\';
        List<String> dirs = new ArrayList<>();
        if (path != null) dirs.addAll(Arrays.asList(path.split(File.pathSeparator)));
        // A game started from a launcher's icon doesn't get the shell's PATH
        dirs.addAll(Arrays.asList("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"));
        for (String dir : dirs) {
            File file = new File(dir, windows ? "ffmpeg.exe" : "ffmpeg");
            if (file.isFile() && file.canExecute()) return new VideoConverter("ffmpeg", file);
        }
        File apple = new File("/usr/bin/avconvert");
        return apple.canExecute() ? new VideoConverter("avconvert", apple) : null;
    }

    List<String> command(File from, File to, int width) {
        List<String> command = new ArrayList<>();
        command.add(program.getPath());
        if ("ffmpeg".equals(name)) {
            command.addAll(Arrays.asList("-nostdin", "-loglevel", "error", "-y", "-i", from.getPath()));
            command.addAll(Arrays.asList("-c:v", "libx264", "-crf", "21", "-pix_fmt", "yuv420p"));
            command.addAll(Arrays.asList("-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", to.getPath()));
        } else {
            String preset = width <= 1280 ? "Preset1280x720" : width <= 1920 ? "Preset1920x1080" : "Preset3840x2160";
            command.addAll(
                Arrays.asList("--source", from.getPath(), "--output", to.getPath(), "--preset", preset, "--replace"));
        }
        return command;
    }

    /** Null when it worked, else what went wrong. Whatever it had written by then is deleted. */
    public String convert(File from, File to, int width, long timeoutMs) {
        File log = new File(to.getPath() + ".log");
        Process process = null;
        try {
            process = new ProcessBuilder(command(from, to, width)).redirectErrorStream(true)
                .redirectOutput(log)
                .start();
            process.getOutputStream()
                .close();
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) return failed(to, name + " took too long");
            if (process.exitValue() == 0 && to.length() > 0) return null;
            String said = log.isFile()
                ? new String(java.nio.file.Files.readAllBytes(log.toPath()), java.nio.charset.StandardCharsets.UTF_8)
                    .trim()
                : "";
            return failed(
                to,
                name + " failed with " + process.exitValue() + ": " + said.substring(Math.max(0, said.length() - 400)));
        } catch (IOException e) {
            return failed(to, name + " didn't run: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            return failed(to, name + " was interrupted");
        } finally {
            if (process != null) process.destroyForcibly();
            log.delete();
        }
    }

    private static String failed(File to, String why) {
        to.delete();
        return why;
    }
}
