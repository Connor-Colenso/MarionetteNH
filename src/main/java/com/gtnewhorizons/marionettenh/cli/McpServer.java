package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Json;

/** MCP over stdio, one tool per row of the command table. */
final class McpServer {

    private static final String PROTOCOL = "2025-06-18";
    /** Taken off every tool's arguments before validation, it picks the game rather than being sent to it. */
    private static final String TARGET = "target";

    private final PrintStream stdout;
    /** Reconnects on demand, so the server can be started before the game and survive a relaunch. */
    private final Targets targets;
    /** The reply expect looks at. */
    private Map<String, Object> last;

    McpServer(String explicitDir, long timeoutMs, boolean takeOver) throws IOException {
        this.targets = new Targets(explicitDir, timeoutMs, takeOver);
        this.stdout = new PrintStream(System.out, true, "UTF-8");
    }

    int run() throws IOException {
        BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = stdin.readLine()) != null) {
            if (line.trim()
                .isEmpty()) continue;
            Map<String, Object> reply;
            try {
                reply = handleLine(line);
            } catch (RuntimeException e) {
                // One bad call must not end the server, and with it every tool, for the rest of the client's session.
                reply = error(idOf(line), -32603, "internal error: " + e);
            }
            if (reply != null) {
                stdout.println(Json.write(reply));
            }
        }
        targets.close();
        return 0;
    }

    /** The id of a request line, for an error reply to a call that failed part way. Null when it has none. */
    private static Object idOf(String line) {
        try {
            Object parsed = Json.parse(line);
            return parsed instanceof Map ? ((Map<?, ?>) parsed).get("id") : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> handleLine(String line) {
        Map<String, Object> request;
        try {
            request = (Map<String, Object>) Json.parse(line);
        } catch (RuntimeException e) {
            return error(null, -32700, "parse error");
        }
        Object id = request.get("id");
        String method = String.valueOf(request.get("method"));
        Map<String, Object> params = request.get("params") instanceof Map ? (Map<String, Object>) request.get("params")
            : new LinkedHashMap<String, Object>();
        // Notifications have no id and get no reply.
        if (id == null) return null;
        switch (method) {
            case "initialize":
                return result(id, initialize());
            case "ping":
                return result(id, new LinkedHashMap<String, Object>());
            case "tools/list":
                return result(id, toolsList());
            case "tools/call":
                return result(id, toolsCall(params));
            default:
                return error(id, -32601, "method not found: " + method);
        }
    }

    private static Map<String, Object> initialize() {
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("tools", new LinkedHashMap<String, Object>());
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", "marionette");
        info.put("version", "1");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("protocolVersion", PROTOCOL);
        out.put("capabilities", capabilities);
        out.put("serverInfo", info);
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> toolsList() {
        List<Object> tools = new ArrayList<>();
        for (CommandSpec spec : CommandTable.ALL) {
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", spec.toolName());
            tool.put("description", spec.returns.isEmpty() ? spec.summary : spec.summary + " Returns: " + spec.returns);
            Map<String, Object> schema = spec.inputSchema();
            Map<String, Object> target = new LinkedHashMap<>();
            target.put("type", "string");
            target.put(
                "description",
                "Which game: @client, @server or @ and a game folder. Default is the game this MCP server was started for.");
            ((Map<String, Object>) schema.get("properties")).put(TARGET, target);
            tool.put("inputSchema", schema);
            tools.add(tool);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tools", tools);
        return out;
    }

    private static CommandSpec byToolName(String name) {
        for (CommandSpec spec : CommandTable.ALL) {
            if (spec.toolName()
                .equals(name)) return spec;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toolsCall(Map<String, Object> params) {
        CommandSpec spec = byToolName(String.valueOf(params.get("name")));
        if (spec == null) return failure("unknown_command", "unknown tool: " + params.get("name"));
        Map<String, Object> raw = params.get("arguments") instanceof Map
            ? new LinkedHashMap<>((Map<String, Object>) params.get("arguments"))
            : new LinkedHashMap<String, Object>();
        Object target = raw.remove(TARGET);
        if (target != null && !Targets.isTarget(String.valueOf(target))) {
            return failure("bad_args", "target is @client, @server or @<game folder>");
        }
        Map<String, Object> args;
        try {
            args = spec.validate(raw);
        } catch (ArgException e) {
            return failure("bad_args", e.getMessage());
        }
        Map<String, Object> reply;
        if ("expect".equals(spec.name)) {
            reply = Expectations.check(last, args);
            boolean held = Boolean.TRUE.equals(reply.get("ok"));
            return toolResult(Json.write(held ? reply.get("result") : reply.get("error")), !held);
        }
        try {
            reply = targets.call(target == null ? null : String.valueOf(target), spec, args);
            last = reply;
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            return failure("internal", "interrupted");
        }
        boolean ok = Boolean.TRUE.equals(reply.get("ok"));
        Object body = ok ? reply.get("result") : reply.get("error");
        if (reply.get("alerts") != null || reply.get("trouble") != null) {
            // The game hands each alert out once, so they go back with whatever this tool returns, and so does a
            // trouble screen that is still open.
            Map<String, Object> withAlerts = new LinkedHashMap<>();
            if (body instanceof Map) withAlerts.putAll((Map<String, Object>) body);
            else withAlerts.put(ok ? "result" : "error", body);
            if (reply.get("alerts") != null) withAlerts.put("alerts", reply.get("alerts"));
            if (reply.get("trouble") != null) withAlerts.put("trouble", reply.get("trouble"));
            body = withAlerts;
        }
        Map<String, Object> out = toolResult(Json.write(body), !ok);
        if (ok && "screenshot".equals(spec.name)) attachImage(out, (Map<String, Object>) reply.get("result"));
        return out;
    }

    /** Hands the PNG back inline so an MCP client can look at it without reading the game folder. */
    @SuppressWarnings("unchecked")
    private static void attachImage(Map<String, Object> toolResult, Map<String, Object> result) {
        try {
            byte[] png = Files.readAllBytes(new File((String) result.get("path")).toPath());
            Map<String, Object> image = new LinkedHashMap<>();
            image.put("type", "image");
            image.put(
                "data",
                Base64.getEncoder()
                    .encodeToString(png));
            image.put("mimeType", "image/png");
            List<Object> content = new ArrayList<>((List<Object>) toolResult.get("content"));
            content.add(image);
            toolResult.put("content", content);
        } catch (IOException | RuntimeException e) {
            // the text result still says where the file is
        }
    }

    /** The same code and message a game's own failure has, so a client can read every error one way. */
    private static Map<String, Object> failure(String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        return toolResult(Json.write(error), true);
    }

    private static Map<String, Object> toolResult(String text, boolean isError) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "text");
        content.put("text", text);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("content", Collections.singletonList(content));
        out.put("isError", isError);
        return out;
    }

    private static Map<String, Object> result(Object id, Object result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("result", result);
        return out;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", (long) code);
        detail.put("message", message);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("error", detail);
        return out;
    }
}
