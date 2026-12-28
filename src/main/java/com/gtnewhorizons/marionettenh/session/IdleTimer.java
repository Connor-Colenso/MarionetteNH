package com.gtnewhorizons.marionettenh.session;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.Durations;

/**
 * How long nothing has used this game, and when it should close because of that. Sessions leave games open when their
 * work moves on, and a dedicated server has no window for anyone to notice.
 * <p>
 * It only runs in a game a session started or a command has driven, so a game someone starts to play never closes on
 * them. It counts time the game was running, so a machine that slept overnight doesn't close everything as it wakes.
 */
public final class IdleTimer {

    /** -Dmarionette.idle=1h or this in the environment sets another limit, 0 turns the timer off. */
    public static final String LIMIT_ENV = "MARIONETTE_IDLE";
    public static final String LIMIT_PROPERTY = "marionette.idle";
    /** launch --keep, read as the game starts. */
    public static final String KEEP_ENV = "MARIONETTE_KEEP";

    public static final long LIMIT_MS = 30 * 60_000L;
    /** For a client whose real mouse and keyboard work, so one handed over for a look. */
    public static final long HANDED_OVER_LIMIT_MS = 2 * 60 * 60_000L;
    /** How long before closing it starts to say so. */
    public static final long WARN_MS = 5 * 60_000L;
    /** The longest one step may count for. A bigger gap is a sleeping machine or a hang, not time spent idle. */
    static final long MAX_STEP_MS = 10_000L;

    /** Another limit for both kinds of game, -1 for the usual two. */
    private final long limitOverride;
    private final AtomicInteger running = new AtomicInteger();
    private volatile boolean armed;
    private volatile boolean used;
    private volatile long idleMs;
    private volatile long keepMs;
    private volatile long limitMs;
    private long lastStep = -1;

    public IdleTimer(long limitOverride) {
        this.limitOverride = limitOverride;
        limitMs = limitOverride >= 0 ? limitOverride : LIMIT_MS;
    }

    /** With the limit and keep the game was started with. One that can't be read counts as not given. */
    public static IdleTimer fromEnvironment(Map<String, String> env) {
        long limit = duration(System.getProperty(LIMIT_PROPERTY));
        IdleTimer timer = new IdleTimer(limit >= 0 ? limit : duration(env.get(LIMIT_ENV)));
        long keep = duration(env.get(KEEP_ENV));
        if (keep > 0) timer.keep(keep);
        return timer;
    }

    private static long duration(String text) {
        if (text == null || text.trim()
            .isEmpty()) return -1;
        try {
            return Durations.parse(text);
        } catch (ArgException e) {
            return -1;
        }
    }

    /** A session is behind this game, so it may close itself. */
    public void arm() {
        armed = true;
    }

    /** Any thread. A command that drives the game has started, and counts as use for as long as it runs. */
    public void commandStarted() {
        armed = true;
        running.incrementAndGet();
        used = true;
    }

    public void commandEnded() {
        used = true;
        running.decrementAndGet();
    }

    /** Leaves the game open for at least this long from now, whatever happens. 0 takes that back. */
    public void keep(long ms) {
        keepMs = Math.max(0, ms);
        used = true;
    }

    /**
     * Game thread, every tick or frame. inUse is whether someone is playing right now, handedOver whether the real
     * mouse and keyboard reach the game. True once it is time to close.
     */
    public boolean step(long nowMs, boolean inUse, boolean handedOver) {
        long passed = lastStep < 0 ? 0 : Math.max(0, Math.min(nowMs - lastStep, MAX_STEP_MS));
        lastStep = nowMs;
        if (limitOverride < 0) limitMs = handedOver ? HANDED_OVER_LIMIT_MS : LIMIT_MS;
        keepMs = Math.max(0, keepMs - passed);
        if (used || inUse || running.get() > 0) {
            used = false;
            idleMs = 0;
        } else {
            idleMs += passed;
        }
        return closesInMs() == 0;
    }

    /** -1 when it won't close by itself. */
    public long closesInMs() {
        if (!armed || limitMs == 0) return -1;
        return Math.max(Math.max(0, limitMs - idleMs()), keepMs);
    }

    /** Whether it has started counting down out loud. A short limit warns for its second half. */
    public boolean closingSoon() {
        long left = closesInMs();
        return left >= 0 && left <= Math.min(WARN_MS, limitMs / 2) && idleMs() > 0;
    }

    /** 0 straight after a command, before the next step has seen it. */
    public long idleMs() {
        return used || running.get() > 0 ? 0 : idleMs;
    }

    /** What hello and keep say about it. Any thread. */
    public Map<String, Object> describe() {
        Map<String, Object> out = new LinkedHashMap<>();
        long closesIn = closesInMs();
        out.put("idleSeconds", idleMs() / 1000);
        out.put("limitSeconds", closesIn < 0 ? null : limitMs / 1000);
        out.put("keptSeconds", keepMs / 1000);
        out.put("closesInSeconds", closesIn < 0 ? null : closesIn / 1000);
        if (closingSoon()) out.put("closingSoon", Boolean.TRUE);
        return out;
    }
}
