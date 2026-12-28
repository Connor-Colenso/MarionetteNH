package com.gtnewhorizons.marionettenh.client.command;

import java.io.File;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiDownloadTerrain;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.Language;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.event.ClickEvent;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.ClientCommandHandler;

import org.lwjgl.input.Keyboard;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.Coords;
import com.gtnewhorizons.marionettenh.client.WindowTitle;
import com.gtnewhorizons.marionettenh.client.input.BlockAim;
import com.gtnewhorizons.marionettenh.client.input.InputLock;
import com.gtnewhorizons.marionettenh.client.input.KeyNames;
import com.gtnewhorizons.marionettenh.client.render.RenderDocCapture;
import com.gtnewhorizons.marionettenh.client.render.RenderTrace;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.ServerForward;
import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.ReflectNames;
import com.gtnewhorizons.marionettenh.common.ServerRuntime;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.common.data.Dumps;
import com.gtnewhorizons.marionettenh.common.inspect.LiveArgs;
import com.gtnewhorizons.marionettenh.common.inspect.Peek;
import com.gtnewhorizons.marionettenh.common.inspect.PeekWait;
import com.gtnewhorizons.marionettenh.common.world.Coordinates;
import com.gtnewhorizons.marionettenh.common.world.Weather;
import com.gtnewhorizons.marionettenh.compat.angelica.AngelicaF3;
import com.gtnewhorizons.marionettenh.compat.chromatictooltips.ChromaticTooltips;
import com.gtnewhorizons.marionettenh.compat.modularui.ModularWidgets;
import com.gtnewhorizons.marionettenh.compat.nei.TooltipCapture;
import com.gtnewhorizons.marionettenh.log.LogReader;
import com.gtnewhorizons.marionettenh.log.LogTail;
import com.gtnewhorizons.marionettenh.log.WaitGuard;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.session.WaitHistory;
import com.gtnewhorizons.marionettenh.util.Clock;
import com.gtnewhorizons.marionettenh.util.FileWait;
import com.gtnewhorizons.marionettenh.util.ImageDiff;
import com.gtnewhorizons.marionettenh.util.Json;
import com.gtnewhorizons.marionettenh.util.PixelCount;
import com.gtnewhorizons.marionettenh.util.WorldNames;

import codechicken.nei.ItemList;
import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameData;

