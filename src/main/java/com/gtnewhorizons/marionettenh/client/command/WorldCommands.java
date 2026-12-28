package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiDownloadTerrain;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.Language;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.ReflectNames;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.util.WorldNames;

import cpw.mods.fml.client.FMLClientHandler;

/** Worlds, servers and the language, whatever changes which game the client is in. */
public final class WorldCommands extends ClientCommands {

    WorldCommands(ClientRuntime runtime) {
        super(runtime);
    }

    Object connect(Map<String, Object> args) {
        if (mc.theWorld != null) throw new CommandException("already_in_world", "leave the current world first");
        String address = ((String) args.get("address")).trim();
        if (address.isEmpty()) throw new CommandException("bad_args", "address is empty");
        long started = System.currentTimeMillis();
        long deadline = started + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        GuiScreen menu = mc.currentScreen != null ? mc.currentScreen : new GuiMainMenu();
        runtime.trouble.connecting = true;
        joinServer(menu, address);
        runtime.event("connect", map("address", address));
        return new Deferred() {

            private long tries = 1;
            private long retryAt;

            @Override
            public void cancel() {
                // Cancelled from outside (its caller gone, say), the attempt goes too. A failed one ends up here as
                // well
                runtime.trouble.connecting = false;
                cancelConnecting();
            }

            @Override
            public Object poll(Phase phase) {
                if (retryAt > 0) {
                    if (phase != Phase.CLIENT_END || System.currentTimeMillis() < retryAt) return null;
                    retryAt = 0;
                    tries++;
                    joinServer(menu, address);
                    return null;
                }
                if (phase == Phase.CLIENT_END && stillStarting(mc.currentScreen)
                    && System.currentTimeMillis() + CONNECT_RETRY_MS < deadline) {
                    retryAt = System.currentTimeMillis() + CONNECT_RETRY_MS;
                    return null;
                }
                Object joined = pollConnect(phase, address, started, deadline);
                if (joined != null) runtime.trouble.connecting = false;
                if (joined instanceof Map && tries > 1) ((Map<String, Object>) joined).put("tries", tries);
                return joined;
            }
        };
    }

    /** What FML's server turns a player away with until it has finished starting. It's only a matter of time. */
    private static final String STILL_STARTING = "Server is still starting";

    private static final long CONNECT_RETRY_MS = 1000;

    public static boolean stillStarting(GuiScreen screen) {
        return screen instanceof GuiDisconnected && screenText(screen).contains(STILL_STARTING);
    }

    /** What GuiMultiplayer's Direct Connect ends up calling. FML's version also sets up its handshake latch. */
    static void joinServer(GuiScreen menu, String address) {
        FMLClientHandler.instance()
            .connectToServer(new GuiMultiplayer(menu), new ServerData("Marionette", address));
    }

    Object pollConnect(Phase phase, String address, long started, long deadline) {
        if (phase != Phase.CLIENT_END && phase != Phase.RENDER_START) return null;
        GuiScreen screen = mc.currentScreen;
        if (mc.theWorld != null && mc.thePlayer != null && !(screen instanceof GuiDownloadTerrain)) {
            Map<String, Object> out = map("connected", Boolean.TRUE);
            out.put("address", address);
            out.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
            out.put("screen", screenName());
            return out;
        }
        if (screen instanceof GuiDisconnected || screen != null && screen.getClass()
            .getSimpleName()
            .contains("AccessDenied")) {
            throw new CommandException("disconnected", "could not join " + address + ": " + screenText(screen));
        }
        if (System.currentTimeMillis() > deadline) {
            String stuck = screenName();
            // Left alone, Connecting... sits there until the OS gives up on the socket, and Escape can't leave it
            boolean cancelled = cancelConnecting();
            throw new CommandException(
                "timeout",
                "still not in the world after " + (deadline - started) / 1000
                    + "s, the open screen was "
                    + stuck
                    + (cancelled ? ". The attempt is cancelled" : ""));
        }
        return null;
    }

