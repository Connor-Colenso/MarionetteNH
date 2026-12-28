package com.gtnewhorizons.marionettenh.client;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiErrorScreen;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.gui.GuiMemoryErrorScreen;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.server.integrated.IntegratedServer;

import com.gtnewhorizons.marionettenh.client.command.WorldCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher;

/**
 * Notices the screens that mean something went wrong, a death, a disconnect, a crash or an error screen, the moment
 * they open. Each one goes in the event log as trouble, stops any wait that is running (see Dispatcher) and rides
 * along on the next reply as an alert, so an agent never carries on blind or sits out a timeout on a death screen.
 */
public final class Trouble implements Dispatcher.Watchdog {

    /** FML's own screens for a load it gave up on. They extend GuiErrorScreen, so they are checked by name first. */
    private static final Set<String> FML_LOAD_ERRORS = new HashSet<>(
        Arrays.asList(
            "GuiModsMissing",
            "GuiModsMissingForServer",
            "GuiDupesFound",
            "GuiSortingProblem",
            "GuiWrongMinecraft",
            "GuiCustomModLoadingErrorScreen",
            "GuiBackupFailed"));
    private static final int TEXT_LIMIT = 400;
    private static final int KEPT = 32;
    private static final long CHAT_WINDOW_MS = 5_000;
    private static final long FRESH_CRASH_MS = 120_000;
    static final long JOIN_STALL_MS = 60_000;

    private final Minecraft mc;
    private final EventLog events;
    private final Deque<Map<String, Object>> recent = new ArrayDeque<>();
    private long seq;
    private long delivered;
    /** Client thread only. */
    private GuiScreen lastScreen;
    /** Client thread only. When the client started waiting to join its own server, -1 when it isn't. */
    private long joiningSince = -1;
    /** Client thread only. */
    private boolean joinReported;
    /** The trouble on screen right now, or null. Read by hello on a socket thread. */
    volatile Map<String, Object> open;

    /** Whether a connect that retries a server still starting is running. Client thread only. */
    public boolean connecting;

    Trouble(Minecraft mc, EventLog events) {
        this.mc = mc;
        this.events = events;
    }

    /** What kind of trouble a screen is, or null when it isn't any. Walks up, so a mod's subclass still counts. */
    static String kind(GuiScreen screen) {
        if (screen == null) return null;
        for (Class<?> c = screen.getClass(); c != null && c != GuiScreen.class; c = c.getSuperclass()) {
            String name = c.getSimpleName();
            if (FML_LOAD_ERRORS.contains(name)) return "load_error";
            if ("GuiAccessDenied".equals(name)) return "disconnected";
            // BetterCrashes' GuiCrashScreen and GuiInitErrorScreen in GTNH, and anyone else's crash screen
            if (name.contains("Crash") || "GuiInitErrorScreen".equals(name)) return "crashed";
        }
        if (screen instanceof GuiGameOver) return "died";
        if (screen instanceof GuiDisconnected) return "disconnected";
        if (screen instanceof GuiMemoryErrorScreen) return "out_of_memory";
        if (screen instanceof GuiErrorScreen) return "error_screen";
        return null;
    }

    /** Client thread only, once per pump. Cheap when nothing changed. */
    void check() {
        IntegratedServer server = mc.getIntegratedServer();
        // The client starts logging in once its server reaches the run loop.
        joinWait(mc.theWorld == null && server != null && server.serverIsInRunLoop(), System.currentTimeMillis());
        GuiScreen screen = mc.currentScreen;
        if (screen == lastScreen) return;
        lastScreen = screen;
        String kind = kind(screen);
        // connect tries again after this one, so it isn't trouble, and stopping connect over it would end the retry
        if (connecting && WorldCommands.stillStarting(screen)) kind = null;
        if (kind == null) {
            // A stalled join isn't a screen, so another screen opening doesn't end it.
            if (!isJoinStall(open)) open = null;
            return;
        }
        // A trouble screen swapped for a fresh one of the same kind is the same trouble. Clicking Respawn does that:
        // the game opens a new death screen until the server answers, and that isn't a second death.
        Map<String, Object> current = open;
        if (current != null && kind.equals(current.get("kind"))) return;
        record(describe(kind, screen));
    }

