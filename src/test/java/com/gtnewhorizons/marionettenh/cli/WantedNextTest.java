package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Expect;
import com.gtnewhorizons.marionettenh.command.ImageDiff;
import com.gtnewhorizons.marionettenh.command.Json;
import com.gtnewhorizons.marionettenh.command.LaunchRecord;
import com.gtnewhorizons.marionettenh.command.LogProblems;
import com.gtnewhorizons.marionettenh.command.SaveCopies;
import com.gtnewhorizons.marionettenh.command.WaitHistory;

/** The plain Java halves of the second wanted list: expect, wait history, replays, diffs, baselines, snapshots. */
class WantedNextTest {

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    @Test
    void lookupWalksMapsAndListsAndKnowsMissingFromNull() {
        Object reply = Json.parse(
            "{\"player\":{\"gameMode\":\"creative\",\"hp\":20},\"quests\":[{\"name\":\"a\"},{\"name\":\"b\"}],\"none\":null}");
        assertEquals("creative", Expect.lookup(reply, "player.gameMode"));
        assertEquals("b", Expect.lookup(reply, "quests[1].name"));
        assertEquals("b", Expect.lookup(reply, "quests.-1.name"));
        assertSame(Expect.MISSING, Expect.lookup(reply, "quests[2].name"));
        assertNull(Expect.lookup(reply, "none"));
        assertSame(Expect.MISSING, Expect.lookup(reply, "player.nope"));
    }

    @Test
    void checksCompareTextNumbersAndJson() {
        assertNull(Expect.check(20L, args("equals", "20")));
        assertNull(Expect.check(20.0, args("equals", "20")));
        assertNull(Expect.check("creative", args("equals", "creative")));
        assertNull(Expect.check(Arrays.asList(1L, 2L), args("equals", "[1, 2]")));
        assertNull(Expect.check(5L, args("min", 1.0, "max", 5.0)));
        assertTrue(
            Expect.check(6L, args("max", 5.0))
                .contains("above"));
        assertTrue(
            Expect.check("survival", args("equals", "creative"))
                .contains("not creative"));
        assertNull(Expect.check(Arrays.asList("a", "b"), args("contains", "b")));
        assertTrue(
            Expect.check(Expect.MISSING, args("exists", Boolean.TRUE))
                .contains("isn't there"));
        assertNull(Expect.check("Tier 1 - LV", args("matches", "^Tier \\d")));
    }

    @Test
    void expectReadsTheReplyBeforeIt() {
        Map<String, Object> last = Launcher.success(args("player", args("gameMode", "creative")));
        assertEquals(
            Boolean.TRUE,
            Expectations.check(last, args("path", "player.gameMode", "equals", "creative"))
                .get("ok"));
        Map<String, Object> failed = Expectations
            .check(last, args("path", "player.gameMode", "equals", "survival", "label", "mode"));
        assertEquals(Boolean.FALSE, failed.get("ok"));
        assertTrue(
            String.valueOf(((Map<?, ?>) failed.get("error")).get("message"))
                .startsWith("mode: player.gameMode"));
        assertEquals(
            Boolean.TRUE,
            Expectations.check(last, args("path", "ok", "equals", "true"))
                .get("ok"));
        assertEquals(
            Boolean.FALSE,
            Expectations.check(last, args("ok", Boolean.FALSE))
                .get("ok"));
        assertEquals(
            "no_reply",
            ((Map<?, ?>) Expectations.check(null, args())
                .get("error")).get("code"));
        // Nothing to check but a path that isn't there still fails.
        assertEquals(
            Boolean.FALSE,
            Expectations.check(last, args("path", "player.health"))
                .get("ok"));
    }

    @Test
    void waitHistoryRemembersTheMedian(@TempDir File game) {
        assertNull(WaitHistory.usualMs(game, "world:true"));
        assertEquals("", WaitHistory.hint(game, "world:true"));
        for (long ms : new long[] { 1000, 90000, 3000 }) WaitHistory.record(game, "world:true", ms);
        assertEquals(3000L, WaitHistory.usualMs(game, "world:true"));
        assertTrue(
            WaitHistory.hint(game, "world:true")
                .contains("3.0s"));
        assertEquals("screen:GuiMainMenu", WaitHistory.key(args("screen", "GuiMainMenu", "timeout", 30.0)));
    }

    @Test
    void theRecordedCommandSplitsBackIntoOptions() {
        List<String> words = LaunchRecord.splitCommand(
            "net.minecraft.launchwrapper.Launch --username Developer --gameDir C:\\Games\\My Pack\\Client --tweakClass a.B");
        assertEquals(
            Arrays.asList(
                "net.minecraft.launchwrapper.Launch",
                "--username",
                "Developer",
                "--gameDir",
                "C:\\Games\\My Pack\\Client",
                "--tweakClass",
                "a.B"),
            words);
        assertEquals(Collections.emptyList(), LaunchRecord.splitCommand(""));
    }

