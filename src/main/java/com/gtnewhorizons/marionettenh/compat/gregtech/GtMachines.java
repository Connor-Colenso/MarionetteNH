package com.gtnewhorizons.marionettenh.compat.gregtech;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.common.data.Dumps;
import com.gtnewhorizons.marionettenh.common.inspect.Peek;
import com.gtnewhorizons.marionettenh.common.world.Freeze;
import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * Reads GT machines through reflection so GregTech stays optional. A piece that fails to read is reported and skipped.
 */
public final class GtMachines {

    static final String[] MAINTENANCE = { "mWrench", "mScrewdriver", "mSoftMallet", "mHardHammer", "mSolderingTool",
        "mCrowbar" };
    private static final String[] HATCHES = { "mInputBusses", "mOutputBusses", "mInputHatches", "mOutputHatches",
        "mEnergyHatches", "mDynamoHatches", "mMaintenanceHatches", "mMufflerHatches" };

    private interface Read {

        Object get() throws Exception;
    }

    private GtMachines() {}

    /** The MetaTileEntity behind a tile, or null if the tile isn't a GT machine. */
    public static Object metaTile(TileEntity tile) {
        if (tile == null || !tile.getClass()
            .getName()
            .startsWith("gregtech.")) return null;
        Method getter = find(tile, "getMetaTileEntity", 0);
        if (getter == null) return null;
        try {
            return getter.invoke(tile);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    static Object require(TileEntity tile) {
        Object meta = metaTile(tile);
        if (meta == null) {
            throw new CommandException(
                "not_gt",
                "not a GT machine: " + (tile == null ? "no tile entity"
                    : tile.getClass()
                        .getName()));
        }
        return meta;
    }

    private static Method find(Object target, String name, int arguments) {
        return Reflect.method(target, name, arguments);
    }

    static Object call(Object target, String name, Object... arguments) throws ReflectiveOperationException {
        Method method = find(target, name, arguments.length);
        if (method == null) throw new NoSuchMethodException(
            target.getClass()
                .getName() + "."
                + name);
        return method.invoke(target, arguments);
    }

    static Object field(Object target, String name) throws IllegalAccessException {
        return Reflect.field(target.getClass(), name)
            .get(target);
    }

    static boolean hasField(Object target, String name) {
        try {
            Reflect.field(target.getClass(), name);
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private static void put(Map<String, Object> out, List<String> problems, String key, Read read) {
        try {
            Object value = read.get();
            if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
                value = ((Number) value).longValue();
            }
            out.put(key, value);
        } catch (Exception | LinkageError e) {
            // A machine or GT version without this member shouldn't cost the rest of the answer.
            problems.add(key + ": " + e);
        }
    }

    /** A short summary for block replies, without the scanner text or hatches. */
    public static Map<String, Object> brief(TileEntity tile) {
        Object meta = metaTile(tile);
        if (meta == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        out.put(
            "class",
            meta.getClass()
                .getName());
        put(out, problems, "id", () -> call(tile, "getMetaTileID"));
        put(out, problems, "name", () -> call(tile, "getLocalName"));
        return out;
    }

    public static Map<String, Object> describe(TileEntity tile, boolean check) throws ReflectiveOperationException {
        Object meta = require(tile);
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        out.put(
            "class",
            meta.getClass()
                .getName());
        put(out, problems, "id", () -> call(tile, "getMetaTileID"));
        put(out, problems, "name", () -> call(tile, "getLocalName"));
        put(out, problems, "facing", () -> String.valueOf(call(tile, "getFrontFacing")));
        put(out, problems, "active", () -> call(tile, "isActive"));
        put(out, problems, "allowedToWork", () -> call(tile, "isAllowedToWork"));
        put(out, problems, "storedEU", () -> call(tile, "getStoredEU"));
        put(out, problems, "euCapacity", () -> call(tile, "getEUCapacity"));
        put(out, problems, "inputVoltage", () -> call(tile, "getInputVoltage"));
        put(out, problems, "inputAmperage", () -> call(tile, "getInputAmperage"));
        put(out, problems, "progress", () -> call(tile, "getProgress"));
        put(out, problems, "maxProgress", () -> call(tile, "getMaxProgress"));
        put(out, problems, "lastShutDown", () -> display(call(tile, "getLastShutDownReason")));
        if (hasField(meta, "mMachine")) {
            multiblock(meta, tile, check, out, problems);
        }
        put(out, problems, "scanner", () -> scannerLines(tile));
        String frozen = Freeze.hint(tile.getWorldObj());
        if (frozen != null) out.put("frozen", frozen);
        if (!problems.isEmpty()) out.put("problems", problems);
        return out;
    }

    private static void multiblock(Object meta, TileEntity tile, boolean check, Map<String, Object> out,
        List<String> problems) {
        if (check) put(out, problems, "checked", () -> forceCheck(meta, tile));
        put(out, problems, "formed", () -> field(meta, "mMachine"));
        put(out, problems, "structureErrors", () -> structureErrors(meta));
        put(out, problems, "efficiency", () -> field(meta, "mEfficiency"));
        put(out, problems, "eut", () -> hasField(meta, "lEUt") ? field(meta, "lEUt") : field(meta, "mEUt"));
        put(out, problems, "progressTime", () -> field(meta, "mProgresstime"));
        put(out, problems, "maxProgressTime", () -> field(meta, "mMaxProgresstime"));
        put(out, problems, "checkRecipeResult", () -> {
            Object result = call(meta, "getCheckRecipeResult");
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", call(result, "getID"));
            view.put("success", call(result, "wasSuccessful"));
            view.put("text", display(result));
            return view;
        });
        put(out, problems, "maintenance", () -> {
            Map<String, Object> flags = new LinkedHashMap<>();
            flags.put("idealStatus", ((Number) call(meta, "getIdealStatus")).longValue());
            flags.put("repairStatus", ((Number) call(meta, "getRepairStatus")).longValue());
            List<Object> broken = new ArrayList<>();
            for (String tool : MAINTENANCE) {
                if (!Boolean.TRUE.equals(field(meta, tool))) broken.add(tool.substring(1));
            }
            flags.put("needs", broken);
            return flags;
        });
        put(out, problems, "hatches", () -> hatches(meta, problems));
    }

    static boolean forceCheck(Object meta, TileEntity tile) throws ReflectiveOperationException {
        for (Method method : Reflect.methods(meta.getClass())) {
            if (method.getName()
                .equals("checkStructure") && method.getParameterCount() == 2) {
                method.setAccessible(true);
                return Boolean.TRUE.equals(method.invoke(meta, Boolean.TRUE, tile));
            }
        }
        throw new NoSuchMethodException("checkStructure(boolean, IGregTechTileEntity)");
    }

    static List<Object> structureErrors(Object meta) throws IllegalAccessException {
        List<Object> out = new ArrayList<>();
        for (Object error : (Iterable<?>) field(meta, "structureErrors")) {
            out.add(display(error));
        }
        return out;
    }

    /** The readable text of a GT result object. They don't share an interface for it. */
    private static String display(Object value) {
        if (value == null) return null;
        for (String name : new String[] { "getDisplayString", "getKey", "getID" }) {
            Method method = find(value, name, 0);
            if (method == null) continue;
            try {
                Object text = method.invoke(value);
                if (text != null) return ServerCommands.plain(String.valueOf(text));
            } catch (ReflectiveOperationException | RuntimeException e) {
                // try the next one
            }
        }
        return String.valueOf(value);
    }

    /**
     * Scanner lines as plain text. Newer GT5U fills a list of chat components, older builds return encoded strings.
     */
    private static List<Object> scannerLines(Object tile) throws ReflectiveOperationException {
        if (find(tile, "getInfoData", 1) == null) return plainLines(call(tile, "getInfoData"));
        List<Object> lines = new ArrayList<>();
        call(tile, "getInfoData", lines);
        List<Object> out = new ArrayList<>();
        for (Object line : lines) {
            if (!(line instanceof IChatComponent)) continue;
            String text = ((IChatComponent) line).getUnformattedText();
            if (text != null && !text.isEmpty()) out.add(ServerCommands.plain(text));
        }
        return out;
    }

    private static List<Object> plainLines(Object lines) {
        List<Object> out = new ArrayList<>();
        if (lines instanceof String[]) {
            for (String line : (String[]) lines) {
                if (line != null && !line.isEmpty()) out.add(ServerCommands.plain(line));
            }
        }
        return out;
    }

    private static Map<String, Object> hatches(Object meta, List<String> problems) throws IllegalAccessException {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String list : HATCHES) {
            if (!hasField(meta, list)) continue;
            List<Object> rows = new ArrayList<>();
            for (Object hatch : (Iterable<?>) field(meta, list)) {
                rows.add(hatch(hatch, problems));
            }
            if (!rows.isEmpty()) out.put(list.substring(1), rows);
        }
        return out;
    }

    private static Map<String, Object> hatch(Object hatch, List<String> problems) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "class",
            hatch.getClass()
                .getSimpleName());
        put(out, problems, "tier", () -> hasField(hatch, "mTier") ? field(hatch, "mTier") : null);
        try {
            Object base = call(hatch, "getBaseMetaTileEntity");
            put(out, problems, "x", () -> call(base, "getXCoord"));
            put(out, problems, "y", () -> call(base, "getYCoord"));
            put(out, problems, "z", () -> call(base, "getZCoord"));
            if (!Long.valueOf(0)
                .equals(call(base, "getEUCapacity"))) {
                put(out, problems, "storedEU", () -> call(base, "getStoredEU"));
            }
        } catch (ReflectiveOperationException e) {
            problems.add("hatch base: " + e);
        }
        if (hasField(hatch, "mFluid")) {
            put(out, problems, "fluid", () -> Peek.view(field(hatch, "mFluid"), 0));
            if (out.get("fluid") == null) out.remove("fluid");
        }
        if (hasField(hatch, "mInventory")) {
            put(out, problems, "items", () -> items((ItemStack[]) field(hatch, "mInventory")));
            if (out.get("items") instanceof List && ((List<?>) out.get("items")).isEmpty()) out.remove("items");
        }
        return out;
    }

    private static List<Object> items(ItemStack[] stacks) {
        List<Object> out = new ArrayList<>();
        if (stacks == null) return out;
        for (ItemStack stack : stacks) {
            if (stack != null) out.add(Dumps.stackKey(stack));
        }
        return out;
    }

    /** Builds the structure around a controller the way the creative projector does, then reports the check. */
    public static Map<String, Object> build(TileEntity tile, int size, ItemStack trigger)
        throws ReflectiveOperationException {
        Object meta = require(tile);
        Method construct = null;
        for (Method method : Reflect.methods(meta.getClass())) {
            Class<?>[] types = method.getParameterTypes();
            if (method.getName()
                .equals("construct") && types.length == 2
                && types[0] == ItemStack.class
                && types[1] == boolean.class) {
                construct = method;
                break;
            }
        }
        if (construct == null) throw new CommandException(
            "not_constructable",
            meta.getClass()
                .getName() + " can't be auto built");
        construct.setAccessible(true);
        trigger.stackSize = size;
        construct.invoke(meta, trigger, Boolean.FALSE);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "class",
            meta.getClass()
                .getName());
        List<String> problems = new ArrayList<>();
        put(out, problems, "checked", () -> forceCheck(meta, tile));
        put(out, problems, "formed", () -> field(meta, "mMachine"));
        put(out, problems, "structureErrors", () -> structureErrors(meta));
        if (!problems.isEmpty()) out.put("problems", problems);
        return out;
    }

    public static void setFacing(TileEntity tile, int facing) throws ReflectiveOperationException {
        call(tile, "setFrontFacing", ForgeDirection.getOrientation(facing));
    }

    static Object fluidView(FluidStack fluid) {
        return Peek.view(fluid, 0);
    }
}
