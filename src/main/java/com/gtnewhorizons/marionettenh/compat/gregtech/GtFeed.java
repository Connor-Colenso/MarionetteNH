package com.gtnewhorizons.marionettenh.compat.gregtech;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidHandler;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.data.Dumps;
import com.gtnewhorizons.marionettenh.common.world.Freeze;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

import cpw.mods.fml.common.registry.GameData;

/**
 * Feeds a GT machine. Items and fluid go through the same sided interfaces a conveyor or pipe uses, so the machine's
 * own
 * rules decide what it takes. Power is the one cheat, it is written straight into the buffer.
 */
public final class GtFeed implements Deferred {

    private static final String[] ENERGY_LISTS = { "mEnergyHatches", "mExoticEnergyHatches" };
    private static final int SIDES = 6;
    /** Outputs land a moment after the progress counter resets. */
    private static final int SETTLE_TICKS = 2;

    private final TileEntity tile;
    private final List<Object> energy;
    private final Map<String, Object> out;
    private final long deadlineMs;
    private final long startTick;
    private boolean started;
    private long lastProgress;
    private long recipeTicks;
    private long finishedTick = -1;

    private GtFeed(TileEntity tile, List<Object> energy, Map<String, Object> out, long deadlineMs) {
        this.tile = tile;
        this.energy = energy;
        this.out = out;
        this.deadlineMs = deadlineMs;
        startTick = tile.getWorldObj()
            .getTotalWorldTime();
    }

    public static Object start(TileEntity tile, Map<String, Object> args) throws ReflectiveOperationException {
        Object meta = GtMachines.require(tile);
        ItemStack stack = stack(args);
        FluidStack fluid = fluid(args);
        boolean run = Boolean.TRUE.equals(args.get("run"));
        boolean power = run || Boolean.TRUE.equals(args.get("power"));
        boolean fix = Boolean.TRUE.equals(args.get("fix"));
        boolean enable = run || Boolean.TRUE.equals(args.get("enable"));
        if (!power && !fix && !enable && stack == null && fluid == null) {
            throw new CommandException(
                "bad_args",
                "nothing to do, give --power, --item, --fluid, --fix, --enable or --run");
        }
        boolean multi = GtMachines.hasField(meta, "mMachine");
        // A check also refreshes the hatch lists, which won't include a hatch placed since the last one.
        if (multi && !GtMachines.forceCheck(meta, tile)) {
            throw new CommandException(
                "not_formed",
                "the multiblock isn't formed: " + GtMachines.structureErrors(meta));
        }
        // Everything is looked up first, so a machine missing one hatch doesn't end up half fed.
        List<Object> buses = stack == null ? null : inputs(tile, meta, multi, "mInputBusses", "input bus");
        List<Object> tanks = fluid == null ? null : inputs(tile, meta, multi, "mInputHatches", "input hatch");
        List<Object> energy = power ? energyTargets(tile, meta, multi) : new ArrayList<>();
        Map<String, Object> out = new LinkedHashMap<>();
        if (fix) out.put("fixed", fixMaintenance(meta, multi));
        if (enable) {
            // What a soft mallet does: a machine switched off, or shut down on power loss, starts again.
            Map<String, Object> enabled = new LinkedHashMap<>();
            enabled.put("was", GtMachines.call(tile, "isAllowedToWork"));
            GtMachines.call(tile, "enableWorking");
            enabled.put("now", GtMachines.call(tile, "isAllowedToWork"));
            out.put("enabled", enabled);
        }
        Map<String, Object> inserted = null;
        if (stack != null) {
            inserted = insert(buses, stack);
            out.put("item", inserted);
        }
        if (fluid != null) out.put("fluid", pump(tanks, fluid));
        if (power) out.put("power", fill(energy));
        // No point waiting out the timeout for a recipe when the machine wouldn't take the item.
        boolean refused = inserted != null && Long.valueOf(0)
            .equals(inserted.get("inserted"));
        if (run && !refused) {
            long limit = (long) (((Number) args.get("timeout")).doubleValue() * 1000);
            return new GtFeed(tile, energy, out, System.currentTimeMillis() + limit);
        }
        finish(tile, out);
        return out;
    }

    @Override
    public Object poll(Phase phase) throws ReflectiveOperationException {
        // With nobody on a server the machine would stop halfway through its recipe
        Freeze.keepTicking(tile.getWorldObj());
        fill(energy);
        if (phase != Phase.CLIENT_END) return null;
        long max = ((Number) GtMachines.call(tile, "getMaxProgress")).longValue();
        long progress = ((Number) GtMachines.call(tile, "getProgress")).longValue();
        long tick = tile.getWorldObj()
            .getTotalWorldTime();
        if (finishedTick < 0) {
            if (max > 0 && !started) {
                started = true;
                recipeTicks = max;
            } else if (started && (max <= 0 || progress < lastProgress)) {
                finishedTick = tick;
            }
        }
        lastProgress = progress;
        boolean done = finishedTick >= 0 && tick >= finishedTick + SETTLE_TICKS;
        if (!done && System.currentTimeMillis() < deadlineMs) return null;
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("started", started);
        run.put("finished", finishedTick >= 0);
        run.put("recipeTicks", recipeTicks);
        run.put("ticksWaited", tick - startTick);
        out.put("run", run);
        finish(tile, out);
        return out;
    }

    private static void finish(TileEntity tile, Map<String, Object> out) throws ReflectiveOperationException {
        out.put("inventory", contents(tile));
        out.put("machine", GtMachines.describe(tile, false));
    }

    // ---- what to feed ----

