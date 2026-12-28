package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Json;

class CliTest {

    @Test
    void parsesFlagsAndBooleans() {
        CommandSpec spec = CommandTable.get("click-slot");
        Map<String, Object> raw = Main.parseArgs(spec, Arrays.asList("--slot", "9", "--shift", "--button=right"));
        assertEquals("9", raw.get("slot"));
        assertEquals("true", raw.get("shift"));
        assertEquals("right", raw.get("button"));
    }

    @Test
    void rejectsUnknownFlagsAndStrayWords() {
        CommandSpec spec = CommandTable.get("click-slot");
        assertThrows(ArgException.class, () -> Main.parseArgs(spec, Arrays.asList("--nope", "1")));
        assertThrows(ArgException.class, () -> Main.parseArgs(spec, Arrays.asList("9")));
        assertThrows(ArgException.class, () -> Main.parseArgs(spec, Arrays.asList("--slot")));
        CommandSpec launch = CommandTable.get("launch");
        Map<String, Object> args = Main.parseArgs(launch, Arrays.asList("--server-args", "--port 25566", "--replay"));
        assertEquals("--port 25566", args.get("server-args"));
        assertEquals("true", args.get("replay"));
        assertThrows(
            ArgException.class,
            () -> Main.parseArgs(launch, Arrays.asList("--server-args", "--label=my game")));
    }

    @Test
    void tokenizerHandlesQuotes() {
        assertEquals(
            Arrays.asList("chat", "--text", "/give @p stone"),
            Main.tokenize("chat --text \"/give @p stone\""));
        assertEquals(Arrays.asList("a", ""), Main.tokenize("a \"\""));
        assertEquals(
            Arrays.asList("send-packet", "--parts", "[\"byte:1\", \"utf:it's\"]", "--sync"),
            Main.tokenize("send-packet --parts '[\"byte:1\", \"utf:it's\"]' --sync"));
        assertEquals(Arrays.asList("don't", "'open", "x"), Main.tokenize("don't 'open x"));
    }

    @Test
    void utf8ArgsComeBackFromTheEnvironment() {
        String[] lossy = { "items", "--search", "??????" };
        List<String> real = Utf8Args
            .fromEnv(lossy, "items\u001f--search\u001f\u0436\u0435\u043b\u0435\u0437\u043e\u001f");
        assertEquals(Arrays.asList("items", "--search", "\u0436\u0435\u043b\u0435\u0437\u043e"), real);
        // Left over from some other call, so not ours
        assertNull(Utf8Args.fromEnv(lossy, "state\u001f"));
        assertNull(Utf8Args.fromEnv(lossy, "items\u001f--filter\u001f\u0436\u0435\u043b\u0435\u0437\u043e\u001f"));
        assertNull(Utf8Args.fromEnv(lossy, null));
    }

    @Test
    void windowsCommandLineSplitsLikeTheCRuntime() {
        assertEquals(
            Arrays.asList("C:\\Program Files\\java.exe", "-jar", "a b.jar", "say \"hi\"", "x\\\\", "c:\\dir\\"),
            Utf8Args.splitWindows(
                "\"C:\\Program Files\\java.exe\" -jar \"a b.jar\" \"say \\\"hi\\\"\" x\\\\ \"c:\\dir\\\\\""));
        assertEquals(Arrays.asList("a", "", "b"), Utf8Args.splitWindows("a \"\" b"));
        String[] lossy = { "chat", "--text", "?????? world" };
        assertEquals(
            Arrays.asList("chat", "--text", "\u043f\u0440\u0438\u0432\u0435\u0442 world"),
            Utf8Args.fromCommandLine(
                lossy,
                "java -Dx=1 -jar m.jar chat --text \"\u043f\u0440\u0438\u0432\u0435\u0442 world\""));
    }

    @Test
    void onlyFreeTextIsWorthAskingWindowsAbout() {
        assertTrue(Utf8Args.hasFreeText(new String[] { "items", "--search", "gradle" }));
        assertTrue(Utf8Args.hasFreeText(new String[] { "@server", "command", "--text=say hi" }));
        assertTrue(Utf8Args.hasFreeText(new String[] { "--dir", "x", "state" }));
        assertTrue(!Utf8Args.hasFreeText(new String[] { "click-at", "--x", "1", "--y", "2", "--button", "left" }));
        assertTrue(!Utf8Args.hasFreeText(new String[] { "--timeout", "5", "state" }));
        assertTrue(!Utf8Args.hasFreeText(new String[] { "help", "items" }));
    }

    @Test
    void targetsPickTheRightFolder() {
        Targets targets = new Targets("explicit", 100);
        assertEquals("explicit", targets.dirFor(null));
        assertEquals("some/game", targets.dirFor("@some/game"));
        assertTrue(Targets.isTarget("@server"));
        assertTrue(!Targets.isTarget("@") && !Targets.isTarget("server") && !Targets.isTarget(null));
    }

    @Test
    void mcpListsEveryCommand() {
        List<?> tools = (List<?>) McpServer.toolsList()
            .get("tools");
        assertEquals(CommandTable.ALL.size(), tools.size());
        for (Object tool : tools) {
            String name = (String) ((Map<?, ?>) tool).get("name");
            assertTrue(name.matches("[a-z0-9_]+"), name);
            assertNotNull(((Map<?, ?>) tool).get("inputSchema"));
        }
    }

    @Test
    void mcpSpeaksJsonRpc() throws Exception {
        McpServer server = new McpServer("does-not-exist", 100, false);
        Map<String, Object> init = server
            .handleLine("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}");
        assertNotNull(((Map<?, ?>) init.get("result")).get("protocolVersion"));
        assertNull(server.handleLine("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
        Map<String, Object> unknown = server.handleLine("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"nope\"}");
        assertNotNull(unknown.get("error"));
        Map<String, Object> call = server.handleLine(
            "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"state\",\"arguments\":{}}}");
        Map<?, ?> result = (Map<?, ?>) call.get("result");
        assertEquals(Boolean.TRUE, result.get("isError"), Json.write(call));
    }
}
