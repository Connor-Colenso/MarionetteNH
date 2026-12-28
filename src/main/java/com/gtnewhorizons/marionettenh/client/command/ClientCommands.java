package com.gtnewhorizons.marionettenh.client.command;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.MovingObjectPosition;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.Coords;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ServerForward;
import com.gtnewhorizons.marionettenh.common.ReflectNames;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.log.WaitGuard;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameData;

/**
 * What the client's command classes share: the game, the runtime, and the small things most of them need.
 * Everything runs on the client thread.
 */
abstract class ClientCommands {

    static final int BUTTON_LEFT = 0;
    private static final long SERVER_REPLY_MS = 60_000;

    final Minecraft mc = Minecraft.getMinecraft();
    final ClientRuntime runtime;

    ClientCommands(ClientRuntime runtime) {
        this.runtime = runtime;
    }

    static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,120}");

    /** Hands a command to the integrated server's thread and waits for it there, without blocking the client. */
    /** How long a pause may last under a command waiting on the server before it counts as stuck, not a blip. */
    static final long PAUSE_GRACE_MS = 2_000;

    /**
     * On a server on this same machine, what the CLI needs to run the command there instead: its port, and the
     * arguments with this player and what they're looking at filled in. Null anywhere else.
     */
    Map<String, Object> forServer(Map<String, Object> args) {
        if (mc.theWorld == null || mc.getNetHandler() == null) return null;
        SocketAddress address = mc.getNetHandler()
            .getNetworkManager()
            .getSocketAddress();
        if (!(address instanceof InetSocketAddress inet) || inet.getAddress() == null) return null;
        try {
            if (!inet.getAddress()
                .isLoopbackAddress() && NetworkInterface.getByInetAddress(inet.getAddress()) == null) return null;
        } catch (SocketException e) {
            return null;
        }
        Map<String, Object> forward = map("port", (long) inet.getPort());
        forward.put("args", args);
        return map(ServerForward.KEY, forward);
    }

    Deferred server(String name, Map<String, Object> args) {
        if (!mc.isSingleplayer() || MinecraftServer.getServer() == null || mc.theWorld == null) {
            throw new CommandException(
                "no_server",
                name + " needs a singleplayer world or a dedicated server",
                forServer(args));
        }
        // Just after an unfreeze it says paused for a moment with nothing open, which the wait below sees out
        if (mc.isGamePaused() && mc.currentScreen != null) {
            throw new CommandException(
                "game_paused",
                screenName() + " pauses the singleplayer server, so "
                    + name
                    + " would never run. Close it with close first");
        }
        CompletableFuture<Object> future = runtime.onServerThread(name, args);
        long deadline = System.currentTimeMillis() + SERVER_REPLY_MS + CommandTable.ownWaitMs(args);
        return new Deferred() {

            private long pausedSince = -1;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (!future.isDone()) {
                    long now = System.currentTimeMillis();
                    if (now > deadline) {
                        throw new CommandException("timeout", "the integrated server did not answer, is it stopping?");
                    }
                    // The server went away under the command, a leave or a crash, so nothing will ever run it.
                    if (MinecraftServer.getServer() == null) {
                        throw new CommandException(
                            "no_server",
                            "the integrated server stopped before " + name + " ran");
                    }
                    // A menu opened after it was sent pauses the server, which then never runs it. A freeze parks the
                    // server where it still runs commands, so only a pause that isn't one counts.
                    if (mc.isGamePaused() && !runtime.ticks.frozen()) {
                        if (pausedSince < 0) pausedSince = now;
                        if (now - pausedSince > PAUSE_GRACE_MS) {
                            throw new CommandException(
                                "game_paused",
                                screenName() + " paused the singleplayer server while "
                                    + name
                                    + " waited for it, so it would never run. Close it with close and try again");
                        }
                    } else {
                        pausedSince = -1;
                    }
                    return null;
                }
                try {
                    return future.get();
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
                    throw e;
                }
            }

            /**
             * The caller gave up, so the server must not run it later: a command still queued there would otherwise go
             * off whenever the server next ticks, long after its reply said it failed.
             */
            @Override
            public void cancel() {
                future.cancel(true);
            }
        };
    }

    static int intArg(Map<String, Object> args, String name) {
        // Number, since an argument declared as a decimal (look's x, say) comes as a Double
        return ((Number) args.get(name)).intValue();
    }

    static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }

    static Map<String, Object> map(String key, Object value) {
        Map<String, Object> out = map();
        out.put(key, value);
        return out;
    }

    static Map<String, Object> item(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return null;
        Map<String, Object> out = map();
        out.put(
            "id",
            GameData.getItemRegistry()
                .getNameForObject(stack.getItem()));
        out.put("meta", (long) stack.getItemDamage());
        out.put("count", (long) stack.stackSize);
        try {
            out.put("name", stack.getDisplayName());
        } catch (Throwable t) {
            out.put("nameError", t.toString());
        }
        if (stack.hasTagCompound()) out.put("hasNbt", Boolean.TRUE);
        return out;
    }

    String screenName() {
        GuiScreen screen = mc.currentScreen;
        return screen == null ? null
            : screen.getClass()
                .getName();
    }

    GuiContainer container() {
        if (!(mc.currentScreen instanceof GuiContainer)) {
            throw new CommandException("no_container", "the open screen is not a container screen: " + screenName());
        }
        return (GuiContainer) mc.currentScreen;
    }

    static Slot slot(GuiContainer gui, int index) {
        List<?> slots = gui.inventorySlots.inventorySlots;
        if (index < 0 || index >= slots.size()) {
            throw new CommandException(
                "bad_slot",
                "slot " + index + " is out of range, this container has " + slots.size());
        }
        return (Slot) slots.get(index);
    }

    static int intField(Field field, Object owner) {
        try {
            return field.getInt(owner);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    static int slotGuiX(GuiContainer gui, Slot slot) {
        return intField(ReflectNames.GUI_LEFT, gui) + slot.xDisplayPosition + 8;
    }

    static int slotGuiY(GuiContainer gui, Slot slot) {
        return intField(ReflectNames.GUI_TOP, gui) + slot.yDisplayPosition + 8;
    }

    int rawX(int guiX) {
        return Coords.rawX(guiX, mc.currentScreen.width, mc.displayWidth);
    }

    int rawY(int guiY) {
        return Coords.rawY(guiY, mc.currentScreen.height, mc.displayHeight);
    }

    /** What the crosshair is on, from the game's own raytrace. */
    Map<String, Object> target() {
        MovingObjectPosition hit = mc.objectMouseOver;
        if (hit == null || mc.theWorld == null) return null;
        Map<String, Object> out = map();
        if (hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
            out.put("type", "block");
            out.put("x", (long) hit.blockX);
            out.put("y", (long) hit.blockY);
            out.put("z", (long) hit.blockZ);
            out.put("side", (long) hit.sideHit);
            out.put(
                "block",
                GameData.getBlockRegistry()
                    .getNameForObject(mc.theWorld.getBlock(hit.blockX, hit.blockY, hit.blockZ)));
            out.put("meta", (long) mc.theWorld.getBlockMetadata(hit.blockX, hit.blockY, hit.blockZ));
            TileEntity tile = mc.theWorld.getTileEntity(hit.blockX, hit.blockY, hit.blockZ);
            if (tile != null) out.put(
                "tile",
                tile.getClass()
                    .getName());
        } else if (hit.typeOfHit == MovingObjectPosition.MovingObjectType.ENTITY && hit.entityHit != null) {
            out.put("type", "entity");
            out.put(
                "entity",
                hit.entityHit.getClass()
                    .getName());
            out.put("name", hit.entityHit.getCommandSenderName());
        } else {
            return null;
        }
        return out;
    }

    /**
     * The integrated server's clock. The client's own clock runs ahead or behind between time packets, so anything
     * counting ticks has to use this one.
     */
    Long serverWorldTime() {
        MinecraftServer server = mc.isSingleplayer() ? MinecraftServer.getServer() : null;
        if (server == null || server.worldServers == null || server.worldServers.length == 0) return null;
        return server.worldServers[0] == null ? null : server.worldServers[0].getTotalWorldTime();
    }

    void requireNei() {
        if (!Loader.isModLoaded("NotEnoughItems")) {
            throw new CommandException("needs_nei", "NotEnoughItems is not loaded");
        }
    }

    boolean screenMatches(String wanted) {
        GuiScreen screen = mc.currentScreen;
        if ("none".equals(wanted)) return screen == null;
        if (screen == null) return false;
        // CustomMainMenu replaces the vanilla menu without extending it, and anyone would ask for GuiMainMenu.
        if ("GuiMainMenu".equals(wanted) && "GuiCustom".equals(
            screen.getClass()
                .getSimpleName()))
            return true;
        for (Class<?> c = screen.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (c.getSimpleName()
                .equals(wanted)
                || c.getName()
                    .equals(wanted))
                return true;
        }
        return false;
    }

    static int mouseButton(String name) {
        switch (name) {
            case "right":
                return 1;
            case "middle":
                return 2;
            default:
                return BUTTON_LEFT;
        }
    }

    /** The reason on a disconnect screen, which only lives in private fields. */
    public static String screenText(GuiScreen screen) {
        List<String> parts = new ArrayList<>();
        for (Class<?> c = screen.getClass(); c != null && c != GuiScreen.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object value = f.get(screen);
                    if (value instanceof IChatComponent) {
                        parts.add(
                            EnumChatFormatting
                                .getTextWithoutFormattingCodes(((IChatComponent) value).getFormattedText()));
                    } else if (value instanceof String && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        parts.add(net.minecraft.client.resources.I18n.format((String) value));
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // nothing readable in that one
                }
            }
        }
        return parts.isEmpty() ? screen.getClass()
            .getName()
            : String.join(", ", parts)
                .replaceAll("[:,\\s]+$", "");
    }

    /**
     * --expect-screen: after the click, waits for that screen to open, failing early on a stack trace in the log, so a
     * use that opens nothing fails here and not at the next step.
     */
    Deferred expectScreen(Deferred click, Map<String, Object> args) {
        String wanted = (String) args.get("expect-screen");
        if (wanted == null) return click;
        int ticks = intArg(args, "screen-ticks");
        WaitGuard guard = CommonCommands.guard(mc.mcDataDir, args, true);
        long started = System.currentTimeMillis();
        return new Deferred() {

            private Map<String, Object> clicked;
            private long until;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (clicked == null) {
                    clicked = (Map<String, Object>) click.poll(phase);
                    if (clicked == null) return null;
                    until = runtime.clientTicks() + ticks;
                }
                if (phase != Phase.CLIENT_END) return null;
                if (screenMatches(wanted)) {
                    clicked.put("screen", screenName());
                    return clicked;
                }
                CommonCommands.failIfGuarded(guard, System.currentTimeMillis() - started);
                if (runtime.clientTicks() < until) return null;
                Map<String, Object> detail = new LinkedHashMap<>(clicked);
                detail.put("screen", screenName());
                String now = mc.currentScreen == null ? "no screen is open" : screenName() + " is open";
                // A frozen world never handles the click, so a machine's screen can't open: say so, or it looks broken
                String frozen = runtime.ticks.frozen()
                    ? ". The world is frozen, so the server hasn't handled the click: tick-unfreeze, or tick-step to let it"
                    : "";
                throw new CommandException(
                    "screen_not_opened",
                    ("none".equals(wanted) ? "the screen didn't close" : wanted + " didn't open") + " within "
                        + ticks
                        + " ticks of the click, "
                        + now
                        + frozen,
                    detail);
            }

            @Override
            public void cancel() {
                click.cancel();
            }
        };
    }
}
