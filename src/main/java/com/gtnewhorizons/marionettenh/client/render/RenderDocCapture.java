package com.gtnewhorizons.marionettenh.client.render;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * RenderDoc's in-app API (renderdoc_app.h, version 1.1.2), called through LWJGL3's JNI helpers by reflection. The mod
 * is
 * built against LWJGL2, which has no way to call a C function pointer, so this needs lwjgl3ify (Java 17+).
 */
public final class RenderDocCapture {

    private static final int API_1_1_2 = 10102;
    // Slots in RENDERDOC_API_1_1_2, each one function pointer.
    private static final int GET_API_VERSION = 0;
    private static final int SET_CAPTURE_FILE_PATH_TEMPLATE = 11;
    private static final int GET_NUM_CAPTURES = 13;
    private static final int GET_CAPTURE = 14;
    private static final int TRIGGER_MULTI_FRAME_CAPTURE = 22;

    private static RenderDocCapture instance;

    private final Class<?> jni;
    private final Class<?> mem;
    private final long api;
    public final String version;

    private RenderDocCapture(Class<?> jni, Class<?> mem, long api) throws ReflectiveOperationException {
        this.jni = jni;
        this.mem = mem;
        this.api = api;
        long out = alloc(12);
        try {
            invoke(fn(GET_API_VERSION), void.class, out, out + 4, out + 8);
            version = getInt(out) + "." + getInt(out + 4) + "." + getInt(out + 8);
        } finally {
            free(out);
        }
    }

