package com.gtnewhorizons.marionettenh.client.command;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;

import com.gtnewhorizons.marionettenh.common.Reflect;

/** Rows of vanilla's scrolling lists, such as the world and server lists. */
final class GuiLists {

    private GuiLists() {}

    /** Scrolling lists held by the screen. They aren't widgets, so they only show up as fields. */
    static List<GuiSlot> guiSlots(GuiScreen screen) throws IllegalAccessException {
        List<GuiSlot> out = new ArrayList<>();
        for (Class<?> c = screen.getClass(); c != null && c != GuiScreen.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!GuiSlot.class.isAssignableFrom(f.getType())
                    || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                GuiSlot slot = (GuiSlot) f.get(screen);
                if (slot != null && !out.contains(slot)) out.add(slot);
            }
        }
        return out;
    }

    /** getSize and isSelected are protected, and SRG named in a pack. */
    static Object callSlot(GuiSlot slot, Object[] args, String... names) {
        for (String name : names) {
            java.lang.reflect.Method method = Reflect.method(slot, name, args.length);
            if (method == null) continue;
            try {
                return method.invoke(slot, args);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not call " + name + " on " + slot.getClass(), e);
            }
        }
        throw new IllegalStateException("no " + String.join("/", names) + " on " + slot.getClass());
    }

    static int slotSize(GuiSlot slot) {
        return ((Number) callSlot(slot, new Object[0], "getSize", "func_148127_b")).intValue();
    }

    static Long selectedRow(GuiSlot slot) {
        int size = slotSize(slot);
        for (int i = 0; i < Math.min(size, 5000); i++) {
            if (Boolean.TRUE.equals(callSlot(slot, new Object[] { i }, "isSelected", "func_148131_a"))) return (long) i;
        }
        return null;
    }

    /** Where a click lands on row index in GUI coordinates, using the same sums as GuiSlot.drawScreen. */
    static int rowY(GuiSlot slot, int index) {
        return slot.top + slot.headerPadding
            - slot.getAmountScrolled()
            + 4
            + index * slot.slotHeight
            + (slot.slotHeight - 4) / 2;
    }

    static int rowX(GuiSlot slot) {
        int x = slot.width / 2;
        return x > slot.left && x < slot.right ? x : (slot.left + slot.right) / 2;
    }

    static boolean rowVisible(GuiSlot slot, int y) {
        return y > slot.top + 1 && y < slot.bottom - 1;
    }

    static Map<String, Object> listView(GuiSlot slot, int index) {
        Map<String, Object> out = ClientCommands.map("list", (long) index);
        out.put(
            "class",
            slot.getClass()
                .getName());
        int size = slotSize(slot);
        out.put("size", (long) size);
        out.put("selected", selectedRow(slot));
        out.put("left", (long) slot.left);
        out.put("right", (long) slot.right);
        out.put("top", (long) slot.top);
        out.put("bottom", (long) slot.bottom);
        out.put("rowHeight", (long) slot.slotHeight);
        out.put("scrolled", (long) slot.getAmountScrolled());
        out.put("maxScroll", (long) Math.max(0, slot.func_148135_f()));
        List<String> labels = rowLabels(slot, size);
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            int y = rowY(slot, i);
            if (!rowVisible(slot, y)) continue;
            Map<String, Object> row = ClientCommands.map("index", (long) i);
            row.put("x", (long) rowX(slot));
            row.put("y", (long) y);
            if (labels != null) row.put("label", labels.get(i));
            rows.add(row);
        }
        out.put("visibleRows", rows);
        return out;
    }

    /**
     * The row text, when the list keeps its entries in a List field of things that print well, like the language
     * codes. Lists that only draw their text give null.
     */
    static List<String> rowLabels(GuiSlot slot, int size) {
        for (Class<?> c = slot.getClass(); c != null && c != GuiSlot.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!List.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    List<?> entries = (List<?>) f.get(slot);
                    if (entries == null || entries.size() != size) continue;
                    List<String> out = new ArrayList<>();
                    for (Object entry : entries) {
                        if (entry == null || entry.getClass()
                            .getMethod("toString")
                            .getDeclaringClass() == Object.class) {
                            out = null;
                            break;
                        }
                        out.add(entry.toString());
                    }
                    if (out != null) return out;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // not this one
                }
            }
        }
        return null;
    }
}
