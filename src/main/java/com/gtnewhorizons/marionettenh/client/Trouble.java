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

import com.gtnewhorizons.marionettenh.server.CommandException;
import com.gtnewhorizons.marionettenh.server.Dispatcher;

/**
 * Notices the screens that mean something went wrong, a death, a disconnect, a crash or an error screen, the moment
 * they open. Each one goes in the event log as trouble, stops any wait that is running (see Dispatcher) and rides
 * along on the next reply as an alert, so an agent never carries on blind or sits out a timeout on a death screen.
 */
final class Trouble implements Dispatcher.Watchdog {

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

    private final Minecraft mc;
    private final EventLog events;
    private final Deque<Map<String, Object>> recent = new ArrayDeque<>();
    private long seq;
    private long delivered;
    /** Client thread only. */
    private GuiScreen lastScreen;
    /** The trouble on screen right now, or null. Read by hello on a socket thread. */
    volatile Map<String, Object> open;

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
        GuiScreen screen = mc.currentScreen;
        if (screen == lastScreen) return;
        lastScreen = screen;
        String kind = kind(screen);
        if (kind == null) {
            open = null;
            return;
        }
        // A trouble screen swapped for a fresh one of the same kind is the same trouble. Clicking Respawn does that:
        // the game opens a new death screen until the server answers, and that isn't a second death.
        Map<String, Object> current = open;
        if (current != null && kind.equals(current.get("kind"))) return;
        record(describe(kind, screen));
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
        String text = GameCommands.screenText(screen);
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