/** The handlers behind the command table. Everything in here runs on the client thread. */
public final class GameCommands {

    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,120}");
    private static final int LSHIFT = 42;
    private static final int BUTTON_LEFT = 0;
    private static final long SERVER_REPLY_MS = 60_000;

    private final Minecraft mc = Minecraft.getMinecraft();
    private final ClientRuntime runtime;

    public GameCommands(ClientRuntime runtime) {
        this.runtime = runtime;
        LiveArgs.client = new LiveArgs.ClientSide() {

            @Override
            public EntityPlayer player() {
                return mc.thePlayer;
            }

            @Override
            public World world() {
                return mc.theWorld;
            }
        };
    }

    public Map<String, Handler> handlers() {
        Map<String, Handler> h = new LinkedHashMap<>();
        h.put("quit", this::quit);
        h.put("keep", args -> ServerRuntime.keep(runtime.idle, args));
        h.put("state", this::state);
        h.put("ui", this::ui);
        h.put("tooltip", this::tooltip);
        h.put("events", this::events);
        h.put("logs", args -> LogReader.read(mc.mcDataDir, args));
        h.put("wait-for", this::waitFor);
        h.put("screenshot", this::screenshot);
        h.put("sync", args -> new Sync(runtime, intArg(args, "ticks"), ((Number) args.get("timeout")).doubleValue()));
        h.put("click-slot", synced(this::clickSlot));
        h.put("click-at", synced(this::clickAt));
        h.put("drag", this::drag);
        h.put("chat-click", this::chatClick);
        h.put("chat-print", this::chatPrint);
        h.put("send-packet", synced(SendPacket::send));
        h.put("window-click", synced(WindowClick::send));
        h.put("click-list", this::clickList);
        h.put("scroll", this::scroll);
        h.put("connect", this::connect);
        h.put("language", this::language);
        h.put("key", synced(this::key));
        h.put("close", this::close);
        h.put("type", this::type);
        h.put("look", this::look);
        h.put("use", synced(args -> expectScreen(new WorldClickTask(1, args), args)));
        h.put("attack", synced(args -> expectScreen(new WorldClickTask(0, args), args)));
        h.put("inventory", this::inventory);
        h.put("chat", this::chat);
        h.put("world", this::world);
        h.put("tick-freeze", this::tickFreeze);
        h.put("input-lock", this::inputLock);
        h.put("window-title", this::windowTitle);
        h.put("tick-unfreeze", this::tickUnfreeze);
        h.put("tick-step", this::tickStep);
        for (String name : new String[] { "redstone", "inv", "inv-set", "watch", "snapshot", "restore" }) {
            h.put(name, args -> server(name, args));
        }
        h.put("dump-tooltips", this::dumpTooltips);
        h.put("items", this::items);
        h.putAll(new CommonCommands(() -> mc.mcDataDir, true, () -> mc.theWorld).handlers());
        for (String name : new ServerCommands().handlers()
            .keySet()) {
            h.put(name, onServer(name));
        }
        h.put("block", this::block);
        h.put("packets", this::packets);
        h.put("peek", this::peek);
        h.put("poke", this::poke);
        h.put("tp", this::teleport);
        h.put("weather", this::weather);
        h.put("tick-warp", args -> server("tick-warp", args));
        h.put("use-item", args -> server("use-item", args));
        h.put("render-list", this::renderList);
        h.put("f3", AngelicaF3::run);
        h.put("capture-frame", this::captureFrame);
        return h;
    }

    /** With --sync, runs sync after the command and adds to its reply how that went and any new problem logged. */
    private Handler synced(Handler handler) {
        return args -> {
            if (!Boolean.TRUE.equals(args.get("sync"))) return handler.run(args);
            WaitGuard guard = CommonCommands.guard(mc.mcDataDir, args, true);
            Object started = handler.run(args);
            return new Deferred() {

                private Object done = started instanceof Deferred ? null : started;
                private Sync sync;

                @Override
                public Object poll(Phase phase) throws Exception {
                    if (done == null) done = ((Deferred) started).poll(phase);
                    if (done == null) return null;
                    if (sync == null) sync = new Sync(runtime, 1, SYNC_SECONDS);
                    Object synced = sync.poll(phase);
                    if (synced == null) return null;
                    Map<String, Object> out = map();
                    if (done instanceof Map) {
                        for (Map.Entry<?, ?> entry : ((Map<?, ?>) done).entrySet()) {
                            out.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                    }
                    out.put("screen", screenName());
                    out.put("sync", synced);
                    Map<String, Object> problem = guard.poll();
                    if (problem != null) out.put("problem", problem.get("problem"));
                    return out;
                }

                @Override
                public void cancel() {
                    if (started instanceof Deferred) ((Deferred) started).cancel();
                    if (sync != null) sync.cancel();
                }
            };
        };
    }

    private static final double SYNC_SECONDS = 10;

    // ---- commands that belong to the integrated server ----

    private Handler onServer(String name) {
        return args -> server(name, withTarget(name, args));
    }

    /** Hands a command to the integrated server's thread and waits for it there, without blocking the client. */
    /** How long a pause may last under a command waiting on the server before it counts as stuck, not a blip. */
    private static final long PAUSE_GRACE_MS = 2_000;

    /**
     * On a server on this same machine, what the CLI needs to run the command there instead: its port, and the
     * arguments with this player and what they're looking at filled in. Null anywhere else.
     */
    private Map<String, Object> forServer(Map<String, Object> args) {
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

    private Deferred server(String name, Map<String, Object> args) {
        if (!mc.isSingleplayer() || MinecraftServer.getServer() == null || mc.theWorld == null) {
            throw new CommandException(
                "no_server",
                name + " needs a singleplayer world or a dedicated server",
                forServer(args));
        }
        if (mc.isGamePaused()) {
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

    /** Fills in the position and dimension from where the player is looking, or standing for a scan. */
    private Map<String, Object> withTarget(String name, Map<String, Object> args) {
        com.gtnewhorizons.marionettenh.command.CommandSpec spec = CommandTable.get(name);
        // A quest's x and y are its place in a quest line, nothing to do with the crosshair.
        if (mc.thePlayer == null || CommandTable.QUESTS.equals(spec.group)) return args;
        Map<String, Object> out = new LinkedHashMap<>(args);
        // tp without a dimension means the one that player is in, which the server knows best.
        boolean tp = "tp".equals(name);
        if (spec.arg("dim") != null && !tp && !out.containsKey("dim")) out.put("dim", (long) mc.thePlayer.dimension);
        if (spec.arg("player") != null && !"op".equals(name) && !out.containsKey("player")) {
            out.put("player", mc.thePlayer.getCommandSenderName());
        }
        boolean takesPosition = spec.arg("x") != null && !spec.arg("x").required && !tp;
        if (!takesPosition) return out;
        boolean rooted = !("peek".equals(name) || "poke".equals(name)) || "tile".equals(args.get("root"));
        if ("watch".equals(name)) {
            // Listing and stopping need no block, and nor does a path from the world, server, player or a class
            boolean power = Boolean.TRUE.equals(args.get("power"));
            boolean adding = power || args.get("path") != null;
            rooted = adding && !Boolean.TRUE.equals(args.get("stop"))
                && (power || args.get("root") == null || "tile".equals(args.get("root")));
        }
        // Neither is about a block, and undo is the last step of a test, wherever the player looks by then
        if ("poke".equals(name) && (Boolean.TRUE.equals(args.get("undo")) || Boolean.TRUE.equals(args.get("list")))) {
            rooted = false;
        }
        // snapshot without a name lists the saved ones, nothing to aim at
        if ("snapshot".equals(name) && args.get("name") == null) rooted = false;
        if (out.containsKey("x") || !rooted) return out;
        if ("chunk-load".equals(name)) {
            // A bare release lets everything go and a list needs no place, only holding defaults to where you stand.
            if (Boolean.TRUE.equals(out.get("release")) || Boolean.TRUE.equals(out.get("list"))) return out;
            out.put("x", (long) Math.floor(mc.thePlayer.posX));
            out.put("z", (long) Math.floor(mc.thePlayer.posZ));
            return out;
        }
        if ("scan".equals(name) || "entities".equals(name)) {
            out.put("x", (long) Math.floor(mc.thePlayer.posX));
            out.put("y", (long) Math.floor(mc.thePlayer.posY));
            out.put("z", (long) Math.floor(mc.thePlayer.posZ));
            return out;
        }
        MovingObjectPosition hit = mc.objectMouseOver;
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
            throw new CommandException("no_target", "give x, y and z, or look at a block");
        }
        out.put("x", (long) hit.blockX);
        out.put("y", (long) hit.blockY);
        out.put("z", (long) hit.blockZ);
        return out;
    }

    private Object packets(Map<String, Object> args) {
        if ("server".equals(args.get("side"))) return server("packets", args);
        net.minecraft.client.network.NetHandlerPlayClient handler = mc.getNetHandler();
        if (handler == null) throw new CommandException("no_connection", "not connected to a world or server");
        return com.gtnewhorizons.marionettenh.common.network.Packets
            .watch(Collections.singletonList(handler.getNetworkManager()), "client", args);
    }

    /** The server's view plus the client's, which is what tells you whether something synced. */
    @SuppressWarnings("unchecked")
    private Object block(Map<String, Object> args) {
        Map<String, Object> target = withTarget("block", args);
        Deferred fromServer = server("block", target);
        return (Deferred) phase -> {
            Map<String, Object> out = (Map<String, Object>) fromServer.poll(phase);
            if (out == null) return null;
            if (mc.theWorld != null && mc.theWorld.provider.dimensionId == ((Long) out.get("dim")).intValue()) {
                int x = ((Long) out.get("x")).intValue(), z = ((Long) out.get("z")).intValue();
                if (mc.theWorld.getChunkFromBlockCoords(x, z)
                    .isEmpty()) {
                    // Too far away to have been sent. Its stand-in would say air
                    out.put("client", map("loaded", false));
                    return out;
                }
                Map<String, Object> client = ServerCommands.describe(
                    mc.theWorld,
                    x,
                    ((Long) out.get("y")).intValue(),
                    z,
                    Boolean.TRUE.equals(args.get("nbt")));
                out.put("client", client);
                if (out.get("nbt") instanceof Map && client.get("nbt") instanceof Map) {
                    out.put(
                        "sync",
                        syncDiff((Map<String, Object>) out.get("nbt"), (Map<String, Object>) client.get("nbt")));
                }
            }
            return out;
        };
    }

    private static Map<String, Object> syncDiff(Map<String, Object> server, Map<String, Object> client) {
        List<Object> differing = new ArrayList<>();
        List<Object> onlyServer = new ArrayList<>();
        List<Object> onlyClient = new ArrayList<>();
        for (Map.Entry<String, Object> entry : server.entrySet()) {
            if (!client.containsKey(entry.getKey())) onlyServer.add(entry.getKey());
            else if (!String.valueOf(entry.getValue())
                .equals(String.valueOf(client.get(entry.getKey())))) differing.add(entry.getKey());
        }
        for (String key : client.keySet()) {
            if (!server.containsKey(key)) onlyClient.add(key);
        }
        Map<String, Object> out = map();
        out.put("same", differing.isEmpty() && onlyServer.isEmpty() && onlyClient.isEmpty());
        out.put("differing", differing);
        out.put("onlyServer", onlyServer);
        out.put("onlyClient", onlyClient);
        return out;
    }

    private Object peek(Map<String, Object> args) throws ReflectiveOperationException, ClassNotFoundException {
        if (!"client".equals(args.get("side"))) return server("peek", withTarget("peek", args));
        return Peek.read(clientRoot(args), (String) args.get("path"), intArg(args, "depth"));
    }

    private Object poke(Map<String, Object> args) throws ReflectiveOperationException, ClassNotFoundException {
        if (!"client".equals(args.get("side"))) return server("poke", withTarget("poke", args));
        Map<String, Object> history = ServerCommands.pokeHistory(args, "client");
        if (history != null) return history;
        return Peek.write(
            clientRoot(args),
            (String) args.get("path"),
            (String) args.get("value"),
            intArg(args, "depth"),
            "client");
    }

    /** The server moves the player at once, the client takes a few ticks to load the other world. */
    @SuppressWarnings("unchecked")
    private Object teleport(Map<String, Object> args) {
        Deferred fromServer = server("tp", withTarget("tp", args));
        String me = mc.thePlayer == null ? null : mc.thePlayer.getCommandSenderName();
        long deadline = System.currentTimeMillis() + 30_000;
        return new Deferred() {

            private Map<String, Object> moved;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (moved == null) {
                    moved = (Map<String, Object>) fromServer.poll(phase);
                    if (moved == null) return null;
                }
                if (phase != Phase.CLIENT_END || !String.valueOf(moved.get("player"))
                    .equals(me)) return phase == Phase.CLIENT_END ? moved : null;
                int dim = ((Long) moved.get("dim")).intValue();
                boolean there = mc.thePlayer != null && mc.theWorld != null
                    && mc.thePlayer.dimension == dim
                    && !(mc.currentScreen instanceof GuiDownloadTerrain)
                    && Math.abs(mc.thePlayer.posX - ((Number) moved.get("x")).doubleValue()) < 2
                    && Math.abs(mc.thePlayer.posZ - ((Number) moved.get("z")).doubleValue()) < 2;
                if (there) {
                    moved.put("clientDim", (long) mc.thePlayer.dimension);
                    return moved;
                }
                if (System.currentTimeMillis() > deadline) {
                    moved.put("warning", "the server moved the player but the client hasn't caught up after 30s");
                    return moved;
                }
                return null;
            }

            @Override
            public void cancel() {
                fromServer.cancel();
            }
        };
    }

    private Object clientRoot(Map<String, Object> args) throws ClassNotFoundException {
        String root = (String) args.get("root");
        switch (root) {
            case "mc":
                return mc;
            case "player":
                return mc.thePlayer;
            case "world":
                return mc.theWorld;
            case "screen":
                return mc.currentScreen;
            case "class":
                return ServerCommands.staticsRoot(args);
            case "tile": {
                Map<String, Object> target = withTarget("peek", args);
                TileEntity tile = mc.theWorld == null ? null
                    : mc.theWorld.getTileEntity(intArg(target, "x"), intArg(target, "y"), intArg(target, "z"));
                if (tile == null) throw new CommandException("not_found", "no tile entity there on the client");
                return tile;
            }
            default:
                throw new CommandException("bad_args", "root " + root + " is server only, use --side server");
        }
    }

    private Object items(Map<String, Object> args) {
        requireNei();
        Pattern byName = CommonCommands.pattern(args, "search", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Pattern byId = CommonCommands.pattern(args, "id", 0);
        int limit = intArg(args, "limit");
        long offset = (Long) args.get("offset");
        List<Object> found = new ArrayList<>();
        long matched = 0;
        for (ItemStack stack : ItemList.items) {
            String id = String.valueOf(
                GameData.getItemRegistry()
                    .getNameForObject(stack.getItem()));
            if (byId != null && !byId.matcher(id)
                .find()) continue;
            String name;
            try {
                name = stack.getDisplayName();
            } catch (Throwable t) {
                continue;
            }
            if (byName != null && !byName.matcher(name)
                .find()) continue;
            matched++;
            if (matched <= offset || found.size() >= limit) continue;
            Map<String, Object> row = map("key", id + "@" + stack.getItemDamage());
            row.put("id", id);
            row.put("meta", (long) stack.getItemDamage());
            row.put("name", name);
            found.add(row);
        }
        Map<String, Object> out = map("matched", matched);
        out.put("items", found);
        return out;
    }

    private static int intArg(Map<String, Object> args, String name) {
        // Number, since an argument declared as a decimal (look's x, say) comes as a Double
        return ((Number) args.get(name)).intValue();
    }

    private static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }

    private static Map<String, Object> map(String key, Object value) {
        Map<String, Object> out = map();
        out.put(key, value);
        return out;
    }

    // ---- JSON views of game objects ----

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

    private String screenName() {
        GuiScreen screen = mc.currentScreen;
        return screen == null ? null
            : screen.getClass()
                .getName();
    }

    private GuiContainer container() {
        if (!(mc.currentScreen instanceof GuiContainer)) {
            throw new CommandException("no_container", "the open screen is not a container screen: " + screenName());
        }
        return (GuiContainer) mc.currentScreen;
    }

    private static Slot slot(GuiContainer gui, int index) {
        List<?> slots = gui.inventorySlots.inventorySlots;
        if (index < 0 || index >= slots.size()) {
            throw new CommandException(
                "bad_slot",
                "slot " + index + " is out of range, this container has " + slots.size());
        }
        return (Slot) slots.get(index);
    }

    private static int intField(Field field, Object owner) {
        try {
            return field.getInt(owner);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int slotGuiX(GuiContainer gui, Slot slot) {
        return intField(ReflectNames.GUI_LEFT, gui) + slot.xDisplayPosition + 8;
    }

    private static int slotGuiY(GuiContainer gui, Slot slot) {
        return intField(ReflectNames.GUI_TOP, gui) + slot.yDisplayPosition + 8;
    }

    private int rawX(int guiX) {
        return Coords.rawX(guiX, mc.currentScreen.width, mc.displayWidth);
    }

    private int rawY(int guiY) {
        return Coords.rawY(guiY, mc.currentScreen.height, mc.displayHeight);
    }

    // ---- observe ----

    private Object quit(Map<String, Object> args) {
        mc.shutdown();
        return map("stopping", Boolean.TRUE);
    }

    private Object state(Map<String, Object> args) {
        Map<String, Object> out = map();
        out.put("screen", screenName());
        ScaledResolution scaled = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        Map<String, Object> display = map();
        display.put("width", (long) mc.displayWidth);
        display.put("height", (long) mc.displayHeight);
        display.put("scale", (long) scaled.getScaleFactor());
        out.put("display", display);
        out.put("fps", runtime.fps());
        out.put("clientTicks", runtime.clientTicks());
        out.put("frozen", runtime.ticks.frozen());
        out.put("inputLocked", InputLock.on);
        out.put("eventCursor", runtime.events.head());
        out.put("singleplayer", mc.isSingleplayer());
        out.put("hudHidden", mc.gameSettings.hideGUI);
        Clock.stamp(out);
        if (mc.theWorld != null) {
            Map<String, Object> world = map();
            world.put("dimension", (long) mc.theWorld.provider.dimensionId);
            world.put("time", mc.theWorld.getTotalWorldTime());
            world.put("remote", mc.theWorld.isRemote);
            Long serverTime = serverWorldTime();
            if (serverTime != null) world.put("serverTime", serverTime);
            out.put("world", world);
        }
        if (mc.thePlayer != null) {
            Map<String, Object> player = map();
            player.put("name", mc.thePlayer.getCommandSenderName());
            player.put("x", mc.thePlayer.posX);
            player.put("y", mc.thePlayer.posY);
            player.put("z", mc.thePlayer.posZ);
            // A client's own posY is at the eyes, a server's is at the feet
            player.put("feetY", mc.thePlayer.boundingBox.minY);
            player.put("yaw", (double) mc.thePlayer.rotationYaw);
            player.put("pitch", (double) mc.thePlayer.rotationPitch);
            player.put("health", (double) mc.thePlayer.getHealth());
            player.put("hotbarSlot", (long) mc.thePlayer.inventory.currentItem);
            player.put("held", item(mc.thePlayer.getHeldItem()));
            if (mc.playerController != null) {
                player.put("gameMode", mc.playerController.isInCreativeMode() ? "creative" : "survival");
            }
            player.put("target", target());
            out.put("player", player);
        }
        return out;
    }

    /** What the crosshair is on, from the game's own raytrace. */
    private Map<String, Object> target() {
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

    private Object inventory(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        InventoryPlayer inventory = mc.thePlayer.inventory;
        Map<String, Object> out = map("hotbarSlot", (long) inventory.currentItem);
        out.put("held", item(inventory.getItemStack()));
        out.put("armor", slotList(inventory.armorInventory));
        out.put("main", slotList(inventory.mainInventory));
        return out;
    }

    private static List<Object> slotList(ItemStack[] stacks) {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < stacks.length; i++) {
            if (stacks[i] == null) continue;
            Map<String, Object> json = map("index", (long) i);
            json.put("item", item(stacks[i]));
            out.add(json);
        }
        return out;
    }

    /**
     * The integrated server's clock. The client's own clock runs ahead or behind between time packets, so anything
     * counting ticks has to use this one.
     */
    private Long serverWorldTime() {
        MinecraftServer server = mc.isSingleplayer() ? MinecraftServer.getServer() : null;
        if (server == null || server.worldServers == null || server.worldServers.length == 0) return null;
        return server.worldServers[0] == null ? null : server.worldServers[0].getTotalWorldTime();
    }

    @SuppressWarnings("unchecked")
    private Object ui(Map<String, Object> args) throws IllegalAccessException {
        GuiScreen screen = mc.currentScreen;
        Map<String, Object> out = map();
        out.put("screen", screenName());
        if (screen == null) return out;
        out.put("width", (long) screen.width);
        out.put("height", (long) screen.height);
        List<Object> buttons = new ArrayList<>();
        for (GuiButton button : (List<GuiButton>) ReflectNames.BUTTON_LIST.get(screen)) {
            Map<String, Object> json = map();
            json.put("id", (long) button.id);
            json.put("text", button.displayString);
            json.put("x", (long) button.xPosition);
            json.put("y", (long) button.yPosition);
            json.put("w", (long) ReflectNames.BUTTON_WIDTH.getInt(button));
            json.put("h", (long) ReflectNames.BUTTON_HEIGHT.getInt(button));
            json.put("enabled", button.enabled);
            json.put("visible", button.visible);
            buttons.add(json);
        }
        out.put("buttons", buttons);
        out.put("textFields", textFields(screen));
        List<GuiSlot> lists = guiSlots(screen);
        if (!lists.isEmpty()) {
            List<Object> views = new ArrayList<>();
            for (int i = 0; i < lists.size(); i++) {
                views.add(listView(lists.get(i), i));
            }
            out.put("lists", views);
        }
        List<Object> widgets = ModularWidgets.of(screen);
        if (widgets != null) out.put("widgets", widgets);
        if (screen instanceof GuiContainer) {
            out.put("container", containerView((GuiContainer) screen, (Boolean) args.get("empty-slots")));
        }
        return out;
    }

    // ---- GuiSlot lists ----

    /** Scrolling lists held by the screen. They aren't widgets, so they only show up as fields. */
    private static List<GuiSlot> guiSlots(GuiScreen screen) throws IllegalAccessException {
        List<GuiSlot> out = new ArrayList<>();
        for (Class<?> c = screen.getClass(); c != null && c != GuiScreen.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!GuiSlot.class.isAssignableFrom(f.getType())
                    || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                GuiSlot slot = (GuiSlot) f.get(screen);
                if (slot != null && !out.contains(slot)) out.add(slot);
            }
        }
        return out;
    }

    /** getSize and isSelected are protected, and SRG named in a pack. */
    private static Object callSlot(GuiSlot slot, Object[] args, String... names) {
        for (String name : names) {
            java.lang.reflect.Method method = Reflect.method(slot, name, args.length);
            if (method == null) continue;
            try {
                return method.invoke(slot, args);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not call " + name + " on " + slot.getClass(), e);
            }
        }
        throw new IllegalStateException("no " + String.join("/", names) + " on " + slot.getClass());
    }

    private static int slotSize(GuiSlot slot) {
        return ((Number) callSlot(slot, new Object[0], "getSize", "func_148127_b")).intValue();
    }

    private static Long selectedRow(GuiSlot slot) {
        int size = slotSize(slot);
        for (int i = 0; i < Math.min(size, 5000); i++) {
            if (Boolean.TRUE.equals(callSlot(slot, new Object[] { i }, "isSelected", "func_148131_a"))) return (long) i;
        }
        return null;
    }

    /** Where a click lands on row index in GUI coordinates, using the same sums as GuiSlot.drawScreen. */
    private static int rowY(GuiSlot slot, int index) {
        return slot.top + slot.headerPadding
            - slot.getAmountScrolled()
            + 4
            + index * slot.slotHeight
            + (slot.slotHeight - 4) / 2;
    }

    private static int rowX(GuiSlot slot) {
        int x = slot.width / 2;
        return x > slot.left && x < slot.right ? x : (slot.left + slot.right) / 2;
    }

    private static boolean rowVisible(GuiSlot slot, int y) {
        return y > slot.top + 1 && y < slot.bottom - 1;
    }

    private static Map<String, Object> listView(GuiSlot slot, int index) {
        Map<String, Object> out = map("list", (long) index);
        out.put(
            "class",
            slot.getClass()
                .getName());
        int size = slotSize(slot);
        out.put("size", (long) size);
        out.put("selected", selectedRow(slot));
        out.put("left", (long) slot.left);
        out.put("right", (long) slot.right);
        out.put("top", (long) slot.top);
        out.put("bottom", (long) slot.bottom);
        out.put("rowHeight", (long) slot.slotHeight);
        out.put("scrolled", (long) slot.getAmountScrolled());
        out.put("maxScroll", (long) Math.max(0, slot.func_148135_f()));
        List<String> labels = rowLabels(slot, size);
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            int y = rowY(slot, i);
            if (!rowVisible(slot, y)) continue;
            Map<String, Object> row = map("index", (long) i);
            row.put("x", (long) rowX(slot));
            row.put("y", (long) y);
            if (labels != null) row.put("label", labels.get(i));
            rows.add(row);
        }
        out.put("visibleRows", rows);
        return out;
    }

    /**
     * The row text, when the list keeps its entries in a List field of things that print well, like the language
     * codes. Lists that only draw their text give null.
     */
    private static List<String> rowLabels(GuiSlot slot, int size) {
        for (Class<?> c = slot.getClass(); c != null && c != GuiSlot.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!List.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    List<?> entries = (List<?>) f.get(slot);
                    if (entries == null || entries.size() != size) continue;
                    List<String> out = new ArrayList<>();
                    for (Object entry : entries) {
                        if (entry == null || entry.getClass()
                            .getMethod("toString")
                            .getDeclaringClass() == Object.class) {
                            out = null;
                            break;
                        }
                        out.add(entry.toString());
                    }
                    if (out != null) return out;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // not this one
                }
            }
        }
        return null;
    }

    private static List<Object> textFields(GuiScreen screen) throws IllegalAccessException {
        List<Object> fields = new ArrayList<>();
        for (Class<?> c = screen.getClass(); c != null && c != GuiScreen.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!GuiTextField.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                GuiTextField field = (GuiTextField) f.get(screen);
                if (field == null) continue;
                Map<String, Object> json = map();
                json.put("field", f.getName());
                json.put("text", field.getText());
                json.put("focused", field.isFocused());
                json.put("visible", field.getVisible());
                fields.add(json);
            }
        }
        return fields;
    }

    private Map<String, Object> containerView(GuiContainer gui, boolean includeEmpty) throws IllegalAccessException {
        Map<String, Object> out = map();
        out.put(
            "class",
            gui.inventorySlots.getClass()
                .getName());
        out.put("guiLeft", (long) ReflectNames.GUI_LEFT.getInt(gui));
        out.put("guiTop", (long) ReflectNames.GUI_TOP.getInt(gui));
        out.put("xSize", (long) ReflectNames.X_SIZE.getInt(gui));
        out.put("ySize", (long) ReflectNames.Y_SIZE.getInt(gui));
        out.put("held", item(mc.thePlayer.inventory.getItemStack()));
        Slot hovered = (Slot) ReflectNames.THE_SLOT.get(gui);
        out.put("hoveredSlot", hovered == null ? null : (long) hovered.slotNumber);
        List<?> raw = gui.inventorySlots.inventorySlots;
        out.put("slotCount", (long) raw.size());
        List<Object> slots = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Slot slot = (Slot) raw.get(i);
            ItemStack stack = slot.getStack();
            if (stack == null && !includeEmpty) continue;
            Map<String, Object> json = map();
            json.put("slot", (long) i);
            json.put("x", (long) slotGuiX(gui, slot));
            json.put("y", (long) slotGuiY(gui, slot));
            json.put(
                "inventory",
                slot.inventory.getClass()
                    .getSimpleName());
            json.put("item", item(stack));
            slots.add(json);
        }
        out.put("slots", slots);
        return out;
    }

    private Object events(Map<String, Object> args) {
        return runtime.events.read((Long) args.get("since"), intArg(args, "limit"), (String) args.get("type"));
    }

    // ---- tooltips ----

    private void requireNei() {
        if (!Loader.isModLoaded("NotEnoughItems")) {
            throw new CommandException("needs_nei", "NotEnoughItems is not loaded");
        }
    }

    private Object tooltip(Map<String, Object> args) throws ReflectiveOperationException {
        if (args.containsKey("held") || args.containsKey("hotbar")) return itemTooltip(args);
        requireNei();
        GuiContainer gui = container();
        final int guiX;
        final int guiY;
        final Slot wanted;
        if (args.containsKey("slot")) {
            wanted = slot(gui, intArg(args, "slot"));
            guiX = slotGuiX(gui, wanted);
            guiY = slotGuiY(gui, wanted);
        } else {
            if (!args.containsKey("y")) throw new CommandException("bad_args", "x needs y as well");
            wanted = null;
            guiX = intArg(args, "x");
            guiY = intArg(args, "y");
        }
        return new HoverTask(gui, wanted, guiX, guiY, intArg(args, "frames"));
    }

    /** No screen, so nothing to hover. Builds the text the same way the pack's tooltip mod would draw it. */
    private Object itemTooltip(Map<String, Object> args) throws ReflectiveOperationException {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        InventoryPlayer inventory = mc.thePlayer.inventory;
        int index = args.containsKey("hotbar") ? intArg(args, "hotbar") : inventory.currentItem;
        ItemStack stack = inventory.mainInventory[index];
        Map<String, Object> out = map("hotbarSlot", (long) index);
        out.put("held", index == inventory.currentItem);
        out.put("item", item(stack));
        if (stack == null) {
            out.put("lines", new ArrayList<>());
            out.put("plain", new ArrayList<>());
            return out;
        }
        List<String> lines = null;
        String source = null;
        if (ChromaticTooltips.available()) {
            try {
                lines = ChromaticTooltips.build(stack);
                source = "chromatictooltips-direct";
            } catch (ReflectiveOperationException | RuntimeException e) {
                out.put("chromaticError", e.toString());
            }
        }
        if ((lines == null || lines.isEmpty()) && Loader.isModLoaded("NotEnoughItems")) {
            try {
                lines = TooltipCapture.neiTooltip(stack, null);
                source = "nei-direct";
            } catch (RuntimeException e) {
                out.put("neiError", e.toString());
            }
        }
        if (lines == null || lines.isEmpty()) {
            lines = vanillaTooltip(stack);
            source = "vanilla";
        }
        out.put("lines", lines);
        out.put("plain", TooltipCapture.plain(lines));
        out.put("source", source);
        out.put("glint", stack.hasEffect(0));
        out.put("rarity", stack.getRarity().rarityName);
        out.put("lore", lore(stack));
        return out;
    }

    /**
     * What GuiContainer.renderToolTip shows: getTooltip (ItemTooltipEvent included) with the rarity colour on line 0.
     */
    @SuppressWarnings("unchecked")
    private List<String> vanillaTooltip(ItemStack stack) {
        List<String> raw = stack.getTooltip(mc.thePlayer, mc.gameSettings.advancedItemTooltips);
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            lines.add(i == 0 ? stack.getRarity().rarityColor + raw.get(i) : EnumChatFormatting.GRAY + raw.get(i));
        }
        return lines;
    }

    private static List<Object> lore(ItemStack stack) {
        List<Object> out = new ArrayList<>();
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null || !tag.hasKey("display", 10)) return out;
        NBTTagCompound display = tag.getCompoundTag("display");
        if (!display.hasKey("Lore", 9)) return out;
        NBTTagList list = display.getTagList("Lore", 8);
        for (int i = 0; i < list.tagCount(); i++) out.add(list.getStringTagAt(i));
        return out;
    }

    private final class HoverTask implements Deferred {

        private final GuiContainer gui;
        private final Slot wanted;
        private final int guiX;
        private final int guiY;
        private final int maxFrames;
        private final TooltipCapture capture = new TooltipCapture();
        private static final long CHROMATIC_WAIT_MS = 1500;
        private static final long WIDGET_WAIT_MS = 400;
        private static final int WIDGET_WAIT_FRAMES = 10;
        private static final int POSITION_SETTLE_FRAMES = 4;
        private static final long NOT_LANDED_WAIT_MS = 2000;

        private boolean started;
        private long startedMs;
        private long landedMs;
        private int landedFrame;
        private int frames;

        HoverTask(GuiContainer gui, Slot wanted, int guiX, int guiY, int maxFrames) {
            this.gui = gui;
            this.wanted = wanted;
            this.guiX = guiX;
            this.guiY = guiY;
            this.maxFrames = maxFrames;
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (!started) {
                if (phase != Phase.RENDER_START || !runtime.input.acquire(this)) return null;
                if (mc.currentScreen != gui) throw new CommandException("screen_changed", "the screen closed");
                started = true;
                startedMs = System.currentTimeMillis();
                capture.install(gui);
                runtime.input.pin(rawX(guiX), rawY(guiY));
                return null;
            }
            if (phase != Phase.RENDER_END) return null;
            frames++;
            // The first frame after a move can still draw the old position, so anything caught then is the last slot's.
            if (wanted != null && ReflectNames.THE_SLOT.get(gui) != wanted && frames < maxFrames) {
                capture.clear();
                return null;
            }
            ItemStack seen = capture.stack();
            if (seen != null && ChromaticTooltips.available()) {
                // It throttles itself and can have a show-up delay, so give the real draw a moment to happen.
                List<String> drawn = ChromaticTooltips.current(seen);
                if (drawn != null && !drawn.isEmpty()) return finish(drawn, "chromatictooltips");
                if (System.currentTimeMillis() - startedMs < CHROMATIC_WAIT_MS) return null;
                return finish(ChromaticTooltips.build(seen), "chromatictooltips-direct");
            }
            if (seen == null && ChromaticTooltips.available()) {
                // Only trust a draw that happened after the mouse arrived, or it can be the previous hover's text.
                // A hover by position has no slot to check, so it gives the move a few frames to reach the widget.
                if (landedMs == 0
                    && (wanted == null ? frames >= POSITION_SETTLE_FRAMES : ReflectNames.THE_SLOT.get(gui) == wanted)) {
                    landedMs = System.currentTimeMillis();
                    landedFrame = frames;
                }
                if (landedMs != 0) {
                    List<String> drawn = ChromaticTooltips.drawnSince(landedMs);
                    if (drawn != null && !drawn.isEmpty()) return finish(drawn, "chromatictooltips");
                }
                // A stutter can use up the whole wait, so it counts frames as well as time.
                long now = System.currentTimeMillis();
                if (landedMs == 0) {
                    if (now - startedMs < NOT_LANDED_WAIT_MS) return null;
                } else if (now - landedMs < WIDGET_WAIT_MS || frames - landedFrame < WIDGET_WAIT_FRAMES) {
                    return null;
                }
            }
            if (!capture.hasTooltip() && frames < maxFrames) return null;
            return finish(null, "nei");
        }

        private Object finish(List<String> text, String source) throws IllegalAccessException {
            List<String> lines = text != null ? text : capture.lines();
            ItemStack stack = capture.stack();
            boolean direct = lines.isEmpty() && stack != null;
            if (direct) lines = TooltipCapture.neiTooltip(stack, gui);
            Slot hovered = (Slot) ReflectNames.THE_SLOT.get(gui);
            cancel();
            Map<String, Object> out = map();
            out.put("x", (long) guiX);
            out.put("y", (long) guiY);
            out.put("frames", (long) frames);
            out.put("hoveredSlot", hovered == null ? null : (long) hovered.slotNumber);
            if (wanted != null) {
                out.put("slot", (long) wanted.slotNumber);
                // An empty tooltip means nothing unless the mouse really got there.
                out.put("landed", hovered == wanted);
            }
            out.put("item", item(stack != null || wanted == null ? stack : wanted.getStack()));
            out.put("lines", lines);
            out.put("plain", TooltipCapture.plain(lines));
            out.put("source", direct ? "nei-direct" : source);
            out.put("mouseX", (long) capture.seenX);
            out.put("mouseY", (long) capture.seenY);
            return out;
        }

        @Override
        public void cancel() {
            capture.remove();
            runtime.input.release(this);
        }
    }

    // ---- wait-for ----

    private interface Condition {

        boolean holds();
    }

    private Object waitFor(Map<String, Object> args) {
        if (args.containsKey("peek")) return new PeekWait(this::peek, args, mc.mcDataDir);
        String key = WaitHistory.key(args);
        LogTail tail = !args.containsKey("log") ? null
            : new LogTail(
                LogReader.liveLogs(mc.mcDataDir),
                CommonCommands.pattern(args, "log", 0),
                Boolean.TRUE.equals(args.get("log-from-start")));
        FileWait file = CommonCommands.fileWait(args);
        Condition condition = tail != null ? tail::poll : file != null ? file::poll : condition(args);
        // Waits for something the player or a command set going stop when that threw. Loading a world logs all sorts.
        boolean guardByDefault = !args.containsKey("ready") && !args.containsKey("world") && !args.containsKey("ticks");
        WaitGuard guard = CommonCommands.guard(mc.mcDataDir, args, guardByDefault);
        long stuckMs = CommonCommands.stuckMs(args);
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        long started = System.currentTimeMillis();
        String description = Json.write(args);
        return (Deferred) phase -> {
            if (phase != Phase.RENDER_START && phase != Phase.CLIENT_END) return null;
            if (condition.holds()) {
                Map<String, Object> out = map("matched", Boolean.TRUE);
                long waited = System.currentTimeMillis() - started;
                out.put("waitedMs", waited);
                // A wait that held straight away says nothing about how long the thing takes.
                if (waited > 100) WaitHistory.record(mc.mcDataDir, key, waited);
                out.put("screen", screenName());
                if (tail != null) out.put("line", tail.matched());
                if (file != null) out.putAll(file.result(intArg(args, "show")));
                return out;
            }
            CommonCommands.failIfGuarded(guard, System.currentTimeMillis() - started);
            if (file != null) CommonCommands.failIfFileStuck(file, stuckMs);
            if (System.currentTimeMillis() > deadline) {
                throw new CommandException(
                    "timeout",
                    "condition never held: " + description
                        + (file != null ? ", " + file.describe() : ", the open screen is " + screenName())
                        + WaitHistory.hint(mc.mcDataDir, key)
                        + eventHint(args),
                    file != null ? map("resume", file.resume()) : null);
            }
            return null;
        };
    }

    private Condition condition(Map<String, Object> args) {
        if (args.containsKey("ready")) {
            // The client thread only starts pumping once loading is over, so all that's left is the first screen.
            return () -> mc.currentScreen != null || mc.theWorld != null;
        }
        if (args.containsKey("screen")) {
            String wanted = (String) args.get("screen");
            return () -> screenMatches(wanted);
        }
        if (args.containsKey("world")) {
            boolean wanted = (Boolean) args.get("world");
            return () -> (mc.theWorld != null && mc.thePlayer != null) == wanted;
        }
        if (args.containsKey("ticks")) {
            long target = runtime.clientTicks() + (Long) args.get("ticks");
            return () -> runtime.clientTicks() >= target;
        }
        if (args.containsKey("event")) {
            String type = (String) args.get("event");
            // since is a number for file waits (epoch ms), so it arrives as a Double
            long since = args.containsKey("since") ? runtime.events.fromCursor(((Number) args.get("since")).longValue())
                : runtime.events.head();
            return () -> runtime.events.any(type, since);
        }
        String wanted = (String) args.get("item");
        if (!args.containsKey("slot")) throw new CommandException("bad_args", "item needs slot as well");
        int index = intArg(args, "slot");
        return () -> {
            if (!(mc.currentScreen instanceof GuiContainer)) return false;
            List<?> slots = ((GuiContainer) mc.currentScreen).inventorySlots.inventorySlots;
            if (index < 0 || index >= slots.size()) return false;
            ItemStack stack = ((Slot) slots.get(index)).getStack();
            return stack != null && wanted.equals(
                GameData.getItemRegistry()
                    .getNameForObject(stack.getItem()));
        };
    }

    private boolean screenMatches(String wanted) {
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

    // ---- screenshot ----

    private static final int HOVER_SETTLE_FRAMES = 4;

    private static int[] hoverPoint(String arg) {
        if (arg == null) return null;
        String[] parts = arg.split(",");
        try {
            if (parts.length == 2)
                return new int[] { Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()) };
        } catch (NumberFormatException ignored) {}
        throw new CommandException("bad_args", "hover wants x,y in GUI pixels, got " + arg);
    }

    private Object screenshot(Map<String, Object> args) {
        String name = (String) args.get("name");
        if (name == null) name = "marionette-" + CommonCommands.uniqueStamp();
        if (!SAFE_NAME.matcher(name)
            .matches()) throw new CommandException("bad_args", "bad screenshot name: " + name);
        String fileName = name + ".png";
        File file = new File(new File(mc.mcDataDir, "screenshots"), fileName);
        boolean clean = Boolean.TRUE.equals(args.get("clean"));
        String diffName = (String) args.get("diff");
        File against = null;
        if (diffName != null) {
            if (!SAFE_NAME.matcher(diffName)
                .matches()) throw new CommandException("bad_args", "bad screenshot name: " + diffName);
            against = new File(new File(mc.mcDataDir, "screenshots"), diffName + ".png");
            if (against.equals(file))
                throw new CommandException("bad_args", "diff against a different name than this shot's");
            if (!against.isFile()) throw new CommandException("not_found", "no earlier screenshot at " + against);
        }
        final File againstFile = against;
        final int[] hover = hoverPoint((String) args.get("hover"));
        PixelCount.Spec counting;
        try {
            counting = PixelCount.spec(args);
        } catch (IllegalArgumentException e) {
            throw new CommandException("bad_args", e.getMessage());
        }
        return new Deferred() {

            private boolean saved;
            private int waited;
            private int settleFrames = clean ? 2 : 0;
            private boolean hudWasHidden;
            private boolean hudChanged;
            private String screen;
            private boolean hovering;
            // The first frames after a move can still draw the mouse where it was.
            private int hoverFrames = HOVER_SETTLE_FRAMES;

            private void restoreHud() {
                if (!hudChanged) return;
                hudChanged = false;
                mc.gameSettings.hideGUI = hudWasHidden;
            }

            private void stopHovering() {
                if (!hovering) return;
                hovering = false;
                runtime.input.release(this);
            }

            @Override
            public void cancel() {
                restoreHud();
                stopHovering();
            }

            @Override
            public Object poll(Phase phase) {
                if (hover != null && !hovering && !saved) {
                    if (phase != Phase.RENDER_START || !runtime.input.acquire(this)) return null;
                    if (mc.currentScreen == null) throw new CommandException("no_screen", "hover needs an open screen");
                    hovering = true;
                    runtime.input.pin(rawX(hover[0]), rawY(hover[1]));
                    return null;
                }
                if (phase != Phase.RENDER_END) return null;
                if (hovering && hoverFrames > 0) {
                    hoverFrames--;
                    return null;
                }
                if (clean && !saved && settleFrames > 0) {
                    if (!hudChanged) {
                        hudChanged = true;
                        hudWasHidden = mc.gameSettings.hideGUI;
                        mc.gameSettings.hideGUI = true;
                    }
                    settleFrames--;
                    return null;
                }
                if (!saved) {
                    saved = true;
                    screen = screenName();
                    file.delete();
                    ScreenShotHelper
                        .saveScreenshot(mc.mcDataDir, fileName, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                    restoreHud();
                    stopHovering();
                    runtime.event("screenshot", map("path", file.getAbsolutePath()));
                }
                if (!file.isFile() || file.length() == 0) {
                    // Some packs write screenshots on another thread.
                    if (++waited > 600) throw new CommandException("failed", "no screenshot file appeared: " + file);
                    return null;
                }
                Map<String, Object> out = map("path", file.getAbsolutePath());
                out.put("width", (long) mc.displayWidth);
                out.put("height", (long) mc.displayHeight);
                out.put("bytes", file.length());
                out.put("screen", screen);
                // A chat or menu left open by accident spoils a whole batch of comparison shots.
                if (screen != null) out.put("warning", screen + " was open, so it's in the shot");
                if (counting != null) {
                    java.awt.image.BufferedImage image;
                    try {
                        image = javax.imageio.ImageIO.read(file);
                    } catch (java.io.IOException e) {
                        image = null;
                    }
                    // Written on another thread in some packs, so a half written file reads as broken. Try again.
                    if (image == null) {
                        if (++waited > 600) throw new CommandException("failed", "could not read the screenshot back");
                        return null;
                    }
                    try {
                        out.put("count", PixelCount.count(image, counting));
                    } catch (IllegalArgumentException e) {
                        throw new CommandException("bad_args", e.getMessage());
                    }
                }
                if (againstFile != null) {
                    java.awt.image.BufferedImage now;
                    java.awt.image.BufferedImage before;
                    try {
                        now = javax.imageio.ImageIO.read(file);
                        before = javax.imageio.ImageIO.read(againstFile);
                    } catch (java.io.IOException e) {
                        now = null;
                        before = null;
                    }
                    if (now == null) {
                        if (++waited > 600) throw new CommandException("failed", "could not read the screenshot back");
                        return null;
                    }
                    if (before == null) throw new CommandException("failed", "could not read " + againstFile);
                    boolean sameSize = now.getWidth() == before.getWidth() && now.getHeight() == before.getHeight();
                    java.awt.image.BufferedImage marked = sameSize
                        ? new java.awt.image.BufferedImage(
                            now.getWidth(),
                            now.getHeight(),
                            java.awt.image.BufferedImage.TYPE_INT_RGB)
                        : null;
                    Map<String, Object> diff = ImageDiff.compare(
                        now,
                        before,
                        intArg(args, "tolerance"),
                        marked,
                        ImageDiff.boxes((String) args.get("ignore"), "ignore"),
                        args.get("diff-region") == null ? null
                            : ImageDiff.boxes((String) args.get("diff-region"), "diff-region")
                                .get(0));
                    diff.put("against", againstFile.getAbsolutePath());
                    if (marked != null && !Boolean.TRUE.equals(diff.get("same"))) {
                        File image = new File(file.getParentFile(), fileName.replace(".png", "-diff.png"));
                        try {
                            javax.imageio.ImageIO.write(marked, "png", image);
                            diff.put("image", image.getAbsolutePath());
                        } catch (java.io.IOException e) {
                            diff.put("imageError", e.toString());
                        }
                    }
                    out.put("diff", diff);
                }
                return out;
            }
        };
    }

    // ---- input ----

    private static int mouseButton(String name) {
        switch (name) {
            case "right":
                return 1;
            case "middle":
                return 2;
            default:
                return BUTTON_LEFT;
        }
    }

    private Object clickSlot(Map<String, Object> args) {
        GuiContainer gui = container();
        int index = intArg(args, "slot");
        Slot target = slot(gui, index);
        return new ClickTask(
            gui,
            target,
            slotGuiX(gui, target),
            slotGuiY(gui, target),
            mouseButton((String) args.get("button")),
            (Boolean) args.get("shift"),
            intArg(args, "settle-ticks")).with(args);
    }

    /** How long click-at --text waits for a greyed-out button, such as Respawn for its first second, to light up. */
    private static final long DISABLED_BUTTON_GRACE_MS = 2000;

    private Object clickAt(Map<String, Object> args) throws IllegalAccessException {
        if (mc.currentScreen == null) {
            throw new CommandException("no_screen", "click-at needs an open screen");
        }
        if (args.containsKey("text")) {
            try {
                buttonLabelled((String) args.get("text"));
            } catch (CommandException e) {
                if (!"button_disabled".equals(e.code)) throw e;
                return waitForButton(args);
            }
        }
        return clickNow(args);
    }

    /** click-at --text once the button lights up, or button_disabled when it stays grey past the grace. */
    private Deferred waitForButton(Map<String, Object> args) {
        GuiScreen screen = mc.currentScreen;
        long until = System.currentTimeMillis() + DISABLED_BUTTON_GRACE_MS;
        return new Deferred() {

            private Deferred click;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (click != null) return click.poll(phase);
                if (phase != Phase.RENDER_START) return null;
                if (mc.currentScreen != screen) {
                    throw new CommandException("screen_changed", "the screen changed while the button was greyed out");
                }
                try {
                    buttonLabelled((String) args.get("text"));
                } catch (CommandException e) {
                    if ("button_disabled".equals(e.code) && System.currentTimeMillis() < until) return null;
                    throw e;
                }
                Object started = clickNow(args);
                if (!(started instanceof Deferred)) return started;
                click = (Deferred) started;
                return null;
            }

            @Override
            public void cancel() {
                if (click != null) click.cancel();
            }
        };
    }

    private Object clickNow(Map<String, Object> args) throws IllegalAccessException {
        int x, y;
        if (args.containsKey("text")) {
            GuiButton button = buttonLabelled((String) args.get("text"));
            x = button.xPosition + ReflectNames.BUTTON_WIDTH.getInt(button) / 2;
            y = button.yPosition + ReflectNames.BUTTON_HEIGHT.getInt(button) / 2;
        } else {
            if (!args.containsKey("x") || !args.containsKey("y")) {
                throw new CommandException("bad_args", "click-at needs x and y, or text");
            }
            x = intArg(args, "x");
            y = intArg(args, "y");
            GuiScreen screen = mc.currentScreen;
            if (screen != null && (x < 0 || y < 0 || x >= screen.width || y >= screen.height)) {
                // A real mouse can't be there, and in a container a click outside it drops the held stack
                throw new CommandException(
                    "bad_args",
                    "x " + x
                        + ", y "
                        + y
                        + " is off the screen, which is "
                        + screen.width
                        + " by "
                        + screen.height
                        + " GUI pixels");
            }
        }
        return expectScreen(
            new ClickTask(
                mc.currentScreen,
                null,
                x,
                y,
                mouseButton((String) args.get("button")),
                (Boolean) args.get("shift"),
                intArg(args, "settle-ticks"),
                Boolean.TRUE.equals(args.get("double")) ? 2 : 1,
                Boolean.TRUE.equals(args.get("quick"))).with(args),
            args);
    }

    /** A button label to match on: no colour codes, lower case, and no trailing dots as in Options... */
    private static String label(String text) {
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(text)
            .trim()
            .toLowerCase();
        while (plain.endsWith(".") || plain.endsWith("\u2026")) plain = plain.substring(0, plain.length() - 1)
            .trim();
        return plain;
    }

    /**
     * The visible button whose label is this text, ignoring case and colour codes. A label that only contains the text
     * counts when no label matches whole and only one contains it.
     */
    private GuiButton buttonLabelled(String text) throws IllegalAccessException {
        String want = label(text);
        List<GuiButton> whole = new ArrayList<>();
        List<GuiButton> part = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (GuiButton button : (List<GuiButton>) ReflectNames.BUTTON_LIST.get(mc.currentScreen)) {
            if (!button.visible || button.displayString == null) continue;
            labels.add(
                EnumChatFormatting.getTextWithoutFormattingCodes(button.displayString)
                    .trim());
            String label = label(button.displayString);
            if (label.equals(want)) whole.add(button);
            else if (label.contains(want)) part.add(button);
        }
        List<GuiButton> found = whole.isEmpty() ? part : whole;
        if (found.isEmpty()) {
            throw new CommandException(
                "no_button",
                "no button on " + screenName() + " says " + text + ", its buttons say " + labels,
                map("buttons", labels));
        }
        if (found.size() > 1) {
            List<String> which = new ArrayList<>();
            for (GuiButton button : found)
                which.add(button.displayString + " at " + button.xPosition + "," + button.yPosition);
            throw new CommandException(
                "ambiguous",
                found.size() + " buttons say " + text + ": " + which + ". Click one with --x and --y",
                map("buttons", which));
        }
        GuiButton button = found.get(0);
        if (!button.enabled) {
            throw new CommandException("button_disabled", "the " + button.displayString + " button is greyed out");
        }
        return button;
    }

    private Object drag(Map<String, Object> args) {
        GuiScreen screen = mc.currentScreen;
        if (screen == null) throw new CommandException("no_screen", "drag needs an open screen");
        int fromX = intArg(args, "x");
        int fromY = intArg(args, "y");
        int toX = intArg(args, "x2");
        int toY = intArg(args, "y2");
        int button = mouseButton((String) args.get("button"));
        int steps = intArg(args, "steps");
        int settleTicks = intArg(args, "settle-ticks");
        return new Deferred() {

            private int stage;
            private int frames;
            private int step;
            private long waitUntilTick;
            private String screenBefore;
            private GuiScreen dragging;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START) return null;
                long tick = runtime.clientTicks();
                if (stage >= 1 && stage <= 2 && mc.currentScreen != dragging) {
                    // With no screen a held left button breaks blocks, so stop rather than drag on in the world. The
                    // throw cancels the job, which lets the button go.
                    throw new CommandException(
                        "screen_changed",
                        "the screen changed mid-drag, from " + screenBefore + " to " + screenName());
                }
                switch (stage) {
                    case 0:
                        if (!runtime.input.acquire(this)) return null;
                        screenBefore = screenName();
                        dragging = mc.currentScreen;
                        runtime.input.pin(rawX(fromX), rawY(fromY));
                        stage = 1;
                        return null;
                    case 1:
                        // A frame with the mouse there first, so hover state is right when the press lands
                        if (++frames < 2) return null;
                        runtime.input.button(button, true);
                        runtime.input.holdButton(button);
                        // The press is only read on the next tick, moving before then would start somewhere else
                        waitUntilTick = tick + 1;
                        stage = 2;
                        return null;
                    case 2:
                        if (tick < waitUntilTick) return null;
                        // One step a frame, the way a hand moves the mouse. Screens that follow it per frame or per
                        // tick both see it go the whole way.
                        step++;
                        int x = fromX + (toX - fromX) * step / steps;
                        int y = fromY + (toY - fromY) * step / steps;
                        runtime.input.pin(rawX(x), rawY(y));
                        if (step < steps) return null;
                        waitUntilTick = tick + 1;
                        stage = 3;
                        return null;
                    case 3:
                        if (tick < waitUntilTick) return null;
                        runtime.input.button(button, false);
                        runtime.input.releaseButton(button);
                        waitUntilTick = tick + 1;
                        stage = 4;
                        return null;
                    case 4:
                        if (tick < waitUntilTick) return null;
                        runtime.input.release(this);
                        waitUntilTick = tick + settleTicks;
                        stage = 5;
                        return null;
                    default:
                        if (tick < waitUntilTick) return null;
                        Map<String, Object> out = map();
                        out.put("from", Arrays.asList((long) fromX, (long) fromY));
                        out.put("to", Arrays.asList((long) toX, (long) toY));
                        out.put("button", (long) button);
                        out.put("steps", (long) steps);
                        out.put("screenBefore", screenBefore);
                        out.put("screenAfter", screenName());
                        runtime.event("drag", out);
                        return out;
                }
            }

            @Override
            public void cancel() {
                // release lets the button go with its up event, releaseButton first would skip that
                runtime.input.release(this);
            }
        };
    }

    private Object clickList(Map<String, Object> args) throws IllegalAccessException {
        GuiScreen screen = mc.currentScreen;
        if (screen == null) throw new CommandException("no_screen", "click-list needs an open screen");
        List<GuiSlot> lists = guiSlots(screen);
        int which = intArg(args, "list");
        if (which >= lists.size()) {
            throw new CommandException(
                "not_found",
                screenName() + " has " + lists.size() + " scrolling list" + (lists.size() == 1 ? "" : "s"));
        }
        GuiSlot slot = lists.get(which);
        int index = intArg(args, "index");
        int size = slotSize(slot);
        if (index >= size)
            throw new CommandException("bad_args", "row " + index + " is out of range, the list has " + size);
        int y = rowY(slot, index);
        if (!rowVisible(slot, y)) {
            // What the scroll buttons and wheel end up doing, done in one go
            slot.scrollBy(y - (slot.top + slot.bottom) / 2);
            y = rowY(slot, index);
            if (!rowVisible(slot, y))
                throw new CommandException("failed", "could not scroll row " + index + " into view");
        }
        Long selectedBefore = selectedRow(slot);
        List<String> names = rowLabels(slot, size);
        ClickTask click = new ClickTask(
            screen,
            null,
            rowX(slot),
            y,
            BUTTON_LEFT,
            false,
            intArg(args, "settle-ticks"),
            Boolean.TRUE.equals(args.get("double")) ? 2 : 1);
        return new Deferred() {

            @Override
            public Object poll(Phase phase) throws Exception {
                Object result = click.poll(phase);
                if (result == null) return null;
                Map<String, Object> out = map("index", (long) index);
                if (names != null) out.put("label", names.get(index));
                out.put("selectedBefore", selectedBefore);
                if (mc.currentScreen == screen) out.put("selectedAfter", selectedRow(slot));
                out.put("click", result);
                return out;
            }

            @Override
            public void cancel() {
                click.cancel();
            }
        };
    }

    private Object scroll(Map<String, Object> args) throws IllegalAccessException {
        int amount = intArg(args, "amount");
        if (amount == 0) throw new CommandException("bad_args", "amount can't be 0");
        if (args.containsKey("x") != args.containsKey("y"))
            throw new CommandException("bad_args", "x and y go together");
        boolean at = args.containsKey("x");
        GuiScreen screen = mc.currentScreen;
        if (at && screen == null) throw new CommandException("no_screen", "x and y need an open screen");
        if (screen == null && mc.thePlayer == null) throw new CommandException("no_screen", "nothing to scroll");
        int guiX = at ? intArg(args, "x") : 0;
        int guiY = at ? intArg(args, "y") : 0;
        int settleTicks = intArg(args, "settle-ticks");
        List<GuiSlot> lists = screen == null ? new ArrayList<>() : guiSlots(screen);
        return new Deferred() {

            private int stage;
            private int frames;
            private int sent;
            private long waitUntil;
            private final List<Object> scrolledBefore = new ArrayList<>();
            private Long hotbarBefore;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START) return null;
                switch (stage) {
                    case 0:
                        if (!runtime.input.acquire(this)) return null;
                        if (mc.currentScreen != screen)
                            throw new CommandException("screen_changed", "the screen changed");
                        for (GuiSlot slot : lists) scrolledBefore.add((long) slot.getAmountScrolled());
                        if (screen == null) hotbarBefore = (long) mc.thePlayer.inventory.currentItem;
                        if (at) runtime.input.pin(rawX(guiX), rawY(guiY));
                        stage = 1;
                        return null;
                    case 1:
                        // A frame with the mouse there first, GuiSlot only scrolls when the mouse is over it
                        if (++frames < 2) return null;
                        stage = 2;
                        return null;
                    case 2:
                        // One notch a frame, the same as spinning a real wheel
                        runtime.input.wheel(amount);
                        if (++sent < Math.abs(amount)) return null;
                        waitUntil = runtime.clientTicks() + Math.max(1, settleTicks);
                        stage = 3;
                        return null;
                    default:
                        if (runtime.clientTicks() < waitUntil) return null;
                        runtime.input.release(this);
                        Map<String, Object> out = map("amount", (long) amount);
                        if (at) {
                            out.put("x", (long) guiX);
                            out.put("y", (long) guiY);
                        }
                        out.put("screen", screenName());
                        if (hotbarBefore != null && mc.thePlayer != null) {
                            out.put("hotbarBefore", hotbarBefore);
                            out.put("hotbarAfter", (long) mc.thePlayer.inventory.currentItem);
                        }
                        if (!lists.isEmpty()) {
                            List<Object> views = new ArrayList<>();
                            for (int i = 0; i < lists.size(); i++) {
                                Map<String, Object> view = map("list", (long) i);
                                view.put("scrolledBefore", scrolledBefore.get(i));
                                view.put(
                                    "scrolledAfter",
                                    (long) lists.get(i)
                                        .getAmountScrolled());
                                views.add(view);
                            }
                            out.put("lists", views);
                        }
                        runtime.event("scroll", out);
                        return out;
                }
            }

            @Override
            public void cancel() {
                runtime.input.release(this);
            }
        };
    }

    // ---- multiplayer and language ----

    private Object connect(Map<String, Object> args) {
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
    private static void joinServer(GuiScreen menu, String address) {
        FMLClientHandler.instance()
            .connectToServer(new GuiMultiplayer(menu), new ServerData("Marionette", address));
    }

    private Object pollConnect(Phase phase, String address, long started, long deadline) {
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
    private boolean cancelConnecting() {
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

    /** For an event wait that timed out: the types this run has recorded, so a misspelled one shows. */
    private String eventHint(Map<String, Object> args) {
        Object type = args.get("event");
        if (type == null) return "";
        java.util.Set<String> seen = runtime.events.types();
        if (seen.contains(type)) return "";
        return ". No " + type + " event has been recorded this run, the types seen are " + seen;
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

    private Object language(Map<String, Object> args) {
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

    private Object chatPrint(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        IChatComponent component;
        try {
            component = IChatComponent.Serializer.func_150699_a((String) args.get("json"));
        } catch (RuntimeException e) {
            throw new CommandException("bad_args", "could not read the component: " + e);
        }
        if (component == null) throw new CommandException("bad_args", "the JSON made no component");
        Map<String, Object> out = map();
        out.put(
            "class",
            component.getClass()
                .getName());
        if (Boolean.TRUE.equals(args.get("client-click"))) {
            final String text = component.getUnformattedText();
            try {
                Object click = Class.forName("com.gtnewhorizon.gtnhlib.chat.ClientClickEvent")
                    .getConstructor(Runnable.class)
                    .newInstance((Runnable) () -> runtime.event("client_click", map("text", text)));
                component.getChatStyle()
                    .setChatClickEvent((net.minecraft.event.ClickEvent) click);
                out.put("clientClick", Boolean.TRUE);
            } catch (ReflectiveOperationException e) {
                throw new CommandException("no_client_click", "this GTNHLib has no ClientClickEvent");
            }
        }
        mc.ingameGUI.getChatGUI()
            .printChatMessage(component);
        out.put("formatted", component.getFormattedText());
        out.put("text", component.getUnformattedText());
        return out;
    }

    private Object chatClick(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        Pattern pattern;
        try {
            pattern = Pattern.compile((String) args.get("text"));
        } catch (PatternSyntaxException e) {
            throw new CommandException("bad_args", "bad text regex: " + e.getDescription());
        }
        // Chat only reports the component under a point while it's open
        if (!(mc.currentScreen instanceof GuiChat)) mc.displayGuiScreen(new GuiChat());
        int nth = intArg(args, "nth");
        int button = mouseButton((String) args.get("button"));
        int settleTicks = intArg(args, "settle-ticks");
        return new Deferred() {

            private int frames;
            private ClickTask click;
            private Map<String, Object> found;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (click == null) {
                    if (phase != Phase.RENDER_START || ++frames < 3) return null;
                    found = findChatText(pattern, nth);
                    int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
                    click = new ClickTask(
                        mc.currentScreen,
                        null,
                        ((Number) found.get("rawX")).intValue() / scale,
                        (mc.displayHeight - ((Number) found.get("rawY")).intValue()) / scale,
                        button,
                        false,
                        settleTicks);
                }
                Object result = click.poll(phase);
                if (result == null) return null;
                found.put("click", result);
                return found;
            }

            @Override
            public void cancel() {
                if (click != null) click.cancel();
            }
        };
    }

    /**
     * Scans the open chat for clickable text, newest first. The chat box only knows raw window pixels and hands back
     * one
     * fragment per bit of formatting, and a wrapped message is split over several lines, so this matches one fragment.
     */
    private Map<String, Object> findChatText(Pattern pattern, int nth) {
        GuiNewChat chat = mc.ingameGUI.getChatGUI();
        int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        // By chat row and text, each hit test hands back a fresh object
        Set<String> seen = new HashSet<>();
        int rowHeight = scale * 9;
        List<String> clickable = new ArrayList<>();
        int matched = 0;
        for (int rawY = 0; rawY < mc.displayHeight; rawY += scale) {
            for (int rawX = 0; rawX < mc.displayWidth; rawX += scale) {
                IChatComponent component = chat.func_146236_a(rawX, rawY);
                if (component == null) continue;
                ClickEvent event = component.getChatStyle()
                    .getChatClickEvent();
                if (event == null) continue;
                String text = EnumChatFormatting.getTextWithoutFormattingCodes(component.getUnformattedTextForChat());
                if (!seen.add(rawY / rowHeight + "|" + text)) continue;
                clickable.add(text);
                if (!pattern.matcher(text)
                    .find() || matched++ < nth) continue;

                // The first pixel hit is the fragment's bottom left, a pixel lost in the GUI round trip would miss it.
                // Aim
                // for the middle
                int endX = rawX;
                while (endX + scale < mc.displayWidth && component.equals(chat.func_146236_a(endX + scale, rawY))) {
                    endX += scale;
                }
                int aimX = (rawX + endX) / 2;
                int topY = rawY;
                while (topY + scale < mc.displayHeight && component.equals(chat.func_146236_a(aimX, topY + scale))) {
                    topY += scale;
                }
                int aimY = (rawY + topY) / 2;

                Map<String, Object> out = map("text", text);
                out.put(
                    "action",
                    event.getAction() == null ? null
                        : event.getAction()
                            .name());
                out.put("value", event.getValue());
                out.put("rawX", (long) aimX);
                out.put("rawY", (long) aimY);
                return out;
            }
        }
        throw new CommandException(
            "not_found",
            "no clickable chat text matching " + pattern + ". Clickable right now: " + clickable);
    }

    private final class ClickTask implements Deferred {

        private final GuiScreen screen;
        private final Slot target;
        private final int guiX;
        private final int guiY;
        private final int button;
        private final boolean shift;
        private final int settleTicks;
        private final int clicks;
        /** Down and up in the same frame, so one tick reads both. */
        private final boolean quick;
        private final List<String> withNames = new ArrayList<>();
        private final List<Integer> withCodes = new ArrayList<>();
        private int clicksDone;
        private int stage;
        private long waitUntilTick;
        private int frames;
        private Map<Integer, String> before;
        private Object heldBefore;
        private Object slotBefore;
        private String screenBefore;

        ClickTask(GuiScreen screen, Slot target, int guiX, int guiY, int button, boolean shift, int settleTicks) {
            this(screen, target, guiX, guiY, button, shift, settleTicks, 1);
        }

        ClickTask(GuiScreen screen, Slot target, int guiX, int guiY, int button, boolean shift, int settleTicks,
            int clicks) {
            this(screen, target, guiX, guiY, button, shift, settleTicks, clicks, false);
        }

        ClickTask(GuiScreen screen, Slot target, int guiX, int guiY, int button, boolean shift, int settleTicks,
            int clicks, boolean quick) {
            this.screen = screen;
            this.target = target;
            this.guiX = guiX;
            this.guiY = guiY;
            this.button = button;
            this.shift = shift;
            this.settleTicks = settleTicks;
            this.clicks = clicks;
            this.quick = quick;
        }

        /** Holds the command's --with keys during the click. release lets go of them. */
        ClickTask with(Map<String, Object> args) {
            parseWith(args, withNames, withCodes);
            return this;
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (phase != Phase.RENDER_START) return null;
            long tick = runtime.clientTicks();
            switch (stage) {
                case 0:
                    if (!runtime.input.acquire(this)) return null;
                    if (mc.currentScreen != screen) throw new CommandException("screen_changed", "the screen closed");
                    screenBefore = screenName();
                    if (target != null) {
                        before = slotSnapshot();
                        heldBefore = item(mc.thePlayer.inventory.getItemStack());
                        slotBefore = item(target.getStack());
                    }
                    if (shift) runtime.input.hold(LSHIFT);
                    for (int code : withCodes) runtime.input.hold(code);
                    runtime.input.pin(rawX(guiX), rawY(guiY));
                    stage = 1;
                    return null;
                case 1:
                    // Let a frame draw with the mouse there first, things like NEI update their hover state in draw.
                    if (++frames < 2) return null;
                    if (quick) {
                        // Both go in before the next tick reads the queue, and the button never shows as held
                        runtime.input.button(button, true);
                        runtime.input.button(button, false);
                        waitUntilTick = tick + 1;
                        stage = 3;
                        return null;
                    }
                    // Held as well as sent, GuiSlot lists poll Mouse.isButtonDown in drawScreen and ignore the event
                    runtime.input.button(button, true);
                    runtime.input.holdButton(button);
                    waitUntilTick = tick + 1;
                    stage = 2;
                    return null;
                case 2:
                    if (tick < waitUntilTick) return null;
                    runtime.input.button(button, false);
                    runtime.input.releaseButton(button);
                    waitUntilTick = tick + 1;
                    stage = 3;
                    return null;
                case 3:
                    // The frame that released already drew with the button up, which is all a double click needs
                    if (++clicksDone < clicks) {
                        stage = 1;
                        return null;
                    }
                    if (tick < waitUntilTick) return null;
                    waitUntilTick = tick + settleTicks;
                    runtime.input.release(this);
                    stage = 4;
                    return null;
                default:
                    if (tick < waitUntilTick) return null;
                    return finish();
            }
        }

        private Object finish() {
            Map<String, Object> out = map();
            out.put("x", (long) guiX);
            out.put("y", (long) guiY);
            out.put("button", (long) button);
            out.put("shift", shift);
            if (!withNames.isEmpty()) out.put("with", withNames);
            if (clicks > 1) out.put("clicks", (long) clicks);
            out.put("screenBefore", screenBefore);
            out.put("screenAfter", screenName());
            if (target != null && mc.thePlayer != null) {
                out.put("slot", (long) target.slotNumber);
                out.put("slotBefore", slotBefore);
                out.put("slotAfter", item(target.getStack()));
                out.put("heldBefore", heldBefore);
                out.put("heldAfter", item(mc.thePlayer.inventory.getItemStack()));
                if (mc.currentScreen == screen) out.put("changed", changedSlots());
            }
            runtime.event("click", out);
            return out;
        }

        private Map<Integer, String> slotSnapshot() {
            Map<Integer, String> snapshot = new LinkedHashMap<>();
            List<?> slots = ((GuiContainer) screen).inventorySlots.inventorySlots;
            for (int i = 0; i < slots.size(); i++) {
                snapshot.put(i, Json.write(item(((Slot) slots.get(i)).getStack())));
            }
            return snapshot;
        }

        private List<Object> changedSlots() {
            List<Object> changed = new ArrayList<>();
            Map<Integer, String> after = slotSnapshot();
            List<?> slots = ((GuiContainer) screen).inventorySlots.inventorySlots;
            for (Map.Entry<Integer, String> entry : after.entrySet()) {
                if (!entry.getValue()
                    .equals(before.get(entry.getKey()))) {
                    Map<String, Object> json = map("slot", (long) entry.getKey());
                    json.put("item", item(((Slot) slots.get(entry.getKey())).getStack()));
                    changed.add(json);
                }
            }
            return changed;
        }

        @Override
        public void cancel() {
            runtime.input.release(this);
        }
    }

    private static char keyChar(int code) {
        String name = Keyboard.getKeyName(code);
        if (name != null && name.length() == 1) {
            return Character.toLowerCase(name.charAt(0));
        }
        return code == Keyboard.KEY_SPACE ? ' ' : '\0';
    }

    /**
     * Escape with no screen open opens the pause menu, and in singleplayer that stops the integrated server, so every
     * server command after it waits for nothing. Closing a screen is what a test nearly always means, so that's close.
     */
    private void refuseBareEscape(int code, Map<String, Object> args) {
        if (code != Keyboard.KEY_ESCAPE || mc.currentScreen != null || mc.theWorld == null) return;
        if (Boolean.TRUE.equals(args.get("allow-pause"))) return;
        throw new CommandException(
            "would_pause",
            "no screen is open, so Escape would open the pause menu, and in singleplayer that pauses the server."
                + " Use close to close a screen, or pass --allow-pause true to open the pause menu on purpose");
    }

    /** Closes the open screen with a real Escape, the way a player would. Does nothing when no screen is open. */
    private Object close(Map<String, Object> args) {
        if (mc.currentScreen == null) {
            Map<String, Object> out = map("closed", null);
            out.put("screen", null);
            return out;
        }
        String before = screenName();
        GuiScreen beforeScreen = mc.currentScreen;
        Map<String, Object> keyArgs = map("key", "ESCAPE");
        keyArgs.put("hold-ticks", 1L);
        Deferred press = (Deferred) key(keyArgs);
        return new Deferred() {

            @Override
            public Object poll(Phase phase) throws Exception {
                if (press.poll(phase) == null) return null;
                if (mc.currentScreen == beforeScreen) {
                    // The death screen and some mod screens ignore Escape. Saying "closed" here sent a caller on
                    // into commands that then failed against a screen it thought was gone.
                    throw new CommandException(
                        "not_closed",
                        before + " is still open, it ignores Escape"
                            + (beforeScreen instanceof net.minecraft.client.gui.GuiGameOver
                                ? ". The player is dead: marionette click-at --text Respawn"
                                : ". Click its own button to leave it (ui lists them)"));
                }
                Map<String, Object> out = map("closed", before);
                out.put("screen", screenName());
                return out;
            }

            @Override
            public void cancel() {
                press.cancel();
            }
        };
    }

    /** The keys in a command's --with, as upper case names and as codes in the same order. */
    private static void parseWith(Map<String, Object> args, List<String> names, List<Integer> codes) {
        if (!args.containsKey("with")) return;
        for (String part : ((String) args.get("with")).split(",")) {
            String modifier = part.trim()
                .toUpperCase(java.util.Locale.ROOT);
            if (modifier.isEmpty()) continue;
            int code = KeyNames.code(modifier);
            if (code == Keyboard.KEY_NONE) {
                throw new CommandException("bad_args", "unknown key in with: " + modifier);
            }
            names.add(modifier);
            codes.add(code);
        }
    }

    private Object key(Map<String, Object> args) {
        String name = ((String) args.get("key")).toUpperCase(java.util.Locale.ROOT);
        int code = KeyNames.code(name);
        if (code == Keyboard.KEY_NONE) throw new CommandException("bad_args", "unknown key: " + name);
        refuseBareEscape(code, args);
        int holdTicks = intArg(args, "hold-ticks");
        List<String> withNames = new ArrayList<>();
        List<Integer> withCodes = new ArrayList<>();
        parseWith(args, withNames, withCodes);
        return new Deferred() {

            private int stage = withCodes.isEmpty() ? 1 : 0;
            private long waitUntil;
            private boolean acquired;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START) return null;
                long tick = runtime.clientTicks();
                if (!acquired) {
                    if (!runtime.input.acquire(this)) return null;
                    acquired = true;
                }
                switch (stage) {
                    case 0:
                        // The held keys go down first and stay down, the way fingers on F3 or shift would.
                        for (int modifier : withCodes) {
                            runtime.input.key(modifier, '\0', true);
                            runtime.input.hold(modifier);
                        }
                        waitUntil = tick + 1;
                        stage = 1;
                        return null;
                    case 1:
                        if (tick < waitUntil) return null;
                        try {
                            // The screen can have closed since the command came in.
                            refuseBareEscape(code, args);
                        } catch (CommandException e) {
                            for (int i = withCodes.size() - 1; i >= 0; i--) {
                                runtime.input.unhold(withCodes.get(i));
                                runtime.input.key(withCodes.get(i), '\0', false);
                            }
                            runtime.input.release(this);
                            throw e;
                        }
                        runtime.input.key(code, keyChar(code), true);
                        // Down for isKeyDown as well as in the event, for the whole hold, like a real key. With only
                        // the event, sneak never read as held in a Java 17+ pack.
                        if (!withCodes.contains(code)) runtime.input.hold(code);
                        waitUntil = tick + holdTicks;
                        stage = 2;
                        return null;
                    case 2:
                        if (tick < waitUntil) return null;
                        if (!withCodes.contains(code)) runtime.input.unhold(code);
                        runtime.input.key(code, '\0', false);
                        waitUntil = tick + 1;
                        stage = 3;
                        return null;
                    case 3:
                        if (tick < waitUntil) return null;
                        for (int i = withCodes.size() - 1; i >= 0; i--) {
                            runtime.input.unhold(withCodes.get(i));
                            runtime.input.key(withCodes.get(i), '\0', false);
                        }
                        waitUntil = tick + 2;
                        stage = 4;
                        return null;
                    default:
                        if (tick < waitUntil) return null;
                        runtime.input.release(this);
                        Map<String, Object> out = map("key", name);
                        out.put("code", (long) code);
                        if (!withNames.isEmpty()) out.put("with", withNames);
                        out.put("screen", screenName());
                        return out;
                }
            }

            @Override
            public void cancel() {
                runtime.input.release(this);
            }
        };
    }

    private Object type(Map<String, Object> args) {
        String text = (String) args.get("text");
        return new Deferred() {

            private int position;
            private long waitUntil = -1;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START || !runtime.input.acquire(this)) return null;
                long tick = runtime.clientTicks();
                if (waitUntil >= 0 && tick < waitUntil) return null;
                if (position >= text.length()) {
                    runtime.input.release(this);
                    Map<String, Object> out = map("typed", (long) text.length());
                    // What the focused field holds now, so text that never landed shows instead of passing silently
                    try {
                        if (mc.currentScreen != null) {
                            for (Object field : textFields(mc.currentScreen)) {
                                Map<?, ?> view = (Map<?, ?>) field;
                                if (Boolean.TRUE.equals(view.get("focused"))) {
                                    out.put("fieldText", view.get("text"));
                                    break;
                                }
                            }
                        }
                    } catch (IllegalAccessException | RuntimeException e) {
                        // only a report, the typing is done
                    }
                    out.put("screen", screenName());
                    return out;
                }
                // LWJGL2's queue holds 50 events, so send a few characters per tick.
                int end = Math.min(text.length(), position + 8);
                for (; position < end; position++) {
                    char c = text.charAt(position);
                    int code = charKey(c);
                    runtime.input.key(code, c, true);
                    runtime.input.key(code, '\0', false);
                }
                waitUntil = tick + 1;
                return null;
            }

            @Override
            public void cancel() {
                runtime.input.release(this);
            }
        };
    }

    private static int charKey(char c) {
        if (Character.isLetterOrDigit(c) && c < 128) {
            return KeyNames.code(String.valueOf(Character.toUpperCase(c)));
        }
        switch (c) {
            case ' ':
                return Keyboard.KEY_SPACE;
            case '/':
                return Keyboard.KEY_SLASH;
            case '-':
                return Keyboard.KEY_MINUS;
            case '.':
                return Keyboard.KEY_PERIOD;
            case ':':
                return Keyboard.KEY_COLON;
            default:
                return Keyboard.KEY_NONE;
        }
    }

    private Object look(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        float yaw = mc.thePlayer.rotationYaw;
        float pitch = mc.thePlayer.rotationPitch;
        if (args.containsKey("x") || args.containsKey("y") || args.containsKey("z")) {
            if (!args.containsKey("x") || !args.containsKey("y") || !args.containsKey("z")) {
                throw new CommandException("bad_args", "x, y and z go together");
            }
            // From where the game's raytrace starts, which on a client is posY already.
            net.minecraft.util.Vec3 eye = mc.thePlayer.getPosition(1.0F);
            double dx = (Double) args.get("x") - eye.xCoord;
            double dy = (Double) args.get("y") - eye.yCoord;
            double dz = (Double) args.get("z") - eye.zCoord;
            yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        }
        if (args.containsKey("yaw")) yaw = Coordinates.yaw((Double) args.get("yaw"));
        if (args.containsKey("pitch")) pitch = ((Double) args.get("pitch")).floatValue();
        mc.thePlayer.rotationYaw = yaw;
        mc.thePlayer.prevRotationYaw = yaw;
        mc.thePlayer.rotationPitch = pitch;
        mc.thePlayer.prevRotationPitch = pitch;
        long waitUntil = runtime.clientTicks() + 2;
        float finalYaw = yaw;
        float finalPitch = pitch;
        return (Deferred) phase -> {
            if (phase != Phase.RENDER_END || runtime.clientTicks() < waitUntil) return null;
            Map<String, Object> out = map("yaw", (double) finalYaw);
            out.put("pitch", (double) finalPitch);
            out.put("target", target());
            return out;
        };
    }

    private final class WorldClickTask implements Deferred {

        private static final int WITH_SETTLE_TICKS = 4;
        /** Long enough for the slow ticks of a big pack that has only just loaded. */
        private static final double SETTLE_SECONDS = 30;

        private final int button;
        private final int holdTicks;
        /** The block to click, or null to click whatever the crosshair is on. */
        private final BlockAim aim;
        private final boolean move;
        private int stage;
        private long waitUntil;
        private boolean forcedFocus;
        private Map<String, Object> targetBefore;
        private Deferred moving;
        private double[] spot;
        private Map<String, Object> moved;
        private long arriveBy;
        private final List<String> withNames = new ArrayList<>();
        private final List<Integer> withCodes = new ArrayList<>();
        private boolean withHeld;
        /** Waits for the server to catch up before the click, null when there is nothing to wait for. */
        private Sync settling;
        private Object settledMs;

        WorldClickTask(int button, Map<String, Object> args) {
            if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
            if (mc.currentScreen != null)
                throw new CommandException("screen_open", "close " + screenName() + " first, with close");
            this.button = button;
            this.holdTicks = intArg(args, "ticks");
            boolean any = args.containsKey("x") || args.containsKey("y") || args.containsKey("z");
            if (any && !(args.containsKey("x") && args.containsKey("y") && args.containsKey("z"))) {
                throw new CommandException("bad_args", "x, y and z go together");
            }
            if (!any && (args.containsKey("side") || Boolean.TRUE.equals(args.get("move")))) {
                throw new CommandException("bad_args", "side and move need the block's x, y and z");
            }
            this.aim = any
                ? new BlockAim(
                    mc,
                    intArg(args, "x"),
                    intArg(args, "y"),
                    intArg(args, "z"),
                    BlockAim.side(args.get("side")))
                : null;
            this.move = Boolean.TRUE.equals(args.get("move"));
            parseWith(args, withNames, withCodes);
            // Another program may have changed a dedicated server, which this end can't know. A frozen or paused server
            // never answers, and tick-step wants the click queued before it.
            boolean wanted = Boolean.TRUE.equals(args.get("settle"))
                && (runtime.settling.needed() || !mc.isSingleplayer());
            if (wanted && !runtime.ticks.frozen() && !mc.isGamePaused())
                settling = new Sync(runtime, 1, SETTLE_SECONDS);
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (settling != null) {
                Map<String, Object> done = (Map<String, Object>) settling.poll(phase);
                if (done == null) return null;
                settling = null;
                settledMs = done.get("ms");
                // What came before can have opened one by now, and the click would go to it instead of the world
                if (mc.currentScreen != null) {
                    throw new CommandException("screen_open", "close " + screenName() + " first, with close");
                }
            }
            if (moving != null) {
                Object done = moving.poll(phase);
                if (done == null) return null;
                moving = null;
                moved = (Map<String, Object>) done;
                arriveBy = runtime.clientTicks() + 40;
            }
            if (phase != Phase.RENDER_START) return null;
            long tick = runtime.clientTicks();
            switch (stage) {
                case 0:
                    if (!runtime.input.acquire(this)) return null;
                    if (aim != null && !aimed(tick)) return null;
                    if (!withCodes.isEmpty() && !withHeld) {
                        // Let the server hear about the sneak before the click, then aim again from the lower eyes.
                        holdWith(true);
                        waitUntil = tick + WITH_SETTLE_TICKS;
                        return null;
                    }
                    if (tick < waitUntil) return null;
                    targetBefore = target();
                    // Holding attack only counts while the game thinks it has focus, and an agent's window often
                    // doesn't.
                    if (!mc.inGameHasFocus) {
                        forcedFocus = true;
                        mc.inGameHasFocus = true;
                    }
                    runtime.input.button(button, true);
                    waitUntil = tick + holdTicks;
                    stage = 1;
                    return null;
                case 1:
                    if (tick < waitUntil) return null;
                    runtime.input.button(button, false);
                    waitUntil = tick + 2;
                    stage = 2;
                    return null;
                default:
                    if (tick < waitUntil) return null;
                    cancel();
                    Map<String, Object> out = map("targetBefore", targetBefore);
                    out.put("targetAfter", target());
                    out.put("screen", screenName());
                    if (!withNames.isEmpty()) out.put("with", withNames);
                    if (settledMs != null) out.put("settledMs", settledMs);
                    if (moved != null)
                        out.put("movedTo", Arrays.asList(moved.get("x"), moved.get("y"), moved.get("z")));
                    runtime.event(button == 1 ? "use" : "attack", out);
                    return out;
            }
        }

        /**
         * Puts the crosshair on the block, moving the player first with --move when it can't be clicked from here.
         * False while a move is still under way. Throws wrong_target when it can't be done.
         */
        private boolean aimed(long tick) {
            if (spot != null) {
                if (moved == null) return false;
                boolean there = Math.abs(mc.thePlayer.posX - spot[0]) < 0.01
                    && Math.abs(mc.thePlayer.posY - spot[1]) < 0.01
                    && Math.abs(mc.thePlayer.posZ - spot[2]) < 0.01;
                if (!there && tick < arriveBy) return false;
            }
            Map<String, Object> miss = aim.aim();
            if (miss == null) return true;
            if (move && spot == null) {
                spot = aim.spot();
                if (spot != null) {
                    if (mc.thePlayer.capabilities.allowFlying && !mc.thePlayer.capabilities.isFlying) {
                        mc.thePlayer.capabilities.isFlying = true;
                        mc.thePlayer.sendPlayerAbilities();
                    }
                    Map<String, Object> to = map("x", spot[0]);
                    to.put("y", spot[1] - spot[3]);
                    to.put("z", spot[2]);
                    moving = (Deferred) teleport(to);
                    return false;
                }
                miss.put("reason", miss.get("reason") + ", and there is no free spot in reach with a clear view of it");
            }
            throw new CommandException("wrong_target", missMessage(miss), miss);
        }

        private String missMessage(Map<String, Object> miss) {
            String block = miss.get("block") + " at " + aim.x + " " + aim.y + " " + aim.z;
            if (aim.side >= 0) block = "the " + BlockAim.SIDES[aim.side] + " face of " + block;
            Object hit = miss.get("hit");
            String on = hit == null ? "nothing"
                : ((Map<?, ?>) hit).get("block") != null ? ((Map<?, ?>) hit).get("block") + " at "
                    + ((Map<?, ?>) hit).get("x")
                    + " "
                    + ((Map<?, ?>) hit).get("y")
                    + " "
                    + ((Map<?, ?>) hit).get("z")
                    + " ("
                    + ((Map<?, ?>) hit).get("side")
                    + ")" : "the entity " + ((Map<?, ?>) hit).get("name");
            String message = "can't put the crosshair on " + block + ", it lands on " + on + ": " + miss.get("reason");
            if ("out of reach".equals(miss.get("reason"))) {
                message += " (" + miss.get("distance") + " blocks, reach " + miss.get("reach") + ")";
            }
            return move ? message + ". Nothing was clicked"
                : message + ". Nothing was clicked, --move goes somewhere it can be";
        }

        private void holdWith(boolean down) {
            withHeld = down;
            for (int code : withCodes) {
                if (!down) runtime.input.unhold(code);
                runtime.input.key(code, '\0', down);
                if (down) runtime.input.hold(code);
            }
        }

        @Override
        public void cancel() {
            if (settling != null) {
                settling.cancel();
                settling = null;
            }
            if (moving != null) {
                moving.cancel();
                moving = null;
            }
            if (stage == 1) {
                // Given up on mid click: with no button up the player goes on mining or using for good
                runtime.input.button(button, false);
                stage = 2;
            }
            if (withHeld) holdWith(false);
            if (forcedFocus) {
                mc.inGameHasFocus = false;
                forcedFocus = false;
            }
            runtime.input.release(this);
        }
    }

    /**
     * --expect-screen: after the click, waits for that screen to open, failing early on a stack trace in the log, so a
     * use that opens nothing fails here and not at the next step.
     */
    private Deferred expectScreen(Deferred click, Map<String, Object> args) {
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

    /** What C01PacketChatMessage keeps of a message. */
    private static final int MAX_CHAT = 100;

    private Object chat(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        String text = (String) args.get("text");
        for (int i = 0; i < text.length(); i++) {
            // The server kicks the player for any of these, in singleplayer too
            if (!net.minecraft.util.ChatAllowedCharacters.isAllowedCharacter(text.charAt(i))) {
                throw new CommandException(
                    "bad_args",
                    "chat can't send "
                        + (text.charAt(i) == '\u00a7' ? "a section sign" : "character " + (int) text.charAt(i))
                        + ": the server would kick the player for it. command runs server commands with any text");
            }
        }
        if (text.length() > MAX_CHAT) {
            // The packet would cut it at 100 without a word
            throw new CommandException(
                "bad_args",
                "chat sends at most " + MAX_CHAT
                    + " characters, as the chat box does, and this is "
                    + text.length()
                    + ". command takes longer server commands");
        }
        boolean command = text.startsWith("/");
        // A command that throws logs the stack trace, which is what to show for it.
        WaitGuard guard = command ? CommonCommands.guard(mc.mcDataDir, args, true) : null;
        // The same steps GuiChat takes when you press enter.
        mc.ingameGUI.getChatGUI()
            .addToSentMessages(text);
        long cursor = runtime.events.head();
        int client = ClientCommandHandler.instance.executeCommand(mc.thePlayer, text);
        if (client == 0) {
            mc.thePlayer.sendChatMessage(text);
        }
        Map<String, Object> out = map("sent", Boolean.TRUE);
        if (client != 0) out.put("clientCommand", Boolean.TRUE);
        int replyTicks = intArg(args, "reply-ticks");
        if (replyTicks == 0) {
            if (client < 0) throw new CommandException("command_failed", "the client command " + text + " failed");
            return out;
        }
        long target = runtime.clientTicks() + replyTicks;
        return (Deferred) phase -> {
            if (phase != Phase.CLIENT_END || runtime.clientTicks() < target) return null;
            List<Object> replies = new ArrayList<>();
            String failure = null;
            for (Object event : (List<?>) runtime.events.read(cursor, 200, "chat")
                .get("events")) {
                Map<?, ?> data = (Map<?, ?>) ((Map<?, ?>) event).get("data");
                replies.add(data.get("text"));
                if (failure == null && data.get("commandError") != null) failure = (String) data.get("commandError");
            }
            out.put("replies", replies);
            if (!command) return out;
            Map<String, Object> detail = map("replies", replies);
            Map<String, Object> logged = guard.poll();
            if (logged != null && logged.get("problem") != null) detail.put("problem", logged.get("problem"));
            if (failure != null) {
                detail.put("key", failure);
                String code = ServerCommands.commandFailureCode(failure);
                throw new CommandException(code, text + " failed: " + String.join(" | ", strings(replies)), detail);
            }
            if (client < 0)
                throw new CommandException("command_failed", "the client command " + text + " failed", detail);
            if (logged != null) {
                throw new CommandException("command_failed", text + ": " + WaitGuard.describe(logged), detail);
            }
            return out;
        };
    }

    private static List<String> strings(List<Object> values) {
        List<String> out = new ArrayList<>();
        for (Object value : values) out.add(String.valueOf(value));
        return out;
    }

    private Object world(Map<String, Object> args) throws java.io.IOException {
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
    private Object leaveWorld(long timeoutMs) {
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

    private static boolean serverThreadAlive() {
        for (Thread thread : Thread.getAllStackTraces()
            .keySet()) {
            if ("Server thread".equals(thread.getName()) && thread.isAlive()) return true;
        }
        return false;
    }

    /** Open to LAN, minus the account check an offline dev client would fail. */
    private Object openToLan() {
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

    // ---- weather ----

    /** The server changes the world, then the client skips its own fade so the next frame already shows it. */
    @SuppressWarnings("unchecked")
    private Object weather(Map<String, Object> args) {
        Deferred fromServer = server("weather", args);
        String set = (String) args.get("set");
        return new Deferred() {

            private Map<String, Object> out;
            private long until;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (out == null) {
                    out = (Map<String, Object>) fromServer.poll(phase);
                    if (out == null) return null;
                    // The server's own rain flip sends a packet that restarts the client's fade, sometimes after
                    // this. Snapping again for a few ticks outlasts it.
                    until = runtime.clientTicks() + 10;
                    if (mc.theWorld != null && args.containsKey("time")) {
                        long now = mc.theWorld.getWorldTime();
                        mc.theWorld.setWorldTime(now - Math.floorMod(now, 24000L) + (Long) args.get("time"));
                    }
                }
                if (mc.theWorld == null) return out;
                if (set != null) snapClient(set);
                if (set != null && runtime.clientTicks() < until) return null;
                // What the sky draws with, rather than flags the client never gets told about.
                float rain = mc.theWorld.getRainStrength(1F);
                float thunder = mc.theWorld.getWeightedThunderStrength(1F);
                out.put("clientWeather", thunder > 0.9F ? "thunder" : rain > 0.2F ? "rain" : "clear");
                out.put("clientRainStrength", (double) rain);
                return out;
            }

            @Override
            public void cancel() {
                fromServer.cancel();
            }
        };
    }

    private void snapClient(String set) {
        boolean rain = !"clear".equals(set);
        boolean thunder = "thunder".equals(set);
        mc.theWorld.getWorldInfo()
            .setRaining(rain);
        mc.theWorld.getWorldInfo()
            .setThundering(thunder);
        Weather.snap(mc.theWorld, rain, thunder);
    }

    // ---- render ----

    private Object renderList(Map<String, Object> args) {
        if (mc.theWorld == null) throw new CommandException("no_world", "not in a world");
        if (RenderTrace.active) throw new CommandException("busy", "a render-list is already recording");
        Pattern filter = CommonCommands.pattern(args, "class", 0);
        Double radius = (Double) args.get("radius");
        boolean stacks = Boolean.TRUE.equals(args.get("stack"));
        int frames = intArg(args, "frames");
        int limit = intArg(args, "limit");
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        return new Deferred() {

            private boolean started;
            private int seen;

            @Override
            public Object poll(Phase phase) {
                // Whole frames only, from one frame's start to another's end.
                if (!started) {
                    if (phase != Phase.RENDER_START) return null;
                    RenderTrace.start(filter, radius, stacks);
                    started = true;
                    return null;
                }
                if (phase != Phase.RENDER_END) return null;
                if (++seen < frames) {
                    if (System.currentTimeMillis() > deadline) {
                        cancel();
                        throw new CommandException("timeout", "only " + seen + " frames were drawn");
                    }
                    return null;
                }
                RenderTrace.stop();
                return RenderTrace.result(seen, limit);
            }

            @Override
            public void cancel() {
                if (started) RenderTrace.stop();
            }
        };
    }

    private Object captureFrame(Map<String, Object> args) throws ReflectiveOperationException {
        String name = (String) args.get("name");
        if (name == null) name = "marionette-" + CommonCommands.uniqueStamp();
        if (!SAFE_NAME.matcher(name)
            .matches()) throw new CommandException("bad_args", "bad capture name: " + name);
        RenderDocCapture renderDoc = RenderDocCapture.get();
        int frames = intArg(args, "frames");
        File dir = new File(new File(mc.mcDataDir, "marionette"), "captures");
        int before = renderDoc.trigger(dir, name, frames);
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        return (Deferred) phase -> {
            if (phase != Phase.RENDER_END) return null;
            int now = renderDoc.count();
            if (now < before + frames) {
                if (System.currentTimeMillis() > deadline) {
                    throw new CommandException(
                        "timeout",
                        "RenderDoc made " + (now - before) + " of " + frames + " captures. Is the window minimised?");
                }
                return null;
            }
            Map<String, Object> out = map("paths", renderDoc.paths(before, now));
            out.put("frames", (long) frames);
            out.put("renderdoc", renderDoc.version);
            runtime.event("capture", out);
            return out;
        };
    }

    // ---- time ----

    private void requireSingleplayer() {
        if (!mc.isSingleplayer() || mc.theWorld == null) {
            throw new CommandException("needs_singleplayer", "tick control only works in a singleplayer world");
        }
    }

    private Object tickFreeze(Map<String, Object> args) {
        requireSingleplayer();
        runtime.ticks.freeze();
        Map<String, Object> out = map("frozen", Boolean.TRUE);
        out.put("worldTime", mc.theWorld.getTotalWorldTime());
        runtime.event("tick_freeze", out);
        return out;
    }

    private Object inputLock(Map<String, Object> args) {
        boolean on = !Boolean.TRUE.equals(args.get("off"));
        runtime.setInputLock(on);
        runtime.event(on ? "input_lock" : "input_unlock", map());
        Map<String, Object> out = map("inputLocked", on);
        out.put("mouseGrabbed", org.lwjgl.input.Mouse.isGrabbed());
        return out;
    }

    private Object windowTitle(Map<String, Object> args) {
        String before = org.lwjgl.opengl.Display.getTitle();
        String text = (String) args.get("text");
        if (text == null) return map("title", before);
        if (text.trim()
            .isEmpty()) throw new CommandException("bad_args", "an empty title can't tell anyone whose game it is");
        WindowTitle.set(text.trim());
        Map<String, Object> out = map("title", org.lwjgl.opengl.Display.getTitle());
        out.put("before", before);
        return out;
    }

    private Object tickUnfreeze(Map<String, Object> args) {
        runtime.ticks.unfreeze();
        runtime.event("tick_unfreeze", map());
        return map("frozen", Boolean.FALSE);
    }

    private Object tickStep(Map<String, Object> args) {
        requireSingleplayer();
        if (!runtime.ticks.frozen()) throw new CommandException("not_frozen", "call tick-freeze first");
        if (mc.currentScreen != null && mc.currentScreen.doesGuiPauseGame()) {
            throw new CommandException("game_paused", "close the pause screen first, a paused server does not tick");
        }
        int ticks = intArg(args, "ticks");
        int serverStart = runtime.ticks.serverTicksDone();
        int clientStart = runtime.ticks.clientTicksDone();
        Long before = serverWorldTime();
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        runtime.ticks.step(ticks);
        return (Deferred) phase -> {
            if (phase != Phase.CLIENT_END) return null;
            boolean done = runtime.ticks.serverTicksDone() - serverStart >= ticks
                && runtime.ticks.clientTicksDone() - clientStart >= ticks;
            if (!done) {
                if (System.currentTimeMillis() > deadline) throw new CommandException("timeout", "step did not finish");
                return null;
            }
            Map<String, Object> out = map("ticks", (long) ticks);
            out.put("serverTimeBefore", before);
            out.put("serverTimeAfter", serverWorldTime());
            return out;
        };
    }

    // ---- tooltip dumper ----

    private static Pattern filter(Map<String, Object> args) {
        try {
            return args.containsKey("filter") ? Pattern.compile((String) args.get("filter")) : null;
        } catch (PatternSyntaxException e) {
            throw new CommandException("bad_args", "filter is not a valid regex: " + e.getDescription());
        }
    }

    private Object dumpTooltips(Map<String, Object> args) {
        requireNei();
        GuiContainer gui = container();
        String out = (String) args.get("out");
        if (out == null) out = "tooltips-" + CommonCommands.uniqueStamp() + ".jsonl";
        if (!SAFE_NAME.matcher(out)
            .matches()) throw new CommandException("bad_args", "bad file name: " + out);
        Pattern filter = filter(args);
        Slot slot = args.containsKey("slot") ? slot(gui, intArg(args, "slot")) : slot(gui, 0);
        int limit = args.containsKey("limit") ? intArg(args, "limit") : Integer.MAX_VALUE;
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        File file = new File(new File(new File(mc.mcDataDir, "marionette"), "dumps"), out);
        return new DumpTask(gui, slot, "hover".equals(args.get("mode")), filter, limit, deadline, file);
    }

    private final class DumpTask implements Deferred {

        private static final long NEI_MODE_BUDGET_MS = 20;

        private final GuiContainer gui;
        private final Slot slot;
        private final boolean hover;
        private final Pattern filter;
        private final int limit;
        private final long deadline;
        private final File file;
        private final TooltipCapture capture = new TooltipCapture();
        private final List<String> rows = new ArrayList<>();
        private final Map<String, Integer> keys = new LinkedHashMap<>();
        private List<ItemStack> items;
        private int index;
        private int errors;
        private int directFallbacks;
        private ItemStack original;
        private boolean started;
        private ItemStack current;

        DumpTask(GuiContainer gui, Slot slot, boolean hover, Pattern filter, int limit, long deadline, File file) {
            this.gui = gui;
            this.slot = slot;
            this.hover = hover;
            this.filter = filter;
            this.limit = limit;
            this.deadline = deadline;
            this.file = file;
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (System.currentTimeMillis() > deadline) throw new CommandException("timeout", "dump did not finish");
            if (mc.currentScreen != gui) throw new CommandException("screen_changed", "the screen closed");
            if (!started) {
                if (phase != Phase.RENDER_START || !ItemList.loadFinished || !runtime.input.acquire(this)) return null;
                start();
                return null;
            }
            if (hover) {
                if (phase == Phase.RENDER_START) {
                    return placeNext() ? null : finish();
                }
                if (phase == Phase.RENDER_END && current != null) {
                    ItemStack stack = current;
                    current = null;
                    // One item whose tooltip throws is a row with an error, as in nei mode, not the end of the dump
                    try {
                        List<String> lines = capture.lines();
                        if (ChromaticTooltips.available()) {
                            lines = ChromaticTooltips.build(stack);
                        } else if (lines.isEmpty()) {
                            directFallbacks++;
                            lines = TooltipCapture.neiTooltip(stack, gui);
                        }
                        row(stack, lines, null);
                    } catch (Throwable t) {
                        errors++;
                        errorRow(stack, t);
                    }
                }
                return null;
            }
            if (phase != Phase.RENDER_START) return null;
            long budgetEnd = System.currentTimeMillis() + NEI_MODE_BUDGET_MS;
            while (System.currentTimeMillis() < budgetEnd) {
                if (index >= items.size() || rows.size() >= limit) return finish();
                ItemStack stack = items.get(index++);
                try {
                    row(
                        stack,
                        ChromaticTooltips.available() ? ChromaticTooltips.build(stack)
                            : TooltipCapture.neiTooltip(stack, gui),
                        null);
                } catch (Throwable t) {
                    errors++;
                    errorRow(stack, t);
                }
            }
            return null;
        }

        private void start() {
            // Before started, since cancel puts it back in the slot
            if (hover) original = slot.getStack();
            started = true;
            items = new ArrayList<>();
            for (ItemStack stack : ItemList.items) {
                String id = String.valueOf(
                    GameData.getItemRegistry()
                        .getNameForObject(stack.getItem()));
                if (filter == null || filter.matcher(id)
                    .find()) items.add(stack);
            }
            if (hover) {
                capture.install(gui);
                runtime.input.pin(rawX(slotGuiX(gui, slot)), rawY(slotGuiY(gui, slot)));
            }
        }

        private boolean placeNext() {
            if (index >= items.size() || rows.size() >= limit) return false;
            current = items.get(index++);
            capture.clear();
            // Client side only, the server never hears about it. Same trick the pack's own test harnesses use.
            slot.putStack(current.copy());
            return true;
        }

        private void row(ItemStack stack, List<String> lines, String error) {
            Map<String, Object> json = item(stack);
            json = json == null ? map() : json;
            json.remove("name");
            String key = stack.getItem() == null ? "?" : Dumps.stackKey(stack);
            int seen = keys.merge(key, 1, Integer::sum);
            json.put("key", seen > 1 ? key + "#" + seen : key);
            json.put("lines", lines);
            json.put("plain", hover || error == null ? TooltipCapture.plain(lines) : new ArrayList<String>());
            if (error != null) json.put("error", error);
            rows.add(Json.write(json));
        }

        /** row for an item that threw, down to its bare registry name when even item() throws on it. */
        private void errorRow(ItemStack stack, Throwable t) {
            try {
                row(stack, new ArrayList<String>(), t.toString());
            } catch (Throwable again) {
                Map<String, Object> json = map(
                    "key",
                    String.valueOf(
                        GameData.getItemRegistry()
                            .getNameForObject(stack.getItem())));
                json.put("error", t.toString());
                rows.add(Json.write(json));
            }
        }

        private Object finish() throws Exception {
            cancel();
            file.getParentFile()
                .mkdirs();
            rows.sort(java.util.Comparator.naturalOrder());
            Files.write(file.toPath(), rows, StandardCharsets.UTF_8);
            Map<String, Object> out = map("path", file.getAbsolutePath());
            out.put("count", (long) rows.size());
            out.put("mode", hover ? "hover" : "nei");
            out.put("errors", (long) errors);
            out.put("directFallbacks", (long) directFallbacks);
            return out;
        }

        @Override
        public void cancel() {
            if (hover && started) {
                slot.putStack(original);
                capture.remove();
            }
            runtime.input.release(this);
        }
    }
}
