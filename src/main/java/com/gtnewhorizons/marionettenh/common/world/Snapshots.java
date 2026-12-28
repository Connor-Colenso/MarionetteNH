package com.gtnewhorizons.marionettenh.common.world;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.gtnewhorizons.marionettenh.MarionetteNH;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.compat.forgemultipart.Multiparts;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;

import cpw.mods.fml.common.registry.GameData;

/**
 * Save a box of blocks and tile entities to a file and put it back later, so a test can start every run from the same
 * state without reloading the world. Entities are not included. Multipart tiles go back through ForgeMultipart's own
 * loader so their parts reconnect.
 */
public final class Snapshots {

    static final String DIR = "marionette/snapshots";
    static final long MAX_VOLUME = 262_144;
    private static final long SETTLE_MS = 3000;
    private static final int VERSION = 1;
    /** Placement passes, enough for blocks that hang off blocks that hang off blocks. */
    private static final int PASSES = 4;

    private Snapshots() {}

    public static Object snapshot(Map<String, Object> args) {
        String name = (String) args.get("name");
        if (name == null) return list();
        checkName(name);
        WorldServer world = ServerCommands.world(args);
        int[] box = box(args);
        int x0 = box[0], y0 = box[1], z0 = box[2], sx = box[3], sy = box[4], sz = box[5];
        Chunks.load(world, x0, z0, x0 + sx - 1, z0 + sz - 1);
        NBTTagCompound root = new NBTTagCompound();
        root.setInteger("version", VERSION);
        root.setInteger("dim", world.provider.dimensionId);
        root.setIntArray("origin", new int[] { x0, y0, z0 });
        root.setIntArray("size", new int[] { sx, sy, sz });
        Map<String, Integer> palette = new LinkedHashMap<>();
        int[] blocks = new int[sx * sy * sz];
        int[] metas = new int[blocks.length];
        NBTTagList tiles = new NBTTagList();
        long solid = 0;
        for (int dy = 0; dy < sy; dy++) for (int dz = 0; dz < sz; dz++) for (int dx = 0; dx < sx; dx++) {
            int x = x0 + dx, y = y0 + dy, z = z0 + dz;
            Block block = world.getBlock(x, y, z);
            if (block != Blocks.air) solid++;
            String id = GameData.getBlockRegistry()
                .getNameForObject(block);
            Integer index = palette.get(id);
            if (index == null) palette.put(id, index = palette.size());
            int i = index(dx, dy, dz, sx, sz);
            blocks[i] = index;
            metas[i] = world.getBlockMetadata(x, y, z);
            TileEntity tile = world.getTileEntity(x, y, z);
            if (tile != null) {
                NBTTagCompound tag = new NBTTagCompound();
                tile.writeToNBT(tag);
                NBTTagCompound entry = new NBTTagCompound();
                entry.setIntArray("at", new int[] { dx, dy, dz });
                entry.setTag("tag", tag);
                tiles.appendTag(entry);
            }
        }
        NBTTagList names = new NBTTagList();
        for (String id : palette.keySet()) names.appendTag(new NBTTagString(id));
        root.setTag("palette", names);
        root.setIntArray("blocks", blocks);
        root.setIntArray("metas", metas);
        root.setTag("tiles", tiles);
        File file = file(name);
        file.getParentFile()
            .mkdirs();
        // Beside it first, so a full disk doesn't cost the snapshot that was there
        File fresh = new File(file.getPath() + ".new");
        try {
            try (OutputStream out = new FileOutputStream(fresh)) {
                CompressedStreamTools.writeCompressed(root, out);
            }
            Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            fresh.delete();
            throw new CommandException("io", "can't write " + file + ": " + e.getMessage());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("file", file.getPath());
        out.put("dim", (long) world.provider.dimensionId);
        out.put("from", coords(x0, y0, z0));
        out.put("to", coords(x0 + sx - 1, y0 + sy - 1, z0 + sz - 1));
        out.put("volume", (long) blocks.length);
        out.put("blocks", solid);
        out.put("tiles", (long) tiles.tagCount());
        out.put("bytes", file.length());
        return out;
    }

    public static Object restore(Map<String, Object> args) {
        String name = (String) args.get("name");
        checkName(name);
        File file = file(name);
        if (!file.isFile()) throw new CommandException("not_found", "no snapshot called " + name);
        NBTTagCompound root;
        try (InputStream in = new FileInputStream(file)) {
            root = CompressedStreamTools.readCompressed(in);
        } catch (IOException e) {
            throw new CommandException("io", "can't read " + file + ": " + e.getMessage());
        }
        if (!args.containsKey("dim")) {
            args = new HashMap<>(args);
            args.put("dim", (long) root.getInteger("dim"));
        }
        WorldServer world = ServerCommands.world(args);
        int[] origin = root.getIntArray("origin"), size = root.getIntArray("size");
        int x0 = args.containsKey("x") ? Inventories.coordinate(args, "x") : origin[0];
        int y0 = args.containsKey("y") ? Inventories.coordinate(args, "y") : origin[1];
        int z0 = args.containsKey("z") ? Inventories.coordinate(args, "z") : origin[2];
        int sx = size[0], sy = size[1], sz = size[2];
        if (y0 >= world.getHeight() || y0 + sy <= 0) {
            throw new CommandException(
                "bad_args",
                "none of it fits in the world, it would go from y " + y0 + " to " + (y0 + sy - 1));
        }
        Chunks.load(world, x0, z0, x0 + sx - 1, z0 + sz - 1);
        NBTTagList names = root.getTagList("palette", 8);
        Block[] palette = new Block[names.tagCount()];
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < palette.length; i++) {
            String id = names.getStringTagAt(i);
            palette[i] = GameData.getBlockRegistry()
                .getObject(id);
            if (palette[i] == null || (palette[i] == Blocks.air && !"minecraft:air".equals(id))) {
                missing.add(id);
                palette[i] = Blocks.air;
            }
        }
        int[] blocks = root.getIntArray("blocks"), metas = root.getIntArray("metas");

        // Tile entities first out of the way, then every block without neighbour updates, so nothing reacts to a
        // half restored area. Updates go out once at the end.
        long changed = 0;
        // Blocks that hang off a neighbour (torches, levers, signs, monitors on a reactor) pop off when they go in
        // before it. Each pass places what isn't right yet, so they stick once their neighbour is there.
        // restoringBlockSnapshots stops the pops dropping items.
        long notPlaced = 0;
        boolean wasRestoring = world.restoringBlockSnapshots;
        world.restoringBlockSnapshots = true;
        try {
            for (int pass = 0; pass < PASSES; pass++) {
                notPlaced = 0;
                for (int dy = 0; dy < sy; dy++) for (int dz = 0; dz < sz; dz++) for (int dx = 0; dx < sx; dx++) {
                    int x = x0 + dx, y = y0 + dy, z = z0 + dz;
                    int i = index(dx, dy, dz, sx, sz);
                    Block block = palette[blocks[i]];
                    boolean right = world.getBlock(x, y, z) == block && world.getBlockMetadata(x, y, z) == metas[i];
                    if (pass == 0) {
                        if (!right) changed++;
                    } else if (right) continue;
                    if (world.getTileEntity(x, y, z) != null) world.removeTileEntity(x, y, z);
                    world.setBlock(x, y, z, block, metas[i], 2);
                    if (world.getTileEntity(x, y, z) != null) world.removeTileEntity(x, y, z);
                    if (world.getBlock(x, y, z) != block) notPlaced++;
                }
                if (notPlaced == 0) break;
            }
            // Some blocks pick their own meta when placed (a chest faces away from walls). Put the saved one back
            // without placing again.
            for (int dy = 0; dy < sy; dy++) for (int dz = 0; dz < sz; dz++) for (int dx = 0; dx < sx; dx++) {
                int x = x0 + dx, y = y0 + dy, z = z0 + dz;
                int i = index(dx, dy, dz, sx, sz);
                if (world.getBlock(x, y, z) == palette[blocks[i]] && world.getBlockMetadata(x, y, z) != metas[i]) {
                    world.setBlockMetadataWithNotify(x, y, z, metas[i], 2);
                }
            }
        } finally {
            world.restoringBlockSnapshots = wasRestoring;
        }
        NBTTagList tiles = root.getTagList("tiles", 10);
        long restored = 0;
        List<String> failed = new ArrayList<>();
        for (int i = 0; i < tiles.tagCount(); i++) {
            NBTTagCompound entry = tiles.getCompoundTagAt(i);
            int[] at = entry.getIntArray("at");
            int x = x0 + at[0], y = y0 + at[1], z = z0 + at[2];
            NBTTagCompound tag = (NBTTagCompound) entry.getCompoundTag("tag")
                .copy();
            tag.setInteger("x", x);
            tag.setInteger("y", y);
            tag.setInteger("z", z);
            try {
                TileEntity tile = load(world, tag);
                if (tile == null) {
                    failed.add(tag.getString("id") + " at " + x + " " + y + " " + z);
                    continue;
                }
                world.setTileEntity(x, y, z, tile);
                afterMultipart(world, tile);
                restored++;
            } catch (Throwable t) {
                failed.add(tag.getString("id") + " at " + x + " " + y + " " + z + ": " + t);
            }
        }
        notifyAll(world, x0, y0, z0, sx, sy, sz, true);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("dim", (long) world.provider.dimensionId);
        out.put("from", coords(x0, y0, z0));
        out.put("to", coords(x0 + sx - 1, y0 + sy - 1, z0 + sz - 1));
        out.put("blocksChanged", Math.max(0, changed - notPlaced));
        out.put("tilesRestored", restored);
        if (!failed.isEmpty()) out.put("tilesFailed", failed);
        if (!missing.isEmpty()) out.put("missingBlocks", missing);
        if (notPlaced > 0) out.put("blocksThatWouldNotStay", notPlaced);
        // Many tile entities (IC2 among them) only set themselves up on their first tick, so a wire that looked at
        // them during the first pass may have decided there was nothing to connect to. A second pass once they have
        // ticked fixes that. The reply waits for it.
        MinecraftServer server = MinecraftServer.getServer();
        int target = server.getTickCounter() + 2;
        long deadline = System.currentTimeMillis() + SETTLE_MS;
        int fx0 = x0, fy0 = y0, fz0 = z0;
        return (Deferred) phase -> {
            if (server.getTickCounter() < target) {
                if (System.currentTimeMillis() < deadline) return null;
                out.put(
                    "note",
                    "the server isn't ticking (frozen?), so blocks that set themselves up on their first tick may need"
                        + " a neighbour update once it does");
            }
            notifyAll(world, fx0, fy0, fz0, sx, sy, sz, false);
            return out;
        };
    }

