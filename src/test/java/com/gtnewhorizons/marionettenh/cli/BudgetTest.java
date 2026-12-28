package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.util.Json;

class BudgetTest {

    @AfterEach
    void reset() {
        Budget.set(null, 0);
    }

    @Test
    void noClockNoLimit() {
        Budget.set(540_000L, 0);
        assertEquals(Long.MAX_VALUE, Budget.roomMs());
        Budget.set(0L, System.currentTimeMillis());
        assertEquals(Long.MAX_VALUE, Budget.roomMs());
        Budget.set(540_000L, System.currentTimeMillis() - 100_000);
        long room = Budget.roomMs();
        assertTrue(room > 430_000 && room <= 440_000 - Budget.MARGIN_MS + 3_000, String.valueOf(room));
    }

    @Test
    void theNextCommandLeavesDefaultsOut() {
        CommandSpec spec = CommandTable.get("wait-for");
        Map<String, Object> args = spec.validate(new LinkedHashMap<String, Object>() {

            {
                put("file", "run/client/report.log");
                put("matches", "^Checked all");
                put("timeout", "900");
            }
        });
        args.put("timeout", 361.0);
        args.put("since", 1766275200000L);
        args.put("from-byte", 120L);
        assertEquals(
            "marionette --dir run/client wait-for --file run/client/report.log --matches \"^Checked all\" --timeout 361"
                + " --since 1766275200000 --from-byte 120",
            Budget.commandLine("--dir run/client", spec, args));
    }

    @Test
    void aCommandThatWouldOutlastTheRunIsRefused(@TempDir File dir) throws Exception {
        Budget.set(20_000L, System.currentTimeMillis());
        CommandSpec spec = CommandTable.get("wait-for");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("ticks", "5");
        args.put("timeout", "60");
        try (Targets targets = new Targets(dir.getPath(), 30_000)) {
            // Cut to what's left and sent, which fails here for want of a game rather than waiting 60s.
            Map<String, Object> reply = targets.call(null, spec, spec.validate(args));
            assertEquals("not_running", ((Map<?, ?>) reply.get("error")).get("code"), Json.write(reply));
            CommandSpec stop = CommandTable.get("stop");
            Map<String, Object> stopArgs = new LinkedHashMap<>();
            stopArgs.put("timeout", "300");
            reply = targets.call(null, stop, stop.validate(stopArgs));
            assertEquals("too_long", ((Map<?, ?>) reply.get("error")).get("code"), Json.write(reply));
            // A default timeout is only a guard, so it shrinks to fit and the command goes ahead
            CommandSpec world = CommandTable.get("world");
            Map<String, Object> worldArgs = new LinkedHashMap<>();
            worldArgs.put("leave", "true");
            reply = targets.call(null, world, world.validate(worldArgs));
            assertEquals("not_running", ((Map<?, ?>) reply.get("error")).get("code"), Json.write(reply));
            // A long default is the work's own length, so cutting it would fail it half done
            CommandSpec dump = CommandTable.get("dump-tooltips");
            reply = targets.call(null, dump, dump.validate(new LinkedHashMap<>()));
            assertEquals("too_long", ((Map<?, ?>) reply.get("error")).get("code"), Json.write(reply));
            // profile's 180s default covers parsing too, but a 5s sample says the work itself is short
            CommandSpec profile = CommandTable.get("profile");
            Map<String, Object> profileArgs = new LinkedHashMap<>();
            profileArgs.put("seconds", "1");
            reply = targets.call(null, profile, profile.validate(profileArgs));
            assertEquals("not_running", ((Map<?, ?>) reply.get("error")).get("code"), Json.write(reply));
        }
    }

    @Test
    void aSessionOutOfTimeStopsBeforeTheNextLine(@TempDir File dir) throws Exception {
        Budget.set(1_000L, System.currentTimeMillis() - 10_000);
        InputStream before = System.in;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            System.setIn(new ByteArrayInputStream("state\n\nhello\n".getBytes(StandardCharsets.UTF_8)));
            int code = new Main(new PrintStream(bytes, true, "UTF-8"))
                .run(new ArrayList<>(Arrays.asList("--dir", dir.getPath(), "session")));
            assertEquals(1, code);
        } finally {
            System.setIn(before);
        }
        Map<?, ?> reply = (Map<?, ?>) Json.parse(new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim());
        Map<?, ?> error = (Map<?, ?>) reply.get("error");
        assertEquals("out_of_time", error.get("code"));
        assertEquals(Arrays.asList("state", "hello"), error.get("rest"));
    }

    @Test
    void aWaitWithNoTimeLeftSaysSoRatherThanRecursing(@TempDir File dir) throws Exception {
        CommandSpec spec = CommandTable.get("wait-for");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("file", new File(dir, "never.log").getPath());
        args.put("timeout", "60");
        try (Targets targets = new Targets(dir.getPath(), 30_000)) {
            Budget.set(Budget.MARGIN_MS + 400, System.currentTimeMillis());
            Map<String, Object> reply = targets.call(null, spec, spec.validate(args));
            assertEquals("not_running", ((Map<?, ?>) reply.get("error")).get("code"), Json.write(reply));
        }
    }

    @Test
    void theNextCommandSurvivesAShell(@TempDir File dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(new File("/bin/sh").isFile());
        for (String text : new String[] { "^Done: \\d+$", "a\\\\b", "costs \\$5", "`id`", "$HOME", "say \"hi\"",
            "it's $5", "it's \\\\ \"x\"", "C:\\Users\\me\\My Games\\", "New World", "" }) {
            Process echo = new ProcessBuilder("/bin/sh", "-c", "printf %s " + Budget.quote(text)).start();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int b;
            while ((b = echo.getInputStream()
                .read()) != -1) out.write(b);
            assertEquals(text, new String(out.toByteArray(), StandardCharsets.UTF_8), Budget.quote(text));
        }
    }

    @Test
    void aRunFitsTheCallItsAgentMakes() {
        Map<String, String> env = new HashMap<>();
        assertEquals(0, Budget.callMs(env));
        env.put("BASH_DEFAULT_TIMEOUT_MS", "300000");
        assertEquals(0, Budget.callMs(env));
        env.put("CLAUDECODE", "1");
        assertEquals(290_000, Budget.callMs(env));
        env.put("BASH_DEFAULT_TIMEOUT_MS", "3600000");
        assertEquals(590_000, Budget.callMs(env));
        env.put("BASH_DEFAULT_TIMEOUT_MS", "5000");
        assertEquals(10_000, Budget.callMs(env));
        env.put("BASH_DEFAULT_TIMEOUT_MS", "not a number");
        assertEquals(110_000, Budget.callMs(env));
    }
}