    public static synchronized RenderDocCapture get() {
        if (instance != null) return instance;
        ClassLoader loader = RenderDocCapture.class.getClassLoader();
        Class<?> jni;
        Class<?> mem;
        try {
            jni = Class.forName("org.lwjgl.system.JNI", true, loader);
            mem = Class.forName("org.lwjgl.system.MemoryUtil", true, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new CommandException(
                "needs_lwjgl3",
                "capture-frame calls RenderDoc through LWJGL3, which only Java 17+ (lwjgl3ify) has. On Java 8 press F12 in"
                    + " the game window instead, RenderDoc is listening when the game was launched with --renderdoc");
        }
        try {
            long getApi = renderDocFunction(loader);
            long out = (Long) staticCall(mem, "nmemAlloc", 8L);
            try {
                staticCall(mem, "memPutAddress", out, 0L);
                int ok = (Integer) invokeWith(jni, getApi, int.class, API_1_1_2, out);
                long api = (Long) staticCall(mem, "memGetAddress", out);
                if (ok != 1 || api == 0) {
                    throw new CommandException("renderdoc_failed", "RENDERDOC_GetAPI refused version 1.1.2");
                }
                instance = new RenderDocCapture(jni, mem, api);
                return instance;
            } finally {
                staticCall(mem, "nmemFree", out);
            }
        } catch (ReflectiveOperationException e) {
            Throwable cause = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null
                ? e.getCause()
                : e;
            throw new CommandException("renderdoc_failed", "could not call RenderDoc: " + cause);
        }
    }

    /** RENDERDOC_GetAPI from the copy already in the process. Never loads it, a late load hooks nothing. */
    private static long renderDocFunction(ClassLoader loader) throws ReflectiveOperationException {
        boolean windows = System.getProperty("os.name", "")
            .toLowerCase()
            .contains("win");
        long module;
        long function;
        if (System.getProperty("os.name", "")
            .toLowerCase()
            .contains("mac")) {
            // There is no RenderDoc for macOS, and LWJGL's Linux loader throws rather than finding nothing here
            throw new CommandException(
                "renderdoc_not_loaded",
                "RenderDoc doesn't run on macOS, so capture-frame only works on Windows and Linux");
        }
        if (windows) {
            Class<?> winBase = Class.forName("org.lwjgl.system.windows.WinBase", true, loader);
            module = (Long) lenientCall(winBase, "GetModuleHandle", "renderdoc.dll");
            if (module == 0) throw notLoaded();
            function = (Long) lenientCall(winBase, "GetProcAddress", module, "RENDERDOC_GetAPI");
        } else {
            Class<?> dl = Class.forName("org.lwjgl.system.linux.DynamicLinkLoader", true, loader);
            // RTLD_NOLOAD | RTLD_LAZY
            module = (Long) lenientCall(dl, "dlopen", "librenderdoc.so", 4 | 1);
            if (module == 0) throw notLoaded();
            function = (Long) lenientCall(dl, "dlsym", module, "RENDERDOC_GetAPI");
        }
        if (function == 0)
            throw new CommandException("renderdoc_failed", "RenderDoc is loaded but has no RENDERDOC_GetAPI");
        return function;
    }

    private static CommandException notLoaded() {
        return new CommandException(
            "renderdoc_not_loaded",
            "RenderDoc is not in this game. Launch with --renderdoc (or -Dmarionette.renderdoc=<path>), or start the game"
                + " from RenderDoc itself. It can't be attached later, the GL context already exists by then");
    }

    /** Asks for the capture and returns how many captures there were before it. */
    public int trigger(File dir, String name, int frames) throws ReflectiveOperationException {
        dir.mkdirs();
        byte[] template = new File(dir, name).getAbsolutePath()
            .getBytes(StandardCharsets.UTF_8);
        long text = alloc(template.length + 1);
        try {
            for (int i = 0; i < template.length; i++) staticCall(mem, "memPutByte", text + i, template[i]);
            staticCall(mem, "memPutByte", text + template.length, (byte) 0);
            invoke(fn(SET_CAPTURE_FILE_PATH_TEMPLATE), void.class, text);
        } finally {
            free(text);
        }
        int before = count();
        invoke(fn(TRIGGER_MULTI_FRAME_CAPTURE), void.class, frames);
        return before;
    }

    public int count() throws ReflectiveOperationException {
        return (Integer) invoke(fn(GET_NUM_CAPTURES), int.class);
    }

    String path(int index) throws ReflectiveOperationException {
        long length = alloc(4);
        try {
            staticCall(mem, "memPutInt", length, 0);
            invoke(fn(GET_CAPTURE), int.class, index, 0L, length, 0L);
            int size = getInt(length);
            if (size <= 0) return null;
            long text = alloc(size + 1);
            try {
                int ok = (Integer) invoke(fn(GET_CAPTURE), int.class, index, text, length, 0L);
                if (ok != 1) return null;
                byte[] bytes = new byte[size];
                for (int i = 0; i < size; i++) bytes[i] = (Byte) staticCall(mem, "memGetByte", text + i);
                int end = 0;
                while (end < size && bytes[end] != 0) end++;
                return new String(bytes, 0, end, StandardCharsets.UTF_8);
            } finally {
                free(text);
            }
        } finally {
            free(length);
        }
    }

    public List<String> paths(int from, int to) throws ReflectiveOperationException {
        List<String> out = new ArrayList<>();
        for (int i = from; i < to; i++) {
            String path = path(i);
            if (path != null) out.add(path);
        }
        return out;
    }

    // ---- plumbing ----

    private long fn(int slot) throws ReflectiveOperationException {
        return (Long) staticCall(mem, "memGetAddress", api + slot * 8L);
    }

    private int getInt(long address) throws ReflectiveOperationException {
        return (Integer) staticCall(mem, "memGetInt", address);
    }

    private long alloc(long bytes) throws ReflectiveOperationException {
        long address = (Long) staticCall(mem, "nmemCalloc", 1L, bytes);
        if (address == 0) throw new CommandException("failed", "out of native memory");
        return address;
    }

    private void free(long address) throws ReflectiveOperationException {
        staticCall(mem, "nmemFree", address);
    }

    private Object invoke(long function, Class<?> returns, Object... args) throws ReflectiveOperationException {
        return invokeWith(jni, function, returns, args);
    }

    /**
     * Calls the JNI helper by its exact name. LWJGL names only the 64 bit arguments, P for a pointer, J for int64 and N
     * for a C long, then the return type. N is 32 bits on Windows and cuts a pointer in half, and two helpers can have
     * the same Java signature, so matching on parameter types alone picks one at random. Every pointer here asks for P.
     */
    private static Object invokeWith(Class<?> jni, long function, Class<?> returns, Object... args)
        throws ReflectiveOperationException {
        String ret = returns == void.class ? "V" : "I";
        Method exact = helper(jni, args, ret, false);
        Object[] values = new Object[args.length + 1];
        if (exact != null) {
            System.arraycopy(args, 0, values, 0, args.length);
        } else {
            // Older LWJGL lacks some int-first helpers. An int passed as a 64 bit register value is the same call on
            // x64,
            // the callee only reads the low half.
            exact = helper(jni, args, ret, true);
            if (exact == null) {
                throw new NoSuchMethodException(
                    "no LWJGL JNI helper for " + args.length + " arguments returning " + ret);
            }
            for (int i = 0; i < args.length; i++) {
                values[i] = args[i] instanceof Integer ? (long) (int) (Integer) args[i] : args[i];
            }
        }
        values[args.length] = function;
        return exact.invoke(null, values);
    }

    static Method helper(Class<?> jni, Object[] args, String ret, boolean intsAsPointers) {
        StringBuilder name = new StringBuilder("invoke");
        Class<?>[] types = new Class<?>[args.length + 1];
        for (int i = 0; i < args.length; i++) {
            boolean asLong = args[i] instanceof Long || intsAsPointers;
            types[i] = asLong ? long.class : int.class;
            if (asLong) name.append('P');
        }
        types[args.length] = long.class;
        name.append(ret);
        try {
            return jni.getMethod(name.toString(), types);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static Object staticCall(Class<?> type, String name, Object... args) throws ReflectiveOperationException {
        for (Method m : type.getMethods()) {
            if (!m.getName()
                .equals(name) || !Modifier.isStatic(m.getModifiers()) || m.getParameterCount() != args.length) continue;
            if (fits(m.getParameterTypes(), args)) return m.invoke(null, args);
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    /** Like staticCall, but tolerates LWJGL 3.3.2+ adding a leading IntBuffer _GetLastError and String overloads. */
    private static Object lenientCall(Class<?> type, String name, Object... args) throws ReflectiveOperationException {
        for (Method m : type.getMethods()) {
            if (!m.getName()
                .equals(name) || !Modifier.isStatic(m.getModifiers())) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length == args.length && fits(params, args)) return m.invoke(null, args);
            if (params.length == args.length + 1 && params[0] == java.nio.IntBuffer.class) {
                Object[] withError = new Object[args.length + 1];
                System.arraycopy(args, 0, withError, 1, args.length);
                Class<?>[] rest = java.util.Arrays.copyOfRange(params, 1, params.length);
                if (fits(rest, args)) return m.invoke(null, withError);
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private static boolean fits(Class<?>[] params, Object[] args) {
        for (int i = 0; i < params.length; i++) {
            Object a = args[i];
            Class<?> p = params[i];
            if (a instanceof String) {
                if (p != CharSequence.class && p != String.class) return false;
            } else if (a instanceof Long) {
                if (p != long.class) return false;
            } else if (a instanceof Integer) {
                if (p != int.class) return false;
            } else if (a instanceof Byte) {
                if (p != byte.class) return false;
            } else if (a != null) {
                return false;
            }
        }
        return true;
    }
}
