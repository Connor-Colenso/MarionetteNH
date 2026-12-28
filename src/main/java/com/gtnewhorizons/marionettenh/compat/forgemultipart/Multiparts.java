package com.gtnewhorizons.marionettenh.compat.forgemultipart;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.tileentity.TileEntity;

import com.gtnewhorizons.marionettenh.common.world.Redstone;

/**
 * Reads ForgeMultipart tiles part by part, with ProjectRed wires, bundled cables and gates decoded into colours, signal
 * levels, compass directions and gate inputs and outputs. All reflection, so it costs nothing in packs without them.
 */
public final class Multiparts {

    /** codechicken.lib.vec.Rotation.sideRotMap: the absolute side a face part's rotation r points at. */
    private static final int[] SIDE_ROT_MAP = { 3, 4, 2, 5, 3, 5, 2, 4, 1, 5, 0, 4, 1, 4, 0, 5, 1, 2, 0, 3, 1, 3, 0,
        2 };
    static final String[] SIDES = Redstone.SIDES;
    private static final String[] COLOURS = { "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
        "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black" };
    /** ProjectRed GateDefinition in declaration order, which is the gate item's meta and the part's gateSubID. */
    private static final String[] GATES = { "OR", "NOR", "NOT", "AND", "NAND", "XOR", "XNOR", "Buffer", "Multiplexer",
        "Pulse", "Repeater", "Randomizer", "SRLatch", "ToggleLatch", "TransparentLatch", "LightSensor", "RainSensor",
        "Timer", "Sequencer", "Counter", "StateCell", "Synchronizer", "BusTransceiver", "NullCell", "InvertCell",
        "BufferCell", "Comparator", "ANDCell", "BusRandomizer", "BusConverter", "BusInputPanel", "StackingLatch",
        "SegmentDisplay", "DecRandomizer", "ICGate" };

    private Multiparts() {}

    /** The parts of a multipart tile, or null when it isn't one. */
    public static List<Object> describe(TileEntity tile) {
        if (tile == null || !isMultipart(tile.getClass())) return null;
        List<Object> out = new ArrayList<>();
        try {
            for (Object part : (List<?>) invoke(tile, "jPartList", MethodType.methodType(List.class))) {
                out.add(part(part));
            }
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable t) {
            out.add("could not read the parts: " + t);
        }
        return out;
    }

    private static boolean isMultipart(Class<?> c) {
        for (; c != null; c = c.getSuperclass()) if (c.getName()
            .equals("codechicken.multipart.TileMultipart")) return true;
        return false;
    }

    private static Map<String, Object> part(Object part) {
        Map<String, Object> out = new LinkedHashMap<>();
        Object type = call(part, "getType", MethodType.methodType(String.class));
        out.put("type", type == null ? null : type.toString());
        out.put(
            "class",
            part.getClass()
                .getSimpleName());
        Object orientation = field(part, "orientation");
        Object connMap = field(part, "connMap");
        Object gateSubID = field(part, "gateSubID");
        if (gateSubID != null && orientation != null) {
            int sub = ((Number) gateSubID).intValue() & 0xFF;
            int o = ((Number) orientation).intValue() & 0xFF;
            int state = ((Number) field(part, "gateState")).intValue() & 0xFF;
            int shape = ((Number) field(part, "gateShape")).intValue() & 0xFF;
            out.put("gate", sub < GATES.length ? GATES[sub] : "gate " + sub);
            // The logic says which sides are inputs and outputs for this shape. Without it every bit is shown.
            int inputMask = 15, outputMask = 15;
            Class<?> logicType = type(part, "mrtjp.projectred.integration.RedstoneGateLogic");
            Object logic = logicType == null ? null : call(part, "getLogicRS", MethodType.methodType(logicType));
            if (logic != null) {
                Integer in = mask(logic, "inputMask", shape), outMask = mask(logic, "outputMask", shape);
                if (in != null && outMask != null) {
                    inputMask = in;
                    outputMask = outMask;
                }
            }
            out.putAll(gate(o >> 2, o & 3, state, inputMask, outputMask));
            out.put("shape", (long) shape);
            if (connMap != null) out.put("connects", directions(o >> 2, ((Number) connMap).intValue() >> 4));
            return out;
        }
        Object colour = field(part, "colour");
        if (colour != null) {
            int c = ((Number) colour).intValue();
            out.put("colour", c >= 0 && c < 16 ? COLOURS[c] : "none");
        }
        Object signal = field(part, "signal");
        if (signal instanceof byte[]) out.put("channels", channels((byte[]) signal));
        else if (signal instanceof Number) out.put("signal", (long) (((Number) signal).intValue() & 0xFF));
        if (connMap != null) {
            int cm = ((Number) connMap).intValue();
            if (orientation != null) {
                int side = (((Number) orientation).intValue() & 0xFF) >> 2;
                out.put("on", SIDES[side]);
                out.put("connects", directions(side, cm >> 4));
                List<String> corners = directions(side, cm);
                if (!corners.isEmpty()) out.put("corners", corners);
                List<String> internal = directions(side, cm >> 8);
                if (!internal.isEmpty()) out.put("internal", internal);
            } else {
                // Framed wires connect on whole sides, one bit each.
                List<String> sides = new ArrayList<>();
                for (int s = 0; s < 6; s++) if ((cm >> s & 1) != 0) sides.add(SIDES[s]);
                out.put("connects", sides);
            }
        }
        if (orientation == null && connMap == null && colour == null && signal == null) out.put("fields", fields(part));
        return out;
    }

