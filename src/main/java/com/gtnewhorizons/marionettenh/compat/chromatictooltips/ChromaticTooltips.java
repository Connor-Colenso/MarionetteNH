package com.gtnewhorizons.marionettenh.compat.chromatictooltips;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import com.gtnewhorizons.marionettenh.common.Reflect;

/**
 * Reads tooltip text out of ChromaticTooltips, which is what actually draws tooltips in the pack. With it installed,
 * NEI's handler chain only carries a placeholder and the real text is built later into a TooltipContext. Everything is
 * reflective so the mod stays optional.
 */
public final class ChromaticTooltips {

    private static final int MAX_DEPTH = 16;
    private static final Class<?> HANDLER = find("com.slprime.chromatictooltips.TooltipHandler");

    private ChromaticTooltips() {}

    private static Class<?> find(String name) {
        try {
            return Class.forName(name, true, Minecraft.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    public static boolean available() {
        return HANDLER != null;
    }

    /** The text of the tooltip it last prepared to draw, if that was for this stack. Null when it hasn't yet. */
    public static List<String> current(ItemStack expected) throws ReflectiveOperationException {
        Object cache = Reflect.field(HANDLER, "tooltipCache")
            .get(null);
        Object context = Reflect.field(cache.getClass(), "context")
            .get(cache);
        if (context == null) return null;
        ItemStack item = (ItemStack) context.getClass()
            .getMethod("getItem")
            .invoke(context);
        if (!ItemStack.areItemStacksEqual(item, expected)) return null;
        return flatten(context);
    }

    /**
     * The text of whatever it drew since the given time, for screens like ModularUI that never go through NEI's chain.
     * Null when it has drawn nothing since then.
     */
    public static List<String> drawnSince(long sinceMs) throws ReflectiveOperationException {
        Object cache = Reflect.field(HANDLER, "tooltipCache")
            .get(null);
        if (Reflect.field(cache.getClass(), "lastFrameTime")
            .getLong(cache) < sinceMs) return null;
        Object context = Reflect.field(cache.getClass(), "context")
            .get(cache);
        return context == null ? null : flatten(context);
    }

    /** Builds the tooltip the same way a hover does, for dumping many items without waiting on its frame throttle. */
    public static List<String> build(ItemStack stack) throws ReflectiveOperationException {
        ClassLoader loader = Minecraft.class.getClassLoader();
        Class<?> targetClass = Class.forName("com.slprime.chromatictooltips.api.TooltipTarget", true, loader);
        Class<?> linesClass = Class.forName("com.slprime.chromatictooltips.api.TooltipLines", true, loader);
        Class<?> requestClass = Class.forName("com.slprime.chromatictooltips.api.TooltipRequest", true, loader);
        Class<?> contextClass = Class.forName("com.slprime.chromatictooltips.api.TooltipContext", true, loader);
        Object target = targetClass.getMethod("ofItem", ItemStack.class)
            .invoke(null, stack);
        Object lines = linesClass.getConstructor(List.class)
            .newInstance(Collections.emptyList());
        Object request = null;
        for (Constructor<?> constructor : requestClass.getConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length == 4 && types[1] == targetClass && types[2] == linesClass) {
                request = constructor.newInstance(null, target, lines, null);
                break;
            }
        }
        if (request == null) throw new NoSuchMethodException("TooltipRequest(?, TooltipTarget, TooltipLines, ?)");
        Object context = HANDLER.getMethod("createTooltipContext", requestClass, contextClass)
            .invoke(null, request, null);
        return context == null ? new ArrayList<String>() : flatten(context);
    }

    private static List<String> flatten(Object context) throws ReflectiveOperationException {
        List<String> out = new ArrayList<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        walk(
            context.getClass()
                .getMethod("getSections")
                .invoke(context),
            out,
            seen,
            0);
        return out;
    }

    private static void walk(Object node, List<String> out, Set<Object> seen, int depth)
        throws ReflectiveOperationException {
        if (node == null || depth > MAX_DEPTH) return;
        if (node instanceof String) {
            if (!((String) node).isEmpty()) out.add((String) node);
            return;
        }
        if (node instanceof Iterable) {
            for (Object child : (Iterable<?>) node) {
                walk(child, out, seen, depth + 1);
            }
            return;
        }
        if (!seen.add(node) || !node.getClass()
            .getName()
            .startsWith("com.slprime.")) return;
        for (String accessor : new String[] { "getLines", "getComponents" }) {
            Method method = publicMethod(node, accessor);
            if (method != null) {
                walk(method.invoke(node), out, seen, depth + 1);
                return;
            }
        }
        Method handler = publicMethod(node, "getHandler");
        if (handler != null) {
            Object supplier = handler.invoke(node);
            if (supplier instanceof Supplier) walk(((Supplier<?>) supplier).get(), out, seen, depth + 1);
            return;
        }
        // Leaf components with no accessor, such as attribute and enchantment lines, keep their text in fields.
        for (Class<?> c = node.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (field.getType() != String.class && !List.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                walk(field.get(node), out, seen, depth + 1);
            }
        }
    }

    private static Method publicMethod(Object node, String name) {
        try {
            Method method = node.getClass()
                .getMethod(name);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
}
