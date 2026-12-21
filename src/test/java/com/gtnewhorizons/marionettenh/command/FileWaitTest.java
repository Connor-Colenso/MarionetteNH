package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileWaitTest {

    @Test
    void aCharacterCutByTheReadSizeStillMatches(@TempDir File dir) throws Exception {
        File file = new File(dir, "report.log");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] filler = new byte[(1 << 20) - 1];
        Arrays.fill(filler, (byte) 'a');
        bytes.write(filler);
        // The two bytes of the Cyrillic letter straddle the 1 MB boundary
        bytes.write("\u0436done\r\n".getBytes(StandardCharsets.UTF_8));
        Files.write(file.toPath(), bytes.toByteArray());
        FileWait wait = new FileWait(file, true, Pattern.compile("^a*\u0436done$"));
        assertTrue(wait.poll());
        assertEquals(
            (long) bytes.size(),
            ((Number) wait.resume()
                .get("from-byte")).longValue());
    }
}
