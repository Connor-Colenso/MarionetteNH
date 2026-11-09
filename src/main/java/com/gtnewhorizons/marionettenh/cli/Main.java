package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ControlFile;
import com.gtnewhorizons.marionettenh.command.Docs;
import com.gtnewhorizons.marionettenh.command.Json;
import com.gtnewhorizons.marionettenh.command.LogReader;

/** The marionette command line. Prints one JSON object per command and exits non-zero when it says ok:false. */
public final class Main {

    private static final long DEFAULT_TIMEOUT_MS = 30_000;
    private static final long ATTACH_POLL_MS = 50;

    private final PrintStream out;
    private String dir;
    private long timeoutMs = DEFAULT_TIMEOUT_MS;

    private Main(PrintStream out) {
        this.out = out;
    }

    public static void main(String[] argv) throws Exception {
        PrintStream utf8 = new PrintStream(System.out, true, "UTF-8");
        System.exit(new Main(utf8).run(new ArrayList<>(Arrays.asList(argv))));
    }

    private int run(List<String> args) throws Exception {
        while (!args.isEmpty() && args.get(0)
            .startsWith("--")) {
            String flag = args.remove(0);
            if (args.isEmpty()) return usage("missing value for " + flag);
            String value = args.remove(0);
            if ("--dir".equals(flag)) {
                dir = value;
            } else if ("--timeout".equals(flag)) {
                timeoutMs = (long) (Double.parseDouble(value) * 1000);
            } else {
                return usage("unknown option " + flag);
            }
        }
        if (args.isEmpty()) return usage(null);
        String command = args.remove(0);
        switch (command) {
            case "help":
                return help(args);
            case "docs":
                out.print(Docs.markdown());
                return 0;
            case "session":
                return session();
            case "mcp":
                return new McpServer(Connection.findGameDir(dir), timeoutMs).run();
            default:
                return runOne(command, args);
        }
    }

    private int usage(String problem) {
        if (problem != null) System.err.println(problem);
        System.err.print(Docs.helpIndex());
        return 2;
    }

    private int help(List<String> args) {
        if (args.isEmpty()) {
            out.print(Docs.helpIndex());
            return 0;
        }
        CommandSpec spec = CommandTable.get(args.get(0));
        if (spec == null) return usage("unknown command " + args.get(0));
        out.print(Docs.help(spec));
        return 0;
    }