    /** Absolute side a face part on {@code side} points at for absolute rotation {@code r}. */
    public static int rotateSide(int side, int r) {
        return SIDE_ROT_MAP[side << 2 | (r & 3)];
    }

    /** Directions for the four low bits of a mask indexed by absolute rotation, as face wires and gates keep it. */
    public static List<String> directions(int side, int mask) {
        List<String> out = new ArrayList<>();
        for (int r = 0; r < 4; r++) if ((mask >> r & 1) != 0) out.add(SIDES[rotateSide(side, r)]);
        return out;
    }

    /**
     * A gate's front, its input and output sides, and which of them are on. Gate logic numbers its sides 0 front,
     * 1 right, 2 back, 3 left, and ProjectRed turns those into absolute rotations with (r + rotation + 2) % 4. The
     * state's low nibble is inputs and the high nibble outputs, but outputs also feed back into the input bits, so
     * the masks pick the sides that really are inputs.
     */
    public static Map<String, Object> gate(int side, int rotation, int state, int inputMask, int outputMask) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("on", SIDES[side]);
        out.put("front", SIDES[rotateSide(side, (rotation + 2) & 3)]);
        List<String> inputs = new ArrayList<>(), outputs = new ArrayList<>(), inOn = new ArrayList<>(),
            outOn = new ArrayList<>();
        for (int r = 0; r < 4; r++) {
            String dir = SIDES[rotateSide(side, (r + rotation + 2) & 3)];
            boolean isIn = (inputMask >> r & 1) != 0, isOut = (outputMask >> r & 1) != 0;
            if (isIn) inputs.add(dir);
            if (isOut) outputs.add(dir);
            if (isIn && (state >> r & 1) != 0) inOn.add(dir);
            if (isOut && (state >> (4 + r) & 1) != 0) outOn.add(dir);
        }
        out.put("inputs", inputs);
        out.put("outputs", outputs);
        out.put("inputsOn", inOn);
        out.put("outputsOn", outOn);
        return out;
    }

    private static Integer mask(Object logic, String name, int shape) {
        Object v = call(logic, name, MethodType.methodType(int.class, int.class), shape);
        return v instanceof Number ? ((Number) v).intValue() & 15 : null;
    }

    private static Map<String, Object> channels(byte[] signal) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < signal.length && i < 16; i++) {
            int level = signal[i] & 0xFF;
            if (level != 0) out.put(COLOURS[i], (long) level);
        }
        return out;
    }

    /** What invoke returns, or null when there's no such method or it throws. */
    private static Object call(Object o, String name, MethodType type, Object... args) {
        try {
            return invoke(o, name, type, args);
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Calls a public method by name and exact type. A MethodHandle lookup resolves just that method, where getMethod
     * resolves every public signature of each class it searches. On a dedicated server that throws
     * NoClassDefFoundError for anything looked up on a multipart tile, since ForgeMultipart's
     * TileMultipart.renderStatic takes a RenderBlocks and isn't marked client only. A lookup only goes through public
     * classes, so it starts at the object's own class and goes up until one of them has the method.
     */
    public static Object invoke(Object o, String name, MethodType type, Object... args) throws Throwable {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            MethodHandle handle;
            try {
                handle = MethodHandles.publicLookup()
                    .findVirtual(c, name, type);
            } catch (NoSuchMethodException | IllegalAccessException e) {
                continue;
            }
            return handle.bindTo(o)
                .invokeWithArguments(args);
        }
        throw new NoSuchMethodException(
            o.getClass()
                .getName() + "."
                + name
                + type);
    }

    /** A class from the part's own mod, or null when that mod doesn't have it. */
    private static Class<?> type(Object part, String name) {
        try {
            return Class.forName(
                name,
                false,
                part.getClass()
                    .getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    private static Object field(Object o, String name) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // keep looking up the hierarchy
            } catch (LinkageError e) {
                // A field of this class has a type this side doesn't have, so it can't be read. Try the superclass.
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    /** Primitive and string fields, for parts this doesn't know, such as microblocks. */
    private static Map<String, Object> fields(Object o) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] declared;
            try {
                declared = c.getDeclaredFields();
            } catch (LinkageError e) {
                // A field's type is missing on this side, so none of this class's fields can be listed.
                continue;
            }
            for (Field f : declared) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> t = f.getType();
                if (!t.isPrimitive() && t != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    out.putIfAbsent(f.getName(), v instanceof Character ? v.toString() : v);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // skip what we can't read
                }
            }
        }
        return out;
    }
}
