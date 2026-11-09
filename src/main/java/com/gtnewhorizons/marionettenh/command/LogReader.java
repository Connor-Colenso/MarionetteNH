package com.gtnewhorizons.marionettenh.command;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Reads game logs and crash reports. No game classes, so the CLI can run the same code when the game is gone or hung,
 * which is exactly when a crash report matters.
 */
public final class LogReader {

    /** Only the end of a log is read, a full-pack log can be hundreds of megabytes. */
    private static final long MAX_TAIL_BYTES = 32L * 1024 * 1024;

    private LogReader() {}

    private static String fmlLogName(File gameDir) {
        return new File(new File(gameDir, "logs"), "fml-server-latest.log").isFile()
            && !new File(new File(gameDir, "logs"), "fml-client-latest.log").isFile() ? "fml-server-latest.log"
                : "fml-client-latest.log";
    }

    /**
     * Neither log has everything. Mods' debug lines only reach the FML one, a server's chat only reaches latest.log.
     */
    public static List<File> liveLogs(File gameDir) {
        File logs = new File(gameDir, "logs");
        return Arrays.asList(new File(logs, fmlLogName(gameDir)), new File(logs, "latest.log"));
    }

    public static Map<String, Object> read(File gameDir, Map<String, Object> args) throws IOException {
        String source = (String) args.get("source");
        int limit = ((Long) args.get("lines")).intValue();
        Pattern grep = compile((String) args.get("grep"));
        if ("crash".equals(source)) {
            File newest = newestCrashReport(gameDir);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("source", source);
            if (newest == null) {
                out.put("path", null);
                out.put("lines", new ArrayList<String>());
                out.put("total", 0L);
                return out;
            }
            return result(source, newest, limit, grep, true);
        }
        String name = "fml".equals(source) ? fmlLogName(gameDir) : "latest.log";
        File file = new File(new File(gameDir, "logs"), name);
        if (!file.isFile()) {
            throw new IOException("no such log: " + file);
        }
        return result(source, file, limit, grep, false);
    }

    private static Pattern compile(String regex) {
        if (regex == null) return null;
        try {
            return Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            throw new ArgSpec.ArgException("grep is not a valid regex: " + e.getDescription());
        }
    }

    static File newestCrashReport(File gameDir) {
        File[] reports = new File(gameDir, "crash-reports").listFiles();
        if (reports == null) return null;
        File newest = null;
        for (File report : reports) {
            if (report.isFile() && report.getName()
                .startsWith("crash-") && (newest == null || report.lastModified() > newest.lastModified())) {
                newest = report;
            }
        }
        return newest;
    }

    private static Map<String, Object> result(String source, File file, int limit, Pattern grep, boolean fromTop)
        throws IOException {
        Decoded decoded = decode(readTail(file));
        List<String> lines = new ArrayList<>(Arrays.asList(decoded.text.split("\\r?\\n", -1)));
        if (!lines.isEmpty() && lines.get(lines.size() - 1)
            .isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        if (grep != null) {
            List<String> matched = new ArrayList<>();
            for (String line : lines) {
                if (grep.matcher(line)
                    .find()) matched.add(line);
            }
            lines = matched;
        }
        int total = lines.size();
        // A crash report's useful part is the top, a log's is the end.
        List<String> window = fromTop ? lines.subList(0, Math.min(limit, total))
            : lines.subList(Math.max(0, total - limit), total);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", source);
        out.put("path", file.getAbsolutePath());
        out.put("modifiedMs", file.lastModified());
        out.put("charset", decoded.charset);
        out.put("total", (long) total);
        out.put("lines", new ArrayList<>(window));
        return out;
    }

    private static byte[] readTail(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long start = Math.max(0, in.length() - MAX_TAIL_BYTES);
            in.seek(start);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    static final class Decoded {

        final String text;
        final String charset;

        Decoded(String text, String charset) {
            this.text = text;
            this.charset = charset;
        }
    }

    /**
     * Log files are written in whatever file.encoding the game ran with, and that is not recorded anywhere. Strict
     * UTF-8
     * almost never passes by accident on Cp1252 text with accents or section signs, so try that first and otherwise use
     * Cp1252, the encoding Windows dev launches actually fall back to.
     */
    static Decoded decode(byte[] bytes) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
            return new Decoded(text, "UTF-8");
        } catch (CharacterCodingException e) {
            Charset fallback = Charset.isSupported("windows-1252") ? Charset.forName("windows-1252")
                : StandardCharsets.ISO_8859_1;
            return new Decoded(new String(bytes, fallback), fallback.name());
        }
    }
}
