package com.gtnewhorizons.marionettenh.compat.angelica;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * Angelica's F3 entries through its internals, by reflection so Marionette loads without Angelica. Written against
 * 2.2.42 to 2.2.46, where these names are the same.
 */
public final class AngelicaF3 {

    private static final String SCREEN = "com.gtnewhorizons.angelica.debug.screen.DebugScreen";
    private static final String REGISTRY = "com.gtnewhorizons.angelica.debug.screen.DebugRegistry";
    private static final String DEF = "com.gtnewhorizons.angelica.debug.screen.DebugEntryDef";
    private static final String STATUS = "com.gtnewhorizons.angelica.api.debug.DebugScreenEntryStatus";

    private AngelicaF3() {}

    public static Map<String, Object> run(Map<String, Object> args) throws ReflectiveOperationException {
        ClassLoader loader = AngelicaF3.class.getClassLoader();
        Class<?> screen;
        try {
            screen = Class.forName(SCREEN, true, loader);
        } catch (ClassNotFoundException e) {
            throw new CommandException(
                "needs_angelica",
                "this Angelica has no modern F3 screen, or Angelica is not loaded");
        }
        Object entries = screen.getField("ENTRIES")
            .get(null);
        if (entries == null) {
            throw new CommandException(
                "not_ready",
                "Angelica's F3 screen is not set up, it failed or the game is still loading");
        }
        Class<?> registryClass = Class.forName(REGISTRY, true, loader);
        Object registry = registryClass.getField("MAIN")
            .get(null);
        Class<?> defClass = Class.forName(DEF, true, loader);
        Class<?> statusClass = Class.forName(STATUS, true, loader);
        Method entryById = registryClass.getMethod("entryById", String.class);
        Method effective = entries.getClass()
            .getMethod("effectiveStatus", defClass);

        String id = (String) args.get("id");
        String status = (String) args.get("status");
        if (status != null && id == null) throw new CommandException("bad_args", "status needs id");
        if (id != null && status != null) {
            Object def = entryById.invoke(registry, id);
            if (def == null)
                throw new CommandException("not_found", "no F3 entry " + id + ", leave out id to list them");
            Object value = statusByName(statusClass, status);
            boolean save = Boolean.TRUE.equals(args.get("save"));
            entries.getClass()
                .getMethod(save ? "setStatus" : "overrideForSession", defClass, statusClass)
                .invoke(entries, def, value);
        }
        Object show = args.get("show");
        Minecraft mc = Minecraft.getMinecraft();
        if (show != null) {
            // Angelica picks this up at the start of the next client tick.
            mc.gameSettings.showDebugInfo = (Boolean) show;
        }

        Pattern filter = args.containsKey("filter") ? Pattern.compile((String) args.get("filter")) : null;
        int count = (Integer) registryClass.getMethod("entryCount")
            .invoke(registry);
        Method entryAt = registryClass.getMethod("entryAt", int.class);
        Method isEnabled = defClass.getMethod("isEnabled");
        Field idField = defClass.getField("id");
        Field nameField = defClass.getField("name");
        Field supportsAlways = defClass.getField("supportsAlways");
        Field serialized = statusClass.getField("serializedName");
        List<Object> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Object def = entryAt.invoke(registry, i);
            String entryId = (String) idField.get(def);
            if (id != null && !id.equals(entryId)) continue;
            if (filter != null && !filter.matcher(entryId)
                .find()) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entryId);
            row.put("name", nameField.get(def));
            Object current = effective.invoke(entries, def);
            row.put("status", current == null ? null : serialized.get(current));
            row.put("enabled", isEnabled.invoke(def));
            row.put("supportsAlways", supportsAlways.get(def));
            list.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("overlay", show != null ? show : mc.gameSettings.showDebugInfo);
        out.put("entries", list);
        return out;
    }

    private static Object statusByName(Class<?> statusClass, String name) throws ReflectiveOperationException {
        Object value = statusClass.getMethod("bySerializedName", String.class)
            .invoke(null, name);
        if (value == null) throw new CommandException("bad_args", "unknown status " + name);
        return value;
    }
}
