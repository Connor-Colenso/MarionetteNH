package com.gtnewhorizons.marionettenh.common;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnewhorizons.marionettenh.server.CommandException;
import com.gtnewhorizons.marionettenh.server.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.server.Dispatcher.Phase;

/**
 * A JFR recording driven through reflection, since the mod compiles against Java 8 API and JFR isn't on every JVM.
 * Parsing the file happens off the game thread so it doesn't show up as a stall in what was just measured.
 */
final class JfrProfile implements Deferred {

    private final Object recording;
    private final File file;
    private final long stopAt;
    private final long deadline;
    private final String thread;
    private final int top;
    private volatile Object parsed;
    private boolean stopped;

    JfrProfile(File gameDir, double seconds, String thread, int top, double timeout)
        throws ReflectiveOperationException {
        this.thread = thread;
        this.top = top;
        long now = System.currentTimeMillis();
        stopAt = now + (long) (seconds * 1000);
        deadline = now + (long) (timeout * 1000);
        File folder = new File(new File(gameDir, "marionette"), "profiles");
        folder.mkdirs();
        file = new File(folder, "profile-" + now + ".jfr");
        Class<?> configuration;
        Class<?> recordingClass;
        try {
            configuration = Class.forName("jdk.jfr.Configuration");
            recordingClass = Class.forName("jdk.jfr.Recording");
        } catch (ClassNotFoundException e) {
            throw new CommandException("no_jfr", "this JVM has no JFR");
        }
        Object profile = configuration.getMethod("getConfiguration", String.class)
            .invoke(null, "profile");
        recording = recordingClass.getConstructor(configuration)
            .newInstance(profile);
        // JFR's sampler only visits a few threads each period, and a pack has around a hundred of them, so the default
        // 10 ms leaves the one thread anyone cares about with a handful of samples.
        Object setting = recordingClass.getMethod("enable", String.class)
            .invoke(recording, "jdk.ExecutionSample");
        Class.forName("jdk.jfr.EventSettings")
            .getMethod("withPeriod", Duration.class)
            .invoke(setting, Duration.ofMillis(1));
        recordingClass.getMethod("start")
            .invoke(recording);
    }

    @Override
    public Object poll(Phase phase) throws Exception {
        long now = System.currentTimeMillis();
        if (now >= deadline) {
            cancel();
            throw new CommandException("timeout", "the profile did not finish in time");
        }
        if (!stopped) {
            if (now < stopAt) return null;
            stopped = true;
            Class<?> type = Class.forName("jdk.jfr.Recording");
            type.getMethod("stop")
                .invoke(recording);
            type.getMethod("dump", Path.class)
                .invoke(recording, file.toPath());
            type.getMethod("close")
                .invoke(recording);
            Thread worker = new Thread(this::parse, "Marionette-jfr");
            worker.setDaemon(true);
            worker.start();
            return null;
        }
        Object done = parsed;
        if (done instanceof Exception) throw (Exception) done;
        return done;
    }

    @Override
    public void cancel() {
        if (stopped) return;
        stopped = true;
        try {
            Class.forName("jdk.jfr.Recording")
                .getMethod("close")
                .invoke(recording);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // the recording is abandoned either way
        }
    }

    private void parse() {
        try {
            parsed = summarise();
        } catch (Exception e) {
            parsed = new CommandException("failed", "could not read the recording: " + e);
        }
    }

    private Map<String, Object> summarise() throws ReflectiveOperationException {
        Class<?> recordingFile = Class.forName("jdk.jfr.consumer.RecordingFile");
        Class<?> event = Class.forName("jdk.jfr.consumer.RecordedEvent");
        Class<?> recordedObject = Class.forName("jdk.jfr.consumer.RecordedObject");
        Class<?> trace = Class.forName("jdk.jfr.consumer.RecordedStackTrace");
        Class<?> frame = Class.forName("jdk.jfr.consumer.RecordedFrame");
        Class<?> method = Class.forName("jdk.jfr.consumer.RecordedMethod");
        Class<?> recordedClass = Class.forName("jdk.jfr.consumer.RecordedClass");
        Class<?> recordedThread = Class.forName("jdk.jfr.consumer.RecordedThread");
        Class<?> eventType = Class.forName("jdk.jfr.EventType");
        Method readAll = recordingFile.getMethod("readAllEvents", Path.class);
        Method getEventType = event.getMethod("getEventType");
        Method typeName = eventType.getMethod("getName");
        Method getThread = recordedObject.getMethod("getThread", String.class);
        Method javaName = recordedThread.getMethod("getJavaName");
        Method stackTrace = event.getMethod("getStackTrace");
        Method frames = trace.getMethod("getFrames");
        Method getMethod = frame.getMethod("getMethod");
        Method methodName = method.getMethod("getName");
        Method methodType = method.getMethod("getType");
        Method className = recordedClass.getMethod("getName");

        Map<String, Long> self = new HashMap<>();
        Map<String, Long> inclusive = new HashMap<>();
        long samples = 0;
        for (Object record : (List<?>) readAll.invoke(null, file.toPath())) {
            if (!"jdk.ExecutionSample".equals(typeName.invoke(getEventType.invoke(record)))) continue;
            if (thread != null) {
                Object sampled = getThread.invoke(record, "sampledThread");
                if (sampled == null || !thread.equals(javaName.invoke(sampled))) continue;
            }
            Object stack = stackTrace.invoke(record);
            if (stack == null) continue;
            samples++;
            Set<String> onThisStack = new HashSet<>();
            boolean first = true;
            for (Object f : (List<?>) frames.invoke(stack)) {
                Object m = getMethod.invoke(f);
                String name = className.invoke(methodType.invoke(m)) + "." + methodName.invoke(m);
                if (first) self.merge(name, 1L, Long::sum);
                first = false;
                if (onThisStack.add(name)) inclusive.merge(name, 1L, Long::sum);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", file.getAbsolutePath());
        out.put("thread", thread == null ? "all" : thread);
        out.put("samples", samples);
        out.put("self", ranked(self, samples));
        out.put("inclusive", ranked(inclusive, samples));
        return out;
    }

    private List<Object> ranked(Map<String, Long> counts, long samples) {
        List<Map.Entry<String, Long>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()));
        List<Object> out = new ArrayList<>();
        for (Map.Entry<String, Long> entry : sorted.subList(0, Math.min(top, sorted.size()))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("method", entry.getKey());
            row.put("samples", entry.getValue());
            row.put("percent", samples == 0 ? 0.0 : entry.getValue() * 100.0 / samples);
            out.add(row);
        }
        return out;
    }
}
