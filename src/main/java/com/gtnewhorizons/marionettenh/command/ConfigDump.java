package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Flattens the config folder into rows that diff well: one row per file with its hash, and one row per setting for
 * files in Forge's .cfg format. Plain files only, so a setting a mod holds in memory will not show up here.
 */
public final class ConfigDump {

    private static final long MAX_PARSE_BYTES = 8L * 1024 * 1024;
    private static final Pattern VALUE = Pattern.compile("^\\s*[BIDS]:(\"[^\"]+\"|[^=<]+?)\\s*=(.*)$");
    private static final Pattern LIST_START = Pattern.compile("^\\s*[BIDS]:(\"[^\"]+\"|[^=<]+?)\\s*<\\s*$");
    private static final Pattern CATEGORY = Pattern.compile("^\\s*(\"[^\"]+\"|[^#=<>{}]+?)\\s*\\{\\s*$");

    private ConfigDump() {}

    public static List<Map<String, Object>> dump(File configDir, Pattern filter) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        Path root = configDir.toPath();
        if (!configDir.isDirectory()) return rows;
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(Files::isRegularFile)
                .sorted()
                .collect(Collectors.toList());
        }
        for (Path file : files) {
            String relative = root.relativize(file)
                .toString()
                .replace('\\', '/');
            if (filter != null && !filter.matcher(relative)
                .find()) continue;
            byte[] bytes = Files.readAllBytes(file);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", relative);
            row.put("size", (long) bytes.length);
            row.put("sha256", sha256(bytes));
            rows.add(row);
            if (relative.endsWith(".cfg") && bytes.length <= MAX_PARSE_BYTES) {
                parseForgeConfig(relative, new String(bytes, StandardCharsets.UTF_8), rows);
            }
        }
        return rows;
    }

    static void parseForgeConfig(String file, String text, List<Map<String, Object>> rows) {
        Deque<String> categories = new ArrayDeque<>();
        String listName = null;
        List<String> listValues = null;
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (listName != null) {
                if (">".equals(trimmed)) {
                    rows.add(setting(file, categories, listName, listValues));
                    listName = null;
                } else {
                    listValues.add(trimmed);
                }
                continue;
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("~")) continue;
            Matcher list = LIST_START.matcher(line);
            if (list.matches()) {
                listName = unquote(list.group(1));
                listValues = new ArrayList<>();
                continue;
            }
            Matcher value = VALUE.matcher(line);
            if (value.matches()) {
                rows.add(setting(file, categories, unquote(value.group(1)), value.group(2)));
                continue;
            }
            if ("}".equals(trimmed)) {
                categories.pollLast();
                continue;
            }
            Matcher category = CATEGORY.matcher(line);
            if (category.matches()) categories.addLast(unquote(category.group(1)));
        }
    }

    private static Map<String, Object> setting(String file, Deque<String> categories, String name, Object value) {
        Map<String, Object> row = new LinkedHashMap<>();
        StringBuilder key = new StringBuilder(file).append('#');
        for (String category : categories) {
            key.append(category)
                .append('.');
        }
        row.put(
            "key",
            key.append(name)
                .toString());
        row.put("value", value);
        return row;
    }

    private static String unquote(String text) {
        String trimmed = text.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String sha256(byte[] bytes) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256")
                .digest(bytes)) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