    /** Turns --name value pairs into raw arguments. A boolean may stand alone. */
    static Map<String, Object> parseArgs(CommandSpec spec, List<String> tokens) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (!token.startsWith("--")) throw new ArgException("unexpected argument: " + token);
            String name = token.substring(2);
            String value = null;
            int equals = name.indexOf('=');
            if (equals >= 0) {
                value = name.substring(equals + 1);
                name = name.substring(0, equals);
            }
            ArgSpec arg = spec.arg(name);
            if (arg == null) throw new ArgException("unknown argument --" + name + " for " + spec.name);
            if (value == null) {
                boolean nextIsValue = i + 1 < tokens.size() && !tokens.get(i + 1)
                    .startsWith("--");
                if (arg.type == ArgSpec.Type.BOOL && !nextIsValue) {
                    value = "true";
                } else if (nextIsValue) {
                    value = tokens.get(++i);
                } else {
                    throw new ArgException("--" + name + " needs a value");
                }
            }
            raw.put(name, value);
        }
        return raw;
    }

    /** Keeps trying until the game answers, since it may not have opened its socket yet or may have left a stale file. */
    private int waitForGame(CommandSpec spec, Map<String, Object> args, File gameDir)
        throws IOException, InterruptedException {
        long limitMs = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        long deadline = System.currentTimeMillis() + limitMs;
        while (true) {
            String why;
            ControlFile control = readControl(gameDir);
            if (control == null) {
                why = "no control file in " + gameDir;
            } else {
                try (Connection connection = new Connection(control)) {
                    return print(connection.call(spec.name, args, Math.max(timeoutMs, limitMs)));
                } catch (ConnectException e) {
                    why = "the game is not listening on port " + control.port;
                }
            }
            if (System.currentTimeMillis() > deadline) return printFailure("not_running", why);
            Thread.sleep(ATTACH_POLL_MS);
        }
    }

    private int runOne(String command, List<String> tokens) throws IOException, InterruptedException {
        CommandSpec spec = CommandTable.get(command);
        if (spec == null) return usage("unknown command " + command);
        Map<String, Object> args;
        try {
            args = spec.validate(parseArgs(spec, tokens));
        } catch (ArgException e) {
            return printFailure("bad_args", e.getMessage());
        }
        File gameDir = Connection.findGameDir(dir);
        if (Boolean.TRUE.equals(args.get("ready"))) return waitForGame(spec, args, gameDir);
        ControlFile control = readControl(gameDir);
        if (control == null) return offlineOrFail(spec, args, gameDir, "no control file in " + gameDir);
        try (Connection connection = new Connection(control)) {
            return print(connection.call(spec.name, args, timeoutMs));
        } catch (ConnectException e) {
            return offlineOrFail(spec, args, gameDir, "the game is not listening on port " + control.port);
        } catch (java.net.SocketTimeoutException e) {
            return offlineOrFail(spec, args, gameDir, "the game did not answer in time");
        }
    }

    private static ControlFile readControl(File gameDir) {
        File file = ControlFile.location(gameDir);
        if (!file.isFile()) return null;
        try {
            return ControlFile.read(file);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private int offlineOrFail(CommandSpec spec, Map<String, Object> args, File gameDir, String why) throws IOException {
        if (!spec.offline) return printFailure("not_running", why);
        try {
            Map<String, Object> result = LogReader.read(gameDir, args);
            result.put("offline", Boolean.TRUE);
            result.put("offlineReason", why);
            Map<String, Object> reply = new LinkedHashMap<>();
            reply.put("ok", Boolean.TRUE);
            reply.put("result", result);
            return print(reply);
        } catch (IOException e) {
            return printFailure("not_running", why + ", and " + e.getMessage());
        }
    }

    private int printFailure(String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("ok", Boolean.FALSE);
        reply.put("error", error);
        return print(reply);
    }

    private int print(Map<String, Object> reply) {
        out.println(Json.write(reply));
        return Boolean.TRUE.equals(reply.get("ok")) ? 0 : 1;
    }

    /** One connection, commands on stdin, replies on stdout. Cheap for an agent that wants to stay attached. */
    private int session() throws IOException {
        File gameDir = Connection.findGameDir(dir);
        ControlFile control = readControl(gameDir);
        if (control == null) return printFailure("not_running", "no control file in " + gameDir);
        try (Connection connection = new Connection(control);
            BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = stdin.readLine()) != null) {
                List<String> tokens = tokenize(line);
                if (tokens.isEmpty()) continue;
                String command = tokens.remove(0);
                if ("exit".equals(command) || "quit-session".equals(command)) return 0;
                CommandSpec spec = CommandTable.get(command);
                if (spec == null) {
                    printFailure("unknown_command", "unknown command " + command);
                    continue;
                }
                try {
                    print(connection.call(spec.name, spec.validate(parseArgs(spec, tokens)), timeoutMs));
                } catch (ArgException e) {
                    printFailure("bad_args", e.getMessage());
                }
            }
        }
        return 0;
    }

    /** Splits on spaces, with double quotes grouping. */
    static List<String> tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean any = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
                any = true;
            } else if (Character.isWhitespace(c) && !inQuotes) {
                if (any) tokens.add(current.toString());
                current.setLength(0);
                any = false;
            } else {
                current.append(c);
                any = true;
            }
        }
        if (any) tokens.add(current.toString());
        return tokens;
    }
}
