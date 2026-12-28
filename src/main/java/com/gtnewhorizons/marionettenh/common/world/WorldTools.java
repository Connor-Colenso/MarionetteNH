package com.gtnewhorizons.marionettenh.common.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.client.C0FPacketConfirmTransaction;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.common.data.Nbt;
import com.gtnewhorizons.marionettenh.common.inspect.Peek;
import com.gtnewhorizons.marionettenh.common.network.RoundTrip;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

import cpw.mods.fml.common.registry.GameData;

/** Setting a test scene up: blocks, entities, where the player is and what they hold. Server thread only. */
public final class WorldTools {

    private static final long MAX_FILL = 4_000_000;

    private WorldTools() {}

    private static int integer(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) throw new CommandException("bad_args", "missing " + name);
        return ((Long) value).intValue();
    }

    // ---- fill ----

    /** 1.7.10 has /setblock but no /fill. */
    public static Object fill(Map<String, Object> args) {
        WorldServer world = ServerCommands.world(args);
        int x0 = Math.min(Coordinates.block(args, "x"), Coordinates.block(args, "x2"));
        int x1 = Math.max(Coordinates.block(args, "x"), Coordinates.block(args, "x2"));
        int y0 = Math.max(0, Math.min(Coordinates.block(args, "y"), Coordinates.block(args, "y2")));
        int y1 = Math.min(255, Math.max(Coordinates.block(args, "y"), Coordinates.block(args, "y2")));
        int z0 = Math.min(Coordinates.block(args, "z"), Coordinates.block(args, "z2"));
        int z1 = Math.max(Coordinates.block(args, "z"), Coordinates.block(args, "z2"));
        long volume = (long) (x1 - x0 + 1) * Math.max(0, y1 - y0 + 1) * (z1 - z0 + 1);
        if (volume > MAX_FILL) {
            throw new CommandException("too_big", volume + " blocks is more than the " + MAX_FILL + " fill allows");
        }
        String key = (String) args.get("block");
        int at = key.lastIndexOf('@');
        String name = at < 0 ? key : key.substring(0, at);
        int meta = 0;
        if (at >= 0) {
            try {
                meta = Integer.parseInt(key.substring(at + 1));
            } catch (NumberFormatException e) {
                throw new CommandException("bad_args", "bad meta in " + key + ", use modid:name@meta");
            }
        }
        if (name.indexOf(':') < 0) name = "minecraft:" + name;
        if (!GameData.getBlockRegistry()
            .containsKey(name)) throw new CommandException("bad_args", "no block called " + name);
        Block block = GameData.getBlockRegistry()
            .getObject(name);
        Pattern replace = CommonCommands.pattern(args, "replace", 0);
        boolean hollow = Boolean.TRUE.equals(args.get("hollow"));
        Block air = GameData.getBlockRegistry()
            .getObject("minecraft:air");
        boolean update = Boolean.TRUE.equals(args.get("update"));
        Chunks.load(world, x0, z0, x1, z1);
        List<int[]> placed = new ArrayList<>();
        long changed = 0;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                for (int y = y0; y <= y1; y++) {
                    boolean shell = x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1;
                    Block put = hollow && !shell ? air : block;
                    int putMeta = hollow && !shell ? 0 : meta;
                    Block old = world.getBlock(x, y, z);
                    int oldMeta = world.getBlockMetadata(x, y, z);
                    if (old == put && oldMeta == putMeta && world.getTileEntity(x, y, z) == null) continue;
                    if (replace != null && !replace.matcher(
                        GameData.getBlockRegistry()
                            .getNameForObject(old) + "@"
                            + oldMeta)
                        .find()) continue;
                    // 2 tells clients and skips neighbour updates, so sand and water stay where they are put.
                    if (!world.setBlock(x, y, z, put, putMeta, 2)) continue;
                    changed++;
                    if (update) placed.add(new int[] { x, y, z });
                }
            }
        }
        // Once the whole box is in, so nothing reacts to it half built
        for (int[] spot : placed) {
            world.notifyBlockOfNeighborChange(spot[0], spot[1], spot[2], world.getBlock(spot[0], spot[1], spot[2]));
            world.notifyBlocksOfNeighborChange(spot[0], spot[1], spot[2], world.getBlock(spot[0], spot[1], spot[2]));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dim", (long) world.provider.dimensionId);
        out.put("block", name);
        out.put("meta", (long) meta);
        out.put("volume", volume);
        out.put("changed", changed);
        return out;
    }

    // ---- entities ----

    public static Object entities(Map<String, Object> args) {
        WorldServer world = ServerCommands.world(args);
        if (args.get("x") == null) {
            throw new CommandException("bad_args", "give x, y and z, there is no player to centre on here");
        }
        double cx = Coordinates.block(args, "x") + 0.5;
        double cy = Coordinates.block(args, "y") + 0.5;
        double cz = Coordinates.block(args, "z") + 0.5;
        double radius = ((Number) args.get("radius")).doubleValue();
        Pattern filter = CommonCommands.pattern(args, "class", Pattern.CASE_INSENSITIVE);
        boolean withNbt = Boolean.TRUE.equals(args.get("nbt"));
        boolean kill = Boolean.TRUE.equals(args.get("kill"));
        int limit = integer(args, "limit");
        Map<String, Long> byClass = new TreeMap<>();
        List<Object> rows = new ArrayList<>();
        long matched = 0;
        long killed = 0;
        for (Object raw : new ArrayList<Object>(world.loadedEntityList)) {
            Entity entity = (Entity) raw;
            double dx = entity.posX - cx;
            double dy = entity.posY - cy;
            double dz = entity.posZ - cz;
            if (Math.abs(dx) > radius || Math.abs(dy) > radius || Math.abs(dz) > radius) continue;
            String type = entity.getClass()
                .getName();
            String id = EntityList.getEntityString(entity);
            // Matched one at a time, so ^ and $ in the regex work on either.
            if (filter != null && !filter.matcher(type)
                .find()
                && !(id != null && filter.matcher(id)
                    .find()))
                continue;
            matched++;
            byClass.merge(type, 1L, Long::sum);
            if (rows.size() < limit) rows.add(entityRow(entity, id, withNbt));
            // Killing a player this way would just be a confusing way to fail a test.
            if (kill && !(entity instanceof EntityPlayer)) {
                entity.setDead();
                killed++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dim", (long) world.provider.dimensionId);
        out.put("count", matched);
        out.put("byClass", byClass);
        out.put("entities", rows);
        if (kill) out.put("killed", killed);
        return out;
    }

    private static Map<String, Object> entityRow(Entity entity, String id, boolean withNbt) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", (long) entity.getEntityId());
        row.put(
            "class",
            entity.getClass()
                .getName());
        if (id != null) row.put("type", id);
        try {
            row.put("name", ServerCommands.plain(entity.getCommandSenderName()));
        } catch (Throwable t) {
            row.put("nameError", t.toString());
        }
        row.put("x", round(entity.posX));
        row.put("y", round(entity.posY));
        row.put("z", round(entity.posZ));
        if (entity.isDead) row.put("dead", Boolean.TRUE);
        if (entity instanceof EntityLivingBase) {
            row.put("health", (double) ((EntityLivingBase) entity).getHealth());
            row.put("maxHealth", (double) ((EntityLivingBase) entity).getMaxHealth());
        }
        if (entity instanceof EntityItem) {
            ItemStack stack = ((EntityItem) entity).getEntityItem();
            if (stack != null) row.put("item", Peek.view(stack, 1));
        }
        if (entity.ridingEntity != null) row.put("riding", (long) entity.ridingEntity.getEntityId());
        if (withNbt) {
            try {
                NBTTagCompound tag = new NBTTagCompound();
                entity.writeToNBT(tag);
                row.put("nbt", Nbt.json(tag));
            } catch (Throwable t) {
                row.put("nbtError", t.toString());
            }
        }
        return row;
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }

    // ---- tp ----

    /** Moves a player between dimensions without building or looking for a portal. */
    private static final class NoPortal extends Teleporter {

        NoPortal(WorldServer world) {
            super(world);
        }

        @Override
        public void placeInPortal(Entity entity, double x, double y, double z, float yaw) {}

        @Override
        public boolean placeInExistingPortal(Entity entity, double x, double y, double z, float yaw) {
            return true;
        }

        @Override
        public boolean makePortal(Entity entity) {
            return true;
        }

        @Override
        public void removeStalePortalLocations(long time) {}
    }

    public static EntityPlayerMP player(Map<String, Object> args) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        String name = (String) args.get("player");
        if (name != null) {
            EntityPlayerMP player = server.getConfigurationManager()
                .func_152612_a(name);
            if (player == null) throw new CommandException("no_player", name + " is not online");
            return player;
        }
        List<?> players = server.getConfigurationManager().playerEntityList;
        if (players.isEmpty()) throw new CommandException("no_player", "nobody is online");
        if (players.size() > 1)
            throw new CommandException("bad_args", "more than one player is on, say which with --player");
        return (EntityPlayerMP) players.get(0);
    }

    public static Object teleport(Map<String, Object> args) {
        if (args.containsKey("x") != args.containsKey("z")) {
            throw new CommandException(
                "bad_args",
                "x and z go together. With neither, tp goes to the dimension's spawn");
        }
        EntityPlayerMP player = player(args);
        MinecraftServer server = MinecraftServer.getServer();
        int from = player.dimension;
        int dim = args.containsKey("dim") ? integer(args, "dim") : from;
        if (dim != from && !DimensionManager.isDimensionRegistered(dim)) {
            List<Integer> known = new ArrayList<>(java.util.Arrays.asList(DimensionManager.getStaticDimensionIDs()));
            java.util.Collections.sort(known);
            throw new CommandException("bad_dimension", "no dimension " + dim + ", registered: " + known);
        }
        WorldServer world = server.worldServerForDimension(dim);
        if (world == null) throw new CommandException("bad_dimension", "dimension " + dim + " would not load");
        boolean placed = args.containsKey("x") && args.containsKey("z");
        ChunkCoordinates spawn = world.getSpawnPoint();
        double x;
        double z;
        if (placed) {
            x = ((Number) args.get("x")).doubleValue();
            z = ((Number) args.get("z")).doubleValue();
        } else {
            // The nether and the End share the overworld's spawn point, which in the End is over the void: where a
            // portal brings you comes first (the End's platform), then the spawn, then the middle of the world
            List<ChunkCoordinates> candidates = new ArrayList<>();
            ChunkCoordinates entrance = world.provider.getEntrancePortalLocation();
            if (entrance != null) candidates.add(entrance);
            candidates.add(spawn);
            candidates.add(new ChunkCoordinates(0, 64, 0));
            ChunkCoordinates pick = candidates.get(0);
            for (ChunkCoordinates c : candidates) {
                world.theChunkProviderServer.loadChunk(c.posX >> 4, c.posZ >> 4);
                if (standingY(world, c.posX, c.posZ) > 0) {
                    pick = c;
                    break;
                }
            }
            x = pick.posX + 0.5;
            z = pick.posZ + 0.5;
        }
        double y;
        if (args.containsKey("y")) {
            y = ((Number) args.get("y")).doubleValue();
        } else {
            // Loads or generates the chunk, so the height is real. getChunkFromBlockCoords could hand back the empty
            // stand-in for a chunk not made yet, and every never-visited spot came out at the y 64 fallback.
            world.theChunkProviderServer.loadChunk((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
            int stand = standingY(world, (int) Math.floor(x), (int) Math.floor(z));
            if (stand <= 0) {
                // Dropping the player there would kill them, in creative too once they fall out of the world
                throw new CommandException(
                    "no_ground",
                    "nothing to stand on at " + Math.floor(x)
                        + ", "
                        + Math.floor(z)
                        + " in dimension "
                        + dim
                        + ". Give --y to go there anyway, or pick a spot with ground");
            }
            y = stand;
        }
        Coordinates.inWorld("x", x);
        Coordinates.inWorld("y", y);
        Coordinates.inWorld("z", z);
        float yaw = args.containsKey("yaw") ? Coordinates.yaw(((Number) args.get("yaw")).doubleValue())
            : player.rotationYaw;
        float pitch = args.containsKey("pitch") ? ((Number) args.get("pitch")).floatValue() : player.rotationPitch;
        if (player.ridingEntity != null) player.mountEntity(null);
        if (dim != from) {
            server.getConfigurationManager()
                .transferPlayerToDimension(player, dim, new NoPortal(world));
            // Vanilla leaves that to the end credits when the way out is from the End
            if (!world.playerEntities.contains(player)) world.spawnEntityInWorld(player);
        }
        player.playerNetServerHandler.setPlayerLocation(x, y, z, yaw, pitch);
        player.fallDistance = 0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("player", player.getCommandSenderName());
        out.put("from", (long) from);
        out.put("dim", (long) player.dimension);
        out.put("x", round(x));
        out.put("y", round(y));
        out.put("z", round(z));
        out.put("yaw", (double) yaw);
        out.put("pitch", (double) pitch);
        return out;
    }

    /**
     * The highest spot with something to stand on and room for a body, or -1. getTopSolidOrLiquidBlock alone put a
     * player on the nether roof, or inside netherrack at y 64 when a fresh chunk had no height yet. A dimension with
     * a roof is searched from under it, so the nether gives a cave floor.
     */
    static int standingY(net.minecraft.world.World world, int x, int z) {
        int start = world.provider.hasNoSky ? world.getActualHeight() - 6 : world.getActualHeight() - 2;
        for (int y = start; y > 1; y--) {
            if (!roomAt(world, x, y, z) || !roomAt(world, x, y + 1, z)) continue;
            net.minecraft.block.material.Material below = world.getBlock(x, y - 1, z)
                .getMaterial();
            if (below == net.minecraft.block.material.Material.lava
                || below == net.minecraft.block.material.Material.fire) continue;
            if (below.blocksMovement() || below.isLiquid()) return y;
        }
        return -1;
    }

    private static boolean roomAt(net.minecraft.world.World world, int x, int y, int z) {
        net.minecraft.block.material.Material m = world.getBlock(x, y, z)
            .getMaterial();
        return !m.blocksMovement() && m != net.minecraft.block.material.Material.lava
            && m != net.minecraft.block.material.Material.fire;
    }

    // ---- give ----

    public static ItemStack stack(String key, int count, String nbt) {
        int at = key.lastIndexOf('@');
        String name = at < 0 ? key : key.substring(0, at);
        int meta = 0;
        if (at >= 0) {
            try {
                meta = Integer.parseInt(key.substring(at + 1));
            } catch (NumberFormatException e) {
                throw new CommandException("bad_args", "bad meta in " + key + ", use modid:name@meta");
            }
        }
        if (name.indexOf(':') < 0) name = "minecraft:" + name;
        Item item = GameData.getItemRegistry()
            .getObject(name);
        if (item == null) throw new CommandException("bad_args", "no item called " + name + ", items finds the name");
        ItemStack stack = new ItemStack(item, count, meta);
        if (nbt != null) {
            try {
                NBTBase tag = Nbt.parse(nbt);
                if (!(tag instanceof NBTTagCompound))
                    throw new CommandException("bad_args", "nbt has to be a {compound}");
                stack.setTagCompound((NBTTagCompound) tag);
            } catch (NBTException e) {
                throw new CommandException("bad_args", "bad nbt: " + e.getMessage());
            }
        }
        return stack;
    }

    /** /give drops the item in the first free slot. This puts an exact stack in an exact slot, and in the hand. */
    public static Object give(Map<String, Object> args) {
        EntityPlayerMP player = player(args);
        ItemStack stack = stack((String) args.get("item"), integer(args, "count"), (String) args.get("nbt"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("player", player.getCommandSenderName());
        if (args.containsKey("hotbar") || args.containsKey("slot")) {
            int slot = args.containsKey("hotbar") ? integer(args, "hotbar") : integer(args, "slot");
            ItemStack old = player.inventory.getStackInSlot(slot);
            if (old != null) out.put("replaced", Peek.view(old, 1));
            player.inventory.setInventorySlotContents(slot, stack);
            out.put("slot", (long) slot);
            if (args.containsKey("hotbar")) {
                if (player.openContainer != player.inventoryContainer) {
                    out.put(
                        "warning",
                        "the server has " + player.openContainer.getClass()
                            .getName()
                            + " open for them, and some mods kick a player whose held slot changes under their screen."
                            + " close it first, or use --slot, which leaves the held slot alone");
                }
                player.inventory.currentItem = slot;
                player.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
            }
        } else {
            int wanted = stack.stackSize;
            ItemStack same = stack.copy();
            // Counted rather than read off the stack: for a creative player vanilla empties it when there's no room
            int before = count(player, same);
            player.inventory.addItemStackToInventory(stack);
            int added = count(player, same) - before;
            out.put("added", (long) added);
            if (added < wanted) out.put("noRoomFor", (long) (wanted - added));
        }
        player.inventoryContainer.detectAndSendChanges();
        out.put(
            "item",
            Peek.view(stack((String) args.get("item"), integer(args, "count"), (String) args.get("nbt")), 1));
        return args.containsKey("hotbar") ? held(player, integer(args, "hotbar"), out) : out;
    }

    private static int count(EntityPlayerMP player, ItemStack same) {
        int count = 0;
        for (ItemStack held : player.inventory.mainInventory) {
            if (held != null && held.isItemEqual(same) && ItemStack.areItemStackTagsEqual(held, same)) {
                count += held.stackSize;
            }
        }
        return count;
    }

    /** How long give waits for the client to say it has the new slot before it answers anyway. */
    private static final long HELD_WAIT_MS = 2000;
    /** A transaction number neither side uses for a click, which count up from 1. */
    private static final short HELD_ASK = -31_415;

    /**
     * Answers once the client has the slot and said so, twice over so it has had a tick of its own in between. A number
     * key pressed before then can put the client back on the old slot without it ever telling the server, since as far
     * as it knew nothing changed, and from there on each side has something else in the hand.
     */
    private static Object held(EntityPlayerMP player, int slot, Map<String, Object> out) {
        RoundTrip trip = new RoundTrip(
            player.playerNetServerHandler.netManager,
            packet -> packet instanceof C0FPacketConfirmTransaction
                && ((C0FPacketConfirmTransaction) packet).func_149533_d() == HELD_ASK);
        long deadline = System.currentTimeMillis() + HELD_WAIT_MS;
        return new Deferred() {

            private int asked;
            private int lastTick = -1;
            private int still;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.CLIENT_END) return null;
                // A frozen or paused server runs commands but never handles the client's answer
                int tick = MinecraftServer.getServer()
                    .getTickCounter();
                still = tick == lastTick ? still + 1 : 0;
                lastTick = tick;
                boolean late = still > 5 || System.currentTimeMillis() > deadline;
                if (trip.answers() < asked && !late) return null;
                if (asked < 2 && !late) {
                    asked++;
                    player.playerNetServerHandler.sendPacket(new S32PacketConfirmTransaction(0, HELD_ASK, false));
                    return null;
                }
                trip.stop();
                out.put("held", player.inventory.currentItem == slot);
                out.put("clientKnows", trip.answers() >= 2);
                return out;
            }

            @Override
            public void cancel() {
                trip.stop();
            }
        };
    }
}