    private static void notifyAll(WorldServer world, int x0, int y0, int z0, int sx, int sy, int sz, boolean sync) {
        for (int dy = 0; dy < sy; dy++) for (int dz = 0; dz < sz; dz++) for (int dx = 0; dx < sx; dx++) {
            int x = x0 + dx, y = y0 + dy, z = z0 + dz;
            if (sync) world.markBlockForUpdate(x, y, z);
            world.notifyBlocksOfNeighborChange(x, y, z, world.getBlock(x, y, z));
        }
    }

    private static Object list() {
        File dir = MinecraftServer.getServer()
            .getFile(DIR);
        List<Object> rows = new ArrayList<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".dat"));
        if (files != null) for (File f : files) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(
                "name",
                f.getName()
                    .substring(
                        0,
                        f.getName()
                            .length() - 4));
            row.put("bytes", f.length());
            row.put("modified", f.lastModified());
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dir", dir.getAbsolutePath());
        out.put("snapshots", rows);
        return out;
    }

    /** Multipart tiles are saved under their own id and only ForgeMultipart knows how to rebuild them. */
    private static TileEntity load(World world, NBTTagCompound tag) throws ReflectiveOperationException {
        if ("savedMultipart".equals(tag.getString("id"))) {
            Class<?> helper = Class.forName("codechicken.multipart.MultipartHelper");
            Method create = helper.getMethod("createTileFromNBT", World.class, NBTTagCompound.class);
            return (TileEntity) create.invoke(null, world, tag);
        }
        return TileEntity.createAndLoadEntity(tag);
    }

    private static void afterMultipart(World world, TileEntity tile) {
        try {
            // Not getMethod, which has to load every class the tile's methods name, client ones too
            Multiparts.invoke(tile, "onMoved", MethodType.methodType(void.class));
            Class<?> helper = Class.forName("codechicken.multipart.MultipartHelper");
            helper.getMethod("sendDescPacket", World.class, TileEntity.class)
                .invoke(null, world, tile);
        } catch (NoSuchMethodException | ClassNotFoundException e) {
            // Not a multipart tile.
        } catch (Throwable t) {
            MarionetteNH.LOG.warn("a restored multipart may not show until its chunk is sent again", t);
        }
    }

    /** Index of a block in a snapshot, x fastest, then z, then y. */
    public static int index(int dx, int dy, int dz, int sx, int sz) {
        return (dy * sz + dz) * sx + dx;
    }

    /** Lowest corner and size of the box the arguments describe, checked against the size limit. */
    static int[] box(Map<String, Object> args) {
        int x = Inventories.coordinate(args, "x"), y = Inventories.coordinate(args, "y"),
            z = Inventories.coordinate(args, "z");
        int x2 = Inventories.coordinate(args, "x2"), y2 = Inventories.coordinate(args, "y2"),
            z2 = Inventories.coordinate(args, "z2");
        int y0 = Math.max(0, Math.min(y, y2)), y1 = Math.min(255, Math.max(y, y2));
        if (y1 < y0) throw new CommandException("bad_args", "y and y2 are both outside the world, 0 to 255");
        int[] box = { Math.min(x, x2), y0, Math.min(z, z2), Math.abs(x - x2) + 1, y1 - y0 + 1, Math.abs(z - z2) + 1 };
        long volume = (long) box[3] * box[4] * box[5];
        if (volume > MAX_VOLUME) throw new CommandException(
            "too_big",
            volume + " blocks is more than the " + MAX_VOLUME + " a snapshot holds");
        return box;
    }

    private static void checkName(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_.-]+"))
            throw new CommandException("bad_args", "a snapshot name is letters, digits, dot, dash and underscore");
    }

    private static File file(String name) {
        return MinecraftServer.getServer()
            .getFile(DIR + "/" + name + ".dat")
            .getAbsoluteFile();
    }

    private static List<Object> coords(int x, int y, int z) {
        List<Object> out = new ArrayList<>();
        out.add((long) x);
        out.add((long) y);
        out.add((long) z);
        return out;
    }
}
