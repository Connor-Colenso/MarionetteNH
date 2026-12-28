package com.gtnewhorizons.marionettenh.client.input;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import org.lwjgl.input.Keyboard;

/**
 * Key names to LWJGL key codes. Takes the LWJGL constant names (LSHIFT, F3, RETURN) and the names the keyboard layout
 * gives a key (LEFT SHIFT). Keyboard.getKeyIndex alone isn't enough: LWJGL 2 only knows the constant names, and on
 * Java 17+ lwjgl3ify swaps its whole name table for SDL's layout names once the window is up, so it only knows those.
 */
public final class KeyNames {

    private KeyNames() {}

    /** The key code for a name, upper case, or Keyboard.KEY_NONE when it's no key. */
    public static int code(String name) {
        try {
            Field field = Keyboard.class.getField("KEY_" + name);
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == int.class) return field.getInt(null);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            // Not a constant name, so maybe the layout's.
        }
        return Keyboard.getKeyIndex(name);
    }
}
