package com.gtnewhorizons.marionettenh.compat.opencomputers;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.Event;

/**
 * OpenComputers checks without building a computer: what geolyzer.analyze() reports for a block, and what a block
 * driver's callback returns. Everything goes through reflection so Marionette doesn't need OpenComputers to build.
 */
public final class OcCommands {

    private OcCommands() {}

    private static void requireOc() {
        if (!Loader.isModLoaded("OpenComputers")) {
            throw new CommandException("needs_oc", "OpenComputers is not loaded");
        }
    }

    /** Fires the same event a geolyzer fires for analyze(), from a host sitting on the block, and returns its data. */
    public static Map<String, Object> analyze(World world, int x, int y, int z) throws ReflectiveOperationException {
        requireOc();
        Class<?> hostType = Class.forName("li.cil.oc.api.network.EnvironmentHost");
        Object host = Proxy.newProxyInstance(
            hostType.getClassLoader(),
            new Class<?>[] { hostType },
            (proxy, method, arguments) -> switch (method.getName()) {
            case "world" -> world;
            case "xPosition" -> x + 0.5;
            case "yPosition" -> y + 0.5;
            case "zPosition" -> z + 0.5;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == arguments[0];
            case "toString" -> "MarionetteGeolyzerHost";
            default -> null;
            });
        Class<?> eventType = Class.forName("li.cil.oc.api.event.GeolyzerEvent$Analyze");
        Object event = eventType.getConstructor(hostType, Map.class, int.class, int.class, int.class)
            .newInstance(host, new HashMap<>(), x, y, z);
        boolean cancelled = MinecraftForge.EVENT_BUS.post((Event) event);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cancelled", cancelled);
        out.put(
            "data",
            plain(
                eventType.getField("data")
                    .get(event)));
        return out;
    }

    /** Calls a callback on the environment OpenComputers would give a computer for this block face. */
    public static Map<String, Object> call(World world, int x, int y, int z, ForgeDirection side, String name)
        throws ReflectiveOperationException {
        requireOc();
        Class<?> driverApi = Class.forName("li.cil.oc.api.Driver");
        Object driver = driverApi
            .getMethod("driverFor", World.class, int.class, int.class, int.class, ForgeDirection.class)
            .invoke(null, world, x, y, z, side);
        if (driver == null) throw new CommandException("no_driver", "OpenComputers has no driver for that block");
        Object environment = driver.getClass()
            .getMethod("createEnvironment", World.class, int.class, int.class, int.class, ForgeDirection.class)
            .invoke(driver, world, x, y, z, side);
        if (environment == null) throw new CommandException("no_driver", "the driver made no environment");

        List<Object> environments = new ArrayList<>();
        environments.add(environment);
        environments.addAll(compoundParts(environment));

        Map<String, Object> out = new LinkedHashMap<>();
        List<String> callbacks = new ArrayList<>();
        for (Object candidate : environments) {
            for (Method method : candidate.getClass()
                .getMethods()) {
                if (!isCallback(method)) continue;
                callbacks.add(method.getName());
                if (!method.getName()
                    .equals(name) || out.containsKey("result")) continue;
                out.put(
                    "environment",
                    candidate.getClass()
                        .getName());
                // Context and arguments are left null, so only callbacks that ignore them can be called this way.
                out.put("result", plain(method.invoke(candidate, null, null)));
            }
        }
        if (!out.containsKey("result")) {
            throw new CommandException("not_found", "no callback " + name + ", the block has " + callbacks);
        }
        out.put("callbacks", callbacks);
        return out;
    }

    private static boolean isCallback(Method method) {
        for (java.lang.annotation.Annotation annotation : method.getAnnotations()) {
            if (annotation.annotationType()
                .getName()
                .equals("li.cil.oc.api.machine.Callback")) return true;
        }
        return false;
    }

    /** The environments inside OpenComputers' CompoundBlockEnvironment, when several drivers share a block. */
    private static List<Object> compoundParts(Object environment) {
        List<Object> parts = new ArrayList<>();
        try {
            Object seq = environment.getClass()
                .getMethod("environments")
                .invoke(environment);
            Object iterator = seq.getClass()
                .getMethod("iterator")
                .invoke(seq);
            Method hasNext = iterator.getClass()
                .getMethod("hasNext");
            Method next = iterator.getClass()
                .getMethod("next");
            hasNext.setAccessible(true);
            next.setAccessible(true);
            while ((Boolean) hasNext.invoke(iterator)) {
                Object tuple = next.invoke(iterator);
                Method second = tuple.getClass()
                    .getMethod("_2");
                parts.add(second.invoke(tuple));
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Not a compound environment.
        }
        return parts;
    }

    /** Arrays, maps and lists as JSON friendly values, everything else as text. */
    private static Object plain(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean || value instanceof String) {
            return value;
        }
        if (value.getClass()
            .isArray()) {
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < Array.getLength(value); i++) list.add(plain(Array.get(value, i)));
            return list;
        }
        if (value instanceof Map<?, ?>map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet())
                out.put(String.valueOf(entry.getKey()), plain(entry.getValue()));
            return out;
        }
        if (value instanceof Iterable<?>iterable) {
            List<Object> list = new ArrayList<>();
            for (Object element : iterable) list.add(plain(element));
            return list;
        }
        return String.valueOf(value);
    }
}
