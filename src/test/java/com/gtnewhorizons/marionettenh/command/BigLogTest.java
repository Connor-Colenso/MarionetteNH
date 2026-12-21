package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BigLogTest {

    /** Over the 32 MB tail, with the cut landing inside a two byte character. */
    @Test
    void aLogCutMidCharacterStillReadsAsUtf8(@TempDir File game) throws Exception {
        File logs = new File(game, "logs");
        logs.mkdirs();
        byte[] line = "[12:00:00] [Client thread/INFO]: \u0436\u0435\u043b\u0435\u0437\u043e\n"
            .getBytes(StandardCharsets.UTF_8);
        long size = 33L * 1024 * 1024;
        try (OutputStream out = new FileOutputStream(new File(logs, "latest.log"))) {
            // An odd offset so the 32 MB mark falls between the bytes of a letter
            out.write('x');
            for (long written = 1; written < size; written += line.length) out.write(line);
            // Half written by the game: the first byte of a letter and no newline yet
            out.write(new byte[] { (byte) 0xd0 });
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("source", "latest");
        raw.put("lines", 1L);
        Map<String, Object> read = LogReader.read(
            game,
            CommandTable.get("logs")
                .validate(raw));
        assertEquals("UTF-8", read.get("charset"));
        assertEquals(
            Arrays.asList("[12:00:00] [Client thread/INFO]: \u0436\u0435\u043b\u0435\u0437\u043e"),
            (List<?>) read.get("lines"));
    }
}
