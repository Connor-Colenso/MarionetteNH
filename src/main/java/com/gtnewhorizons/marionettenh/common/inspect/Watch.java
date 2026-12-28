package com.gtnewhorizons.marionettenh.common.inspect;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.server.MinecraftServer;

import com.gtnewhorizons.marionettenh.MarionetteNH;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.common.world.Chunks;
import com.gtnewhorizons.marionettenh.common.world.Inventories;
import com.gtnewhorizons.marionettenh.common.world.Redstone;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.util.Json;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/**
 * Records values every server tick and writes a line only when one changes, so a race between machines can be read
 * tick by tick afterwards. Each line is {@code <server tick> <name> <value>}. Runs at the end of every tick, extra
 * tick-warp ticks included.
 */
public final class Watch {

    static final String DEFAULT_FILE = "marionette/watch.log";
    private static Watch instance;

    private final Map<String, Watcher> watchers = new LinkedHashMap<>();
    private final Map<File, PrintWriter> files = new HashMap<>();
    private int counter;

    private static final class Watcher {

        String name;
        Map<String, Object> args;
        boolean power;
        String path;
        int depth;
        int every;
        long maxLines;
        File file;
        String last;
        long lines;
        long changes;
        /** The server it was added on. Another one is another world, where its block or path means nothing. */
        MinecraftServer server;
    }

    private Watch() {}

    static synchronized Watch get() {
        if (instance == null) {
            instance = new Watch();
            FMLCommonHandler.instance()
                .bus()
                .register(instance);
        }
        return instance;
    }

    /** The watches running now, for record's columns. */
    List<String> names() {
        return new ArrayList<>(watchers.keySet());
    }

    /** What a watch reads right now, or empty once it has been stopped. */
    String valueOf(String name) {
        Watcher w = watchers.get(name);
        return w == null ? "" : value(w);
    }

    public static Object run(Map<String, Object> args) {
        return get().handle(args);
    }

    private Object handle(Map<String, Object> args) {
        String name = (String) args.get("name");
        if (Boolean.TRUE.equals(args.get("stop"))) return stop(name);
        boolean power = Boolean.TRUE.equals(args.get("power"));
        String path = (String) args.get("path");
        if (!power && path == null) return list();
        if (power && path != null) throw new CommandException("bad_args", "watch either --path or --power, not both");
        Watcher w = new Watcher();
        w.name = name != null ? name : "w" + ++counter;
        if (w.name.contains(" ")) throw new CommandException("bad_args", "a watch name has no spaces");
        w.args = new HashMap<>(args);
        w.args.putIfAbsent("root", "tile");
        w.server = MinecraftServer.getServer();
        w.power = power;
        w.path = path == null ? "" : path;
        w.depth = args.containsKey("depth") ? ((Long) args.get("depth")).intValue() : 0;
        w.every = args.containsKey("every") ? Math.max(1, ((Long) args.get("every")).intValue()) : 1;
        w.maxLines = args.containsKey("max-lines") ? (Long) args.get("max-lines") : 200_000L;
        String file = args.containsKey("file") ? (String) args.get("file") : DEFAULT_FILE;
        w.file = server().getFile(file)
            .toPath()
            .toAbsolutePath()
            .normalize()
            .toFile();
        // Fail now, not silently every tick, when the target is wrong.
        String first = value(w);
        if (first.startsWith("error: ")) throw new CommandException("bad_target", first.substring(7));
        Watcher old = watchers.put(w.name, w);
        if (old != null) close(old);
        writer(w.file).println("# " + server().getTickCounter() + " watch " + w.name + " " + describe(w));
        record(w, first, server().getTickCounter());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", w.name);
        out.put("file", w.file.getPath());
        out.put("value", first);
        out.put("replaced", old != null);
        return out;
    }

    private Object stop(String name) {
        List<Object> stopped = new ArrayList<>();
        for (Watcher w : new ArrayList<>(watchers.values())) {
            if (name != null && !name.equals(w.name)) continue;
            watchers.remove(w.name);
            close(w);
            stopped.add(summary(w));
        }
        if (name != null && stopped.isEmpty()) throw new CommandException("not_found", "no watch called " + name);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stopped", stopped);
        return out;
    }

