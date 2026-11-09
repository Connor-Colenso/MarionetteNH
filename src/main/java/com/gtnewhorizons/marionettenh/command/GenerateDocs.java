package com.gtnewhorizons.marionettenh.command;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Entry point of the generateDocs Gradle task. */
public final class GenerateDocs {

    private GenerateDocs() {}

    public static void main(String[] args) throws IOException {
        File target = new File(args[0]);
        Files.write(
            target.toPath(),
            Docs.markdown()
                .getBytes(StandardCharsets.UTF_8));
    }
}
