package com.gtnewhorizons.marionettenh.common.inspect;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.data.Nbt;
import com.gtnewhorizons.marionettenh.common.network.PacketParts;
import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.registry.GameData;

/** Walks a dotted path through live objects and turns what it finds into JSON. */
public final class Peek {

    private static final int MAX_ELEMENTS = 100;
    private static final int MAX_FIELDS = 300;
    private static final int MAX_TEXT = 400;
    /** How far lists, maps and arrays inside each other are still written out below the depth asked for. */
    private static final int DEEPEST = -3;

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

    /** Where the path being walked started, for @root in a call's arguments. */
    private static final ThreadLocal<Object> ROOT = new ThreadLocal<>();

    static Object walk(Object root, String path) throws ReflectiveOperationException {
        if (path == null || path.isEmpty()) return root;
        return walk(root, split(path));
    }

    private static Object walk(Object root, List<String> tokens) throws ReflectiveOperationException {
        Object outer = ROOT.get();
        ROOT.set(root);
        try {
            Object current = root;
            for (String token : tokens) current = step(current, token);
            return current;
        } finally {
            // An argument can have a path of its own, which walks from somewhere else half way through this one
            if (outer == null) ROOT.remove();
            else ROOT.set(outer);
        }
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
            int open = lastIndexStart(name);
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

    /** Where the last [index] of a token opens, or -1. A quoted map key can have brackets of its own. */
    private static int lastIndexStart(String token) {
        int start = -1;
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if (c == '(' || c == '[') {
                if (c == '[' && depth == 0) start = i;
                depth++;
            } else if (c == ')' || c == ']') depth--;
        }
        return depth == 0 ? start : -1;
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
        if (type.isArray() && name.equals("length")) return Array.getLength(current);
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
        int depth = 0;
        for (char c : text.toCharArray()) {
            if (c == '"') quoted = !quoted;
            if (!quoted && (c == '(' || c == '[')) depth++;
            if (!quoted && (c == ')' || c == ']')) depth--;
            if (c == ',' && !quoted && depth == 0) {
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
                .equals(name)) continue;
            if (owner == null && !Modifier.isStatic(method.getModifiers())) continue;
            Class<?>[] types = method.getParameterTypes();
            Object[] converted = types.length == args.size() ? convert(types, args) : null;
            if (converted == null && method.isVarArgs() && args.size() >= types.length - 1) {
                // Pack the trailing arguments into the varargs array, as javac would. An argument count that already
                // fits, such as an explicit null for the array, was tried as is above.
                int fixed = types.length - 1;
                Class<?> component = types[fixed].getComponentType();
                Object[] head = convert(Arrays.copyOf(types, fixed), args.subList(0, fixed));
                Class<?>[] tailTypes = new Class<?>[args.size() - fixed];
                Arrays.fill(tailTypes, component);
                Object[] tail = convert(tailTypes, args.subList(fixed, args.size()));
                if (head != null && tail != null) {
                    Object array = Array.newInstance(component, tail.length);
                    for (int i = 0; i < tail.length; i++) Array.set(array, i, tail[i]);
                    converted = Arrays.copyOf(head, types.length);
                    converted[fixed] = array;
                }
            }
            if (converted == null || !accessible(method)) continue;
            try {
                return method.invoke(owner, converted);
            } catch (InvocationTargetException e) {
                // Bare, this said only InvocationTargetException and nothing about what went wrong
                throw threw(name, e.getCause());
            }
        }
        String taken = signatures(type, owner, name);
        if (taken != null) {
            throw new CommandException(
                "bad_args",
                name + " on " + type.getName() + " doesn't take (" + String.join(", ", args) + "). It takes " + taken);
        }
        throw new CommandException(
            "not_found",
            "no method " + name + "/" + args.size() + " on " + type.getName() + nearby(type, name));
    }

