package com.gtnewhorizons.marionettenh.command;

import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

/** Time and JVM facts that go in hello and state. Plain Java, so the CLI could use it too. */
public final class Clock {

    private Clock() {}

    /**
     * How long the game has been up and what the time is, so nobody has to guess how long a load has been going.
     */
    public static void stamp(Map<String, Object> out) {
        out.put(
            "uptimeMs",
            ManagementFactory.getRuntimeMXBean()
                .getUptime());
        out.put(
            "wallClock",
            OffsetDateTime.now()
                .truncatedTo(ChronoUnit.SECONDS)
                .toString());
    }

    /** What class redefinition this JVM takes beyond method bodies, which decides what hotswap can do. */
    public static Map<String, Object> redefinition() {
        Map<String, Object> out = new LinkedHashMap<>();
        int major = javaMajor();
        Boolean addDelete = vmFlag("AllowRedefinitionToAddDeleteMethods");
        Boolean enhanced = vmFlag("AllowEnhancedClassRedefinition");
        out.put("newPrivateMethods", major <= 12 || Boolean.TRUE.equals(addDelete) || Boolean.TRUE.equals(enhanced));
        out.put("anyChange", Boolean.TRUE.equals(enhanced));
        out.put("vm", System.getProperty("java.vm.name") + " " + System.getProperty("java.vm.version"));
        return out;
    }

    public static int javaMajor() {
        String version = System.getProperty("java.specification.version", "1.8");
        try {
            return version.startsWith("1.") ? Integer.parseInt(version.substring(2)) : Integer.parseInt(version);
        } catch (NumberFormatException e) {
            return 8;
        }
    }

    /** A HotSpot -XX flag's value, null when this JVM doesn't have it. */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    static Boolean vmFlag(String name) {
        try {
            Class mx = Class.forName("com.sun.management.HotSpotDiagnosticMXBean");
            Object bean = ManagementFactory.getPlatformMXBean(mx);
            Method get = mx.getMethod("getVMOption", String.class);
            Object option = get.invoke(bean, name);
            Object value = option.getClass()
                .getMethod("getValue")
                .invoke(option);
            return "true".equals(value);
        } catch (InvocationTargetException e) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }
}