    /**
     * A singleplayer join that gets nowhere. The client logs in to its own server over a local channel, which has no
     * read timeout, so a login that stalls would leave it on the main menu for good, and any wait for the world with
     * it. In a full pack the login takes seconds, so a minute of the server being up with no world means it's stuck.
     * Client thread only. Separate from check so tests can drive it without a game.
     */
    void joinWait(boolean joining, long now) {
        if (!joining) {
            joiningSince = -1;
            joinReported = false;
            if (isJoinStall(open)) open = null;
            return;
        }
        if (joiningSince < 0) joiningSince = now;
        if (joinReported || now - joiningSince < JOIN_STALL_MS) return;
        joinReported = true;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", "join_stalled");
        data.put("timeMs", now);
        data.put(
            "message",
            "the singleplayer world's server has been up for " + JOIN_STALL_MS / 1000
                + " s and the client still hasn't joined it, so the join is stuck. world --leave shuts that server down");
        record(data);
    }

    private static boolean isJoinStall(Map<String, Object> trouble) {
        return trouble != null && "join_stalled".equals(trouble.get("kind"));
    }

    /** Client thread only. Separate from check so tests can feed it trouble without a game. */
    void record(Map<String, Object> data) {
        synchronized (this) {
            data.put("seq", ++seq);
            recent.addLast(data);
            if (recent.size() > KEPT) recent.removeFirst();
        }
        open = data;
        events.add("trouble", data);
    }

    private Map<String, Object> describe(String kind, GuiScreen screen) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", kind);
        out.put(
            "screen",
            screen.getClass()
                .getName());
        String text = WorldCommands.screenText(screen);
        if (text.length() > TEXT_LIMIT) text = text.substring(0, TEXT_LIMIT) + "...";
        // screenText falls back to the class name, which screen already says
        boolean hasText = !text.equals(
            screen.getClass()
                .getName());
        if (hasText) out.put("text", text);
        out.put("timeMs", System.currentTimeMillis());
        String message;
        switch (kind) {
            case "died":
                message = "the player died and the death screen is open";
                out.put("next", "marionette click-at --text Respawn");
                if (mc.thePlayer != null) {
                    out.put("x", Math.floor(mc.thePlayer.posX));
                    out.put("y", Math.floor(mc.thePlayer.posY));
                    out.put("z", Math.floor(mc.thePlayer.posZ));
                    out.put("dimension", (long) mc.thePlayer.dimension);
                }
                // The death message comes as chat, usually just before the screen.
                Map<String, Object> chat = events.latest("chat", CHAT_WINDOW_MS);
                if (chat != null) {
                    out.put("chat", chat.get("text"));
                    message += ": " + chat.get("text");
                }
                break;
            case "disconnected":
                message = hasText ? "disconnected: " + text : "disconnected";
                break;
            case "out_of_memory":
                message = "the game ran out of memory";
                break;
            case "load_error":
                message = hasText ? "FML stopped the load: " + text : "FML stopped the load";
                break;
            case "crashed":
                message = "the game crashed and " + screen.getClass()
                    .getSimpleName() + " is open";
                File report = freshCrashReport();
                if (report != null) {
                    out.put("crashReport", report.getPath());
                    message += ", see " + report.getPath();
                }
                break;
            default:
                message = hasText ? "an error screen is open: " + text : "an error screen is open";
        }
        out.put("message", message);
        return out;
    }

    private File freshCrashReport() {
        File[] reports = new File(mc.mcDataDir, "crash-reports").listFiles();
        if (reports == null) return null;
        File newest = null;
        for (File report : reports) {
            if (newest == null || report.lastModified() > newest.lastModified()) newest = report;
        }
        return newest != null && System.currentTimeMillis() - newest.lastModified() < FRESH_CRASH_MS ? newest : null;
    }

    /** Trouble no reply has carried yet, marked as carried. Socket threads. */
    synchronized List<Object> drain() {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> data : recent) {
            if ((Long) data.get("seq") > delivered) out.add(data);
        }
        delivered = seq;
        return out;
    }

    @Override
    public synchronized long mark() {
        return delivered;
    }

    @Override
    public synchronized CommandException troubleSince(long mark) {
        Map<String, Object> newest = recent.peekLast();
        if (newest == null || (Long) newest.get("seq") <= mark) return null;
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("trouble", newest);
        return new CommandException("trouble", "stopped waiting, " + newest.get("message"), detail);
    }
}
