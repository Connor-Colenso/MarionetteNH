package com.gtnewhorizons.marionettenh.client;

import java.lang.reflect.Field;

/**
 * Field lookup that works in dev (MCP names) and in a real pack (SRG names). Every game-class name used with this is
 * listed in ReflectNames so a test can check the MCP half and the full pack run proves the SRG half.
 */
public final class Reflect {

    private Reflect() {}

    public static Field field(Class<?> owner, String... names) {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (String name : names) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException e) {
                    // try the next name, then the superclass
                }
            }
        }
        throw new IllegalStateException("no field " + String.join("/", names) + " on " + owner.getName());
    }
}
