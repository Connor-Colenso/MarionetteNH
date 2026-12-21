package com.gtnewhorizons.marionettenh.common;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.gtnewhorizons.marionettenh.Tags;
import com.gtnewhorizons.marionettenh.command.Clock;
import com.gtnewhorizons.marionettenh.command.FileWait;
import com.gtnewhorizons.marionettenh.command.LaunchRecord;
import com.gtnewhorizons.marionettenh.command.LogReader;
import com.gtnewhorizons.marionettenh.command.LogTail;
import com.gtnewhorizons.marionettenh.command.WaitGuard;
import com.gtnewhorizons.marionettenh.command.WaitHistory;
import com.gtnewhorizons.marionettenh.server.CommandException;
import com.gtnewhorizons.marionettenh.server.ControlServer;
import com.gtnewhorizons.marionettenh.server.Dispatcher;
import com.gtnewhorizons.marionettenh.server.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.server.Dispatcher.Handler;
import com.gtnewhorizons.marionettenh.server.Dispatcher.Phase;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** The control socket on a dedicated server. Handlers run on the server thread, between ticks. */
public final class ServerRuntime {

    private static final Logger LOG = LogManager.getLogger("marionettenh");

    private final File gameDir;
    private final Dispatcher dispatcher;
    private final ControlServer server;
    private volatile long ticks;
    private volatile Thread serverThread;
    private static final long STALL_MS = 2000;
    private static final int STACK_FRAMES = 64;

    public ServerRuntime(File gameDir) {
        this.gameDir = gameDir;
        dispatcher = new Dispatcher(handlers());
        server = new ControlServer(dispatcher, this::hello, gameDir);
    }

    /** Everything a dedicated server answers. The table's onDedicated flags are tested against this. */
    public Map<String, Handler> handlers() {
        Map<String, Handler> h = new LinkedHashMap<>();
        h.put("quit", this::quit);
        h.put("state", this::state);
        h.put("logs", args -> LogReader.read(gameDir, args));
        h.put("wait-for", this::waitFor);
        h.putAll(new ServerCommands().handlers());
        h.putAll(new CommonCommands(() -> gameDir, false, ServerRuntime::overworld).handlers());
        return h;
    }

    private static WorldServer overworld() {
        MinecraftServer server = MinecraftServer.getServer();
        return server == null || server.worldServers.length == 0 ? null : server.worldServers[0];
    }

    public void start() {
        FMLCommonHandler.instance()
            .bus()
            .register(this);
        LaunchRecord.write(gameDir);
        try {
            server.start(Integer.getInteger("marionette.port", 0));
        } catch (IOException e) {
            LOG.error("Could not open the Marionette control socket", e);
        }
    }

