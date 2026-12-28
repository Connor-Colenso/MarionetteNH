package com.gtnewhorizons.marionettenh.common.debug;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import com.gtnewhorizons.marionettenh.command.Names;
import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * hold: stops whichever thread next gets to a method and keeps it there for a while, the rest of the game running, so a
 * race that takes luck to hit happens every time. The JVM's own debugger does the stopping, so no code is changed.
 *
 * <p>
 * Every command here runs on its own socket thread and the letting go on another, never on one of the game's, which may
 * be the one that's held. For the same reason nothing here may need a lock the game could be holding: no logging, and
 * every class is loaded before the first thread stops.
 */
public final class Holds {

    private static final int KEPT = 20;
    private static final int FRAMES = 25;
    private static final Object LOCK = new Object();
    private static final List<Hold> HOLDS = new ArrayList<>();
    private static Jdwp debugger;
    private static int lastId;

    private enum State {
        WAITING,
        HELD,
        RELEASED,
        DROPPED
    }

    private static final class Hold {

        final int id;
        final String at;
        final Pattern thread;
        final long forMs;
        final Set<Integer> requests = new HashSet<>();
        long skip;
        State state = State.WAITING;
        long heldThread;
        String threadName;
        long heldAt;
        long heldMs;
        List<Object> stack;

        Hold(int id, String at, Pattern thread, long skip, long forMs) {
            this.id = id;
            this.at = at;
            this.thread = thread;
            this.skip = skip;
            this.forMs = forMs;
        }

        boolean wants(Jdwp.Hit hit, String name) {
            if (state != State.WAITING || Collections.disjoint(requests, hit.requests)) return false;
            if (name.startsWith("Marionette") || thread != null && !thread.matcher(name)
                .find()) return false;
            return skip-- <= 0;
        }

