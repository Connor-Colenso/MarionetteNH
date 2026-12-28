package com.gtnewhorizons.marionettenh.compat.ae2;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.Fluid;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.data.Dumps;
import com.gtnewhorizons.marionettenh.common.world.WorldTools;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;

import cpw.mods.fml.common.Loader;

/**
 * ae-network, ae-pattern and ae-craft: an ME network as its own grid sees it, reached through any block on it, without
 * a terminal
 * and its screens. All by reflection, so Marionette doesn't need AE2 to build or run. Server thread only.
 */
public final class AeNetworks {

    private static final String API = "appeng.api.";
    private static final String CRAFTING = API + "networking.crafting.";

    /** Looked up once each, a network can have thousands of nodes and stacks. */
    private static final Map<String, Method> METHODS = new HashMap<>();

    private AeNetworks() {}

    // ---- ae-network ----

    public static Object network(TileEntity tile, Map<String, Object> args) throws ReflectiveOperationException {
        Object node = node(tile, args);
        Object grid = grid(node);
        Pattern filter = CommonCommands.pattern(args, "filter", Pattern.CASE_INSENSITIVE);
        int limit = ((Long) args.get("limit")).intValue();
        Map<String, Object> out = new LinkedHashMap<>();
        if (args.get("insert") != null) out.put("inserted", move(tile, node, grid, args, "insert", "injectItems"));
        if (args.get("extract") != null) out.put("extracted", move(tile, node, grid, args, "extract", "extractItems"));
        nodes(grid, out);
        power(grid, out);
        Object storage = cache(grid, "networking.storage.IStorageGrid");
        out.put("items", stored(call(storage, "getItemInventory"), filter, limit));
        out.put("fluids", stored(call(storage, "getFluidInventory"), filter, limit));
        Object crafting = cache(grid, "networking.crafting.ICraftingGrid");
        out.put("patterns", patterns(crafting, filter, limit));
        List<Object> cpus = new ArrayList<>();
        for (Object cpu : (Iterable<?>) call(crafting, "getCpus")) cpus.add(cpu(cpu, limit));
        out.put("cpus", cpus);
        return out;
    }

    private static void nodes(Object grid, Map<String, Object> out) throws ReflectiveOperationException {
        Map<String, Object> machines = new TreeMap<>();
        long nodes = 0;
        for (Object node : (Iterable<?>) call(grid, "getNodes")) {
            nodes++;
            String name = call(node, "getMachine").getClass()
                .getSimpleName();
            Map<String, Object> row = (Map<String, Object>) machines.computeIfAbsent(name, k -> {
                Map<String, Object> fresh = new LinkedHashMap<>();
                fresh.put("count", 0L);
                fresh.put("active", 0L);
                return fresh;
            });
            row.merge("count", 1L, (a, b) -> (Long) a + (Long) b);
            if (Boolean.TRUE.equals(call(node, "isActive"))) row.merge("active", 1L, (a, b) -> (Long) a + (Long) b);
        }
        out.put("nodes", nodes);
        out.put("machines", machines);
    }

    private static void power(Object grid, Map<String, Object> out) throws ReflectiveOperationException {
        Object pathing = cache(grid, "networking.pathing.IPathingGrid");
        out.put("booting", call(pathing, "isNetworkBooting"));
        out.put("controller", String.valueOf(call(pathing, "getControllerState")));
        Object energy = cache(grid, "networking.energy.IEnergyGrid");
        Map<String, Object> power = new LinkedHashMap<>();
        power.put("powered", call(energy, "isNetworkPowered"));
        power.put("stored", call(energy, "getStoredPower"));
        power.put("max", call(energy, "getMaxStoredPower"));
        power.put("avgUse", call(energy, "getAvgPowerUsage"));
        power.put("avgIn", call(energy, "getAvgPowerInjection"));
        out.put("power", power);
    }

