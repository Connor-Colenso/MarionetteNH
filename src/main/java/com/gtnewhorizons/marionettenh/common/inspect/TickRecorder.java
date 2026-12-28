package com.gtnewhorizons.marionettenh.common.inspect;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import net.minecraft.server.MinecraftServer;

import com.gtnewhorizons.marionettenh.MarionetteNH;
import com.gtnewhorizons.marionettenh.common.profiling.Perf;
import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** record: a CSV row for every server tick, for a graph or a long run where perf's few seconds are too short. */
public final class TickRecorder {

    static final String DEFAULT_FILE = "marionette/record.csv";
    private static final int FLUSH_EVERY = 20;
    /** Listing every thread costs more than reading their times, and pools don't change by the tick. */
    private static final int THREADS_EVERY = 20;
    private static TickRecorder running;

    private final MinecraftServer server;
    private final File file;
    private final PrintWriter out;
    private final long maxRows;
    private final List<String> watches;
    private final List<Pattern> threads;
    private final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
    /** For each --threads pattern, its threads and the CPU time each had last tick. */
    private final List<Map<Long, Long>> threadTimes = new ArrayList<>();
    private final long startNanos = System.nanoTime();
    private long gcCount = Perf.gcCount();
    private long gcMs = Perf.gcMillis();
    private long rows;
    private double totalMs;
    private double[] tickMs = new double[1024];
    private String stoppedBecause;