    @Test
    void aSecondPlayerGetsTheOfflineIdTheServerWillGiveThem() {
        // UUID.nameUUIDFromBytes("OfflinePlayer:Developer"), what any offline 1.7.10 server computes.
        assertEquals(
            32,
            Replay.offlineUuid("Other")
                .length());
        assertFalse(
            Replay.offlineUuid("Other")
                .equals(Replay.offlineUuid("other")));
    }

    @Test
    void aSecondPlayerSharesFoldersButNotSavesOrLogs(@TempDir File root) throws Exception {
        File base = new File(root, "Client");
        new File(base, "mods").mkdirs();
        new File(base, "saves/world").mkdirs();
        new File(base, "logs").mkdirs();
        Files.write(new File(base, "options.txt").toPath(), "guiScale:2".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(base, "mods/a.jar").toPath(), new byte[] { 1 });
        File clone = Replay.cloneFolder(base, "Other");
        assertEquals("Client-Other", clone.getName());
        assertTrue(new File(clone, "mods/a.jar").isFile(), "mods is shared");
        assertTrue(new File(clone, "saves").isDirectory());
        assertFalse(new File(clone, "saves/world").exists(), "saves are the second player's own");
        assertEquals(
            "guiScale:2",
            new String(Files.readAllBytes(new File(clone, "options.txt").toPath()), StandardCharsets.UTF_8));
        // Doing it again leaves what is there.
        Replay.cloneFolder(base, "Other");
    }

    @Test
    void imageDiffLeavesOutIgnoredRegions() {
        BufferedImage a = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        BufferedImage b = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        b.setRGB(1, 1, 0xFFFFFF);
        b.setRGB(8, 8, 0xFFFFFF);
        assertEquals(
            2L,
            ImageDiff.compare(a, b, 0, null)
                .get("different"));
        Map<String, Object> ignored = ImageDiff.compare(a, b, 0, null, ImageDiff.boxes("0,0,2,2", "ignore"), null);
        assertEquals(1L, ignored.get("different"));
        assertEquals(9L, ignored.get("leftOut"));
        Map<String, Object> only = ImageDiff
            .compare(a, b, 0, null, Collections.<int[]>emptyList(), new int[] { 5, 5, 9, 9 });
        assertEquals(1L, only.get("different"));
        assertEquals(25L, only.get("total"));
    }

    @Test
    void aBaselineLeavesOutWhatALoadAlwaysLogs() {
        List<String> lines = Arrays.asList(
            "[10:00:00] [Client thread/ERROR] [Mod]: Old problem 12",
            "[10:00:01] [Client thread/ERROR] [Mod]: New problem");
        List<String> keys = new java.util.ArrayList<>();
        Map<String, Object> all = LogProblems.find(lines, 1, false, null, 50, Collections.<String>emptySet(), keys);
        assertEquals(2L, all.get("distinct"));
        Map<String, Object> fresh = LogProblems
            .find(lines, 1, false, null, 50, new HashSet<>(keys.subList(0, 1)), null);
        assertEquals(1L, fresh.get("distinct"));
        assertEquals(1L, fresh.get("inBaseline"));
    }

    @Test
    void worldSnapshotsGoAsideAndComeBack(@TempDir File game) throws Exception {
        File save = new File(game, "saves/test");
        new File(save, "region").mkdirs();
        Files.write(new File(save, "level.dat").toPath(), new byte[] { 1, 2, 3 });
        Files.write(new File(save, "session.lock").toPath(), new byte[] { 9 });
        Map<String, Object> made = SaveCopies.snapshot(game, "test", "built");
        assertEquals(1L, made.get("files"));
        Files.write(new File(save, "level.dat").toPath(), new byte[] { 7 });
        Files.write(new File(save, "junk.dat").toPath(), new byte[] { 7 });
        SaveCopies.restore(game, "test", "built");
        assertEquals(3, Files.readAllBytes(new File(save, "level.dat").toPath()).length);
        assertFalse(new File(save, "junk.dat").exists());
        assertEquals(
            1,
            SaveCopies.list(game)
                .size());
    }

    @Test
    void localPathsAreMadeAbsoluteBeforeTheGameSeesThem() {
        Map<String, Object> sent = Targets
            .withLocalPaths(CommandTable.get("quest-save"), args("to", "some/folder", "timeout", 120.0));
        assertTrue(new File((String) sent.get("to")).isAbsolute());
        Map<String, Object> untouched = Targets
            .withLocalPaths(CommandTable.get("sqlite"), args("file", "World/logs.db"));
        assertEquals("World/logs.db", untouched.get("file"), "sqlite's file is relative to the game folder");
    }
}
