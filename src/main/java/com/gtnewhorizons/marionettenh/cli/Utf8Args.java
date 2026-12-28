package com.gtnewhorizons.marionettenh.cli;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

/**
 * Java on Windows decodes its command line in the ANSI code page, so Cyrillic or CJK arguments arrive as question
 * marks, or as best fit ASCII that looks real ("железн" came through as "gradle"). The environment is read as UTF-16
 * though, so bin/marionette passes the arguments in MARIONETTE_ARGV as well. Without that, as from marionette.cmd or
 * plain java -jar, the real command line is asked of Windows. That takes about half a second, so only for commands
 * that were given free text.
 */
public final class Utf8Args {

    public static final String ENV = "MARIONETTE_ARGV";
    static final char SEPARATOR = '\u001f';
    private static final boolean WINDOWS = System.getProperty("os.name", "")
        .toLowerCase()
        .contains("win");

    private Utf8Args() {}

    static List<String> recover(String[] argv) {
        List<String> fromEnv = fromEnv(argv, System.getenv(ENV));
        if (fromEnv != null) return fromEnv;
        if (WINDOWS && (anyQuestionMark(argv) || hasFreeText(argv))) {
            List<String> fromWindows = fromCommandLine(argv, windowsCommandLine());
            if (fromWindows != null) return fromWindows;
        }
        return new ArrayList<>(Arrays.asList(argv));
    }

    /** Whether any argument is a value for a string argument, or --dir, where a mangled character could hide. */
    static boolean hasFreeText(String[] argv) {
        CommandSpec spec = null;
        for (int i = 0; i < argv.length; i++) {
            String token = argv[i];
            if (!token.startsWith("--")) {
                if (spec == null && !token.startsWith("@")) {
                    spec = CommandTable.get(token);
                    // help, session and the like take no free text worth the wait
                    if (spec == null) return false;
                }
                continue;
            }
            String name = token.substring(2);
            if (name.contains("=")) name = name.substring(0, name.indexOf('='));
            if (spec == null) {
                if ("dir".equals(name)) return true;
                continue;
            }
            ArgSpec arg = spec.arg(name);
            if (arg != null && arg.type == ArgSpec.Type.STRING && arg.choices.isEmpty()) return true;
        }
        return false;
    }

    /** The arguments from MARIONETTE_ARGV, or null when it isn't there or belongs to some other call. */
    static List<String> fromEnv(String[] argv, String env) {
        if (env == null) return null;
        List<String> parts = new ArrayList<>(Arrays.asList(env.split(String.valueOf(SEPARATOR), -1)));
        // printf leaves a separator after the last argument
        if (!parts.isEmpty() && parts.get(parts.size() - 1)
            .isEmpty()) parts.remove(parts.size() - 1);
        return sameArgs(argv, parts) ? parts : null;
    }

    static List<String> fromCommandLine(String[] argv, String commandLine) {
        if (commandLine == null) return null;
        List<String> all = splitWindows(commandLine);
        if (all.size() < argv.length) return null;
        List<String> tail = new ArrayList<>(all.subList(all.size() - argv.length, all.size()));
        return sameArgs(argv, tail) ? tail : null;
    }

    /**
     * Whether real is what the ANSI decoding turned into lossy. ASCII has to match exactly, anything else just has to
     * be one character, which is what gets swapped for a question mark or a best fit.
     */
    static boolean sameArgs(String[] lossy, List<String> real) {
        if (lossy.length != real.size()) return false;
        for (int i = 0; i < lossy.length; i++) {
            String a = lossy[i];
            String b = real.get(i);
            if (a.length() != b.length()) return false;
            for (int c = 0; c < a.length(); c++) {
                if (b.charAt(c) < 128 && a.charAt(c) != b.charAt(c)) return false;
            }
        }
        return true;
    }

    private static boolean anyQuestionMark(String[] argv) {
        for (String arg : argv) {
            if (arg.indexOf('?') >= 0) return true;
        }
        return false;
    }

    /** Splits a command line the way the Microsoft C runtime does, backslash and quote rules included. */
    static List<String> splitWindows(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean any = false;
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (c == '\\') {
                int slashes = 0;
                while (i < line.length() && line.charAt(i) == '\\') {
                    slashes++;
                    i++;
                }
                if (i < line.length() && line.charAt(i) == '"') {
                    for (int s = 0; s < slashes / 2; s++) current.append('\\');
                    if (slashes % 2 == 1) {
                        current.append('"');
                        i++;
                    }
                } else {
                    for (int s = 0; s < slashes; s++) current.append('\\');
                }
                any = true;
                continue;
            }
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i += 2;
                    any = true;
                    continue;
                }
                inQuotes = !inQuotes;
                any = true;
                i++;
                continue;
            }
            if ((c == ' ' || c == '\t') && !inQuotes) {
                if (any) out.add(current.toString());
                current.setLength(0);
                any = false;
                i++;
                continue;
            }
            current.append(c);
            any = true;
            i++;
        }
        if (any) out.add(current.toString());
        return out;
    }

    /** This process's command line as Windows has it, in UTF-16. About a second, so only when it's needed. */
    private static String windowsCommandLine() {
        String name = ManagementFactory.getRuntimeMXBean()
            .getName();
        String pid = name.contains("@") ? name.substring(0, name.indexOf('@')) : name;
        if (!pid.matches("\\d+")) return null;
        String script = "$p = Get-CimInstance Win32_Process -Filter 'ProcessId=" + pid
            + "'; [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($p.CommandLine))";
        try {
            Process process = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script)
                .redirectErrorStream(true)
                .redirectInput(new File("NUL"))
                .start();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = in.read(buffer)) > 0) bytes.write(buffer, 0, read);
            }
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            String encoded = new String(bytes.toByteArray(), StandardCharsets.US_ASCII).trim();
            return new String(
                Base64.getDecoder()
                    .decode(encoded),
                StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
