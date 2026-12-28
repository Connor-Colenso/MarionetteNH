package com.gtnewhorizons.marionettenh.common.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.registry.GameData;

/**
 * Redstone as the world sees it at a block: the power reaching it from each side, and what it gives out. These are the
 * same calls machines and conduits use to decide whether they are powered, so the answer matches their behaviour.
 */
public final class Redstone {

    public static final String[] SIDES = { "down", "up", "north", "south", "west", "east" };
    private static final long MAX_BOX = 32768;
    private static final int MAX_LISTED = 200;

    private Redstone() {}

    public static Object run(Map<String, Object> args) {
        WorldServer world = ServerCommands.world(args);
        int x = Inventories.coordinate(args, "x"), y = Inventories.coordinate(args, "y"),
            z = Inventories.coordinate(args, "z");
        Chunks.load(world, x, z);
        if (!args.containsKey("x2")) return at(world, x, y, z);
        int x2 = Inventories.coordinate(args, "x2"), y2 = Inventories.coordinate(args, "y2"),
            z2 = Inventories.coordinate(args, "z2");
        int x0 = Math.min(x, x2), x1 = Math.max(x, x2), y0 = Math.max(0, Math.min(y, y2)),
            y1 = Math.min(255, Math.max(y, y2)), z0 = Math.min(z, z2), z1 = Math.max(z, z2);
        long volume = (long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1);
        if (volume > MAX_BOX) throw new CommandException("too_big", volume + " blocks, a box is at most " + MAX_BOX);
        Chunks.load(world, x, z, x2, z2);
        List<Object> powered = new ArrayList<>();
        int count = 0;
        for (int by = y0; by <= y1; by++) for (int bz = z0; bz <= z1; bz++) for (int bx = x0; bx <= x1; bx++) {
            int level = world.getStrongestIndirectPower(bx, by, bz);
            if (level <= 0) continue;
            count++;
            if (powered.size() >= MAX_LISTED) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("x", (long) bx);
            row.put("y", (long) by);
            row.put("z", (long) bz);
            row.put("block", name(world.getBlock(bx, by, bz)));
            row.put("power", (long) level);
            powered.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("volume", volume);
        out.put("poweredCount", (long) count);
        out.put("powered", powered);
        if (count > powered.size()) out.put("truncated", Boolean.TRUE);
        return out;
    }

    /** Everything about one block: input per side, the strongest input, and what the block itself emits. */
    static Map<String, Object> at(WorldServer world, int x, int y, int z) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", (long) x);
        out.put("y", (long) y);
        out.put("z", (long) z);
        Block block = world.getBlock(x, y, z);
        out.put("block", name(block));
        out.put("powered", world.isBlockIndirectlyGettingPowered(x, y, z));
        out.put("power", (long) world.getStrongestIndirectPower(x, y, z));
        out.put("strongPower", (long) world.getBlockPowerInput(x, y, z));
        Map<String, Object> in = new LinkedHashMap<>();
        Map<String, Object> outputs = new LinkedHashMap<>();
        for (int side = 0; side < 6; side++) {
            ForgeDirection d = ForgeDirection.getOrientation(side);
            int nx = x + d.offsetX, ny = y + d.offsetY, nz = z + d.offsetZ;
            int weak = world.getIndirectPowerLevelTo(nx, ny, nz, side);
            int strong = world.isBlockProvidingPowerTo(nx, ny, nz, side);
            if (weak > 0 || strong > 0) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("from", name(world.getBlock(nx, ny, nz)));
                s.put("power", (long) weak);
                s.put("strong", (long) strong);
                in.put(SIDES[side], s);
            }
            // Vanilla asks a block for power with the side as seen from the receiver, so the opposite of ours.
            int emitWeak = block.isProvidingWeakPower(
                world,
                x,
                y,
                z,
                d.getOpposite()
                    .ordinal());
            int emitStrong = block.isProvidingStrongPower(
                world,
                x,
                y,
                z,
                d.getOpposite()
                    .ordinal());
            if (emitWeak > 0 || emitStrong > 0) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("power", (long) emitWeak);
                s.put("strong", (long) emitStrong);
                outputs.put(SIDES[side], s);
            }
        }
        out.put("inputs", in);
        out.put("outputs", outputs);
        return out;
    }

    static String name(Block block) {
        return GameData.getBlockRegistry()
            .getNameForObject(block);
    }

    /** The power at a block, for watch. */
    public static int power(WorldServer world, int x, int y, int z) {
        return world.getStrongestIndirectPower(x, y, z);
    }
}
