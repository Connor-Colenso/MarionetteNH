package com.gtnewhorizons.marionettenh.common.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.ForgeChunkManager.Ticket;

import com.gtnewhorizons.marionettenh.MarionetteNH;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * Forge chunk tickets, so machines keep running on a server with nobody online. A dimension with no players and no
 * tickets stops ticking entities and tile entities 1200 ticks after it empties (WorldServer.updateEntities), and a
 * single ticket anywhere in it keeps every loaded chunk there ticking.
 * <p>
 * Forge saves tickets with the world but not the chunks they held, so those go in the ticket's mod data and get
 * forced again when the world loads. Server thread only.
 */
public final class ChunkLoading implements ForgeChunkManager.LoadingCallback {

    private static final String CHUNKS = "chunks";
    private static final int MAX_RADIUS = 8;

    private static Object mod;
    /** Marionette's tickets per world. Weak, so a world that unloads (singleplayer quit) takes its tickets along. */
    private static final Map<World, List<Ticket>> TICKETS = new WeakHashMap<>();

    /** Called from preInit, before any world loads, so saved tickets find their way back. */
    public static void register(Object modInstance) {
        mod = modInstance;
        ForgeChunkManager.setForcedChunkLoadingCallback(modInstance, new ChunkLoading());
    }

    @Override
    public void ticketsLoaded(List<Ticket> tickets, World world) {
        int restored = 0;
        for (Ticket ticket : tickets) {
            int[] saved = ticket.getModData()
                .getIntArray(CHUNKS);
            if (saved.length < 2) {
                ForgeChunkManager.releaseTicket(ticket);
                continue;
            }
            for (int i = 0; i + 1 < saved.length; i += 2) {
                ForgeChunkManager.forceChunk(ticket, new ChunkCoordIntPair(saved[i], saved[i + 1]));
                restored++;
            }
            tickets(world).add(ticket);
        }
        if (restored > 0) {
            MarionetteNH.LOG.info(
                "Holding {} chunks loaded again in dimension {} (marionette chunk-load --release lets them go)",
                restored,
                world.provider.dimensionId);
        }
    }

    /**
     * Drops the tickets of worlds no longer loaded: a world closed, or another opened. The map is weak, but an old
     * world lingers until collected, so its tickets were listed in the next world and --release let them go there.
     * Forge saved them with their own world, which hands them back through ticketsLoaded when it opens again.
     */
    private static void pruneClosedWorlds() {
        TICKETS.keySet()
            .removeIf(
                world -> net.minecraftforge.common.DimensionManager.getWorld(world.provider.dimensionId) != world);
    }

    private static List<Ticket> tickets(World world) {
        return TICKETS.computeIfAbsent(world, w -> new ArrayList<>());
    }

