package com.gtnewhorizons.marionettenh.common.command;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import net.minecraft.world.World;

import com.gtnewhorizons.marionettenh.common.data.Dumps;
import com.gtnewhorizons.marionettenh.common.data.Sqlite;
import com.gtnewhorizons.marionettenh.common.hotswap.Hotswap;
import com.gtnewhorizons.marionettenh.common.profiling.JfrProfile;
import com.gtnewhorizons.marionettenh.common.profiling.Perf;
import com.gtnewhorizons.marionettenh.common.profiling.WallProfile;
import com.gtnewhorizons.marionettenh.log.LogReader;
import com.gtnewhorizons.marionettenh.log.WaitGuard;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.util.FileWait;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;

/** Commands that don't care which side they run on. Handlers run on the game's main thread. */
public final class CommonCommands {

    private static final java.util.concurrent.atomic.AtomicLong LAST_STAMP = new java.util.concurrent.atomic.AtomicLong();

    /**
     * The time in milliseconds, but never the same twice: screenshots asked for together came out in one millisecond
     * and all wrote the same file, so each caller was handed whichever image was written last.
     */
    public static long uniqueStamp() {
        return LAST_STAMP.updateAndGet(last -> Math.max(last + 1, System.currentTimeMillis()));
    }

    private final Supplier<File> gameDir;
    private final boolean client;
    private final Supplier<World> world;

    public CommonCommands(Supplier<File> gameDir, boolean client, Supplier<World> world) {
        this.gameDir = gameDir;
        this.client = client;
        this.world = world;
    }

    public Map<String, Handler> handlers() {
        Map<String, Handler> h = new LinkedHashMap<>();
        h.put("mods", this::mods);
        h.put("class-info", this::classInfo);
        h.put("sqlite", args -> Sqlite.query(gameDir.get(), args));
        h.put("hotswap", args -> Hotswap.run(gameDir.get(), args));
        h.put("recipes", this::recipes);
        h.put("perf", this::perf);
        h.put("profile", this::profile);
        h.put("dump-recipes", args -> dumps().recipes((String) args.get("source"), (String) args.get("out")));
        h.put("dump-ores", args -> dumps().ores(pattern(args, "filter", 0), (String) args.get("out")));
        h.put("dump-blocks", args -> dumps().blocks(pattern(args, "filter", 0), (String) args.get("out")));
        h.put("dump-config", args -> dumps().config(pattern(args, "filter", 0), (String) args.get("out")));
        return h;
    }

    private Dumps dumps() {
        return new Dumps(gameDir.get(), client);
    }

    /** Null when the argument wasn't given. */
    public static Pattern pattern(Map<String, Object> args, String name, int flags) {
        String regex = (String) args.get(name);
        if (regex == null) return null;
        try {
            return Pattern.compile(regex, flags);
        } catch (PatternSyntaxException e) {
            throw new CommandException("bad_args", "bad regex for " + name + ": " + e.getDescription());
        }
    }

    /** wait-for --file, or null without it. */
    public static FileWait fileWait(Map<String, Object> args) {
        Object path = args.get("file");
        if (path == null) return null;
        Object since = args.get("since");
        Object fromByte = args.get("from-byte");
        File file = new File((String) path);
        if (file.isDirectory()) {
            // It could never be written as a file, so the wait only ever sat out its whole timeout
            throw new CommandException("bad_args", file + " is a folder. wait-for --file waits on one file in it");
        }
        return new FileWait(
            file,
            Boolean.TRUE.equals(args.get("exists")),
            pattern(args, "matches", 0),
            since instanceof Number ? ((Number) since).longValue() : 0,
            fromByte instanceof Number ? ((Number) fromByte).longValue() : -1);
    }

    /** What lets a wait stop early, see WaitGuard. */
    public static WaitGuard guard(File gameDir, Map<String, Object> args, boolean problemsByDefault) {
        try {
            return WaitGuard.from(LogReader.liveLogs(gameDir), args, problemsByDefault);
        } catch (IllegalArgumentException e) {
            throw new CommandException("bad_args", e.getMessage());
        }
    }

    /** wait-for --stuck in milliseconds, 0 when not given. */
    public static long stuckMs(Map<String, Object> args) {
        Object stuck = args.get("stuck");
        return stuck instanceof Number ? (long) (((Number) stuck).doubleValue() * 1000) : 0;
    }

    /** Throws the failure the guard found, with the problem in the error. */
    public static void failIfGuarded(WaitGuard guard, long waitedMs) {
        Map<String, Object> failure = guard.poll();
        if (failure == null) return;
        Map<String, Object> detail = new LinkedHashMap<>(failure);
        detail.remove("code");
        detail.put("waitedMs", waitedMs);
        throw new CommandException((String) failure.get("code"), WaitGuard.describe(failure), detail);
    }

    /** wait-for --file --stuck: a file that was being written and has stopped. */
    public static void failIfFileStuck(FileWait file, long stuckMs) {
        if (stuckMs <= 0) return;
        long quiet = file.quietMs();
        if (quiet < stuckMs) return;
        Map<String, Object> detail = file.result(5);
        detail.put("quietMs", quiet);
        throw new CommandException(
            "stuck",
            "the file stopped changing " + quiet / 1000 + "s ago and never got there: " + file.describe(),
            detail);
    }