    private TickRecorder(MinecraftServer server, File file, long maxRows, List<String> watches, List<Pattern> threads)
        throws IOException {
        this.server = server;
        this.file = file;
        this.maxRows = maxRows;
        this.watches = watches;
        this.threads = threads;
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        out = new PrintWriter(new BufferedWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)));
        List<String> header = new ArrayList<>(
            Arrays.asList("tick", "ms", "tickMs", "heapMb", "gcCount", "gcMs", "players"));
        header.addAll(watches);
        for (Pattern pattern : threads) {
            header.add("cpuMs:" + pattern.pattern());
            threadTimes.add(new LinkedHashMap<>());
        }
        out.println(row(header));
        for (int i = 0; i < threads.size(); i++) findThreads(i);
        out.flush();
    }

    public static Object run(Map<String, Object> args) {
        if (Boolean.TRUE.equals(args.get("stop"))) {
            TickRecorder was = running;
            if (was == null) throw new CommandException("not_found", "nothing is being recorded");
            was.close(null);
            running = null;
            return was.summary();
        }
        if (args.get("file") == null && args.get("threads") == null && !Boolean.TRUE.equals(args.get("start"))) {
            Map<String, Object> out = running == null ? new LinkedHashMap<>() : running.summary();
            out.put("recording", running != null && running.stoppedBecause == null);
            return out;
        }
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        if (running != null && running.stoppedBecause == null) {
            throw new CommandException("already_recording", "already recording to " + running.file + ", --stop first");
        }
        List<Pattern> threads = new ArrayList<>();
        String patterns = (String) args.get("threads");
        if (patterns != null) {
            for (String pattern : patterns.split(",")) {
                try {
                    threads.add(Pattern.compile(pattern.trim()));
                } catch (PatternSyntaxException e) {
                    throw new CommandException("bad_args", "bad regex in threads: " + e.getMessage());
                }
            }
        }
        String path = args.containsKey("file") ? (String) args.get("file") : DEFAULT_FILE;
        File file = new File(path).isAbsolute() ? new File(path)
            : server.getFile(path)
                .toPath()
                .toAbsolutePath()
                .normalize()
                .toFile();
        long maxRows = args.containsKey("max-rows") ? (Long) args.get("max-rows") : 1_000_000L;
        TickRecorder recorder;
        try {
            recorder = new TickRecorder(
                server,
                file,
                maxRows,
                Watch.get()
                    .names(),
                threads);
        } catch (IOException e) {
            throw new CommandException("io", "can't write " + file + ": " + e);
        }
        if (!Ticks.registered) {
            // One listener for good
            Ticks.registered = true;
            FMLCommonHandler.instance()
                .bus()
                .register(new Ticks());
        }
        running = recorder;
        Map<String, Object> out = recorder.summary();
        out.put("recording", Boolean.TRUE);
        return out;
    }

    public static final class Ticks {

        private static boolean registered;

        // First, since tick-warp runs its extra ticks inside its own listener and moves the tick counter on
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onServerTick(TickEvent.ServerTickEvent event) {
            TickRecorder recorder = running;
            if (event.phase != TickEvent.Phase.END || recorder == null || recorder.stoppedBecause != null) return;
            try {
                if (MinecraftServer.getServer() != recorder.server) recorder.close("its world closed");
                else recorder.tick();
            } catch (Throwable t) {
                // Never take the server down for a recording
                MarionetteNH.LOG.error("record failed, stopping it", t);
                recorder.close(String.valueOf(t));
            }
        }
    }

    private void tick() {
        int tick = server.getTickCounter();
        double ms = server.tickTimeArray[tick % server.tickTimeArray.length] / 1e6;
        List<String> values = new ArrayList<>();
        values.add(String.valueOf(tick));
        values.add(number((System.nanoTime() - startNanos) / 1e6));
        values.add(number(ms));
        MemoryUsage heap = ManagementFactory.getMemoryMXBean()
            .getHeapMemoryUsage();
        values.add(number(heap.getUsed() / 1048576.0));
        long count = Perf.gcCount();
        long millis = Perf.gcMillis();
        values.add(String.valueOf(count - gcCount));
        values.add(String.valueOf(millis - gcMs));
        gcCount = count;
        gcMs = millis;
        values.add(String.valueOf(server.getCurrentPlayerCount()));
        Watch watch = Watch.get();
        for (String name : watches) values.add(watch.valueOf(name));
        for (int i = 0; i < threads.size(); i++) {
            if (rows % THREADS_EVERY == 0) findThreads(i);
            values.add(number(cpuMs(threadTimes.get(i))));
        }
        out.println(row(values));
        if (rows == tickMs.length) tickMs = Arrays.copyOf(tickMs, tickMs.length * 2);
        tickMs[(int) rows++] = ms;
        totalMs += ms;
        if (rows % FLUSH_EVERY == 0) out.flush();
        if (rows >= maxRows) close("it reached max-rows");
    }

    /** Threads that started since count from here on, ones that are gone drop out. */
    private void findThreads(int i) {
        Map<Long, Long> times = threadTimes.get(i);
        long[] ids = threadBean.getAllThreadIds();
        ThreadInfo[] infos = threadBean.getThreadInfo(ids);
        Map<Long, Long> now = new LinkedHashMap<>();
        for (int t = 0; t < ids.length; t++) {
            if (infos[t] == null || !threads.get(i)
                .matcher(infos[t].getThreadName())
                .find()) continue;
            Long before = times.get(ids[t]);
            now.put(ids[t], before != null ? before : threadBean.getThreadCpuTime(ids[t]));
        }
        times.clear();
        times.putAll(now);
    }

    private double cpuMs(Map<Long, Long> times) {
        long used = 0;
        for (Map.Entry<Long, Long> thread : times.entrySet()) {
            long now = threadBean.getThreadCpuTime(thread.getKey());
            if (now < 0) continue;
            if (thread.getValue() >= 0) used += now - thread.getValue();
            thread.setValue(now);
        }
        return used / 1e6;
    }

    private void close(String why) {
        if (stoppedBecause != null) return;
        stoppedBecause = why == null ? "asked to" : why;
        out.close();
    }

    private Map<String, Object> summary() {
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("file", file.getPath());
        reply.put("rows", rows);
        reply.put("watches", new ArrayList<Object>(watches));
        if (!threads.isEmpty()) {
            Map<String, Object> found = new LinkedHashMap<>();
            for (int i = 0; i < threads.size(); i++) found.put(
                threads.get(i)
                    .pattern(),
                (long) threadTimes.get(i)
                    .size());
            reply.put("threads", found);
        }
        if (rows > 0) {
            double[] sorted = Arrays.copyOf(tickMs, (int) rows);
            Arrays.sort(sorted);
            Map<String, Object> ticks = new LinkedHashMap<>();
            ticks.put("mean", round(totalMs / rows));
            ticks.put("p50", round(sorted[(int) ((rows - 1) * 0.5)]));
            ticks.put("p95", round(sorted[(int) ((rows - 1) * 0.95)]));
            ticks.put("p99", round(sorted[(int) ((rows - 1) * 0.99)]));
            ticks.put("max", round(sorted[sorted.length - 1]));
            reply.put("tickMs", ticks);
        }
        if (stoppedBecause != null) reply.put("stopped", stoppedBecause);
        return reply;
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    /** One CSV line, a value with a comma, quote or line break in it quoted. */
    static String row(List<String> values) {
        StringBuilder line = new StringBuilder();
        boolean first = true;
        for (String value : values) {
            if (!first) line.append(',');
            first = false;
            String text = value == null ? "" : value;
            if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0
                || text.indexOf('\r') >= 0) {
                line.append('"')
                    .append(text.replace("\"", "\"\""))
                    .append('"');
            } else {
                line.append(text);
            }
        }
        return line.toString();
    }
}