    public static Object run(Map<String, Object> args) {
        if (mod == null) throw new CommandException("unavailable", "the chunk loading callback was never registered");
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        boolean release = Boolean.TRUE.equals(args.get("release"));
        boolean list = Boolean.TRUE.equals(args.get("list"));
        boolean placed = args.get("x") != null && args.get("z") != null;
        if (args.get("x") != null ^ args.get("z") != null) {
            throw new CommandException("bad_args", "give both x and z");
        }
        pruneClosedWorlds();
        Map<String, Object> out = new LinkedHashMap<>();
        if (list) {
            out.put("held", held());
            return out;
        }
        if (release && !placed) {
            long released = 0;
            for (List<Ticket> tickets : TICKETS.values()) {
                for (Ticket ticket : tickets) {
                    released += ticket.getChunkList()
                        .size();
                    ForgeChunkManager.releaseTicket(ticket);
                }
                tickets.clear();
            }
            out.put("released", released);
            out.put("held", held());
            return out;
        }
        if (!placed) throw new CommandException("bad_args", "give x and z, there is no player to stand in for them");
        WorldServer world = ServerCommands.world(args);
        int radius = args.get("radius") == null ? 0 : ((Long) args.get("radius")).intValue();
        if (radius < 0 || radius > MAX_RADIUS) {
            throw new CommandException("bad_args", "radius goes from 0 to " + MAX_RADIUS);
        }
        int cx = Coordinates.block(args, "x") >> 4;
        int cz = Coordinates.block(args, "z") >> 4;
        List<ChunkCoordIntPair> area = new ArrayList<>();
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                area.add(new ChunkCoordIntPair(x, z));
            }
        }
        out.put("dim", (long) world.provider.dimensionId);
        Map<String, Object> centre = new LinkedHashMap<>();
        centre.put("x", (long) cx);
        centre.put("z", (long) cz);
        out.put("chunk", centre);
        if (release) {
            out.put("released", release(world, area));
        } else {
            force(world, area, out);
        }
        out.put("held", held());
        return out;
    }

    private static void force(WorldServer world, List<ChunkCoordIntPair> area, Map<String, Object> out) {
        Set<ChunkCoordIntPair> holding = new LinkedHashSet<>();
        for (Ticket ticket : tickets(world)) holding.addAll(ticket.getChunkList());
        long forced = 0;
        long already = 0;
        for (ChunkCoordIntPair chunk : area) {
            if (holding.contains(chunk)) {
                already++;
                continue;
            }
            Ticket ticket = ticketWithRoom(world);
            ForgeChunkManager.forceChunk(ticket, chunk);
            save(ticket);
            // Forced chunks would load on the next tick anyway, this makes the reply true straight away.
            world.theChunkProviderServer.loadChunk(chunk.chunkXPos, chunk.chunkZPos);
            forced++;
        }
        out.put("forced", forced);
        out.put("alreadyHeld", already);
    }

    private static long release(WorldServer world, List<ChunkCoordIntPair> area) {
        long released = 0;
        List<Ticket> tickets = tickets(world);
        for (Ticket ticket : new ArrayList<>(tickets)) {
            for (ChunkCoordIntPair chunk : area) {
                if (!ticket.getChunkList()
                    .contains(chunk)) continue;
                ForgeChunkManager.unforceChunk(ticket, chunk);
                released++;
            }
            if (ticket.getChunkList()
                .isEmpty()) {
                ForgeChunkManager.releaseTicket(ticket);
                tickets.remove(ticket);
            } else {
                save(ticket);
            }
        }
        return released;
    }

    /** A ticket holds up to its depth (25 by default in forgeChunkLoading.cfg), past that it drops its oldest chunk. */
    private static Ticket ticketWithRoom(WorldServer world) {
        List<Ticket> tickets = tickets(world);
        for (Ticket ticket : tickets) {
            if (ticket.getChunkList()
                .size() < ticket.getMaxChunkListDepth()) return ticket;
        }
        Ticket ticket = ForgeChunkManager.requestTicket(mod, world, ForgeChunkManager.Type.NORMAL);
        if (ticket == null) {
            throw new CommandException(
                "refused",
                "Forge gave no more tickets after " + tickets.size()
                    + ", see maximumTicketCount for marionettenh in config/forgeChunkLoading.cfg");
        }
        tickets.add(ticket);
        return ticket;
    }

    private static void save(Ticket ticket) {
        Set<ChunkCoordIntPair> chunks = ticket.getChunkList();
        int[] flat = new int[chunks.size() * 2];
        int i = 0;
        for (ChunkCoordIntPair chunk : chunks) {
            flat[i++] = chunk.chunkXPos;
            flat[i++] = chunk.chunkZPos;
        }
        NBTTagCompound data = ticket.getModData();
        data.setIntArray(CHUNKS, flat);
    }

    /** Every chunk Marionette holds, by dimension. */
    private static Map<String, Object> held() {
        Map<String, Object> out = new TreeMap<>();
        for (Map.Entry<World, List<Ticket>> entry : TICKETS.entrySet()) {
            List<Ticket> tickets = entry.getValue();
            if (tickets.isEmpty()) continue;
            List<Object> chunks = new ArrayList<>();
            for (Ticket ticket : tickets) {
                for (ChunkCoordIntPair chunk : ticket.getChunkList()) {
                    List<Object> pair = new ArrayList<>();
                    pair.add((long) chunk.chunkXPos);
                    pair.add((long) chunk.chunkZPos);
                    chunks.add(pair);
                }
            }
            Map<String, Object> dim = new LinkedHashMap<>();
            dim.put("tickets", (long) tickets.size());
            dim.put("chunks", chunks);
            out.put(String.valueOf(entry.getKey().provider.dimensionId), dim);
        }
        return out;
    }

    private ChunkLoading() {}
}