    private Object mods(Map<String, Object> args) {
        Pattern filter = pattern(args, "filter", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        List<Object> mods = new ArrayList<>();
        for (ModContainer mod : Loader.instance()
            .getModList()) {
            if (filter != null && !filter.matcher(mod.getModId())
                .find()
                && !filter.matcher(String.valueOf(mod.getName()))
                    .find())
                continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("modid", mod.getModId());
            row.put("name", mod.getName());
            row.put("version", mod.getVersion());
            row.put(
                "jar",
                mod.getSource() == null ? null
                    : mod.getSource()
                        .getName());
            mods.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", (long) mods.size());
        out.put("mods", mods);
        return out;
    }

    private Object classInfo(Map<String, Object> args) {
        String name = (String) args.get("name");
        Class<?> type;
        try {
            type = Class.forName(name, false, CommonCommands.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new CommandException("not_found", "there is no class called " + name + " in this game");
        } catch (LinkageError e) {
            throw new CommandException("not_found", "could not load " + name + ": " + e);
        }
        Pattern member = pattern(args, "member", 0);
        boolean inherited = Boolean.TRUE.equals(args.get("inherited"));
        int limit = ((Long) args.get("limit")).intValue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("class", type.getName());
        out.put("modifiers", java.lang.reflect.Modifier.toString(type.getModifiers()));
        CodeSource source = type.getProtectionDomain() == null ? null
            : type.getProtectionDomain()
                .getCodeSource();
        out.put(
            "jar",
            source == null || source.getLocation() == null ? null
                : source.getLocation()
                    .toString());
        List<Object> chain = new ArrayList<>();
        for (Class<?> c = type.getSuperclass(); c != null; c = c.getSuperclass()) {
            chain.add(c.getName());
        }
        out.put("superclasses", chain);
        List<Object> interfaces = new ArrayList<>();
        for (Class<?> c : type.getInterfaces()) {
            interfaces.add(c.getName());
        }
        out.put("interfaces", interfaces);
        List<Object> fields = new ArrayList<>();
        List<Object> methods = new ArrayList<>();
        boolean truncated = false;
        try {
            for (Class<?> c = type; c != null
                && (c == type || (inherited && c != Object.class)); c = c.getSuperclass()) {
                for (Field field : sortedFields(c)) {
                    if (member != null && !member.matcher(field.getName())
                        .find()) continue;
                    if (fields.size() >= limit) {
                        truncated = true;
                        break;
                    }
                    fields.add(field.toGenericString());
                }
                for (Method method : sortedMethods(c)) {
                    if (member != null && !member.matcher(method.getName())
                        .find()) continue;
                    if (methods.size() >= limit) {
                        truncated = true;
                        break;
                    }
                    methods.add(method.toGenericString());
                }
            }
        } catch (LinkageError | TypeNotPresentException e) {
            // A member's type can be missing on this side, a client class on a server for example. In a generic
            // type, such as a list of them, it's the second.
            out.put("incomplete", e.toString());
        }
        out.put("fields", fields);
        out.put("methods", methods);
        if (truncated) out.put("truncated", Boolean.TRUE);
        return out;
    }

    private static List<Field> sortedFields(Class<?> c) {
        List<Field> out = new ArrayList<>(Arrays.asList(c.getDeclaredFields()));
        out.sort(java.util.Comparator.comparing(Field::getName));
        return out;
    }

    private static List<Method> sortedMethods(Class<?> c) {
        List<Method> out = new ArrayList<>(Arrays.asList(c.getDeclaredMethods()));
        out.sort(java.util.Comparator.comparing(Method::getName));
        return out;
    }

    private Object recipes(Map<String, Object> args) {
        return dumps().query(
            (String) args.get("source"),
            pattern(args, "output", 0),
            pattern(args, "input", 0),
            pattern(args, "map", 0),
            ((Long) args.get("limit")).intValue());
    }

    private Object perf(Map<String, Object> args) {
        return new Perf(
            ((Number) args.get("seconds")).doubleValue(),
            client ? Phase.RENDER_END : Phase.CLIENT_END,
            world.get());
    }

    private Object profile(Map<String, Object> args) throws ReflectiveOperationException {
        String thread = (String) args.get("thread");
        if (thread == null) thread = client ? "Client thread" : "Server thread";
        if ("all".equals(thread)) thread = null;
        if (!"cpu".equals(args.get("mode"))) {
            return new WallProfile(
                gameDir.get(),
                ((Number) args.get("seconds")).doubleValue(),
                thread,
                ((Long) args.get("top")).intValue(),
                ((Number) args.get("interval")).doubleValue(),
                ((Number) args.get("timeout")).doubleValue());
        }
        return new JfrProfile(
            gameDir.get(),
            ((Number) args.get("seconds")).doubleValue(),
            thread,
            ((Long) args.get("top")).intValue(),
            ((Number) args.get("timeout")).doubleValue());
    }
}
