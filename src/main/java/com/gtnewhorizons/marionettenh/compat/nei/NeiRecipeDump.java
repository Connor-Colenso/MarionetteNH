package com.gtnewhorizons.marionettenh.compat.nei;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;

import com.gtnewhorizons.marionettenh.common.data.Dumps;

import codechicken.nei.PositionedStack;
import codechicken.nei.recipe.GuiCraftingRecipe;
import codechicken.nei.recipe.ICraftingHandler;

/** Recipes as NEI's own handlers present them. Only loaded when NEI is installed. */
public final class NeiRecipeDump {

    private NeiRecipeDump() {}

    public static void dump(List<Map<String, Object>> rows, List<String> problems) {
        List<ICraftingHandler> handlers = new ArrayList<>(GuiCraftingRecipe.craftinghandlers);
        handlers.addAll(GuiCraftingRecipe.serialCraftingHandlers);
        for (ICraftingHandler handler : handlers) {
            String name = handler.getClass()
                .getName();
            try {
                dumpHandler(handler, name, rows);
            } catch (Throwable t) {
                problems.add(name + ": " + t);
            }
        }
    }

    private static void dumpHandler(ICraftingHandler handler, String name, List<Map<String, Object>> rows) {
        String id = handler.getOverlayIdentifier();
        ICraftingHandler loaded = id == null ? null : handler.getRecipeHandler(id);
        if (loaded == null || loaded.numRecipes() == 0) loaded = handler.getRecipeHandler("all");
        if (loaded == null) return;
        for (int i = 0; i < loaded.numRecipes(); i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            List<String> inputs = stacks(loaded.getIngredientStacks(i));
            PositionedStack result = loaded.getResultStack(i);
            String output = result == null ? "" : Dumps.stackKey(result.item);
            row.put("key", "nei|" + name + "|" + output + "|" + inputs);
            row.put("source", "nei");
            row.put("handler", name);
            row.put("recipeName", loaded.getRecipeName());
            row.put("output", output);
            row.put("inputs", inputs);
            row.put("other", stacks(loaded.getOtherStacks(i)));
            rows.add(row);
        }
    }

    private static List<String> stacks(List<PositionedStack> positioned) {
        List<String> out = new ArrayList<>();
        if (positioned == null) return out;
        for (PositionedStack stack : positioned) {
            ItemStack item = stack == null ? null : stack.item;
            if (item != null) out.add(Dumps.stackKey(item));
        }
        return out;
    }
}
