package com.gtnewhorizons.marionettenh.common.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.common.data.Nbt;
import com.gtnewhorizons.marionettenh.common.inspect.Peek;
import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.registry.GameData;

/**
 * Read and write any tile entity's inventory slot by slot, NBT included. Resets a machine to a known state between test
 * runs without a player, a GUI or a hopper.
 */
public final class Inventories {

    private Inventories() {}

    public static Object list(Map<String, Object> args) {
        IInventory inv = inventory(args);
        int size = inv.getSizeInventory();
        int from = args.containsKey("from") ? ((Long) args.get("from")).intValue() : 0;
        int to = args.containsKey("to") ? ((Long) args.get("to")).intValue() : size - 1;
        boolean all = Boolean.TRUE.equals(args.get("all"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "tile",
            inv.getClass()
                .getName());
        out.put("size", (long) size);
        out.put("stackLimit", (long) inv.getInventoryStackLimit());
        if (args.containsKey("side") && inv instanceof ISidedInventory) {
            int side = side((String) args.get("side"));
            List<Object> slots = new ArrayList<>();
            for (int s : ((ISidedInventory) inv).getAccessibleSlotsFromSide(side)) slots.add((long) s);
            out.put("sideSlots", slots);
        }
        List<Object> slots = new ArrayList<>();
        long filled = 0;
        for (int i = Math.max(0, from); i <= Math.min(size - 1, to); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (stack != null) filled++;
            if (stack == null && !all) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("slot", (long) i);
            row.put("item", stack == null ? null : Peek.view(stack, 1));
            slots.add(row);
        }
        out.put("filled", filled);
        out.put("slots", slots);
        return out;
    }

    public static Object set(Map<String, Object> args) {
        IInventory inv = inventory(args);
        int slot = ((Long) args.get("slot")).intValue();
        if (slot < 0 || slot >= inv.getSizeInventory())
            throw new CommandException("bad_args", "slot " + slot + " is outside 0.." + (inv.getSizeInventory() - 1));
        ItemStack before = inv.getStackInSlot(slot);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slot", (long) slot);
        out.put("before", before == null ? null : Peek.view(before, 1));
        ItemStack stack = null;
        if (args.containsKey("item")) {
            int count = args.containsKey("count") ? ((Long) args.get("count")).intValue() : 1;
            stack = stack((String) args.get("item"), count, (String) args.get("nbt"));
        } else if (!Boolean.TRUE.equals(args.get("clear"))) {
            throw new CommandException("bad_args", "give --item, or --clear to empty the slot");
        }
        inv.setInventorySlotContents(slot, stack);
        inv.markDirty();
        ItemStack after = inv.getStackInSlot(slot);
        out.put("after", after == null ? null : Peek.view(after, 1));
        return out;
    }

    private static IInventory inventory(Map<String, Object> args) {
        WorldServer world = ServerCommands.world(args);
        int x = coordinate(args, "x"), y = coordinate(args, "y"), z = coordinate(args, "z");
        Chunks.load(world, x, z);
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile == null) throw new CommandException("not_found", "no tile entity at " + x + " " + y + " " + z);
        if (!(tile instanceof IInventory)) throw new CommandException(
            "not_an_inventory",
            tile.getClass()
                .getName() + " has no inventory");
        return (IInventory) tile;
    }

    public static int coordinate(Map<String, Object> args, String name) {
        return Coordinates.block(args, name);
    }

    static int side(String name) {
        for (int i = 0; i < Redstone.SIDES.length; i++) if (Redstone.SIDES[i].equals(name)) return i;
        throw new CommandException("bad_args", "side is one of down, up, north, south, west, east");
    }

    /** modid:name@meta, a count and an optional NBT tag as /give writes it. */
    static ItemStack stack(String key, int count, String nbt) {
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
        if (item == null) throw new CommandException("bad_args", "no item called " + name);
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
}
