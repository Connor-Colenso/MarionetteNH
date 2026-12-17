package com.gtnewhorizons.marionettenh.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Docs;
import com.gtnewhorizons.marionettenh.command.Json;

/** The marionette command line. Prints one JSON object per command and exits non-zero when it says ok:false. */
public final class Main {

    private static final long DEFAULT_TIMEOUT_MS = 30_000;

    private final PrintStream out;
    private String dir;
    /** @client, @server or @folder given before the command, null for --dir and the usual search. */
    private String target;
    private long timeoutMs = DEFAULT_TIMEOUT_MS;
    /** Drive a game another session launched, see Owners. */
    private boolean takeOver;

    private Main(PrintStream out) {
        this.out = out;
    }

    public static void main(String[] argv) throws Exception {
        PrintStream utf8 = new PrintStream(System.out, true, "UTF-8");
        System.exit(new Main(utf8).run(Utf8Args.recover(argv)));
    }

    private int run(List<String> args) throws Exception {
        while (!args.isEmpty() && (args.get(0)
            .startsWith("--") || Targets.isTarget(args.get(0)))) {
            if (Targets.isTarget(args.get(0))) {
                target = args.remove(0);
                continue;
            }
            String flag = args.remove(0);
            if ("--take-over".equals(flag)) {
                takeOver = true;
                continue;
            }
            if (args.isEmpty()) return usage("missing value for " + flag);
            String value = args.remove(0);
            if ("--dir".equals(flag)) {
                dir = MsysPaths.toNative(value);
            } else if ("--timeout".equals(flag)) {
                timeoutMs = (long) (Double.parseDouble(value) * 1000);
            } else if ("--stall".equals(flag)) {
                Connection.stallLimitMs = (long) (Double.parseDouble(value) * 1000);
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
                return new McpServer(target == null ? dir : new Targets(dir, timeoutMs).dirFor(target), timeoutMs)
                    .run();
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

    private int runOne(String command, List<String> tokens) throws InterruptedException {
        CommandSpec spec = CommandTable.get(command);
        if (spec == null) return usage("unknown command " + command);
        Map<String, Object> args;
        try {
            args = spec.validate(parseArgs(spec, tokens));
        } catch (ArgException e) {
            return printFailure("bad_args", e.getMessage());
        }
        if ("expect".equals(command)) return print(Expectations.check(null, args));
        try (Targets targets = new Targets(dir, timeoutMs, takeOver)) {
            targets.streamTo(line -> out.println(Json.write(line)));
            return print(targets.call(target, spec, args));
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

    /**
     * Commands on stdin, replies on stdout, one connection kept open per game. Cheap for an agent that wants to stay
     * attached. A line can start with @client, @server or @folder to aim at another game, and use @target changes
     * where unaimed lines go.
     */
    private int session() throws IOException, InterruptedException {
        String current = target;
        Map<String, Object> last = null;
        int failedExpects = 0;
        try (Targets targets = new Targets(dir, timeoutMs, takeOver);
            BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            targets.streamTo(watched -> out.println(Json.write(watched)));
            String line;
            while ((line = stdin.readLine()) != null) {
                List<String> tokens = tokenize(line);
                if (tokens.isEmpty()) continue;
                String target = Targets.isTarget(tokens.get(0)) ? tokens.remove(0) : current;
                if (tokens.isEmpty()) {
                    printFailure("bad_args", "no command after " + target);
                    continue;
                }
                String command = tokens.remove(0);
                if ("exit".equals(command) || "quit-session".equals(command)) return failedExpects > 0 ? 1 : 0;
                // use @target is the directive. use on its own or with --ticks is the right click command.
                if ("use".equals(command) && !tokens.isEmpty() && Targets.isTarget(tokens.get(0))) {
                    if (tokens.size() != 1) {
                        printFailure("bad_args", "use @client, use @server or use @<game folder>");
                        continue;
                    }
                    current = tokens.get(0);
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("target", current);
                    result.put("dir", String.valueOf(Connection.findGameDir(targets.dirFor(current))));
                    print(Launcher.success(result));
                    continue;
                }
                CommandSpec spec = CommandTable.get(command);
                if (spec == null) {
                    printFailure("unknown_command", "unknown command " + command);
                    continue;
                }
                Map<String, Object> args;
                try {
                    args = spec.validate(parseArgs(spec, tokens));
                } catch (ArgException e) {
                    printFailure("bad_args", e.getMessage());
                    continue;
                }
                if ("expect".equals(command)) {
                    // Checks the reply before it and leaves that as the last reply, so several expects can look at it.
                    if (print(Expectations.check(last, args)) != 0) failedExpects++;
                    continue;
                }
                last = targets.call(target, spec, args);
                print(last);
            }
        }
        return failedExpects > 0 ? 1 : 0;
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