    private static ItemStack stack(Map<String, Object> args) {
        String key = (String) args.get("item");
        if (key == null) return null;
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
        Item item = GameData.getItemRegistry()
            .getObject(name);
        if (item == null) throw new CommandException("bad_args", "no item called " + name);
        return new ItemStack(item, ((Long) args.get("count")).intValue(), meta);
    }

    private static FluidStack fluid(Map<String, Object> args) {
        String name = (String) args.get("fluid");
        if (name == null) return null;
        Fluid fluid = FluidRegistry.getFluid(name);
        if (fluid == null) throw new CommandException("bad_args", "no fluid called " + name);
        return new FluidStack(fluid, ((Long) args.get("amount")).intValue());
    }

    // ---- where it goes ----

    private static List<Object> bases(Object meta, String list) throws ReflectiveOperationException {
        List<Object> out = new ArrayList<>();
        if (!GtMachines.hasField(meta, list)) return out;
        for (Object hatch : (Iterable<?>) GtMachines.field(meta, list)) {
            out.add(GtMachines.call(hatch, "getBaseMetaTileEntity"));
        }
        return out;
    }

    private static List<Object> inputs(TileEntity tile, Object meta, boolean multi, String list, String what)
        throws ReflectiveOperationException {
        if (!multi) {
            List<Object> single = new ArrayList<>();
            single.add(tile);
            return single;
        }
        List<Object> found = bases(meta, list);
        if (found.isEmpty()) throw new CommandException("no_input", "this multiblock has no " + what);
        return found;
    }

    private static List<Object> energyTargets(TileEntity tile, Object meta, boolean multi)
        throws ReflectiveOperationException {
        List<Object> out = new ArrayList<>();
        if (!multi) {
            out.add(tile);
            return out;
        }
        for (String list : ENERGY_LISTS) {
            out.addAll(bases(meta, list));
        }
        if (out.isEmpty()) throw new CommandException("no_input", "this multiblock has no energy hatch");
        return out;
    }

    // ---- feeding ----

    private static boolean fixMaintenance(Object meta, boolean multi) throws IllegalAccessException {
        if (!multi) throw new CommandException("bad_args", "--fix is for multiblocks");
        for (String tool : GtMachines.MAINTENANCE) {
            Reflect.field(meta.getClass(), tool)
                .setBoolean(meta, true);
        }
        return true;
    }

    private static Map<String, Object> fill(List<Object> targets) throws ReflectiveOperationException {
        long stored = 0;
        long capacity = 0;
        for (Object target : targets) {
            long cap = ((Number) GtMachines.call(target, "getEUCapacity")).longValue();
            long now = ((Number) GtMachines.call(target, "getStoredEU")).longValue();
            if (now < cap) GtMachines.call(target, "increaseStoredEnergyUnits", cap - now, Boolean.TRUE);
            stored += Math.max(now, cap);
            capacity += cap;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("storedEU", stored);
        out.put("capacityEU", capacity);
        return out;
    }

    private static Map<String, Object> insert(List<Object> targets, ItemStack stack) {
        int left = stack.stackSize;
        for (Object target : targets) {
            if (target instanceof IInventory) left = insertInto((IInventory) target, stack, left);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("requested", (long) stack.stackSize);
        out.put("inserted", (long) (stack.stackSize - left));
        return out;
    }

    private static int insertInto(IInventory inventory, ItemStack stack, int count) {
        ISidedInventory sided = inventory instanceof ISidedInventory ? (ISidedInventory) inventory : null;
        int left = count;
        for (int side = 0; side < SIDES && left > 0; side++) {
            int[] slots = sided != null ? sided.getAccessibleSlotsFromSide(side) : allSlots(inventory);
            for (int i = 0; i < slots.length && left > 0; i++) {
                ItemStack probe = stack.copy();
                probe.stackSize = left;
                if (inventory.isItemValidForSlot(slots[i], probe)
                    && (sided == null || sided.canInsertItem(slots[i], probe, side))) {
                    left -= put(inventory, slots[i], probe);
                }
            }
        }
        return left;
    }

    private static int[] allSlots(IInventory inventory) {
        int[] slots = new int[inventory.getSizeInventory()];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = i;
        }
        return slots;
    }

    /** How many went in. */
    private static int put(IInventory inventory, int slot, ItemStack stack) {
        int limit = Math.min(inventory.getInventoryStackLimit(), stack.getMaxStackSize());
        ItemStack existing = inventory.getStackInSlot(slot);
        if (existing == null) {
            ItemStack placed = stack.copy();
            placed.stackSize = Math.min(stack.stackSize, limit);
            inventory.setInventorySlotContents(slot, placed);
            return placed.stackSize;
        }
        if (!existing.isItemEqual(stack) || !ItemStack.areItemStackTagsEqual(existing, stack)) return 0;
        int moved = Math.min(stack.stackSize, limit - existing.stackSize);
        if (moved <= 0) return 0;
        existing.stackSize += moved;
        inventory.markDirty();
        return moved;
    }

    private static Map<String, Object> pump(List<Object> targets, FluidStack fluid) {
        int left = fluid.amount;
        for (Object target : targets) {
            if (!(target instanceof IFluidHandler)) continue;
            for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                if (left <= 0) break;
                left -= ((IFluidHandler) target).fill(side, new FluidStack(fluid.getFluid(), left), true);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("requested", (long) fluid.amount);
        out.put("filled", (long) (fluid.amount - left));
        return out;
    }

    private static Map<String, Object> contents(TileEntity tile) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!(tile instanceof IInventory)) return out;
        IInventory inventory = (IInventory) tile;
        for (int i = 0; i < inventory.getSizeInventory(); i++) {
            ItemStack stack = inventory.getStackInSlot(i);
            if (stack != null) out.put(String.valueOf(i), Dumps.stackKey(stack));
        }
        return out;
    }
}