    public static long pid() {
        String name = ManagementFactory.getRuntimeMXBean()
            .getName();
        int at = name.indexOf('@');
        try {
            return Long.parseLong(at < 0 ? name : name.substring(0, at));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private Map<String, Object> hello() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mod", Tags.VERSION);
        out.put("side", "server");
        out.put("pid", pid());
        out.put("minecraft", "1.7.10");
        out.put("java", System.getProperty("java.version"));
        out.put("fileEncoding", System.getProperty("file.encoding"));
        out.put("gameDir", gameDir.getAbsolutePath());
        out.put("gregtech", Loader.isModLoaded("gregtech"));
        out.put("deobf", Hotswap.isDev());
        out.put("redefinition", Clock.redefinition());
        Clock.stamp(out);
        long lastPump = dispatcher.lastPumpMs();
        out.put("serverThreadRunning", lastPump != 0);
        long age = lastPump == 0 ? -1 : System.currentTimeMillis() - lastPump;
        out.put("lastTickMsAgo", age);
        // As the client does, so the CLI can tell a server busy with a Marionette command from a hung one
        Thread thread = serverThread;
        if (thread != null && age > STALL_MS) {
            List<String> stack = new ArrayList<>();
            StackTraceElement[] frames = thread.getStackTrace();
            for (int i = 0; i < Math.min(STACK_FRAMES, frames.length); i++) {
                stack.add(frames[i].toString());
            }
            out.put("serverThreadStack", stack);
        }
        return out;
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (serverThread == null) serverThread = Thread.currentThread();
        if (event.phase == TickEvent.Phase.START) {
            pump(Phase.CLIENT_START);
            return;
        }
        ticks++;
        pump(Phase.CLIENT_END);
    }

    private void pump(Phase phase) {
        try {
            dispatcher.pump(phase);
        } catch (Throwable t) {
            // A control tool must never be the thing that takes the server down.
            LOG.error("Marionette pump failed", t);
        }
    }

    private Object quit(Map<String, Object> args) {
        MinecraftServer.getServer()
            .initiateShutdown();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stopping", Boolean.TRUE);
        return out;
    }

    private Object state(Map<String, Object> args) {
        Map<String, Object> out = new LinkedHashMap<>();
        MinecraftServer server = MinecraftServer.getServer();
        out.put("side", "server");
        out.put("ticks", ticks);
        Clock.stamp(out);
        List<Object> players = new ArrayList<>();
        for (Object raw : server.getConfigurationManager().playerEntityList) {
            EntityPlayerMP player = (EntityPlayerMP) raw;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", player.getCommandSenderName());
            row.put("dimension", (long) player.dimension);
            row.put("x", player.posX);
            row.put("y", player.posY);
            row.put("z", player.posZ);
            players.add(row);
        }
        out.put("players", players);
        List<Object> worlds = new ArrayList<>();
        for (WorldServer world : server.worldServers) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("dimension", (long) world.provider.dimensionId);
            Map<String, Object> spawn = new LinkedHashMap<>();
            spawn.put("x", (long) world.getSpawnPoint().posX);
            spawn.put("y", (long) world.getSpawnPoint().posY);
            spawn.put("z", (long) world.getSpawnPoint().posZ);
            row.put("spawn", spawn);
            row.put("time", world.getTotalWorldTime());
            row.put("entities", (long) world.loadedEntityList.size());
            row.put("tileEntities", (long) world.loadedTileEntityList.size());
            worlds.add(row);
        }
        out.put("worlds", worlds);
        return out;
    }

    private Object waitFor(Map<String, Object> args) {
        if (args.containsKey("peek")) return new PeekWait(
            new ServerCommands().handlers()
                .get("peek"),
            args,
            gameDir);
        String key = WaitHistory.key(args);
        long started = System.currentTimeMillis();
        long deadline = started + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        LogTail tail = args.containsKey("log")
            ? new LogTail(
                LogReader.liveLogs(gameDir),
                CommonCommands.pattern(args, "log", 0),
                Boolean.TRUE.equals(args.get("log-from-start")))
            : null;
        FileWait file = CommonCommands.fileWait(args);
        long target = args.containsKey("ticks") ? ticks + (Long) args.get("ticks") : -1;
        if (tail == null && file == null && target < 0 && !args.containsKey("ready")) {
            throw new CommandException(
                "needs_client",
                "a dedicated server can only wait for ready, ticks, log, file or peek");
        }
        WaitGuard guard = CommonCommands.guard(gameDir, args, tail != null || file != null);
        long stuckMs = CommonCommands.stuckMs(args);
        int show = ((Number) args.get("show")).intValue();
        return (Deferred) phase -> {
            if (phase != Phase.CLIENT_END) return null;
            boolean holds = tail != null ? tail.poll() : file != null ? file.poll() : target < 0 || ticks >= target;
            if (holds) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("matched", Boolean.TRUE);
                long waited = System.currentTimeMillis() - started;
                out.put("waitedMs", waited);
                if (waited > 100) WaitHistory.record(gameDir, key, waited);
                if (tail != null) out.put("line", tail.matched());
                if (file != null) out.putAll(file.result(show));
                return out;
            }
            CommonCommands.failIfGuarded(guard, System.currentTimeMillis() - started);
            if (file != null) CommonCommands.failIfFileStuck(file, stuckMs);
            if (System.currentTimeMillis() > deadline) {
                throw new CommandException(
                    "timeout",
                    "condition never held" + (file != null ? ": " + file.describe() : "")
                        + WaitHistory.hint(gameDir, key),
                    file != null ? java.util.Collections.<String, Object>singletonMap("resume", file.resume()) : null);
            }
            return null;
        };
    }
}
