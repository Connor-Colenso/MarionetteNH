package com.gtnewhorizons.marionettenh.common;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraftforge.fluids.FluidStack;

import com.gtnewhorizons.marionettenh.client.Reflect;
import com.gtnewhorizons.marionettenh.server.CommandException;

import cpw.mods.fml.common.registry.GameData;

/** Walks a dotted path through live objects and turns what it finds into JSON. */
public final class Peek {

    private static final int MAX_ELEMENTS = 100;
    private static final int MAX_FIELDS = 300;
    private static final int MAX_TEXT = 400;

    /** A path root that reads static members instead of an instance. */
    public static final class Statics {

        final Class<?> type;

        public Statics(Class<?> type) {
            this.type = type;
        }
    }

    private Peek() {}

    /** The value at the path and its view, as the reply for the peek command. */
    public static Map<String, Object> read(Object root, String path, int depth) throws ReflectiveOperationException {
        Object value = walk(root, path);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path == null ? "" : path);
        out.put(
            "class",
            value == null ? null
                : value.getClass()
                    .getName());
        out.put("value", view(value, depth));
        return out;
    }

    static Object walk(Object root, String path) throws ReflectiveOperationException {
        Object current = root;
        if (path == null || path.isEmpty()) return current;
        for (String token : split(path)) {
            current = step(current, token);
        }
        return current;
    }

    /** Splits on dots that aren't inside brackets or quotes. */
    static List<String> split(String path) {
        List<String> out = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        int depth = 0;
        boolean quoted = false;
        for (char c : path.toCharArray()) {
            if (c == '"') quoted = !quoted;
            if (!quoted && (c == '(' || c == '[')) depth++;
            if (!quoted && (c == ')' || c == ']')) depth--;
            if (c == '.' && depth == 0 && !quoted) {
                out.add(token.toString());
                token.setLength(0);
            } else {
                token.append(c);
            }
        }
        out.add(token.toString());
        return out;
    }

    private static Object step(Object current, String token) throws ReflectiveOperationException {
        String name = token;
        List<String> indexes = new ArrayList<>();
        while (name.endsWith("]")) {
            int open = name.lastIndexOf('[');
            if (open < 0) throw new CommandException("bad_args", "bad index in " + token);
            indexes.add(0, name.substring(open + 1, name.length() - 1));
            name = name.substring(0, open);
        }
        Object value = name.isEmpty() ? current : member(current, name);
        for (String index : indexes) {
            value = index(value, index, token);
        }
        return value;
    }

    private static Object index(Object value, String index, String token) {
        if (value == null) throw new CommandException("null_value", "nothing to index at " + token);
        if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (String.valueOf(entry.getKey())
                    .equals(unquote(index))) return entry.getValue();
            }
            throw new CommandException("not_found", "no key " + index + " at " + token);
        }
        int i;
        try {
            i = Integer.parseInt(index);
        } catch (NumberFormatException e) {
            throw new CommandException("bad_args", "index must be a number: " + index);
        }
        if (value.getClass()
            .isArray()) {
            if (i < 0 || i >= Array.getLength(value))
                throw new CommandException("not_found", "index out of range at " + token);
            return Array.get(value, i);
        }
        if (value instanceof List) {
            List<?> list = (List<?>) value;
            if (i < 0 || i >= list.size()) throw new CommandException("not_found", "index out of range at " + token);
            return list.get(i);
        }
        if (value instanceof Collection) {
            int at = 0;
            for (Object element : (Collection<?>) value) {
                if (at++ == i) return element;
            }
            throw new CommandException("not_found", "index out of range at " + token);
        }
        throw new CommandException(
            "bad_args",
            token + " is not indexable, it is "
                + value.getClass()
                    .getName());
    }

    private static String unquote(String text) {
        return text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"") ? text.substring(1, text.length() - 1)
            : text;
    }

    private static Object member(Object current, String name) throws ReflectiveOperationException {
        boolean isStatic = current instanceof Statics;
        if (current == null) throw new CommandException("null_value", "cannot read " + name + " on null");
        Class<?> type = isStatic ? ((Statics) current).type : current.getClass();
        Object owner = isStatic ? null : current;
        int open = name.indexOf('(');
        if (open >= 0 && name.endsWith(")")) {
            return invoke(type, owner, name.substring(0, open), arguments(name.substring(open + 1, name.length() - 1)));
        }
        Field field = findField(type, name, isStatic);
        if (field == null) {
            throw new CommandException("not_found", "no field " + name + " on " + type.getName() + nearby(type, name));
        }
        return field.get(owner);
    }

    private static Field findField(Class<?> type, String name, boolean isStatic) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Field field : fields(c)) {
                if (field.getName()
                    .equals(name) && (!isStatic || Modifier.isStatic(field.getModifiers()))) {
                    if (accessible(field)) return field;
                }
            }
        }
        return null;
    }

    /** Empty rather than a crash when a field's type belongs to a mod that isn't installed. */
    private static Field[] fields(Class<?> c) {
        try {
            return c.getDeclaredFields();
        } catch (LinkageError e) {
            return new Field[0];
        }
    }

    private static boolean accessible(java.lang.reflect.AccessibleObject member) {
        try {
            member.setAccessible(true);
            return true;
        } catch (RuntimeException e) {
            // Java 17 refuses this for JDK internals, which are not what anyone is here to read.
            return false;
        }
    }

    private static List<String> arguments(String text) {
        List<String> out = new ArrayList<>();
        if (text.trim()
            .isEmpty()) return out;
        StringBuilder token = new StringBuilder();
        boolean quoted = false;
        for (char c : text.toCharArray()) {
            if (c == '"') quoted = !quoted;
            if (c == ',' && !quoted) {
                out.add(
                    token.toString()
                        .trim());
                token.setLength(0);
            } else {
                token.append(c);
            }
        }
        out.add(
            token.toString()
                .trim());
        return out;
    }

    private static Object invoke(Class<?> type, Object owner, String name, List<String> args)
        throws ReflectiveOperationException {
        for (Method method : Reflect.methods(type)) {
            if (!method.getName()
                .equals(name) || method.getParameterCount() != args.size()) continue;
            if (owner == null && !Modifier.isStatic(method.getModifiers())) continue;
            Object[] converted = convert(method.getParameterTypes(), args);
            if (converted == null || !accessible(method)) continue;
            return method.invoke(owner, converted);
        }
        throw new CommandException(
            "not_found",
            "no method " + name + "/" + args.size() + " on " + type.getName() + nearby(type, name));
    }

    private static Object[] convert(Class<?>[] types, List<String> args) {
        Object[] out = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            String text = args.get(i);
            try {
                if (types[i] == int.class) out[i] = Integer.parseInt(text);
                else if (types[i] == long.class) out[i] = Long.parseLong(text);
                else if (types[i] == short.class) out[i] = Short.parseShort(text);
                else if (types[i] == byte.class) out[i] = Byte.parseByte(text);
                else if (types[i] == double.class) out[i] = Double.parseDouble(text);
                else if (types[i] == float.class) out[i] = Float.parseFloat(text);
                else if (types[i] == boolean.class && (text.equals("true") || text.equals("false")))
                    out[i] = Boolean.parseBoolean(text);
                else if (types[i] == String.class && text.startsWith("\"")) out[i] = unquote(text);
                else return null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    /** Names close to what was asked for, since a wrong guess is the usual reason for getting here. */
    private static String nearby(Class<?> type, String name) {
        String wanted = name.toLowerCase();
        TreeSet<String> close = new TreeSet<>();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Field field : fields(c)) {
                if (field.getName()
                    .toLowerCase()
                    .contains(wanted)) close.add(field.getName());
            }
        }
        for (Method method : Reflect.methods(type)) {
            if (method.getName()
                .toLowerCase()
                .contains(wanted)) close.add(method.getName() + "()");
        }
        if (close.isEmpty()) return "";
        List<String> few = new ArrayList<>(close);
        return ". Similar: " + few.subList(0, Math.min(20, few.size()));
    }

    static Object view(Object value, int depth) {
        if (value == null || value instanceof Boolean || value instanceof Long) return value;
        if (value instanceof Double || value instanceof Float) return ((Number) value).doubleValue();
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof CharSequence || value instanceof Character) return clip(value.toString());
        if (value instanceof Enum) return ((Enum<?>) value).name();
        if (value instanceof Class) return ((Class<?>) value).getName();
        if (value instanceof Statics) return "statics of " + ((Statics) value).type.getName();
        if (value instanceof ItemStack) return stack((ItemStack) value);
        if (value instanceof FluidStack) return fluid((FluidStack) value);
        if (value instanceof NBTBase) return Nbt.json((NBTBase) value);
        if (value.getClass()
            .isArray()) return array(value, depth);
        if (value instanceof Collection) return collection((Collection<?>) value, depth);
        if (value instanceof Map) return map((Map<?, ?>) value, depth);
        return object(value, depth);
    }

    private static Object stack(ItemStack stack) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "id",
            stack.getItem() == null ? null
                : GameData.getItemRegistry()
                    .getNameForObject(stack.getItem()));
        out.put("meta", (long) stack.getItemDamage());
        out.put("count", (long) stack.stackSize);
        if (stack.hasTagCompound()) out.put("nbt", Nbt.json(stack.getTagCompound()));
        return out;
    }

    private static Object fluid(FluidStack fluid) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "fluid",
            fluid.getFluid() == null ? null
                : fluid.getFluid()
                    .getName());
        out.put("amount", (long) fluid.amount);
        return out;
    }

    private static List<Object> array(Object value, int depth) {
        List<Object> out = new ArrayList<>();
        int length = Array.getLength(value);
        for (int i = 0; i < Math.min(length, MAX_ELEMENTS); i++) {
            out.add(view(Array.get(value, i), depth - 1));
        }
        if (length > MAX_ELEMENTS) out.add("... " + (length - MAX_ELEMENTS) + " more");
        return out;
    }

    private static List<Object> collection(Collection<?> value, int depth) {
        List<Object> out = new ArrayList<>();
        for (Object element : value) {
            if (out.size() >= MAX_ELEMENTS) {
                out.add("... " + (value.size() - MAX_ELEMENTS) + " more");
                break;
            }
            out.add(view(element, depth - 1));
        }
        return out;
    }

    private static Map<String, Object> map(Map<?, ?> value, int depth) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : value.entrySet()) {
            if (out.size() >= MAX_ELEMENTS) {
                out.put("...", (value.size() - MAX_ELEMENTS) + " more");
                break;
            }
            out.put(String.valueOf(entry.getKey()), view(entry.getValue(), depth - 1));
        }
        return out;
    }

    private static Object object(Object value, int depth) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(
            "class",
            value.getClass()
                .getName());
        if (depth <= 0) {
            String text = safeToString(value);
            if (text != null) out.put("text", text);
            return out;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Class<?> c = value.getClass(); c != null && !c.getName()
            .startsWith("java."); c = c.getSuperclass()) {
            for (Field field : fields(c)) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
                if (fields.size() >= MAX_FIELDS) {
                    out.put("truncated", Boolean.TRUE);
                    out.put("fields", fields);
                    return out;
                }
                if (!accessible(field) || fields.containsKey(field.getName())) continue;
                try {
                    fields.put(field.getName(), view(field.get(value), depth - 1));
                } catch (IllegalAccessException | RuntimeException e) {
                    fields.put(field.getName(), "unreadable: " + e);
                }
            }
        }
        out.put("fields", fields);
        return out;
    }

    /** Only when the class wrote its own toString, the default one is noise. */
    private static String safeToString(Object value) {
        try {
            if (value.getClass()
                .getMethod("toString")
                .getDeclaringClass() == Object.class) return null;
            return clip(value.toString());
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private static String clip(String text) {
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) + "..." : text;
    }
}
