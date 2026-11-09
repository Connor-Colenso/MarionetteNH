package com.gtnewhorizons.marionettenh.server;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandSpec;

/**
 * Moves commands from socket threads onto the client thread and back. Nothing here touches the game, the client thread
 * calls pump() from its tick and render hooks and everything a handler does happens inside that call.
 */
public final class Dispatcher {

    /** Where in the game loop a pump is happening. Commands that need a finished frame wait for RENDER_END. */
    public enum Phase {
        CLIENT_START,
        CLIENT_END,
        RENDER_START,
        RENDER_END
    }

    /** Runs a command on the client thread. Returns a JSON-able result, or a Deferred to keep going over frames. */
    public interface Handler {

        Object run(Map<String, Object> args) throws Exception;
    }

    /** Polled on the client thread at every phase until it returns a non-null result. */
    public interface Deferred {

        Object poll(Phase phase) throws Exception;

        /** Called once when the caller timed out or disconnected, so held resources get released. */
        default void cancel() {}
    }

    private static final class Job {

        final CommandSpec spec;
        final Map<String, Object> args;
        final CompletableFuture<Object> future = new CompletableFuture<>();
        Deferred deferred;

        Job(CommandSpec spec, Map<String, Object> args) {
            this.spec = spec;
            this.args = args;
        }
    }

    private final Map<String, Handler> handlers;
    private final ConcurrentLinkedQueue<Job> inbox = new ConcurrentLinkedQueue<>();
    private final List<Job> active = new ArrayList<>();
    private volatile long lastPumpMs;

    public Dispatcher(Map<String, Handler> handlers) {
        this.handlers = new LinkedHashMap<>(handlers);
    }

    public long lastPumpMs() {
        return lastPumpMs;
    }

    public CompletableFuture<Object> submit(CommandSpec spec, Map<String, Object> args) {
        Job job = new Job(spec, args);
        inbox.add(job);
        return job.future;
    }

    /** Client thread only. */
    public void pump(Phase phase) {
        lastPumpMs = System.currentTimeMillis();
        if (phase == Phase.RENDER_START || phase == Phase.CLIENT_END) {
            Job job;
            while ((job = inbox.poll()) != null) {
                start(job, phase);
            }
        }
        // poll() may start nothing new, but a deferred can finish and release the mouse for the next one in this pass.
        for (Iterator<Job> it = new ArrayList<>(active).iterator(); it.hasNext();) {
            Job job = it.next();
            if (job.future.isDone()) {
                cancelQuietly(job);
                active.remove(job);
                continue;
            }
            try {
                Object result = job.deferred.poll(phase);
                if (result != null) {
                    job.future.complete(result);
                    active.remove(job);
                }
            } catch (Throwable t) {
                cancelQuietly(job);
                job.future.completeExceptionally(t);
                active.remove(job);
            }
        }
    }

    private void start(Job job, Phase phase) {
        if (job.future.isDone()) return;
        Handler handler = handlers.get(job.spec.name);
        if (handler == null) {
            job.future.completeExceptionally(
                new CommandException(
                    "not_on_this_side",
                    job.spec.name + " needs a client, this is a dedicated server"));
            return;
        }
        try {
            Object result = handler.run(job.args);
            if (result instanceof Deferred) {
                job.deferred = (Deferred) result;
                active.add(job);
            } else {
                job.future.complete(result);
            }
        } catch (ArgException e) {
            job.future.completeExceptionally(new CommandException("bad_args", e.getMessage()));
        } catch (Throwable t) {
            job.future.completeExceptionally(t);
        }
    }

    private static void cancelQuietly(Job job) {
        try {
            job.deferred.cancel();
        } catch (Throwable ignored) {
            // nothing more can be done for a job that is already going away
        }
    }
}