    private static CommandException threw(String name, Throwable cause) {
        if (cause instanceof CommandException already) return already;
        List<Object> stack = new ArrayList<>();
        for (StackTraceElement frame : cause.getStackTrace()) {
            if (stack.size() >= 8) break;
            stack.add(frame.toString());
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("stack", stack);
        return new CommandException("threw", name + " threw " + cause, detail);
    }

    /**
     * What a method that is there takes, or null when there's none by that name. Saying "no method fill" and then
     * offering fill() as the nearest hid that only the arguments were wrong.
     */
    private static String signatures(Class<?> type, Object owner, String name) {
        TreeSet<String> out = new TreeSet<>();
        for (Method method : Reflect.methods(type)) {
            if (!method.getName()
                .equals(name)) continue;
            List<String> types = new ArrayList<>();
            for (Class<?> parameter : method.getParameterTypes()) types.add(parameter.getSimpleName());
            String line = "(" + String.join(", ", types) + ")";
            if (owner == null && !Modifier.isStatic(method.getModifiers())) line += " on an instance, it isn't static";
            out.add(line);
        }
        return out.isEmpty() ? null : String.join(" or ", out);
    }

    private static Object[] convert(Class<?>[] types, List<String> args) throws ReflectiveOperationException {
        Object[] out = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            String text = args.get(i);
            try {
                if (text.startsWith("@")) {
                    Object live = LiveArgs.resolve(ROOT.get(), text);
                    if (!fits(types[i], live)) return null;
                    out[i] = live;
                } else if (types[i] == int.class) out[i] = Integer.parseInt(text);
                // As Java writes one, 5L
                else if (types[i] == long.class && text.matches("-?\\d+L")) out[i] = sized(text);
                else if (types[i] == long.class) out[i] = Long.parseLong(text);
                else if (types[i] == short.class) out[i] = Short.parseShort(text);
                else if (types[i] == byte.class) out[i] = Byte.parseByte(text);
                else if (types[i] == double.class) out[i] = Double.parseDouble(text);
                else if (types[i] == float.class) out[i] = Float.parseFloat(text);
                else if ((types[i] == boolean.class || types[i] == Boolean.class)
                    && (text.equals("true") || text.equals("false"))) out[i] = Boolean.parseBoolean(text);
                else if ((types[i] == char.class || types[i] == Character.class) && character(text) != null)
                    out[i] = character(text);
                else if (types[i].isAssignableFrom(String.class) && text.startsWith("\"")) out[i] = unquote(text);
                // Object parameters, such as format arguments, also take plain numbers and booleans.
                else if (types[i] == Object.class && text.matches("-?\\d+")) out[i] = Integer.parseInt(text);
                else if (types[i] == Object.class && text.matches("-?\\d*\\.\\d+")) out[i] = Double.parseDouble(text);
                else if (types[i] == Object.class && text.matches("-?\\d+[bsL]")) out[i] = sized(text);
                else if (types[i] == Object.class && (text.equals("true") || text.equals("false")))
                    out[i] = Boolean.parseBoolean(text);
                else if (types[i].isEnum() && enumConstant(types[i], text) != null)
                    out[i] = enumConstant(types[i], text);
                else if (types[i] == FluidStack.class && fluidStack(text) != null) out[i] = fluidStack(text);
                else if (types[i] == ItemStack.class && text.startsWith("\""))
                    out[i] = PacketParts.stack(String.valueOf(unquote(text)));
                else if (!types[i].isPrimitive() && text.equals("null")) out[i] = null;
                else if (types[i] == Integer.class) out[i] = Integer.valueOf(text);
                else if (types[i] == Long.class) out[i] = Long.valueOf(text);
                else if (types[i] == Short.class) out[i] = Short.valueOf(text);
                else if (types[i] == Byte.class) out[i] = Byte.valueOf(text);
                else if (types[i] == Double.class) out[i] = Double.valueOf(text);
                else if (types[i] == Float.class) out[i] = Float.valueOf(text);
                else return null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    /** A single character, bare or in quotes of either kind, or null. */
    private static Character character(String text) {
        if (text.length() == 1) return text.charAt(0);
        boolean quoted = text.length() == 3 && text.charAt(0) == text.charAt(2)
            && (text.charAt(0) == '"' || text.charAt(0) == '\'');
        return quoted ? text.charAt(1) : null;
    }

    /** Whether a live value can go in a parameter of this type. invoke unboxes and widens the primitives itself. */
    private static boolean fits(Class<?> type, Object value) {
        if (!type.isPrimitive()) return value == null || type.isInstance(value);
        if (value == null) return false;
        if (type == boolean.class) return value instanceof Boolean;
        if (type == char.class) return value instanceof Character;
        if (!(value instanceof Number)) return false;
        List<Class<?>> widening = Arrays
            .asList(Byte.class, Short.class, Integer.class, Long.class, Float.class, Double.class);
        List<Class<?>> primitives = Arrays
            .asList(byte.class, short.class, int.class, long.class, float.class, double.class);
        int from = widening.indexOf(value.getClass());
        return from >= 0 && from <= primitives.indexOf(type);
    }

    /** A number with its size after it, 5b, 5s or 5L, for a map or list keyed by something other than an int. */
    private static Object sized(String text) {
        String digits = text.substring(0, text.length() - 1);
        switch (text.charAt(text.length() - 1)) {
            case 'b':
                return Byte.valueOf(digits);
            case 's':
                return Short.valueOf(digits);
            default:
                return Long.valueOf(digits);
        }
    }

    private static Object enumConstant(Class<?> type, String text) {
        for (Object constant : type.getEnumConstants()) {
            if (((Enum<?>) constant).name()
                .equalsIgnoreCase(text)) return constant;
        }
        return null;
    }

    // ---- writing ----

    /**
     * Sets the field, array slot, list element or map value at the end of the path. The reply for the poke command.
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static Map<String, Object> write(Object root, String path, String text, int depth)
        throws ReflectiveOperationException {
        return write(root, path, text, depth, null);
    }

    /** With a side, what was there before is kept for poke --undo. */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static Map<String, Object> write(Object root, String path, String text, int depth, String side)
        throws ReflectiveOperationException {
        if (path == null || path.isEmpty()) throw new CommandException("bad_args", "poke needs a path to a field");
        List<String> tokens = split(path);
        Object owner = walk(root, tokens.subList(0, tokens.size() - 1));
        String last = tokens.get(tokens.size() - 1);
        if (last.endsWith(")")) {
            throw new CommandException("bad_args", "that path ends in a call, use peek to call a method");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        if (last.endsWith("]")) {
            int open = lastIndexStart(last);
            if (open < 0) throw new CommandException("bad_args", "bad index in " + last);
            String index = last.substring(open + 1, last.length() - 1);
            Object container = step(owner, last.substring(0, open));
            if (container == null) throw new CommandException("null_value", "nothing to index at " + last);
            Object before = index(container, index, last);
            Class<?> type = container.getClass()
                .isArray()
                    ? container.getClass()
                        .getComponentType()
                    : before == null ? null : before.getClass();
            if (type == null) {
                throw new CommandException("bad_args", "the element there is null, so its type is anyone's guess");
            }
            Object value = parse(type, text);
            Pokes.Setter setter;
            if (container.getClass()
                .isArray()) {
                int at = Integer.parseInt(index);
                setter = (held, to) -> Array.set(held, at, to);
            } else if (container instanceof List) {
                int at = Integer.parseInt(index);
                setter = (held, to) -> ((List) held).set(at, to);
            } else if (container instanceof Map) {
                Object found = null;
                for (Object key : ((Map) container).keySet()) {
                    if (String.valueOf(key)
                        .equals(unquote(index))) {
                        found = key;
                        break;
                    }
                }
                Object key = found;
                setter = (held, to) -> ((Map) held).put(key, to);
            } else {
                throw new CommandException("bad_args", last + " is not an array, list or map");
            }
            setter.set(container, value);
            if (side != null) Pokes.remember(side, path, container, "[" + index + "]", before, setter);
            out.put("type", type.getName());
            out.put("before", view(before, depth));
            out.put("after", view(index(container, index, last), depth));
            return out;
        }
        if (owner == null) throw new CommandException("null_value", "cannot set " + last + " on null");
        boolean isStatic = owner instanceof Statics;
        Class<?> type = isStatic ? ((Statics) owner).type : owner.getClass();
        Field field = findField(type, last, isStatic);
        if (field == null) {
            throw new CommandException("not_found", "no field " + last + " on " + type.getName() + nearby(type, last));
        }
        Object target = Modifier.isStatic(field.getModifiers()) ? null : owner;
        Object before = field.get(target);
        Object value = parse(field.getType(), text);
        boolean constant = Modifier.isStatic(field.getModifiers()) && Modifier.isFinal(field.getModifiers());
        try {
            field.set(target, value);
        } catch (IllegalAccessException e) {
            throw new CommandException(
                "final_field",
                last + " is static final and the JVM won't let it change. If it's a constant the compiler has copied it"
                    + " into its users anyway");
        }
        if (side != null) {
            // A static field is one field whichever object it was reached through, so its class stands for its owner
            Object held = target == null ? field.getDeclaringClass() : target;
            boolean onInstance = target != null;
            Pokes.remember(
                side,
                path,
                held,
                field.getDeclaringClass()
                    .getName() + "."
                    + last,
                before,
                (object, to) -> field.set(onInstance ? object : null, to));
        }
        out.put(
            "owner",
            field.getDeclaringClass()
                .getName());
        out.put(
            "type",
            field.getType()
                .getName());
        out.put("before", view(before, depth));
        out.put("after", view(field.get(target), depth));
        if (constant) out.put("warning", "static final, code compiled against a constant keeps the old value");
        return out;
    }

    /** Text from the command line as a value of this type. */
    static Object parse(Class<?> type, String text) {
        try {
            if (type == int.class || type == Integer.class) return Integer.decode(text);
            if (type == long.class || type == Long.class) return Long.decode(text);
            if (type == short.class || type == Short.class) return Short.decode(text);
            if (type == byte.class || type == Byte.class) return Byte.decode(text);
            if (type == double.class || type == Double.class) return Double.parseDouble(text);
            if (type == float.class || type == Float.class) return Float.parseFloat(text);
            if (type == BigInteger.class && !text.equals("null")) return new BigInteger(text);
            if (type == BigDecimal.class && !text.equals("null")) return new BigDecimal(text);
            if (type == char.class || type == Character.class) {
                if (text.length() == 1) return text.charAt(0);
                throw new CommandException("bad_args", "a char is one character, got " + text);
            }
        } catch (NumberFormatException e) {
            throw new CommandException("bad_args", text + " is not a " + type.getSimpleName());
        }
        if (type == boolean.class || type == Boolean.class) {
            if (text.equals("true") || text.equals("false")) return Boolean.parseBoolean(text);
            throw new CommandException("bad_args", "a boolean is true or false, got " + text);
        }
        if (!type.isPrimitive() && text.equals("null")) return null;
        if (type == String.class || type == CharSequence.class || type == Object.class) return unquote(text);
        if (type.isEnum()) {
            Object constant = enumConstant(type, text);
            if (constant != null) return constant;
            throw new CommandException(
                "bad_args",
                text + " is not one of " + java.util.Arrays.toString(type.getEnumConstants()));
        }
        if (type == FluidStack.class) {
            FluidStack fluid = fluidStack(text);
            if (fluid != null) return fluid;
            throw new CommandException("bad_args", "a fluid is name:amount with a registered name, got " + text);
        }
        if (type == ItemStack.class) return PacketParts.stack(text);
        throw new CommandException(
            "bad_args",
            "can't make a " + type.getName() + " from text. Set a field inside it, or call a setter with peek");
    }

    /** A fluid written as name:amount, such as water:1000, or null when it isn't one. */
    private static FluidStack fluidStack(String text) {
        String plain = unquote(text);
        int colon = plain.lastIndexOf(':');
        if (colon <= 0) return null;
        try {
            return FluidRegistry.getFluidStack(plain.substring(0, colon), Integer.parseInt(plain.substring(colon + 1)));
        } catch (NumberFormatException e) {
            return null;
        }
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

    public static Object view(Object value, int depth) {
        if (value == null || value instanceof Boolean || value instanceof Long) return value;
        if (value instanceof Double || value instanceof Float) return ((Number) value).doubleValue();
        // Text when it's too big or has a fraction, cut down to a long it's a different number (GT's wireless EU)
        if (value instanceof BigInteger big) return big.bitLength() < 64 ? (Object) big.longValue() : big.toString();
        if (value instanceof BigDecimal big) return big.toPlainString();
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof CharSequence || value instanceof Character) return clip(value.toString());
        if (value instanceof Enum) return ((Enum<?>) value).name();
        if (value instanceof Class) return ((Class<?>) value).getName();
        if (value instanceof Statics) return "statics of " + ((Statics) value).type.getName();
        if (value instanceof ItemStack) return stack((ItemStack) value);
        if (value instanceof FluidStack) return fluid((FluidStack) value);
        if (value instanceof NBTBase) return Nbt.json((NBTBase) value);
        // One holding itself would go on until the stack ran out, and a few big ones in each other for a very long time
        if (depth < DEEPEST && (value instanceof Collection || value instanceof Map
            || value.getClass()
                .isArray()))
            return size(value);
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

    private static String size(Object value) {
        int size = value instanceof Collection ? ((Collection<?>) value).size()
            : value instanceof Map ? ((Map<?, ?>) value).size() : Array.getLength(value);
        return value.getClass()
            .getSimpleName() + " of "
            + size;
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