    private static Map<String, Object> stored(Object monitor, Pattern filter, int limit)
        throws ReflectiveOperationException {
        List<Object> rows = new ArrayList<>();
        long types = 0;
        long matching = 0;
        for (Object stack : (Iterable<?>) call(monitor, "getStorageList")) {
            long count = size(stack);
            // The list keeps what's only craftable, and what has run out
            if (count <= 0) continue;
            types++;
            String name = name(stack);
            if (filter != null && !filter.matcher(name)
                .find()) continue;
            if (matching++ < limit) rows.add(row(name, count));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("types", types);
        if (filter != null) out.put("matching", matching);
        out.put("stored", rows);
        return out;
    }

    private static Map<String, Object> patterns(Object crafting, Pattern filter, int limit)
        throws ReflectiveOperationException {
        List<Object> rows = new ArrayList<>();
        long count = 0;
        Map<?, ?> all = (Map<?, ?>) call(crafting, "getCraftingMultiPatterns");
        for (Map.Entry<?, ?> entry : all.entrySet()) {
            String makes = name(entry.getKey());
            for (Object pattern : (Iterable<?>) entry.getValue()) {
                count++;
                if (rows.size() >= limit || filter != null && !filter.matcher(makes)
                    .find()) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("makes", makes);
                row.put("out", stacks(call(pattern, "getCondensedAEOutputs")));
                row.put("in", stacks(call(pattern, "getCondensedAEInputs")));
                row.put("crafting", call(pattern, "isCraftable"));
                rows.add(row);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", count);
        out.put("list", rows);
        return out;
    }

    private static Map<String, Object> cpu(Object cpu, int limit) throws ReflectiveOperationException {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", call(cpu, "getName"));
        out.put("busy", call(cpu, "isBusy"));
        out.put("bytes", call(cpu, "getAvailableStorage"));
        out.put("coProcessors", ((Number) call(cpu, "getCoProcessors")).longValue());
        if (!Boolean.TRUE.equals(call(cpu, "isBusy"))) return out;
        Object making = call(cpu, "getFinalMultiOutput");
        if (making != null) out.put("making", row(name(making), size(making)));
        out.put("remaining", call(cpu, "getRemainingItemCount"));
        out.put("ofItems", call(cpu, "getStartItemCount"));
        out.put("seconds", ((Number) call(cpu, "getElapsedTime")).longValue() / 1_000_000_000L);
        out.put("suspended", call(cpu, "isSuspended"));
        // What it waits for from machines, what it still has to send out, and what it holds
        for (String list : new String[] { "ACTIVE", "PENDING", "STORAGE" }) {
            Object into = Class.forName("appeng.util.item.ItemList")
                .getConstructor()
                .newInstance();
            Object which = constant(CRAFTING + "CraftingItemList", list);
            Method fill = method(cpu.getClass(), "getListOfItem", 2);
            if (fill == null) continue;
            invoke(fill, cpu, into, which);
            List<Object> rows = new ArrayList<>();
            for (Object stack : (Iterable<?>) into) if (rows.size() < limit) rows.add(row(name(stack), size(stack)));
            out.put(list.toLowerCase(java.util.Locale.ROOT), rows);
        }
        return out;
    }

    /** Puts an item in or takes it out as a machine on the network would. Says how many went. */
    private static Object move(TileEntity tile, Object node, Object grid, Map<String, Object> args, String what,
        String how) throws ReflectiveOperationException {
        long count = (Long) args.get("count");
        Object stack = aeStack((String) args.get(what), count);
        Object inventory = call(cache(grid, "networking.storage.IStorageGrid"), "getItemInventory");
        Method move = method(Class.forName(API + "storage.IMEInventory"), how, 3);
        Object back = invoke(
            move,
            inventory,
            stack,
            constant(API + "config.Actionable", "MODULATE"),
            source(grid, node));
        // injectItems gives back what didn't fit, extractItems what came out
        long moved = back == null ? 0 : size(back);
        if ("insert".equals(what)) moved = count - moved;
        return row(name(stack), moved);
    }

    // ---- ae-craft ----

    public static Object craft(TileEntity tile, Map<String, Object> args) throws ReflectiveOperationException {
        Object node = node(tile, args);
        Object grid = grid(node);
        Object crafting = cache(grid, "networking.crafting.ICraftingGrid");
        Object source = source(grid, node);
        Object wanted = aeStack((String) args.get("item"), (Long) args.get("count"));
        Object cpu = cpuNamed(crafting, (String) args.get("cpu"));
        requirePattern(crafting, wanted);
        Method begin = Class.forName(CRAFTING + "ICraftingGrid")
            .getMethod(
                "beginCraftingJob",
                World.class,
                Class.forName(API + "networking.IGrid"),
                Class.forName(API + "networking.security.BaseActionSource"),
                Class.forName(API + "storage.data.IAEItemStack"),
                Class.forName(CRAFTING + "ICraftingCallback"));
        Future<?> planning = (Future<?>) invoke(begin, crafting, tile.getWorldObj(), grid, source, wanted, null);
        boolean start = !Boolean.TRUE.equals(args.get("plan"));
        boolean wait = Boolean.TRUE.equals(args.get("wait"));
        long started = System.currentTimeMillis();
        long deadline = started + CommandTable.ownWaitMs(args);
        Map<String, Object> out = new LinkedHashMap<>();
        return new Deferred() {

            private Object link;
            private Object holder;

            @Override
            public Object poll(com.gtnewhorizons.marionettenh.network.Dispatcher.Phase phase) throws Exception {
                if (link != null) return finished();
                if (!planning.isDone()) {
                    if (System.currentTimeMillis() < deadline) return null;
                    throw new CommandException("timeout", "AE2 was still working the plan out");
                }
                Object job;
                try {
                    job = planning.get();
                } catch (ExecutionException e) {
                    throw new CommandException("failed", "AE2 couldn't plan it: " + e.getCause());
                }
                if (job == null) throw new CommandException("failed", "AE2 gave no plan");
                boolean missing = Boolean.TRUE.equals(call(job, "isSimulation"));
                out.put("making", row(name(wanted), size(wanted)));
                out.put("bytes", call(job, "getByteTotal"));
                out.put("plan", plan(job));
                if (!start) {
                    out.put("enough", !missing);
                    return out;
                }
                if (missing) {
                    throw new CommandException(
                        "missing_items",
                        "the network hasn't got what it takes, the plan has what it wants from storage",
                        out);
                }
                link = submit(crafting, job, cpu, source);
                if (link == null) {
                    throw new CommandException(
                        "no_cpu",
                        "no crafting CPU took it: none is free with " + out.get("bytes") + " bytes, or one is offline",
                        out);
                }
                out.put("started", Boolean.TRUE);
                // AE2 adds an order for the same thing to a job that's running, and the link it gives for that is dead
                // from the start. The CPU's own says what became of it.
                holder = holder(node, call(link, "getCraftingID"));
                if (holder != null) link = held(holder);
                return wait ? null : out;
            }

            private Object finished() throws ReflectiveOperationException {
                long ms = System.currentTimeMillis() - started;
                if (Boolean.TRUE.equals(call(link, "isCanceled"))) {
                    throw new CommandException("cancelled", "the job was cancelled after " + ms + "ms", out);
                }
                if (holder(node, call(link, "getCraftingID")) == null) {
                    boolean there = holder == null;
                    for (Object each : cpus(node)) there |= each == holder;
                    if (!there) {
                        throw new CommandException(
                            "cpu_gone",
                            "the crafting CPU left the network after " + ms + "ms, with the job in it",
                            out);
                    }
                    out.put("done", Boolean.TRUE);
                    out.put("ms", ms);
                    return out;
                }
                if (System.currentTimeMillis() < deadline) return null;
                List<Object> cpus = new ArrayList<>();
                for (Object each : cpus(node)) {
                    if (Boolean.TRUE.equals(call(each, "isBusy"))) cpus.add(cpu(each, 20));
                }
                out.put("cpus", cpus);
                throw new CommandException(
                    "timeout",
                    "it isn't done after " + ms / 1000 + "s, cpus says what it waits for. It goes on without this",
                    out);
            }

            @Override
            public void cancel() {
                if (link == null) planning.cancel(true);
            }
        };
    }

    /** Without one AE2 plans to take it all from storage, which only looks like missing items. */
    private static void requirePattern(Object crafting, Object wanted) throws ReflectiveOperationException {
        String name = name(wanted);
        for (Object makes : ((Map<?, ?>) call(crafting, "getCraftingMultiPatterns")).keySet()) {
            if (name(makes).equals(name)) return;
        }
        Method emits = Class.forName(CRAFTING + "ICraftingGrid")
            .getMethod("canEmitFor", Class.forName(API + "storage.data.IAEItemStack"));
        if (Boolean.TRUE.equals(invoke(emits, crafting, wanted))) return;
        throw new CommandException("no_pattern", "no pattern on this network makes " + name);
    }

    private static Object cpuNamed(Object crafting, String name) throws ReflectiveOperationException {
        if (name == null) return null;
        List<Object> names = new ArrayList<>();
        for (Object cpu : (Iterable<?>) call(crafting, "getCpus")) {
            if (name.equals(call(cpu, "getName"))) return cpu;
            String its = String.valueOf(call(cpu, "getName"));
            names.add(its.isEmpty() ? "(unnamed)" : its);
        }
        throw new CommandException("bad_args", "no CPU called " + name + " on this network, it has " + names);
    }

    private static Object submit(Object crafting, Object job, Object cpu, Object source)
        throws ReflectiveOperationException {
        Method submit = Class.forName(CRAFTING + "ICraftingGrid")
            .getMethod(
                "submitJob",
                Class.forName(CRAFTING + "ICraftingJob"),
                Class.forName(CRAFTING + "ICraftingRequester"),
                Class.forName(CRAFTING + "ICraftingCPU"),
                boolean.class,
                Class.forName(API + "networking.security.BaseActionSource"));
        return invoke(submit, crafting, job, null, cpu, false, source);
    }

    /** The CPU with the job of this id, or null once it's done, cancelled or gone. */
    private static Object holder(Object node, Object id) throws ReflectiveOperationException {
        for (Object cpu : cpus(node)) {
            Object held = held(cpu);
            if (held != null && id.equals(call(held, "getCraftingID"))) return cpu;
        }
        return null;
    }

    private static Object held(Object cpu) throws ReflectiveOperationException {
        return method(cpu.getClass(), "getLastCraftingLink", 0) == null ? null : call(cpu, "getLastCraftingLink");
    }

    /** Through the node each time, a network that splits or joins another gets a new grid. */
    private static Iterable<?> cpus(Object node) throws ReflectiveOperationException {
        return (Iterable<?>) call(cache(grid(node), "networking.crafting.ICraftingGrid"), "getCpus");
    }

    /** What it takes from storage and what it crafts on the way. */
    private static List<Object> plan(Object job) throws ReflectiveOperationException {
        Object into = Class.forName("appeng.util.item.IAEStackList")
            .getConstructor()
            .newInstance();
        invoke(method(Class.forName(CRAFTING + "ICraftingJob"), "populatePlan", 1), job, into);
        List<Object> rows = new ArrayList<>();
        for (Object stack : (Iterable<?>) into) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", name(stack));
            row.put("fromStorage", size(stack));
            row.put("toCraft", call(stack, "getCountRequestable"));
            rows.add(row);
        }
        return rows;
    }

    // ---- ae-pattern ----

    /** Encodes a pattern and puts it in the first free pattern slot of the interface there. */
    public static Object pattern(TileEntity tile, Map<String, Object> args) throws ReflectiveOperationException {
        Object machine = call(node(tile, args), "getMachine");
        Method byName = method(machine.getClass(), "getInventoryByName", 1);
        if (!(byName != null && invoke(byName, machine, "patterns") instanceof IInventory patterns)) {
            throw new CommandException(
                "bad_args",
                machine.getClass()
                    .getSimpleName() + " takes no patterns. Point it at an interface, with side for one on a cable");
        }
        if (Boolean.TRUE.equals(args.get("clear"))) {
            long cleared = 0;
            for (int i = 0; i < patterns.getSizeInventory(); i++) {
                if (patterns.getStackInSlot(i) == null) continue;
                patterns.setInventorySlotContents(i, null);
                cleared++;
            }
            patterns.markDirty();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("cleared", cleared);
            return out;
        }
        if (args.get("in") == null || args.get("out") == null) {
            throw new CommandException("bad_args", "a pattern needs in and out");
        }
        boolean crafting = Boolean.TRUE.equals(args.get("crafting"));
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("in", encode((String) args.get("in"), crafting ? 9 : 0));
        tag.setTag("out", encode((String) args.get("out"), 0));
        tag.setBoolean("crafting", crafting);
        tag.setBoolean("substitute", Boolean.TRUE.equals(args.get("substitute")));
        ItemStack stack = WorldTools.stack("appliedenergistics2:item.ItemEncodedPattern", 1, null);
        stack.setTagCompound(tag);
        // AE2 drops a bad one without a word, so ask it first
        Object details;
        try {
            details = invoke(
                method(
                    stack.getItem()
                        .getClass(),
                    "getPatternForItem",
                    2),
                stack.getItem(),
                stack,
                tile.getWorldObj());
        } catch (RuntimeException e) {
            details = null;
        }
        if (details == null) {
            throw new CommandException(
                "bad_pattern",
                crafting ? "no crafting recipe matches that grid. in goes row by row, - for an empty slot"
                    : "AE2 doesn't accept that pattern");
        }
        for (int i = 0; i < patterns.getSizeInventory(); i++) {
            if (patterns.getStackInSlot(i) != null || !patterns.isItemValidForSlot(i, stack)) continue;
            patterns.setInventorySlotContents(i, stack);
            patterns.markDirty();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("slot", (long) i);
            out.put("in", stacks(call(details, "getCondensedAEInputs")));
            out.put("out", stacks(call(details, "getCondensedAEOutputs")));
            return out;
        }
        throw new CommandException("full", "it has no free pattern slot");
    }

    private static NBTTagList encode(String items, int slots) {
        NBTTagList list = new NBTTagList();
        for (String each : items.split(",")) {
            String key = each.trim();
            NBTTagCompound tag = new NBTTagCompound();
            if (!key.isEmpty() && !"-".equals(key)) {
                int star = key.lastIndexOf('*');
                int count = 1;
                if (star > 0) {
                    try {
                        count = Integer.parseInt(key.substring(star + 1));
                    } catch (NumberFormatException e) {
                        count = 0;
                    }
                    if (count < 1) throw new CommandException("bad_args", "bad count in " + key);
                    key = key.substring(0, star);
                }
                WorldTools.stack(key, count, null)
                    .writeToNBT(tag);
                // Vanilla writes a byte, which 200 of something doesn't fit in
                tag.setInteger("Count", count);
            }
            list.appendTag(tag);
        }
        if (slots > 0 && list.tagCount() > slots) {
            throw new CommandException("bad_args", "a crafting pattern has " + slots + " slots at most");
        }
        while (list.tagCount() < slots) list.appendTag(new NBTTagCompound());
        return list;
    }

    // ---- getting at AE2 ----

    private static Object node(TileEntity tile, Map<String, Object> args) throws ReflectiveOperationException {
        if (!Loader.isModLoaded("appliedenergistics2")) {
            throw new CommandException("needs_ae2", "Applied Energistics 2 is not loaded");
        }
        Class<?> host = Class.forName(API + "networking.IGridHost");
        if (!host.isInstance(tile)) {
            throw new CommandException(
                "not_ae",
                "there is no part of an ME network at those coordinates, but " + (tile == null ? "no tile entity"
                    : tile.getClass()
                        .getName()));
        }
        Method getNode = host.getMethod("getGridNode", ForgeDirection.class);
        String side = (String) args.get("side");
        if (side != null) {
            ForgeDirection to = ForgeDirection.valueOf(side.toUpperCase(java.util.Locale.ROOT));
            Object node;
            // The host only gives what a part shows to the block next to it, which for most is the cable's
            Class<?> parts = Class.forName(API + "parts.IPartHost");
            if (parts.isInstance(tile)) {
                Object part = invoke(parts.getMethod("getPart", ForgeDirection.class), tile, to);
                node = part == null ? null
                    : invoke(
                        Class.forName(API + "parts.IPart")
                            .getMethod("getGridNode"),
                        part);
            } else {
                node = invoke(getNode, tile, to);
            }
            if (node != null) return node;
            throw new CommandException("no_network", "nothing on its " + side + " side is on a network");
        }
        Object node = invoke(getNode, tile, ForgeDirection.UNKNOWN);
        for (ForgeDirection each : ForgeDirection.VALID_DIRECTIONS) {
            if (node == null) node = invoke(getNode, tile, each);
        }
        if (node == null) {
            throw new CommandException("no_network", "it hasn't joined a network yet, that takes a tick or two");
        }
        return node;
    }

    private static Object grid(Object node) throws ReflectiveOperationException {
        Object grid = call(node, "getGrid");
        if (grid == null) throw new CommandException("no_network", "it hasn't joined a network yet, that takes a tick");
        return grid;
    }

    private static Object cache(Object grid, String type) throws ReflectiveOperationException {
        return invoke(method(Class.forName(API + "networking.IGrid"), "getCache", 1), grid, Class.forName(API + type));
    }

    /** Acts as a machine on the network, the given one or else the first that can. */
    private static Object source(Object grid, Object node) throws ReflectiveOperationException {
        Class<?> host = Class.forName(API + "networking.security.IActionHost");
        Object machine = call(node, "getMachine");
        if (!host.isInstance(machine)) {
            for (Object other : (Iterable<?>) call(grid, "getNodes")) {
                machine = call(other, "getMachine");
                if (host.isInstance(machine)) break;
            }
        }
        if (!host.isInstance(machine)) {
            throw new CommandException("no_machine", "nothing on this network can move items, it's only cables");
        }
        return Class.forName(API + "networking.security.MachineSource")
            .getConstructor(host)
            .newInstance(machine);
    }

    private static Object aeStack(String key, long count) throws ReflectiveOperationException {
        ItemStack stack = WorldTools.stack(key, 1, null);
        Object out = Class.forName("appeng.util.item.AEItemStack")
            .getMethod("create", ItemStack.class)
            .invoke(null, stack);
        invoke(method(Class.forName(API + "storage.data.IAEStack"), "setStackSize", 1), out, count);
        return out;
    }

    private static long size(Object stack) throws ReflectiveOperationException {
        return ((Number) call(stack, "getStackSize")).longValue();
    }

    private static String name(Object stack) throws ReflectiveOperationException {
        if (Boolean.TRUE.equals(call(stack, "isItem"))) {
            ItemStack item = ((ItemStack) call(stack, "getItemStack")).copy();
            item.stackSize = 1;
            return Dumps.stackKey(item);
        }
        if (Boolean.TRUE.equals(call(stack, "isFluid"))) {
            return "fluid:" + ((Fluid) call(stack, "getFluid")).getName();
        }
        return String.valueOf(call(stack, "getUnlocalizedName"));
    }

    private static Map<String, Object> row(String name, long count) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("item", name);
        out.put("count", count);
        return out;
    }

    private static List<Object> stacks(Object array) throws ReflectiveOperationException {
        List<Object> out = new ArrayList<>();
        for (int i = 0; array != null && i < Array.getLength(array); i++) {
            Object stack = Array.get(array, i);
            if (stack != null) out.add(row(name(stack), size(stack)));
        }
        return out;
    }

    private static Object constant(String type, String name) throws ReflectiveOperationException {
        return Class.forName(type)
            .getField(name)
            .get(null);
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        Method method = method(target.getClass(), name, 0);
        if (method == null) {
            throw new CommandException("unsupported", "this AE2 has no " + name + " on " + target.getClass());
        }
        return invoke(method, target);
    }

    private static Method method(Class<?> type, String name, int arguments) {
        return METHODS.computeIfAbsent(type.getName() + " " + name + " " + arguments, k -> find(type, name, arguments));
    }

    private static Method find(Class<?> type, String name, int arguments) {
        for (Method method : type.getMethods()) {
            if (method.getName()
                .equals(name) && method.getParameterCount() == arguments
                && !method.isBridge()) {
                // Some of the classes behind the API aren't public
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    private static Object invoke(Method method, Object target, Object... arguments)
        throws ReflectiveOperationException {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException thrown) throw thrown;
            throw e;
        }
    }
}