    private Object list() {
        List<Object> rows = new ArrayList<>();
        for (Watcher w : watchers.values()) rows.add(summary(w));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("watches", rows);
        return out;
    }

    private static Map<String, Object> summary(Watcher w) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", w.name);
        row.put("what", describe(w));
        row.put("file", w.file.getPath());
        row.put("lines", w.lines);
        row.put("last", w.last);
        return row;
    }

    private static String describe(Watcher w) {
        StringBuilder b = new StringBuilder();
        if (w.power) b.append("power");
        else b.append(w.args.get("root"))
            .append(':')
            .append(w.path);
        if (w.args.containsKey("x")) b.append(" at ")
            .append(w.args.get("x"))
            .append(',')
            .append(w.args.get("y"))
            .append(',')
            .append(w.args.get("z"));
        if (w.args.containsKey("dim")) b.append(" dim ")
            .append(w.args.get("dim"));
        if ("class".equals(w.args.get("root"))) b.append(" class ")
            .append(w.args.get("class"));
        return b.toString();
    }

    // First, since tick-warp runs its extra ticks inside its own listener and moves the tick counter on
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || watchers.isEmpty()) return;
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        int tick = server.getTickCounter();
        for (Watcher w : new ArrayList<>(watchers.values())) {
            if (w.server != server) {
                // Left over from the last world: stop it, saying so in its file, rather than log errors on
                watchers.remove(w.name);
                PrintWriter out = files.get(w.file);
                if (out != null) out.println("# " + w.name + " stopped, its world closed");
                close(w);
                continue;
            }
            if (tick % w.every != 0) continue;
            try {
                record(w, value(w), tick);
            } catch (Throwable t) {
                // Never take the server down for a watch.
                MarionetteNH.LOG.error("watch " + w.name + " failed, stopping it", t);
                watchers.remove(w.name);
                close(w);
            }
        }
        for (PrintWriter out : files.values()) out.flush();
    }

    private void record(Watcher w, String value, int tick) {
        if (value.equals(w.last)) return;
        w.last = value;
        w.changes++;
        if (w.lines >= w.maxLines) return;
        writer(w.file).println(line(tick, w.name, value));
        w.lines++;
        if (w.lines == w.maxLines) writer(w.file).println("# " + w.name + " reached max-lines, no more lines");
    }

    /** One log line. Newlines in a value would break the one-line-per-change format, so they become spaces. */
    public static String line(long tick, String name, String value) {
        return tick + " "
            + name
            + " "
            + value.replace('\n', ' ')
                .replace('\r', ' ');
    }

    private static String value(Watcher w) {
        try {
            // Loading it here would hold it loaded, when it unloading may be what's being looked for
            if ((w.power || "tile".equals(w.args.get("root"))) && !Chunks.loaded(w.args)) return "not loaded";
            if (w.power) {
                return String.valueOf(
                    Redstone.power(
                        ServerCommands.world(w.args),
                        Inventories.coordinate(w.args, "x"),
                        Inventories.coordinate(w.args, "y"),
                        Inventories.coordinate(w.args, "z")));
            }
            Object root = ServerCommands.root(w.args);
            Object value = w.path.isEmpty() ? root : Peek.walk(root, w.path);
            Object view = Peek.view(value, w.depth);
            return view instanceof String ? (String) view : Json.write(view);
        } catch (CommandException e) {
            return "error: " + e.getMessage();
        } catch (Throwable t) {
            return "error: " + t;
        }
    }

    private PrintWriter writer(File file) {
        PrintWriter out = files.get(file);
        if (out != null) return out;
        try {
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            out = new PrintWriter(new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new CommandException("io", "can't write " + file + ": " + e.getMessage());
        }
        files.put(file, out);
        return out;
    }

    private void close(Watcher w) {
        PrintWriter out = files.get(w.file);
        if (out == null) return;
        out.println("# " + server().getTickCounter() + " stop " + w.name + " after " + w.lines + " lines");
        out.flush();
        for (Watcher other : watchers.values()) if (other.file.equals(w.file)) return;
        out.close();
        files.remove(w.file);
    }

    private static MinecraftServer server() {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        return server;
    }
}
