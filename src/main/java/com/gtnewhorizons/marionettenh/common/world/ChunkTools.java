package com.gtnewhorizons.marionettenh.common.world;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.ForgeChunkManager.Ticket;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkEvent;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/**
 * One chunk on the server: whether it's loaded, what keeps it so, and what loads and unloads it. For the bugs that only
 * show when a chunk goes away and comes back, which otherwise take a walk of a few hundred blocks each way. Server
 * thread only.
 */
public final class ChunkTools {

    private static final Field TO_UNLOAD = Reflect.field(ChunkProviderServer.class, "chunksToUnload", "field_73248_b");
    /** Vanilla keeps what's this close to the spawn point. */
    private static final int SPAWN_BLOCKS = 128;
    private static final int MAX_FOLLOWED = 32;
    private static final int MAX_NOTES = 20;
    private static final int STACK_LINES = 24;
    private static final long WAIT_MS = 10_000;
    private static final String OURS = "com.gtnewhorizons.marionettenh.";

    private static final Map<String, List<Object>> FOLLOWED = new HashMap<>();
    private static boolean listening;

    private ChunkTools() {}

    public static Object run(Map<String, Object> args) {
        int dim = args.get("dim") == null ? 0 : ((Long) args.get("dim")).intValue();
        if (args.get("x") == null || args.get("z") == null) {
            throw new CommandException("bad_args", "give x and z, there is no player to stand in for them");
        }
        int cx = Coordinates.block(args, "x") >> 4;
        int cz = Coordinates.block(args, "z") >> 4;
        // Looking must not load the dimension either
        WorldServer world = DimensionManager.getWorld(dim);
        if (world == null) {
            throw new CommandException("not_loaded", "dimension " + dim + " isn't loaded, so none of its chunks are");
        }
        if (Boolean.TRUE.equals(args.get("follow"))) follow(dim, cx, cz);
        if (Boolean.TRUE.equals(args.get("forget"))) FOLLOWED.remove(key(dim, cx, cz));
        if (Boolean.TRUE.equals(args.get("unload"))) {
            return unload(world, cx, cz, ((Long) args.get("settle-ticks")).intValue(), CommandTable.ownWaitMs(args));
        }
        if (Boolean.TRUE.equals(args.get("resend"))) return resend(world, cx, cz);
        return status(world, cx, cz);
    }

    private static Map<String, Object> status(WorldServer world, int cx, int cz) {
        ChunkProviderServer chunks = world.theChunkProviderServer;
        boolean loaded = chunks.chunkExists(cx, cz);
        Map<String, Object> out = where(world, cx, cz);
        out.put("loaded", loaded);
        if (loaded) {
            Chunk chunk = chunks.provideChunk(cx, cz);
            out.put("populated", chunk.isTerrainPopulated);
            out.put("tiles", (long) chunk.chunkTileEntityMap.size());
        }
        out.put("keptBy", keptBy(world, cx, cz));
        out.put("unloading", queue(chunks).contains(ChunkCoordIntPair.chunkXZ2Int(cx, cz)));
        List<Object> notes = FOLLOWED.get(key(world.provider.dimensionId, cx, cz));
        if (notes != null) out.put("log", new ArrayList<>(notes));
        return out;
    }

