package com.gtnewhorizons.marionettenh.common;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import net.minecraft.block.Block;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.gtnewhorizons.marionettenh.server.CommandException;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameData;

/**
 * gt-ores: GregTech ores placed through the same call world gen makes, so they come out natural. An ore drilling plant
 * or miner only takes natural ores, and a placed ore item isn't one. All by reflection, GT is not a compile dependency.
 */
final class GtOres {

    private static final long MAX_VOLUME = 32768;

    private GtOres() {}

    static Object run(Map<String, Object> args) throws Exception {
        if (!Loader.isModLoaded("gregtech")) throw new CommandException("no_gregtech", "GregTech isn't loaded");
        Class<?> manager;
        Class<?> materialType;
        Class<?> stoneType;
        Class<?> stones;
        try {
            manager = Class.forName("gregtech.common.ores.OreManager");
            materialType = Class.forName("gregtech.api.interfaces.IOreMaterial");
            stoneType = Class.forName("gregtech.api.interfaces.IStoneType");
            stones = Class.forName("gregtech.api.enums.StoneType");
        } catch (ClassNotFoundException e) {
            throw new CommandException("old_gregtech", "this GregTech has no OreManager, gt-ores needs a newer one");
        }
        String name = (String) args.get("material");
        Object material = material(name, materialType);
        if (material == null) throw new CommandException("not_found", "no ore material " + name + similar(name));
        Object stone = stone(stones, (String) args.get("stone"));
        boolean small = Boolean.TRUE.equals(args.get("small"));
        WorldServer world = ServerCommands.world(args);
        int x = coordinate(args, "x");
        int y = coordinate(args, "y");
        int z = coordinate(args, "z");
        int x2 = args.get("x2") == null ? x : ((Long) args.get("x2")).intValue();
        int y2 = args.get("y2") == null ? y : ((Long) args.get("y2")).intValue();
        int z2 = args.get("z2") == null ? z : ((Long) args.get("z2")).intValue();
        long volume = (long) (Math.abs(x2 - x) + 1) * (Math.abs(y2 - y) + 1) * (Math.abs(z2 - z) + 1);
        if (volume > MAX_VOLUME) throw new CommandException("too_big", volume + " blocks is more than " + MAX_VOLUME);
        Method place = manager.getMethod(
            "setOreForWorldGen",
            World.class,
            int.class,
            int.class,
            int.class,
            stoneType,
            materialType,
            boolean.class);
        long placed = 0;
        long skipped = 0;
        for (int i = Math.min(x, x2); i <= Math.max(x, x2); i++) {
            for (int j = Math.max(0, Math.min(y, y2)); j <= Math.min(255, Math.max(y, y2)); j++) {
                for (int k = Math.min(z, z2); k <= Math.max(z, z2); k++) {
                    if ((Boolean) place.invoke(null, world, i, j, k, stone, material, small)) placed++;
                    else skipped++;
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "material",
            materialType.getMethod("getInternalName")
                .invoke(material));
        out.put(
            "materialKind",
            material.getClass()
                .getName());
        out.put("small", small);
        out.put("placed", placed);
        if (skipped > 0) out.put("skipped", skipped);
        Block block = world.getBlock(x, y, z);
        out.put(
            "block",
            GameData.getBlockRegistry()
                .getNameForObject(block));
        out.put("meta", (long) world.getBlockMetadata(x, y, z));
        // Read back the way a miner does, which is the point of all this.
        Object info = manager.getMethod("getOreInfo", IBlockAccess.class, int.class, int.class, int.class)
            .invoke(null, world, x, y, z);
        if (info != null) {
            try {
                out.put("natural", field(info, "isNatural"));
                out.put("isSmall", field(info, "isSmall"));
                Object stoneNow = field(info, "stoneType");
                out.put("stone", stoneNow == null ? null : String.valueOf(stoneNow));
            } finally {
                ((AutoCloseable) info).close();
            }
        } else {
            out.put("natural", Boolean.FALSE);
            out.put("warning", "GregTech doesn't read an ore back at " + x + "," + y + "," + z);
        }
        return out;
    }

    /**
     * GT's own Materials first. IOreMaterial.findMaterial asks bartworks and GT++ before GT, and GT++ keeps its own
     * Copper, Iron and so on, which GT's ore blocks don't take. gt:, bw: or gtpp: in front picks one system.
     */
    private static Object material(String name, Class<?> materialType) {
        String system = null;
        String key = name;
        int colon = name.indexOf(':');
        if (colon > 0) {
            system = name.substring(0, colon)
                .toLowerCase();
            key = name.substring(colon + 1);
        }
        String[][] lookups = { { "gt", "gregtech.api.enums.Materials", "getMaterialsMap" },
            { "bw", "bartworks.system.material.Werkstoff", "werkstoffVarNameHashMap" },
            { "gtpp", "gtPlusPlus.core.material.Material", "mMaterialsByName" } };
        for (String[] lookup : lookups) {
            if (system != null && !system.equals(lookup[0])) continue;
            try {
                Class<?> owner = Class.forName(lookup[1]);
                Map<?, ?> all = lookup[2].startsWith("get") ? (Map<?, ?>) owner.getMethod(lookup[2])
                    .invoke(null)
                    : (Map<?, ?>) owner.getField(lookup[2])
                        .get(null);
                Object found = all.get(key);
                if (found != null && materialType.isInstance(found)) return found;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                // that system isn't in this pack
            }
        }
        return null;
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass()
            .getField(name);
        return field.get(owner);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static Object stone(Class<?> stones, String name) {
        String wanted = name == null ? "Stone" : name;
        for (Object constant : stones.getEnumConstants()) {
            if (((Enum) constant).name()
                .equalsIgnoreCase(wanted)) return constant;
        }
        List<String> names = new ArrayList<>();
        for (Object constant : stones.getEnumConstants()) names.add(((Enum) constant).name());
        throw new CommandException("not_found", "no stone type " + wanted + ". Types: " + names);
    }

    private static String similar(String name) {
        try {
            Class<?> materials = Class.forName("gregtech.api.enums.Materials");
            Map<?, ?> all = (Map<?, ?>) materials.getMethod("getMaterialsMap")
                .invoke(null);
            TreeSet<String> close = new TreeSet<>();
            for (Object key : all.keySet()) {
                if (String.valueOf(key)
                    .toLowerCase()
                    .contains(name.toLowerCase())) close.add(String.valueOf(key));
            }
            if (close.isEmpty()) return ". Names are GT's internal ones, such as Copper or BandedIron";
            List<String> few = new ArrayList<>(close);
            return ". Similar: " + few.subList(0, Math.min(20, few.size()));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    private static int coordinate(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) throw new CommandException("bad_args", "give x, y and z, or look at a block");
        return ((Long) value).intValue();
    }
}
