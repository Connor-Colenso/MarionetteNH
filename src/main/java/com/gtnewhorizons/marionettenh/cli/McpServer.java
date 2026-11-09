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
import com.gtnewhorizons.marionettenh.command.ControlFile;
import com.gtnewhorizons.marionettenh.command.Json;
import com.gtnewhorizons.marionettenh.command.LogReader;

/** MCP over stdio, one tool per row of the command table. */
final class McpServer {

    private static final String PROTOCOL = "2025-06-18";

    private final String explicitDir;
    private final File gameDir;
    private final long timeoutMs;
    private final PrintStream stdout;
    private Connection connection;

    McpServer(String explicitDir, long timeoutMs) throws IOException {
        this.explicitDir = explicitDir;
        this.gameDir = Connection.findGameDir(explicitDir);
        this.timeoutMs = timeoutMs;
        this.stdout = new PrintStream(System.out, true, "UTF-8");
    }

    int run() throws IOException {
        BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = stdin.readLine()) != null) {
            if (line.trim()
                .isEmpty()) continue;
            Map<String, Object> reply = handleLine(line);
            if (reply != null) {
                stdout.println(Json.write(reply));
            }
        }
        if (connection != null) connection.close();
        return 0;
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

    static Map<String, Object> toolsList() {
        List<Object> tools = new ArrayList<>();
        for (CommandSpec spec : CommandTable.ALL) {
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", spec.toolName());
            tool.put("description", spec.returns.isEmpty() ? spec.summary : spec.summary + " Returns: " + spec.returns);
            tool.put("inputSchema", spec.inputSchema());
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
        if (spec == null) return toolResult("unknown tool: " + params.get("name"), true);
        Map<String, Object> raw = params.get("arguments") instanceof Map ? (Map<String, Object>) params.get("arguments")
            : new LinkedHashMap<String, Object>();
        Map<String, Object> args;
        try {
            args = spec.validate(raw);
        } catch (ArgException e) {
            return toolResult(e.getMessage(), true);
        }
        try {
            Map<String, Object> reply = spec.cliOnly ? cliOnly(spec, args) : call(spec, args);
            boolean ok = Boolean.TRUE.equals(reply.get("ok"));
            Map<String, Object> out = toolResult(Json.write(ok ? reply.get("result") : reply.get("error")), !ok);
            if (ok && "screenshot".equals(spec.name)) attachImage(out, (Map<String, Object>) reply.get("result"));
            return out;
        } catch (IOException e) {
            dropConnection();
            if (spec.offline) {
                try {
                    Map<String, Object> result = LogReader.read(gameDir, args);
                    result.put("offline", Boolean.TRUE);
                    return toolResult(Json.write(result), false);
                } catch (IOException | RuntimeException offline) {
                    return toolResult("game not reachable: " + e.getMessage(), true);
                }
            }
            return toolResult("game not reachable: " + e.getMessage(), true);
        }
    }

    private Map<String, Object> cliOnly(CommandSpec spec, Map<String, Object> args) throws IOException {
        dropConnection();
        try {
            return Launcher.run(spec, args, explicitDir);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            throw new IOException("interrupted");
        }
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

    /** Reconnects on demand, so the server can be started before the game and survive a relaunch. */
    private Map<String, Object> call(CommandSpec spec, Map<String, Object> args) throws IOException {
        if (Boolean.TRUE.equals(args.get("ready"))) return waitReady(args);
        for (int attempt = 0;; attempt++) {
            if (connection == null) {
                File file = ControlFile.location(gameDir);
                if (!file.isFile()) throw new IOException("no control file at " + file);
                connection = new Connection(ControlFile.read(file));
            }
            try {
                return connection.call(spec.name, args, timeoutMs);
            } catch (java.net.SocketTimeoutException e) {
                throw e;
            } catch (IOException e) {
                dropConnection();
                if (attempt > 0) throw e;
            }
        }
    }

    private Map<String, Object> waitReady(Map<String, Object> args) throws IOException {
        dropConnection();
        try {
            long limit = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
            return Launcher.waitReady(gameDir, System.currentTimeMillis() + limit, null);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            throw new IOException("interrupted");
        }
    }

    private void dropConnection() {
        try {
            if (connection != null) connection.close();
        } catch (IOException ignored) {
            // already gone
        }
        connection = null;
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