        Map<String, Object> row() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", (long) id);
            out.put("at", at);
            out.put("state", stateName(state));
            if (threadName != null) {
                out.put("thread", threadName);
                out.put("heldMs", state == State.HELD ? System.currentTimeMillis() - heldAt : heldMs);
                out.put("stack", stack);
            }
            return out;
        }
    }

    private Holds() {}

    private static String stateName(State state) {
        return switch (state) {
            case WAITING -> "waiting";
            case HELD -> "held";
            case RELEASED -> "released";
            case DROPPED -> "dropped";
        };
    }

    public static Object run(Map<String, Object> args) throws IOException, InterruptedException {
        String className = (String) args.get("class");
        boolean release = Boolean.TRUE.equals(args.get("release"));
        if (className != null && release) {
            throw new CommandException("bad_args", "release lets go of what's held, set the next one after it");
        }
        if (className == null && (args.get("method") != null || args.get("line") != null)) {
            throw new CommandException("bad_args", "say which class the method is in with --class");
        }
        synchronized (LOCK) {
            if (release) releaseAll();
            Hold set = className == null ? null : set(className, args);
            Number timeout = (Number) args.get("timeout");
            if (timeout != null) await(set, System.currentTimeMillis() + (long) (timeout.doubleValue() * 1000));
            Map<String, Object> out = new LinkedHashMap<>();
            List<Object> rows = new ArrayList<>();
            for (Hold hold : HOLDS) if (set == null || set == hold) rows.add(hold.row());
            out.put("holds", rows);
            return out;
        }
    }

    /** Which of the game's threads are being held, for a command that got no answer. Null when none is. */
    public static String held() {
        synchronized (LOCK) {
            for (Hold hold : HOLDS) {
                if (hold.state == State.HELD) {
                    return "hold is keeping the thread " + hold.threadName
                        + " at "
                        + hold.at
                        + ", --release lets it go";
                }
            }
            return null;
        }
    }

    // ---- setting one ----

    private static Hold set(String className, Map<String, Object> args) throws IOException {
        String method = (String) args.get("method");
        int line = args.get("line") == null ? 0 : ((Number) args.get("line")).intValue();
        if (method == null && line == 0) throw new CommandException("bad_args", "give a method, a line or both");
        for (String own : new String[] { "java.", "javax.", "jdk.", "sun.", "com.sun.",
            "com.gtnewhorizons.marionettenh." }) {
            if (className.startsWith(own)) {
                throw new CommandException(
                    "bad_args",
                    "Marionette runs on " + own
                        + "* itself, so holding a thread there could stop it from ever letting go. Hold the code that"
                        + " calls it instead");
            }
        }
        double seconds = ((Number) args.get("for")).doubleValue();
        if (!(seconds > 0 && seconds <= 300)) throw new CommandException("bad_args", "for is up to 300 seconds");
        Pattern thread = args.get("thread") == null ? null : Pattern.compile((String) args.get("thread"));
        Class<?> type = link(className);
        connect((Number) args.get("port"));
        try {
            List<Jdwp.Method> methods = debugger.methods(className);
            String at = className.substring(className.lastIndexOf('.') + 1) + (method == null ? "" : "." + method)
                + (line == 0 ? "" : ":" + line);
            Hold hold = new Hold(
                ++lastId,
                at,
                thread,
                ((Number) args.get("skip")).longValue(),
                (long) (seconds * 1000));
            boolean named = false;
            for (Jdwp.Method candidate : methods) {
                if (method != null && !method.equals(candidate.name)) continue;
                named = true;
                long index = debugger.index(candidate, line);
                if (index >= 0) hold.requests.add(debugger.stopAt(candidate, index));
            }
            if (!named) throw noMethod(type, method, methods);
            if (hold.requests.isEmpty()) {
                throw new CommandException(
                    "not_found",
                    line == 0 ? method + " has no code to stop in, it's abstract or native"
                        : "no code of " + (method == null ? className : method)
                            + " starts at line "
                            + line
                            + ". Lines are those of the class as it was built, and what a mixin added has its own");
            }
            while (HOLDS.size() >= KEPT && HOLDS.get(0).state != State.WAITING && HOLDS.get(0).state != State.HELD) {
                HOLDS.remove(0);
            }
            HOLDS.add(hold);
            return hold;
        } finally {
            closeIfIdle();
        }
    }

    /** A class has no lines or methods for the debugger until it's linked, which asking for its methods does. */
    private static Class<?> link(String className) {
        try {
            Class<?> type = Class.forName(className, false, Holds.class.getClassLoader());
            declared(type);
            return type;
        } catch (ClassNotFoundException | LinkageError e) {
            throw new CommandException("not_found", "no class " + className + ", or it can't load here: " + e);
        }
    }

    private static Method[] declared(Class<?> type) {
        try {
            return type.getDeclaredMethods();
        } catch (LinkageError e) {
            // A signature with a class that isn't installed. It's linked all the same
            return new Method[0];
        }
    }

    private static CommandException noMethod(Class<?> type, String method, List<Jdwp.Method> methods) {
        for (Class<?> parent = type.getSuperclass(); parent != null; parent = parent.getSuperclass()) {
            for (Method inherited : declared(parent)) {
                if (inherited.getName()
                    .equals(method)) {
                    return new CommandException(
                        "not_found",
                        type.getName() + " has " + method + " from " + parent.getName() + ", so hold it there");
                }
            }
        }
        Set<String> names = new TreeSet<>();
        for (Jdwp.Method candidate : methods) names.add(candidate.name);
        List<String> close = new ArrayList<>(names);
        close.sort((a, b) -> Integer.compare(Names.score(method, a), Names.score(method, b)));
        return new CommandException(
            "not_found",
            type.getName() + " has no "
                + method
                + ". The closest are "
                + close.subList(0, Math.min(8, close.size()))
                + ". In a full pack vanilla methods have SRG names, class-info lists them");
    }

    // ---- the debugger ----

    private static void connect(Number port) throws IOException {
        if (debugger != null) return;
        boolean listening = false;
        for (String argument : ManagementFactory.getRuntimeMXBean()
            .getInputArguments()) listening |= argument.contains("jdwp");
        if (!listening) {
            throw new CommandException(
                "needs_debugger",
                "this game was started without the JVM's debugger, which can't be added later. Start it again with"
                    + " launch --replay --debugger");
        }
        // The CLI finds it out and asks again
        if (port == null) {
            throw new CommandException(
                "needs_debugger_port",
                "say which port the JVM's debugger listens on. The marionette CLI finds that by itself, for a bare"
                    + " socket client it's in the game's output");
        }
        warmUp();
        try {
            debugger = new Jdwp(port.intValue());
        } catch (IOException e) {
            throw new CommandException(
                "debugger_busy",
                "couldn't reach the JVM's debugger on port " + port
                    + ", it only takes one at a time, so an IDE's has to disconnect first: "
                    + e.getMessage());
        }
        Jdwp mine = debugger;
        Thread worker = new Thread(() -> work(mine), "Marionette-hold");
        worker.setDaemon(true);
        worker.start();
    }

    /** Loads what's first needed once a thread is held, which may hold the class loader's lock. */
    private static void warmUp() {
        Hold hold = new Hold(0, "", null, 0, 0);
        Jdwp.Hit hit = new Jdwp.Hit(Collections.singletonList(0), 0);
        hold.threadName = Thread.currentThread()
            .getName();
        hold.wants(hit, hold.threadName);
        hold.stack = stack(hold.threadName);
        for (State state : State.values()) {
            hold.state = state;
            hold.row();
        }
    }

    private static void work(Jdwp mine) {
        try {
            while (true) {
                Jdwp.Hit hit = mine.hits.poll(20, TimeUnit.MILLISECONDS);
                synchronized (LOCK) {
                    if (debugger != mine) return;
                    if (hit != null) arrived(hit);
                    long now = System.currentTimeMillis();
                    for (Hold hold : HOLDS) {
                        if (hold.state == State.HELD && now - hold.heldAt >= hold.forMs) letGo(hold);
                    }
                    closeIfIdle();
                }
            }
        } catch (IOException | InterruptedException | RuntimeException e) {
            // Hanging up lets every thread go, whatever went wrong
            synchronized (LOCK) {
                if (debugger == mine) hangUp();
            }
        }
    }

    private static void arrived(Jdwp.Hit hit) throws IOException {
        String name = debugger.threadName(hit.thread);
        Hold hold = null;
        // A thread stops once for all the breakpoints in a place, so only one hold can have it
        for (Hold candidate : HOLDS) {
            if (hold == null && candidate.wants(hit, name)) hold = candidate;
        }
        // One that got there before the breakpoint was gone has no hold either
        if (hold == null) {
            debugger.resume(hit.thread);
            return;
        }
        hold.state = State.HELD;
        hold.heldAt = System.currentTimeMillis();
        hold.heldThread = hit.thread;
        hold.threadName = name;
        for (int request : hold.requests) debugger.clear(request);
        hold.stack = stack(name);
        LOCK.notifyAll();
    }

    private static List<Object> stack(String threadName) {
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces()
            .entrySet()) {
            if (!entry.getKey()
                .getName()
                .equals(threadName)) continue;
            List<Object> out = new ArrayList<>();
            for (StackTraceElement frame : entry.getValue()) if (out.size() < FRAMES) out.add(frame.toString());
            return out;
        }
        return Collections.emptyList();
    }

    private static void letGo(Hold hold) throws IOException {
        debugger.resume(hold.heldThread);
        hold.heldMs = System.currentTimeMillis() - hold.heldAt;
        hold.state = State.RELEASED;
        LOCK.notifyAll();
    }

    private static void releaseAll() throws IOException {
        for (Hold hold : HOLDS) {
            if (hold.state == State.HELD) letGo(hold);
            else if (hold.state == State.WAITING) hold.state = State.DROPPED;
        }
        if (debugger != null) hangUp();
    }

    /** With nothing left to hold, an IDE can have the debugger. */
    private static void closeIfIdle() {
        for (Hold hold : HOLDS) if (hold.state == State.WAITING || hold.state == State.HELD) return;
        if (debugger != null) hangUp();
    }

    private static void hangUp() {
        Jdwp old = debugger;
        debugger = null;
        for (Hold hold : HOLDS) {
            if (hold.state == State.HELD) {
                hold.heldMs = System.currentTimeMillis() - hold.heldAt;
                hold.state = State.RELEASED;
            } else if (hold.state == State.WAITING) {
                hold.state = State.DROPPED;
            }
        }
        LOCK.notifyAll();
        try {
            old.close();
        } catch (IOException e) {
            // The connection is gone either way, and with it every breakpoint and every hold
        }
    }

    // ---- waiting for one ----

    private static void await(Hold set, long deadline) throws InterruptedException {
        while (true) {
            boolean waiting = false;
            for (Hold hold : HOLDS) {
                if (set != null && set != hold) continue;
                if (hold.state == State.HELD) return;
                waiting |= hold.state == State.WAITING;
            }
            if (!waiting) {
                if (!HOLDS.isEmpty()) return;
                throw new CommandException("nothing_to_hold", "no hold is set, so there's nothing to wait for");
            }
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                throw new CommandException(
                    "timeout",
                    "no thread has got there yet. It's still set, --release drops it");
            }
            LOCK.wait(left);
        }
    }
}
