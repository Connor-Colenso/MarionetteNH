package com.gtnewhorizons.marionettenh.common.data;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Array;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBush;
import net.minecraft.block.BlockLeavesBase;
import net.minecraft.block.IGrowable;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.material.Material;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.IShearable;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.oredict.ShapedOreRecipe;
import net.minecraftforge.oredict.ShapelessOreRecipe;

import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.compat.nei.NeiRecipeDump;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.util.ConfigDump;
import com.gtnewhorizons.marionettenh.util.Json;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameData;

/**
 * The data dumpers. Every row has a stable key and files are sorted by it, so two dumps from different builds can be
 * compared with scripts/dump_diff.py. GregTech goes through reflection and NEI through its own class, so both stay
 * optional at runtime.
 */
public final class Dumps {

    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,120}");

    private final File gameDir;
    private final boolean client;

    public Dumps(File gameDir, boolean client) {
        this.gameDir = gameDir;
        this.client = client;
    }

    public static String stackKey(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return "";
        StringBuilder key = new StringBuilder(
            String.valueOf(
                GameData.getItemRegistry()
                    .getNameForObject(stack.getItem())));
        key.append('@')
            .append(stack.getItemDamage());
        if (stack.stackSize != 1) key.append('x')
            .append(stack.stackSize);
        if (stack.hasTagCompound()) key.append(canonicalNbt(stack.getTagCompound()));
        return key.toString();
    }

    /**
     * NBT with compound keys sorted. NBTTagCompound.toString follows HashMap order, which differs between Java 8 and
     * Java 17+, so the plain string makes the same stack look different across launches.
     */
    public static String canonicalNbt(NBTBase tag) {
        if (tag instanceof NBTTagCompound) {
            NBTTagCompound compound = (NBTTagCompound) tag;
            List<String> keys = new ArrayList<>();
            for (Object key : compound.func_150296_c()) {
                keys.add((String) key);
            }
            keys.sort(Comparator.naturalOrder());
            StringBuilder out = new StringBuilder("{");
            for (String key : keys) {
                if (out.length() > 1) out.append(',');
                out.append(key)
                    .append(':')
                    .append(canonicalNbt(compound.getTag(key)));
            }
            return out.append('}')
                .toString();
        }
        if (tag instanceof NBTTagList) {
            NBTTagList copy = (NBTTagList) tag.copy();
            StringBuilder out = new StringBuilder("[");
            boolean first = true;
            while (copy.tagCount() > 0) {
                if (!first) out.append(',');
                first = false;
                out.append(canonicalNbt(copy.removeTag(0)));
            }
            return out.append(']')
                .toString();
        }
        return String.valueOf(tag);
    }

    private static String fluidKey(FluidStack fluid) {
        if (fluid == null || fluid.getFluid() == null) return "";
        return fluid.getFluid()
            .getName() + "*"
            + fluid.amount;
    }

    /** A recipe input can be a stack, an ore dictionary list, or nothing. */
    private static String ingredient(Object input) {
        if (input == null) return "";
        if (input instanceof ItemStack) return stackKey((ItemStack) input);
        if (input instanceof Collection) {
            List<String> options = new ArrayList<>();
            for (Object option : (Collection<?>) input) {
                options.add(option instanceof ItemStack ? stackKey((ItemStack) option) : String.valueOf(option));
            }
            options.sort(Comparator.naturalOrder());
            return "any" + options;
        }
        return String.valueOf(input);
    }

    private static List<String> ingredients(Object inputs) {
        List<String> out = new ArrayList<>();
        if (inputs instanceof Collection) {
            for (Object input : (Collection<?>) inputs) {
                out.add(ingredient(input));
            }
        } else if (inputs != null && inputs.getClass()
            .isArray()) {
                for (int i = 0; i < Array.getLength(inputs); i++) {
                    out.add(ingredient(Array.get(inputs, i)));
                }
            }
        return out;
    }

    public Map<String, Object> recipes(String source, String out) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Map<String, Object> counts = collect(source, rows, problems);
        Map<String, Object> result = write(rows, out, "recipes");
        result.put("sources", counts);
        result.put("problems", problems);
        return result;
    }

    /** The same rows as a dump, filtered and returned directly. */
    public Map<String, Object> query(String source, Pattern output, Pattern input, Pattern map, int limit) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        collect(source, rows, problems);
        List<Object> matches = new ArrayList<>();
        long matched = 0;
        for (Map<String, Object> row : rows) {
            if (output != null && !output.matcher(side(row, "output", "outputs", "fluidOutputs"))
                .find()) continue;
            if (input != null && !input.matcher(side(row, "input", "inputs", "fluidInputs"))
                .find()) continue;
            if (map != null && !map.matcher(String.valueOf(row.get("map")))
                .find()) continue;
            matched++;
            if (matches.size() < limit) matches.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("matched", matched);
        result.put("recipes", matches);
        result.put("problems", problems);
        return result;
    }

    private static String side(Map<String, Object> row, String... keys) {
        StringBuilder out = new StringBuilder();
        for (String key : keys) {
            Object value = row.get(key);
            if (value != null) out.append(value)
                .append(' ');
        }
        return out.toString();
    }

    private Map<String, Object> collect(String source, List<Map<String, Object>> rows, List<String> problems) {
        Map<String, Object> counts = new LinkedHashMap<>();
        boolean all = "all".equals(source) || "fast".equals(source);
        if (all || "vanilla".equals(source)) count(counts, "vanilla", rows, () -> crafting(rows, problems));
        if (all || "furnace".equals(source)) count(counts, "furnace", rows, () -> furnace(rows));
        if (all || "gt".equals(source)) {
            if (Loader.isModLoaded("gregtech")) {
                count(counts, "gt", rows, () -> gregtech(rows, problems));
            } else if (!all) {
                throw new CommandException("needs_gt", "GregTech is not loaded");
            }
        }
        if ("all".equals(source) || "nei".equals(source)) {
            if (client && Loader.isModLoaded("NotEnoughItems")) {
                count(counts, "nei", rows, () -> NeiRecipeDump.dump(rows, problems));
            } else if (!"all".equals(source)) {
                throw new CommandException("needs_nei", "NEI's handlers only exist in a client with NEI");
            }
        }
        return counts;
    }

    private static void count(Map<String, Object> counts, String name, List<?> rows, Runnable source) {
        int before = rows.size();
        source.run();
        counts.put(name, (long) (rows.size() - before));
    }

    private void crafting(List<Map<String, Object>> rows, List<String> problems) {
        for (Object raw : CraftingManager.getInstance()
            .getRecipeList()) {
            try {
                rows.add(crafting((IRecipe) raw));
            } catch (RuntimeException | LinkageError e) {
                // One mod's broken recipe is a line in problems, not the end of everyone's
                problems.add(
                    "crafting " + (raw == null ? null
                        : raw.getClass()
                            .getName())
                        + ": "
                        + e);
            }
        }
    }

    private Map<String, Object> crafting(IRecipe recipe) {
        String kind;
        Object inputs;
        if (recipe instanceof ShapedRecipes) {
            kind = "shaped";
            inputs = ((ShapedRecipes) recipe).recipeItems;
        } else if (recipe instanceof ShapelessRecipes) {
            kind = "shapeless";
            inputs = ((ShapelessRecipes) recipe).recipeItems;
        } else if (recipe instanceof ShapedOreRecipe) {
            kind = "shaped-ore";
            inputs = ((ShapedOreRecipe) recipe).getInput();
        } else if (recipe instanceof ShapelessOreRecipe) {
            kind = "shapeless-ore";
            inputs = ((ShapelessOreRecipe) recipe).getInput();
        } else {
            kind = recipe.getClass()
                .getName();
            inputs = null;
        }
        String output = stackKey(recipe.getRecipeOutput());
        List<String> in = ingredients(inputs);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("key", "crafting|" + kind + "|" + output + "|" + in);
        row.put("source", "vanilla");
        row.put("kind", kind);
        row.put("output", output);
        row.put("inputs", in);
        return row;
    }

    private void furnace(List<Map<String, Object>> rows) {
        Map<?, ?> smelting = FurnaceRecipes.smelting()
            .getSmeltingList();
        for (Map.Entry<?, ?> entry : smelting.entrySet()) {
            String input = stackKey((ItemStack) entry.getKey());
            String output = stackKey((ItemStack) entry.getValue());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", "furnace|" + input + "|" + output);
            row.put("source", "furnace");
            row.put("input", input);
            row.put("output", output);
            rows.add(row);
        }
    }

    private void gregtech(List<Map<String, Object>> rows, List<String> problems) {
        Map<?, ?> maps;
        try {
            Class<?> recipeMap = Class.forName("gregtech.api.recipe.RecipeMap", true, Dumps.class.getClassLoader());
            maps = new TreeMap<>(
                (Map<?, ?>) recipeMap.getField("ALL_RECIPE_MAPS")
                    .get(null));
        } catch (ReflectiveOperationException | LinkageError e) {
            problems.add("gregtech: " + e);
            return;
        }
        for (Map.Entry<?, ?> entry : maps.entrySet()) {
            String mapName = String.valueOf(entry.getKey());
            try {
                Collection<?> recipes = (Collection<?>) entry.getValue()
                    .getClass()
                    .getMethod("getAllRecipes")
                    .invoke(entry.getValue());
                for (Object recipe : recipes) {
                    rows.add(gregtechRow(mapName, recipe));
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                problems.add("gregtech map " + mapName + ": " + e);
            }
        }
    }

    private static Object gt(Object recipe, String field) throws ReflectiveOperationException {
        return recipe.getClass()
            .getField(field)
            .get(recipe);
    }

    private static Map<String, Object> gregtechRow(String map, Object recipe) throws ReflectiveOperationException {
        List<String> in = stacks((ItemStack[]) gt(recipe, "mInputs"));
        List<String> out = stacks((ItemStack[]) gt(recipe, "mOutputs"));
        List<String> fluidIn = fluids((FluidStack[]) gt(recipe, "mFluidInputs"));
        List<String> fluidOut = fluids((FluidStack[]) gt(recipe, "mFluidOutputs"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("key", "gt|" + map + "|" + out + "|" + fluidOut + "|" + in + "|" + fluidIn);
        row.put("source", "gt");
        row.put("map", map);
        row.put("inputs", in);
        row.put("outputs", out);
        row.put("fluidInputs", fluidIn);
        row.put("fluidOutputs", fluidOut);
        row.put("duration", ((Number) gt(recipe, "mDuration")).longValue());
        row.put("eut", ((Number) gt(recipe, "mEUt")).longValue());
        row.put("special", ((Number) gt(recipe, "mSpecialValue")).longValue());
        row.put("enabled", gt(recipe, "mEnabled"));
        row.put("hidden", gt(recipe, "mHidden"));
        return row;
    }

    private static List<String> stacks(ItemStack[] stacks) {
        List<String> out = new ArrayList<>();
        if (stacks != null) for (ItemStack stack : stacks) out.add(stackKey(stack));
        return out;
    }

    private static List<String> fluids(FluidStack[] fluids) {
        List<String> out = new ArrayList<>();
        if (fluids != null) for (FluidStack fluid : fluids) out.add(fluidKey(fluid));
        return out;
    }

    public Map<String, Object> ores(Pattern filter, String out) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        String[] names = OreDictionary.getOreNames();
        Arrays.sort(names);
        for (String name : names) {
            if (filter != null && !filter.matcher(name)
                .find()) continue;
            List<String> items = new ArrayList<>();
            for (ItemStack stack : OreDictionary.getOres(name)) {
                items.add(stackKey(stack));
            }
            items.sort(Comparator.naturalOrder());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", name);
            row.put("items", items);
            rows.add(row);
        }
        return write(rows, out, "ores");
    }

    /**
     * Every registered block with what it is: class chain, material, render type, light and the plant interfaces. On a
     * client it also lists the icon per meta, which tells apart the metas of a block that packs several plants.
     */
    public Map<String, Object> blocks(Pattern filter, String out) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object raw : GameData.getBlockRegistry()) {
            Block block = (Block) raw;
            String name = String.valueOf(
                GameData.getBlockRegistry()
                    .getNameForObject(block));
            if (filter != null && !filter.matcher(name)
                .find()) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", name);
            List<String> chain = new ArrayList<>();
            for (Class<?> c = block.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                chain.add(c.getName());
                if (c == Block.class) break;
            }
            row.put("classes", chain);
            List<String> interfaces = new ArrayList<>();
            if (block instanceof IPlantable) interfaces.add("IPlantable");
            if (block instanceof IShearable) interfaces.add("IShearable");
            if (block instanceof IGrowable) interfaces.add("IGrowable");
            if (block instanceof BlockLeavesBase) interfaces.add("BlockLeavesBase");
            if (block instanceof BlockBush) interfaces.add("BlockBush");
            if (block instanceof ITileEntityProvider) interfaces.add("ITileEntityProvider");
            row.put("kinds", interfaces);
            row.put("material", materialName(block.getMaterial()));
            try {
                row.put("renderType", (long) block.getRenderType());
                row.put("opaque", block.isOpaqueCube());
                row.put("normalBlock", block.renderAsNormalBlock());
                row.put("light", (long) block.getLightValue());
            } catch (RuntimeException | LinkageError e) {
                row.put("error", e.toString());
            }
            if (client) row.put("icons", ClientBlockIcons.icons(block));
            rows.add(row);
        }
        return write(rows, out, "blocks");
    }

    private static String materialName(Material material) {
        for (java.lang.reflect.Field field : Material.class.getFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType() != Material.class)
                continue;
            try {
                if (field.get(null) == material) return field.getName();
            } catch (IllegalAccessException ignored) {}
        }
        return material == null ? null
            : material.getClass()
                .getName();
    }

    public Map<String, Object> config(Pattern filter, String out) throws IOException {
        List<Map<String, Object>> rows = ConfigDump.dump(new File(gameDir, "config"), filter);
        return write(rows, out, "config");
    }

    /** Sorts by key, makes duplicate keys unique, and writes one JSON object per line. */
    Map<String, Object> write(List<Map<String, Object>> rows, String out, String kind) throws IOException {
        String name = out == null ? kind + "-" + CommonCommands.uniqueStamp() + ".jsonl" : out;
        if (!SAFE_NAME.matcher(name)
            .matches()) throw new CommandException("bad_args", "bad file name: " + name);
        rows.sort(Comparator.comparing(row -> String.valueOf(row.get("key"))));
        Map<String, Integer> seen = new HashMap<>();
        List<String> lines = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String key = String.valueOf(row.get("key"));
            int index = seen.merge(key, 1, Integer::sum);
            if (index > 1) row.put("key", key + "#" + index);
            lines.add(Json.write(row));
        }
        File file = new File(new File(new File(gameDir, "marionette"), "dumps"), name);
        file.getParentFile()
            .mkdirs();
        Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("path", file.getAbsolutePath());
        result.put("count", (long) lines.size());
        return result;
    }
}
