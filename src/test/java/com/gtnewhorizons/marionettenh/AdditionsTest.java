package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ImageDiff;
import com.gtnewhorizons.marionettenh.command.LogProblems;
import com.gtnewhorizons.marionettenh.command.LogReader;

class AdditionsTest {

    // ---- screenshot --diff ----

    @Test
    void identicalImagesAreTheSame() {
        BufferedImage a = image(8, 6, 0x102030);
        Map<String, Object> diff = ImageDiff.compare(a, image(8, 6, 0x102030), 0, null);
        assertEquals(Boolean.TRUE, diff.get("same"));
        assertEquals(0L, diff.get("different"));
        assertFalse(diff.containsKey("box"));
    }

    @Test
    void changedPixelsAreCountedBoxedAndMarked() {
        BufferedImage before = image(10, 10, 0x000000);
        BufferedImage now = image(10, 10, 0x000000);
        now.setRGB(2, 3, 0x0000FF);
        now.setRGB(5, 7, 0x050000);
        BufferedImage marked = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        Map<String, Object> diff = ImageDiff.compare(now, before, 0, marked);
        assertEquals(Boolean.FALSE, diff.get("same"));
        assertEquals(2L, diff.get("different"));
        assertEquals(255L, diff.get("maxDelta"));
        assertEquals(Arrays.asList(2L, 3L, 5L, 7L), diff.get("box"));
        assertEquals(0xFF00FF, marked.getRGB(2, 3) & 0xFFFFFF);
        // A tolerance lets the faint one through.
        assertEquals(
            1L,
            ImageDiff.compare(now, before, 8, null)
                .get("different"));
    }

    @Test
    void differentSizesAreNotCompared() {
        Map<String, Object> diff = ImageDiff.compare(image(4, 4, 0), image(5, 4, 0), 0, null);
        assertEquals(Boolean.FALSE, diff.get("sameSize"));
        assertEquals(Boolean.FALSE, diff.get("same"));
    }

    private static BufferedImage image(int width, int height, int rgb) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, rgb);
        }
        return image;
    }

    // ---- logs --problems ----

    private static final List<String> LOG = Arrays.asList(
        "[19:04:51] [main/INFO] [FML/]: Forge Mod Loader loading",
        "[19:04:54] [main/ERROR] [FML/]: Could not load chunk 12",
        "java.lang.IllegalStateException: boom",
        "\tat com.example.Thing.run(Thing.java:12) ~[Thing.class:?]",
        "\tat com.example.Other.go(Other.java:3) ~[Other.class:?]",
        "[19:04:55] [Client thread/WARN] [mymod/]: something odd",
        "[19:04:56] [main/ERROR] [FML/]: Could not load chunk 13",
        "java.lang.IllegalStateException: boom",
        "[19:04:57] [Client thread/INFO] [STDERR/]: [com.example.A:b:82]: SLF4J: Failed to load class",
        "[19:04:58] [Client thread/INFO] [STDERR/]: [com.example.A:b:9]: java.lang.NullPointerException: oops",
        "[19:04:58] [Client thread/INFO] [STDERR/]: [com.example.A:b:9]: \tat com.example.A.b(A.java:9)",
        "[19:04:59] [Client thread/INFO]: all fine");

    @SuppressWarnings("unchecked")
    @Test
    void errorsAreGroupedWithTheirStacks() {
        Map<String, Object> found = LogProblems.find(LOG, 100, false, null, 50);
        List<Map<String, Object>> problems = (List<Map<String, Object>>) found.get("problems");
        assertEquals(2L, found.get("distinct"));
        assertEquals(3L, found.get("occurrences"));
        Map<String, Object> chunk = problems.get(0);
        assertEquals("ERROR", chunk.get("level"));
        assertEquals(2L, chunk.get("count"));
        assertEquals(101L, chunk.get("line"));
        assertEquals(106L, chunk.get("lastLine"));
        assertEquals(3, ((List<?>) chunk.get("stack")).size());
        Map<String, Object> stderr = problems.get(1);
        assertEquals("STDERR", stderr.get("level"));
        assertEquals("java.lang.NullPointerException: oops", stderr.get("message"));
        assertEquals(Arrays.asList("at com.example.A.b(A.java:9)"), stderr.get("stack"));
    }

    @Test
    void warningsOnlyCountWhenAsked() {
        assertEquals(
            3L,
            LogProblems.find(LOG, 1, true, null, 50)
                .get("distinct"));
    }

    @Test
    void theCursorOnlyShowsWhatCameAfter(@TempDir File game) throws Exception {
        File log = new File(game, "logs/latest.log");
        log.getParentFile()
            .mkdirs();
        String first = "[19:04:51] [main/INFO]: hello\n[19:04:54] [main/ERROR]: first failure\n";
        Files.write(log.toPath(), first.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("problems", "true");
        raw.put("source", "latest");
        Map<String, Object> before = LogReader.read(
            game,
            CommandTable.get("logs")
                .validate(raw));
        assertEquals(1L, before.get("distinct"));
        Object cursor = before.get("cursor");
        assertEquals((long) first.length(), cursor);

        // Half a line still being written is left for the next call.
        Files.write(
            log.toPath(),
            (first + "[19:05:00] [main/ERROR]: second failure\n[19:05:01] [main/ERR").getBytes(StandardCharsets.UTF_8));
        raw.put("cursor", cursor);
        Map<String, Object> after = LogReader.read(
            game,
            CommandTable.get("logs")
                .validate(raw));
        assertEquals(1L, after.get("distinct"));
        assertEquals(3L, after.get("fromLine"));
        assertTrue(
            after.get("problems")
                .toString()
                .contains("second failure"));
        assertNotNull(after.get("cursor"));
        assertEquals(
            (long) (first.length() + "[19:05:00] [main/ERROR]: second failure\n".length()),
            after.get("cursor"));
    }
}