    private static Map<String, Object> where(WorldServer world, int cx, int cz) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dim", (long) world.provider.dimensionId);
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("x", (long) cx);
        chunk.put("z", (long) cz);
        out.put("chunk", chunk);
        return out;
    }

    /** What stops it unloading. A loaded chunk with nothing here was loaded by code that asked for a block in it. */
    private static Map<String, Object> keptBy(WorldServer world, int cx, int cz) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> players = new ArrayList<>();
        for (EntityPlayerMP player : watching(world, cx, cz)) players.add(player.getCommandSenderName());
        if (!players.isEmpty()) out.put("players", players);
        List<Object> tickets = new ArrayList<>();
        for (Ticket ticket : ForgeChunkManager.getPersistentChunksFor(world)
            .get(new ChunkCoordIntPair(cx, cz))) {
            tickets.add(ticket.getModId() + (ticket.isPlayerTicket() ? " for " + ticket.getPlayerName() : ""));
        }
        if (!tickets.isEmpty()) out.put("tickets", tickets);
        if (nearSpawn(world, cx, cz)) out.put("spawn", Boolean.TRUE);
        return out;
    }

    private static List<EntityPlayerMP> watching(WorldServer world, int cx, int cz) {
        List<EntityPlayerMP> out = new ArrayList<>();
        ChunkCoordIntPair at = new ChunkCoordIntPair(cx, cz);
        for (Object entry : world.playerEntities) {
            if (!(entry instanceof EntityPlayerMP player)) continue;
            if (player.loadedChunks.contains(at) || world.getPlayerManager()
                .isPlayerWatchingChunk(player, cx, cz)) out.add(player);
        }
        return out;
    }

    private static boolean nearSpawn(WorldServer world, int cx, int cz) {
        if (!world.provider.canRespawnHere() || !DimensionManager.shouldLoadSpawn(world.provider.dimensionId)) {
            return false;
        }
        ChunkCoordinates spawn = world.getSpawnPoint();
        return Math.abs(cx * 16 + 8 - spawn.posX) <= SPAWN_BLOCKS && Math.abs(cz * 16 + 8 - spawn.posZ) <= SPAWN_BLOCKS;
    }

    @SuppressWarnings("unchecked")
    private static Set<Long> queue(ChunkProviderServer chunks) {
        try {
            return (Set<Long>) TO_UNLOAD.get(chunks);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object unload(WorldServer world, int cx, int cz, int settleTicks, long waitMs) {
        ChunkProviderServer chunks = world.theChunkProviderServer;
        if (!chunks.chunkExists(cx, cz)) {
            throw new CommandException("not_loaded", "chunk " + cx + ", " + cz + " isn't loaded");
        }
        Map<String, Object> kept = keptBy(world, cx, cz);
        kept.remove("spawn");
        if (!kept.isEmpty()) {
            throw new CommandException(
                "chunk_in_use",
                "chunk " + cx
                    + ", "
                    + cz
                    + " is held by "
                    + kept
                    + ", so the game would never unload it. Move the players out of view, or drop the tickets",
                kept);
        }
        String key = key(world.provider.dimensionId, cx, cz);
        boolean followed = FOLLOWED.containsKey(key);
        follow(world.provider.dimensionId, cx, cz);
        List<Object> notes = FOLLOWED.get(key);
        // Set aside, so what this one does is all that's in it
        List<Object> older = new ArrayList<>(notes);
        notes.clear();
        unloadNow(world, cx, cz);
        int asked = MinecraftServer.getServer()
            .getTickCounter();
        long deadline = System.currentTimeMillis() + waitMs;
        return new Deferred() {

            private int gone = -1;
            private long goneAt;

            @Override
            public Object poll(Phase phase) {
                int tick = MinecraftServer.getServer()
                    .getTickCounter();
                boolean late = System.currentTimeMillis() > deadline;
                if (gone < 0 && !notes.isEmpty()) {
                    gone = tick;
                    goneAt = System.currentTimeMillis();
                }
                if (gone < 0 && !late) {
                    // Hodgepodge holds on to a chunk it has only just generated for 600 ticks
                    if (chunks.chunkExists(cx, cz)) unloadNow(world, cx, cz);
                    return null;
                }
                // A frozen server never gets through its ticks
                boolean settled = tick - gone >= settleTicks
                    || System.currentTimeMillis() - goneAt > settleTicks * 100L + 1_000;
                if (gone >= 0 && !settled) return null;
                List<Object> since = new ArrayList<>(notes);
                cancel();
                if (gone < 0) {
                    throw new CommandException(
                        "failed",
                        "it hadn't unloaded after " + (tick - asked)
                            + " ticks. "
                            + (queue(chunks).contains(ChunkCoordIntPair.chunkXZ2Int(cx, cz))
                                ? "The game was asked to and left it, as Hodgepodge does for 600 ticks after generating"
                                    + " a chunk or one next to it"
                                : "Something keeps asking for it"));
                }
                Map<String, Object> out = where(world, cx, cz);
                out.put("unloaded", Boolean.TRUE);
                out.put("loadedNow", world.theChunkProviderServer.chunkExists(cx, cz));
                out.put("log", since);
                return out;
            }

            @Override
            public void cancel() {
                if (!followed) FOLLOWED.remove(key);
                notes.addAll(0, older);
                older.clear();
            }
        };
    }

    /**
     * The game's own unload with only this chunk in the queue. A pack can have hundreds waiting there after the player
     * moved, which takes a while to get through.
     */
    private static void unloadNow(WorldServer world, int cx, int cz) {
        Set<Long> queue = queue(world.theChunkProviderServer);
        long key = ChunkCoordIntPair.chunkXZ2Int(cx, cz);
        List<Long> others = new ArrayList<>(queue);
        queue.clear();
        queue.add(key);
        try {
            world.theChunkProviderServer.unloadQueuedChunks();
        } finally {
            for (long other : others) {
                // Not one a player came near meanwhile
                if (other != key && !world.getPlayerManager()
                    .func_152621_a((int) other, (int) (other >> 32))) queue.add(other);
            }
        }
    }

    /** Puts it back in the queue of chunks each player is still owed, so it goes out just as the first time. */
    private static Object resend(WorldServer world, int cx, int cz) {
        List<EntityPlayerMP> players = watching(world, cx, cz);
        if (players.isEmpty()) {
            throw new CommandException("no_players", "no player has chunk " + cx + ", " + cz + " in view");
        }
        ChunkCoordIntPair at = new ChunkCoordIntPair(cx, cz);
        Map<String, Object> out = where(world, cx, cz);
        List<Object> names = new ArrayList<>();
        for (EntityPlayerMP player : players) {
            names.add(player.getCommandSenderName());
            if (!player.loadedChunks.contains(at)) player.loadedChunks.add(at);
        }
        out.put("players", names);
        long deadline = System.currentTimeMillis() + WAIT_MS;
        return (Deferred) phase -> {
            boolean waiting = false;
            for (EntityPlayerMP player : players) waiting |= !player.isDead && player.loadedChunks.contains(at);
            if (waiting && System.currentTimeMillis() < deadline) return null;
            out.put("sent", !waiting);
            return out;
        };
    }

    // ---- following ----

    private static String key(int dim, int cx, int cz) {
        return dim + " " + cx + " " + cz;
    }

    private static void follow(int dim, int cx, int cz) {
        if (!listening) {
            listening = true;
            MinecraftForge.EVENT_BUS.register(new Listener());
        }
        String key = key(dim, cx, cz);
        if (!FOLLOWED.containsKey(key) && FOLLOWED.size() >= MAX_FOLLOWED) {
            throw new CommandException("too_many", "already following " + MAX_FOLLOWED + " chunks, --forget some");
        }
        FOLLOWED.computeIfAbsent(key, k -> new ArrayList<>());
    }

    public static final class Listener {

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onLoad(ChunkEvent.Load event) {
            note(event, "load");
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onUnload(ChunkEvent.Unload event) {
            note(event, "unload");
        }

        private static void note(ChunkEvent event, String what) {
            if (FOLLOWED.isEmpty() || !(event.world instanceof WorldServer)) return;
            Chunk chunk = event.getChunk();
            List<Object> notes = FOLLOWED.get(key(event.world.provider.dimensionId, chunk.xPosition, chunk.zPosition));
            if (notes == null) return;
            while (notes.size() >= MAX_NOTES) notes.remove(0);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("event", what);
            out.put(
                "tick",
                (long) MinecraftServer.getServer()
                    .getTickCounter());
            // Every unload comes from the same queue, so only what loads it says anything
            if ("load".equals(what)) out.put("stack", stack(new Throwable().getStackTrace()));
            notes.add(out);
        }

        /** From what asked for the chunk on down, without this class and the event bus above it. */
        private static List<Object> stack(StackTraceElement[] frames) {
            int from = 0;
            while (from < frames.length && (frames[from].getClassName()
                .startsWith(OURS)
                || frames[from].getClassName()
                    .startsWith("cpw.mods.fml.common.eventhandler.")))
                from++;
            List<Object> out = new ArrayList<>();
            for (int i = from; i < frames.length && out.size() < STACK_LINES; i++) {
                String frame = frames[i].toString();
                // Without the class loader Java 9 and up put in front
                int name = frame.lastIndexOf('/', Math.max(0, frame.indexOf('(')));
                out.add(frame.substring(name + 1));
            }
            return out;
        }
    }
}