    /** Presses Cancel on a Connecting... screen. False when there's none or it can't be pressed. */
    @SuppressWarnings("unchecked")
    boolean cancelConnecting() {
        GuiScreen screen = mc.currentScreen;
        if (!(screen instanceof net.minecraft.client.multiplayer.GuiConnecting)) return false;
        try {
            java.lang.reflect.Method pressed = Reflect.method(screen, "actionPerformed", 1);
            if (pressed == null) pressed = Reflect.method(screen, "func_146284_a", 1);
            if (pressed == null) return false;
            for (GuiButton button : (List<GuiButton>) ReflectNames.BUTTON_LIST.get(screen)) {
                if (button.id != 0) continue;
                pressed.invoke(screen, button);
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            com.gtnewhorizons.marionettenh.MarionetteNH.LOG.warn("could not cancel the connection attempt", e);
        }
        return false;
    }

    Object language(Map<String, Object> args) {
        LanguageManager languages = mc.getLanguageManager();
        Language current = languages.getCurrentLanguage();
        String code = (String) args.get("code");
        if (code == null) {
            List<Object> all = new ArrayList<>();
            for (Language language : languages.getLanguages()) {
                Map<String, Object> row = map("code", language.getLanguageCode());
                row.put("name", language.toString());
                all.add(row);
            }
            Map<String, Object> out = map("current", current.getLanguageCode());
            out.put("languages", all);
            return out;
        }
        Language wanted = null;
        List<String> codes = new ArrayList<>();
        for (Language language : languages.getLanguages()) {
            codes.add(language.getLanguageCode());
            if (language.getLanguageCode()
                .equalsIgnoreCase(code)) wanted = language;
        }
        if (wanted == null) throw new CommandException("not_found", "no language " + code + ", there is " + codes);
        Map<String, Object> out = map("current", wanted.getLanguageCode());
        out.put("name", wanted.toString());
        out.put("previous", current.getLanguageCode());
        if (wanted.getLanguageCode()
            .equals(current.getLanguageCode())) {
            out.put("changed", Boolean.FALSE);
            return out;
        }
        // The same steps as clicking a row in GuiLanguage
        long started = System.currentTimeMillis();
        languages.setCurrentLanguage(wanted);
        mc.gameSettings.language = wanted.getLanguageCode();
        mc.refreshResources();
        mc.fontRenderer.setUnicodeFlag(languages.isCurrentLocaleUnicode() || mc.gameSettings.forceUnicodeFont);
        mc.fontRenderer.setBidiFlag(languages.isCurrentLanguageBidirectional());
        mc.gameSettings.saveOptions();
        // An open screen built its buttons in the old language, a real player would be on GuiLanguage anyway
        if (mc.currentScreen != null) {
            ScaledResolution scaled = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
            mc.currentScreen.setWorldAndResolution(mc, scaled.getScaledWidth(), scaled.getScaledHeight());
        }
        out.put("changed", Boolean.TRUE);
        out.put("unicode", languages.isCurrentLocaleUnicode());
        out.put("bidirectional", languages.isCurrentLanguageBidirectional());
        out.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
        runtime.event("language", out);
        return out;
    }

    Object world(Map<String, Object> args) throws java.io.IOException {
        if (Boolean.TRUE.equals(args.get("leave"))) {
            return leaveWorld((long) (((Number) args.get("timeout")).doubleValue() * 1000));
        }
        if (Boolean.TRUE.equals(args.get("lan"))) return openToLan();
        if (Boolean.TRUE.equals(args.get("snapshots"))) {
            return map("snapshots", com.gtnewhorizons.marionettenh.util.SaveCopies.list(mc.mcDataDir));
        }
        if (mc.theWorld != null) {
            throw new CommandException("already_in_world", "leave the current world first, world --leave does it");
        }
        net.minecraft.server.integrated.IntegratedServer starting = mc.getIntegratedServer();
        if (starting != null && starting.isServerRunning()) {
            // A second start stops the first server half loaded and starts over, which hides a load that hangs
            throw new CommandException(
                "world_starting",
                "a world is still loading. wait-for --world true waits for it, world --leave abandons it");
        }
        String name = (String) args.get("name");
        if (!WorldNames.valid(name)) {
            throw new CommandException("bad_args", "bad world name: " + name + ". " + WorldNames.RULE);
        }
        String snapshot = (String) args.get("snapshot");
        if (snapshot != null) {
            if (!WorldNames.valid(snapshot)) throw new CommandException("bad_args", "bad snapshot name: " + snapshot);
            try {
                return com.gtnewhorizons.marionettenh.util.SaveCopies.snapshot(mc.mcDataDir, name, snapshot);
            } catch (java.io.IOException e) {
                throw new CommandException("failed", e.getMessage());
            }
        }
        Map<String, Object> restored = null;
        String restore = (String) args.get("restore");
        if (restore != null) {
            if (!WorldNames.valid(restore)) throw new CommandException("bad_args", "bad snapshot name: " + restore);
            try {
                restored = com.gtnewhorizons.marionettenh.util.SaveCopies.restore(mc.mcDataDir, name, restore);
            } catch (java.io.IOException e) {
                throw new CommandException("failed", e.getMessage());
            }
        }
        WorldSettings.GameType mode = "creative".equals(args.get("mode")) ? WorldSettings.GameType.CREATIVE
            : WorldSettings.GameType.SURVIVAL;
        WorldType type = (Boolean) args.get("flat") ? WorldType.FLAT : WorldType.DEFAULT;
        WorldSettings settings = new WorldSettings((Long) args.get("seed"), mode, false, false, type);
        if ((Boolean) args.get("cheats")) settings.enableCommands();
        // launchIntegratedServer blocks the client thread, so it runs after this reply has gone out.
        runtime.runNextTick(() -> mc.launchIntegratedServer(name, name, settings));
        Map<String, Object> out = map("starting", Boolean.TRUE);
        if (restored != null) out.put("restored", restored);
        return out;
    }

    /**
     * What the pause menu's Save and Quit does. The integrated server saves on its own thread after that, so the
     * reply waits until the thread has gone, after which the save can be copied. Also shuts down the server of a join
     * that got stuck, which has no world on the client yet.
     */
    Object leaveWorld(long timeoutMs) {
        if (mc.theWorld == null && mc.getIntegratedServer() == null) return map("left", Boolean.FALSE);
        long started = System.currentTimeMillis();
        runtime.runNextTick(() -> {
            if (mc.theWorld != null) mc.theWorld.sendQuittingDisconnectingPacket();
            mc.loadWorld(null);
            mc.displayGuiScreen(new net.minecraft.client.gui.GuiMainMenu());
        });
        return (Deferred) phase -> {
            if (mc.theWorld != null || serverThreadAlive()) {
                if (System.currentTimeMillis() - started > timeoutMs) {
                    throw new CommandException(
                        "timeout",
                        "the integrated server didn't stop within " + timeoutMs / 1000 + "s, it may still be saving");
                }
                return null;
            }
            Map<String, Object> out = map("left", Boolean.TRUE);
            out.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
            out.put("screen", screenName());
            return out;
        };
    }

    static boolean serverThreadAlive() {
        for (Thread thread : Thread.getAllStackTraces()
            .keySet()) {
            if ("Server thread".equals(thread.getName()) && thread.isAlive()) return true;
        }
        return false;
    }

    /** Open to LAN, minus the account check an offline dev client would fail. */
    Object openToLan() {
        net.minecraft.server.integrated.IntegratedServer server = mc.getIntegratedServer();
        if (server == null || mc.theWorld == null) {
            throw new CommandException("no_server", "open a singleplayer world first");
        }
        server.setOnlineMode(false);
        boolean already = server.getPublic();
        String port = already ? null : server.shareToLAN(net.minecraft.world.WorldSettings.GameType.CREATIVE, true);
        if (port == null && !already) {
            throw new CommandException("failed", "the game couldn't open a port for LAN, its log says why");
        }
        Map<String, Object> out = map("lan", Boolean.TRUE);
        out.put("port", port == null ? null : Long.valueOf(port));
        if (already) out.put("note", "it was open to LAN already");
        out.put("onlineMode", Boolean.FALSE);
        return out;
    }
}
