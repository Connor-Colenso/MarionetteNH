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
    }

    @Test
    void tokenizerHandlesQuotes() {
        assertEquals(
            Arrays.asList("chat", "--text", "/give @p stone"),
            Main.tokenize("chat --text \"/give @p stone\""));
        assertEquals(Arrays.asList("a", ""), Main.tokenize("a \"\""));
    }

    @Test
    void mcpListsEveryCommand() {
        List<?> tools = (List<?>) McpServer.toolsList()
            .get("tools");
        assertEquals(CommandTable.ALL.size(), tools.size());
        for (Object tool : tools) {
            String name = (String) ((Map<?, ?>) tool).get("name");
            assertTrue(name.matches("[a-z_]+"), name);
            assertNotNull(((Map<?, ?>) tool).get("inputSchema"));
        }
    }

    @Test
    void mcpSpeaksJsonRpc() throws Exception {
        McpServer server = new McpServer("does-not-exist", 100);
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
