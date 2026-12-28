package com.gtnewhorizons.marionettenh.compat.modularui;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.GuiScreen;

import com.gtnewhorizons.marionettenh.common.Reflect;

/** Lists ModularUI2 widgets, which vanilla's buttonList knows nothing about. Reflection keeps the mod optional. */
public final class ModularWidgets {

    private static final int MAX_WIDGETS = 400;
    private static final int MAX_DEPTH = 32;

    private ModularWidgets() {}

    /** Null when the screen isn't a ModularUI2 one. */
    public static List<Object> of(GuiScreen screen) {
        Object modular;
        try {
            java.lang.reflect.Method getter = Reflect.method(screen, "getScreen", 0);
            if (getter == null) return null;
            modular = getter.invoke(screen);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
        // By method rather than class name, GT has its own ModularScreen subclass and others will too.
        if (modular == null || Reflect.method(modular, "getPanelManager", 0) == null) return null;
        List<Object> out = new ArrayList<>();
        try {
            Object manager = call(modular, "getPanelManager");
            for (Object panel : (Iterable<?>) call(manager, "getOpenPanels")) {
                walk(panel, out, 0);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("error", e.toString());
            out.add(error);
        }
        return out;
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        java.lang.reflect.Method method = Reflect.method(target, name, 0);
        if (method == null) throw new NoSuchMethodException(
            target.getClass()
                .getName() + "."
                + name);
        return method.invoke(target);
    }

    private static void walk(Object widget, List<Object> out, int depth) throws ReflectiveOperationException {
        if (depth > MAX_DEPTH || out.size() >= MAX_WIDGETS) return;
        List<?> children = (List<?>) call(widget, "getChildren");
        boolean enabled = Boolean.TRUE.equals(call(widget, "isEnabled"));
        if (!enabled) return;
        if (children == null || children.isEmpty()) {
            String type = widget.getClass()
                .getSimpleName();
            // An anonymous subclass has no simple name, its parent says what it is.
            if (type.isEmpty()) type = widget.getClass()
                .getSuperclass()
                .getSimpleName();
            // Item slots are already in the container list.
            if (!type.contains("ItemSlot")) out.add(row(widget, type));
            return;
        }
        for (Object child : children) {
            walk(child, out, depth + 1);
        }
    }

    private static Map<String, Object> row(Object widget, String type) throws ReflectiveOperationException {
        Rectangle area = (Rectangle) call(widget, "getArea");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.put("x", (long) area.x);
        out.put("y", (long) area.y);
        out.put("w", (long) area.width);
        out.put("h", (long) area.height);
        Object name = call(widget, "getName");
        if (name != null) out.put("name", name);
        return out;
    }
}
