package com.gtnewhorizons.marionettenh.common.profiling;

import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;

import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

/**
 * Wall clock sampling: a background thread takes the stack of the chosen threads every interval, whatever they are
 * doing. JFR's execution sampler only sees a thread while it runs Java code, so time in native calls (file opens and
 * writes, path checks), sleeping, parked on a future or blocked on a lock never shows up there, and whatever Java code
 * is left looks bigger than it is. Here every sample counts, and each one is labelled with what the thread was doing.
 * <p>
 * Taking a stack stops the thread at a safepoint, so within running Java code the exact line is biased towards loop
 * ends and calls. The split between methods and states is still right, which is what this is for. JFR (mode cpu) is
 * the better tool for pure CPU hot spots.
 */
public final class WallProfile implements Deferred {

    private final File file;
    private final String threadName;
    private final int top;
    private final long intervalNanos;
    private final long stopAtNanos;
    private final long deadline;
    private final ThreadMXBean mx = ManagementFactory.getThreadMXBean();
    private final long ownId;
    private final Thread sampler;
    private volatile boolean stop;
    private volatile Object result;

    // Only touched by the sampler thread
    private final Map<String, Long> self = new HashMap<>();
    private final Map<String, Long> inclusive = new HashMap<>();
    private final Map<String, Long> folded = new HashMap<>();
    private final Map<String, Long> states = new LinkedHashMap<>();
    private final Set<String> seenThreads = new HashSet<>();
    private long samples;
    private long sweeps;

    public WallProfile(File gameDir, double seconds, String threadName, int top, double intervalMs, double timeout) {
        this.threadName = threadName;
        this.top = top;
        this.intervalNanos = Math.max(100_000L, (long) (intervalMs * 1_000_000L));
        long now = System.currentTimeMillis();
        stopAtNanos = System.nanoTime() + (long) (seconds * 1e9);
        deadline = now + (long) (timeout * 1000);
        File folder = new File(new File(gameDir, "marionette"), "profiles");
        folder.mkdirs();
        file = new File(folder, "profile-" + now + ".folded.txt");
        for (String state : new String[] { "running", "native", "blocked", "waiting", "sleeping", "parked" }) {
            states.put(state, 0L);
        }
        if (threadName != null && targets().length == 0) {
            throw new CommandException("not_found", "no live thread called " + threadName);
        }
        sampler = new Thread(this::run, "Marionette-wallprof");
        ownId = sampler.getId();
        sampler.setDaemon(true);
        sampler.start();
    }

    @Override
    public Object poll(Phase phase) throws Exception {
        if (System.currentTimeMillis() >= deadline) {
            cancel();
            throw new CommandException("timeout", "the profile did not finish in time");
        }
        Object done = result;
        if (done instanceof Exception) throw (Exception) done;
        return done;
    }

    @Override
    public void cancel() {
        stop = true;
    }

    /** Thread ids to sample: every live thread with that name, or every thread but this sampler. */
    private long[] targets() {
        long[] all = mx.getAllThreadIds();
        if (threadName == null) {
            long[] out = new long[all.length];
            int n = 0;
            for (long id : all) if (id != ownId) out[n++] = id;
            return java.util.Arrays.copyOf(out, n);
        }
        List<Long> found = new ArrayList<>();
        for (ThreadInfo info : mx.getThreadInfo(all)) {
            if (info != null && threadName.equals(info.getThreadName())) found.add(info.getThreadId());
        }
        long[] out = new long[found.size()];
        for (int i = 0; i < out.length; i++) out[i] = found.get(i);
        return out;
    }

    private void run() {
        long started = System.nanoTime();
        try {
            long[] ids = targets();
            long lastResolve = started;
            long next = started;
            while (!stop && System.nanoTime() < stopAtNanos) {
                // A world change can replace the server thread, so look the name up again now and then
                if (System.nanoTime() - lastResolve > 1_000_000_000L) {
                    ids = targets();
                    lastResolve = System.nanoTime();
                }
                if (ids.length > 0) {
                    for (ThreadInfo info : mx.getThreadInfo(ids, Integer.MAX_VALUE)) {
                        if (info != null) record(info);
                    }
                }
                sweeps++;
                next += intervalNanos;
                long wait = next - System.nanoTime();
                if (wait > 0) {
                    LockSupport.parkNanos(wait);
                } else {
                    // Fell behind (a long safepoint, or a coarse timer): don't burst to catch up
                    next = System.nanoTime();
                }
            }
            double seconds = (System.nanoTime() - started) / 1e9;
            write();
            result = summary(seconds);
        } catch (Throwable t) {
            result = new CommandException("failed", "wall clock sampling failed: " + t);
        }
    }

    private void record(ThreadInfo info) {
        StackTraceElement[] stack = info.getStackTrace();
        if (stack.length == 0) return;
        samples++;
        seenThreads.add(info.getThreadName());
        states.merge(state(info, stack[0]), 1L, Long::sum);
        Set<String> onThisStack = new HashSet<>();
        StringBuilder path = new StringBuilder();
        for (int i = stack.length - 1; i >= 0; i--) {
            String name = stack[i].getClassName() + "." + stack[i].getMethodName();
            if (path.length() > 0) path.append(';');
            path.append(name);
            if (onThisStack.add(name)) inclusive.merge(name, 1L, Long::sum);
        }
        self.merge(stack[0].getClassName() + "." + stack[0].getMethodName(), 1L, Long::sum);
        folded.merge(path.toString(), 1L, Long::sum);
    }

    /** What the thread was doing. Java reports native code as RUNNABLE, so the top frame tells those apart. */
    private static String state(ThreadInfo info, StackTraceElement top) {
        switch (info.getThreadState()) {
            case BLOCKED:
                return "blocked";
            case WAITING:
            case TIMED_WAITING:
                String m = top.getClassName() + "." + top.getMethodName();
                if (m.equals("java.lang.Thread.sleep") || m.equals("java.lang.Thread.sleep0")) return "sleeping";
                if (m.endsWith("Unsafe.park")) return "parked";
                return "waiting";
            default:
                return top.isNativeMethod() ? "native" : "running";
        }
    }

    /** Folded stacks, root first, one line per distinct stack: flamegraph.pl, speedscope and the like read them. */
    private void write() throws IOException {
        List<Map.Entry<String, Long>> sorted = new ArrayList<>(folded.entrySet());
        sorted.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()));
        try (Writer out = new OutputStreamWriter(Files.newOutputStream(file.toPath()), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, Long> entry : sorted) {
                out.write(entry.getKey());
                out.write(' ');
                out.write(Long.toString(entry.getValue()));
                out.write('\n');
            }
        }
    }

    private Map<String, Object> summary(double seconds) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", "wall");
        out.put("path", file.getAbsolutePath());
        out.put("thread", threadName == null ? "all" : threadName);
        out.put("threadsSeen", new ArrayList<>(seenThreads).size());
        out.put("seconds", Math.round(seconds * 100) / 100.0);
        out.put("intervalMs", intervalNanos / 1e6);
        out.put("sweeps", sweeps);
        out.put("samples", samples);
        List<Object> stateRows = new ArrayList<>();
        for (Map.Entry<String, Long> entry : states.entrySet()) {
            if (entry.getValue() == 0) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("state", entry.getKey());
            row.put("samples", entry.getValue());
            row.put("percent", samples == 0 ? 0.0 : entry.getValue() * 100.0 / samples);
            stateRows.add(row);
        }
        out.put("states", stateRows);
        out.put("self", JfrProfile.ranked(self, samples, top));
        out.put("inclusive", JfrProfile.ranked(inclusive, samples, top));
        return out;
    }
}
