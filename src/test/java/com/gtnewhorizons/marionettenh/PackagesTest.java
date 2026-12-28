package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** Which packages may use which. Nothing else notices until the CLI jar or a dedicated server fails on a class. */
class PackagesTest {

    private static final Path ROOT = Paths.get("src/main/java/com/gtnewhorizons/marionettenh");
    /** What build.gradle.kts puts in the CLI jar. */
    private static final List<String> CLI_JAR = Arrays.asList("agent", "cli", "command", "log", "session", "util");
    private static final Pattern OURS = Pattern.compile("com\\.gtnewhorizons\\.marionettenh\\.([a-z]+)\\.");
    private static final Pattern GAME = Pattern.compile("import (net\\.minecraft|cpw\\.mods|org\\.lwjgl)[.\\w]*");

    @Test
    void theCliJarNeedsNothingItDoesNotShip() throws IOException {
        List<String> wrong = new ArrayList<>();
        for (String name : CLI_JAR) {
            for (Path file : sources(name)) {
                String code = code(file);
                Matcher ours = OURS.matcher(code);
                while (ours.find()) if (!CLI_JAR.contains(ours.group(1))) wrong.add(file + " uses " + ours.group(1));
                if (GAME.matcher(code)
                    .find()) wrong.add(file + " uses the game");
            }
        }
        assertEquals(Collections.emptyList(), wrong);
    }

    @Test
    void serverCodeUsesNoClientPackage() throws IOException {
        List<String> wrong = new ArrayList<>();
        for (String name : Arrays.asList("common", "network")) {
            for (Path file : sources(name)) {
                if (code(file).contains("import com.gtnewhorizons.marionettenh.client.")) wrong.add(file.toString());
            }
        }
        assertEquals(Collections.emptyList(), wrong);
    }

    private static List<Path> sources(String name) throws IOException {
        try (Stream<Path> files = Files.walk(ROOT.resolve(name))) {
            return files.filter(
                f -> f.toString()
                    .endsWith(".java"))
                .collect(Collectors.toList());
        }
    }

    /** Without strings, which name game classes to look for them. */
    private static String code(Path file) throws IOException {
        return new String(Files.readAllBytes(file), "UTF-8").replaceAll("\"(?:\\\\.|[^\"\\\\\n])*\"", "");
    }
}
