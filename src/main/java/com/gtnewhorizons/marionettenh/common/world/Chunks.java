package com.gtnewhorizons.marionettenh.common.world;

import java.util.Map;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * Makes sure the chunk under a command is really there. For one that isn't loaded vanilla hands out an empty stand-in,
 * which reads as air and takes any block it's given and forgets it, so a fill far from every player answered that it
 * had changed everything and had done nothing.
 */
public final class Chunks {

    /** Making more new chunks than this in one go holds the server up for too long. */
    private static final int MOST = 256;

    private Chunks() {}

    public static void load(WorldServer world, int x, int z) {
        if (!loaded(world, x >> 4, z >> 4)) world.theChunkProviderServer.loadChunk(x >> 4, z >> 4);
    }

    /** Every chunk a box touches, corners in any order. */
    public static void load(WorldServer world, int x, int z, int x2, int z2) {
        int cx0 = Math.min(x, x2) >> 4, cx1 = Math.max(x, x2) >> 4;
        int cz0 = Math.min(z, z2) >> 4, cz1 = Math.max(z, z2) >> 4;
        int missing = 0;
        for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) {
            if (!loaded(world, cx, cz) && ++missing > MOST) {
                throw new CommandException(
                    "too_big",
                    "that box has more than " + MOST + " chunks that aren't loaded, do it in smaller pieces");
            }
        }
        if (missing == 0) return;
        for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) load(world, cx << 4, cz << 4);
    }

    /** The tile entity at the command's x, y and z, or null. */
    public static TileEntity tile(Map<String, Object> args) {
        WorldServer world = ServerCommands.world(args);
        int x = Coordinates.block(args, "x"), y = Coordinates.block(args, "y"), z = Coordinates.block(args, "z");
        load(world, x, z);
        return world.getTileEntity(x, y, z);
    }

    public static boolean loaded(Map<String, Object> args) {
        // Not ServerCommands.world, which loads a dimension that has unloaded
        int dim = args.containsKey("dim") ? ((Long) args.get("dim")).intValue() : 0;
        WorldServer world = DimensionManager.getWorld(dim);
        return world != null && loaded(world, Coordinates.block(args, "x") >> 4, Coordinates.block(args, "z") >> 4);
    }

    private static boolean loaded(WorldServer world, int cx, int cz) {
        return world.theChunkProviderServer.chunkExists(cx, cz);
    }
}
