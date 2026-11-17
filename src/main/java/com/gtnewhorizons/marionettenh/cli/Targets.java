package com.gtnewhorizons.marionettenh.cli;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.ControlFile;
import com.gtnewhorizons.marionettenh.command.LogReader;

/**
 * Which game a command goes to, and one open connection per game. A command can be aimed with @client, @server or
 * a game folder after the @, so a session can drive a server and its client together.
 */
final class Targets implements Closeable {

    private static final String[] CLIENT_DIRS = { ".", "run/client", "run/fullpack/Client", "run/fullpack/Client17" };
    private static final String[] SERVER_DIRS = { "run/server", "run/fullpack/Server" };

    /** --dir, used when a command names no target. */
    private final String defaultDir;
    private final long timeoutMs;
    private final Map<String, Connection> connections = new LinkedHashMap<>();

    Targets(String defaultDir, long timeoutMs) {
        this.defaultDir = defaultDir;
        this.timeoutMs = timeoutMs;
    }

    static boolean isTarget(String token) {
        return token != null && token.startsWith("@") && token.length() > 1;
    }

    /**
     * The folder to use as --dir for a target. Null means the usual search. @client and @server pick whichever of their
     * usual folders has the newest running game.
     */
    String dirFor(String target) {
        if (target == null) return defaultDir;
        String name = target.startsWith("@") ? target.substring(1) : target;
        if ("client".equals(name)) return pick(CLIENT_DIRS, null);
        if ("server".equals(name)) return pick(SERVER_DIRS, SERVER_DIRS[0]);
        return MsysPaths.toNative(name);
    }

    private static boolean isAlias(String target) {
        return "@client".equals(target) || "@server".equals(target);
    }

    private static String pick(String[] candidates, String otherwise) {
        String newest = null;
        long newestTime = 0;
        for (String candidate : candidates) {
            File control = ControlFile.location(new File(candidate));
            if (control.isFile() && control.lastModified() > newestTime) {
                newest = candidate;
                newestTime = control.lastModified();
            }
        }
        if (newest != null) return newest;
        for (String candidate : candidates) {
            if (!".".equals(candidate) && new File(candidate, "logs").isDirectory()) return candidate;
        }
        return otherwise;
    }

    /** Runs one command on a target and always hands back a reply, ok or not. */
    Map<String, Object> call(String target, CommandSpec spec, Map<String, Object> args) throws InterruptedException {
        // launch works the folder out from its task, @server would only guess
        String dir = "launch".equals(spec.name) && isAlias(target) ? null : dirFor(target);
        try {
            if (spec.cliOnly) {
                drop(Connection.findGameDir(dir));
                return Launcher.run(spec, args, dir);
            }
            File gameDir = Connection.findGameDir(dir);
            if (Boolean.TRUE.equals(args.get("ready"))) {
                drop(gameDir);
                long limit = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
                return Launcher.waitReady(gameDir, System.currentTimeMillis() + limit, null);
            }
            if ("hotswap".equals(spec.name)) return hotswap(gameDir, spec, args);
            return callGame(gameDir, spec, args);
        } catch (IOException e) {
            return Launcher.failure("internal", String.valueOf(e));
        }
    }

    /**
     * The game can't give itself the agent that redefines classes, so the first swap loads it from here. Paths are made
     * absolute too, since the game's working folder isn't the one the command was typed in.
     */
    private Map<String, Object> hotswap(File gameDir, CommandSpec spec, Map<String, Object> args)
        throws IOException, InterruptedException {
        Map<String, Object> sent = new LinkedHashMap<>(args);
        if (sent.get("from") != null) sent.put("from", absolutePaths((String) sent.get("from")));
        Map<String, Object> reply = callGame(gameDir, spec, sent);
        Object error = reply.get("error");
        if (!(error instanceof Map) || !"needs_agent".equals(((Map<?, ?>) error).get("code"))) return reply;
        ControlFile control = readControl(gameDir);
        if (control == null) return reply;
        String problem = Attach.load(control.pid);
        reply = callGame(gameDir, spec, sent);
        error = reply.get("error");
        // The game has the last word: attaching across Java versions can report a failure that wasn't one.
        if (problem != null && error instanceof Map && "needs_agent".equals(((Map<?, ?>) error).get("code"))) {
            return Launcher.failure(
                "attach_failed",
                "could not load the agent into the game (pid " + control.pid + "): " + problem);
        }
        return reply;
    }

    static String absolutePaths(String from) {
        StringBuilder out = new StringBuilder();
        for (String part : from.split(",")) {
            if (part.trim()
                .isEmpty()) continue;
            if (out.length() > 0) out.append(',');
            out.append(new File(MsysPaths.toNative(part.trim())).getAbsolutePath());
        }
        return out.toString();
    }

    private Map<String, Object> callGame(File gameDir, CommandSpec spec, Map<String, Object> args) {
        String key = gameDir.getAbsolutePath();
        for (int attempt = 0;; attempt++) {
            Connection connection = connections.get(key);
            if (connection == null) {
                ControlFile control = readControl(gameDir);
                if (control == null) return offlineOrFail(spec, args, gameDir, "no control file in " + gameDir);
                try {
                    connection = new Connection(control);
                } catch (ConnectException e) {
                    return offlineOrFail(spec, args, gameDir, "the game is not listening on port " + control.port);
                } catch (IOException e) {
                    return offlineOrFail(spec, args, gameDir, String.valueOf(e));
                }
                connections.put(key, connection);
            }
            try {
                return connection.call(spec.name, args, timeoutMs);
            } catch (SocketTimeoutException e) {
                // It may still be running the command, so sending it again would be wrong
                drop(gameDir);
                return offlineOrFail(spec, args, gameDir, "the game did not answer in time");
            } catch (IOException e) {
                // A connection to a game that has since been relaunched, one fresh try
                drop(gameDir);
                if (attempt > 0) return offlineOrFail(spec, args, gameDir, String.valueOf(e));
            }
        }
    }

    static ControlFile readControl(File gameDir) {
        File file = ControlFile.location(gameDir);
        if (!file.isFile()) return null;
        try {
            return ControlFile.read(file);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Map<String, Object> offlineOrFail(CommandSpec spec, Map<String, Object> args, File gameDir,
        String why) {
        if (!spec.offline) return Launcher.failure("not_running", why);
        try {
            Map<String, Object> result = LogReader.read(gameDir, args);
            result.put("offline", Boolean.TRUE);
            result.put("offlineReason", why);
            return Launcher.success(result);
        } catch (IOException e) {
            return Launcher.failure("not_running", why + ", and " + e.getMessage());
        }
    }

    private void drop(File gameDir) {
        Connection connection = connections.remove(gameDir.getAbsolutePath());
        if (connection == null) return;
        try {
            connection.close();
        } catch (IOException ignored) {
            // going away anyway
        }
    }

    @Override
    public void close() {
        for (Connection connection : connections.values()) {
            try {
                connection.close();
            } catch (IOException ignored) {
                // going away anyway
            }
        }
        connections.clear();
    }
}
