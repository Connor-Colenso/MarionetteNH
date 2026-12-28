package com.gtnewhorizons.marionettenh.compat.controlling;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Controlling lets a key be bound together with control, shift or alt, and says where a binding counts (in the world,
 * in
 * a screen). A combo beats the plain key, so an action can stop working while its own binding looks fine. Bindings are
 * passed as plain objects, Controlling adds an interface to vanilla's class. Without it nothing here has an answer.
 */
public final class KeyCombos {

    public static final String NONE = "NONE";

    private static final Class<?> COMBO = find("com.blamejared.controlling.keybinding.ComboKeyBinding");
    private static final Class<?> MODIFIER = find("com.blamejared.controlling.keybinding.KeyModifier");

    private KeyCombos() {}

    private static Class<?> find(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    public static boolean present(Object binding) {
        return COMBO != null && MODIFIER != null && COMBO.isInstance(binding);
    }

    /** CONTROL, SHIFT, ALT or NONE. */
    public static String modifier(Object binding) {
        return name(call(binding, "controlling$getKeyModifier"));
    }

    public static String defaultModifier(Object binding) {
        return name(call(binding, "controlling$getDefaultKeyModifier"));
    }

    /** Whether the modifier it wants is down, always so for a plain key. */
    public static boolean modifierDown(Object binding) {
        return NONE.equals(modifier(binding)) || Boolean.TRUE.equals(call(binding, "controlling$isModifierActive"));
    }

    /** Where it counts, or null without Controlling. */
    public static String context(Object binding) {
        Object context = call(binding, "controlling$getConflictContext");
        if (context == null) return null;
        return context instanceof Enum<?>constant ? constant.name()
            : context.getClass()
                .getSimpleName();
    }

    public static List<String> modifiers() {
        List<String> out = new ArrayList<>();
        if (MODIFIER != null) for (Object constant : MODIFIER.getEnumConstants()) out.add(name(constant));
        return out;
    }

    /** Binds it to the key with this modifier held. False without Controlling, or when it has no such modifier. */
    public static boolean set(Object binding, String modifier, int code) {
        if (!present(binding)) return false;
        for (Object constant : MODIFIER.getEnumConstants()) {
            if (!name(constant).equals(modifier)) continue;
            try {
                COMBO.getMethod("controlling$setKeyModifierAndCode", MODIFIER, int.class)
                    .invoke(binding, constant, code);
                return true;
            } catch (ReflectiveOperationException | LinkageError e) {
                return false;
            }
        }
        return false;
    }

    private static String name(Object modifier) {
        return modifier instanceof Enum<?>constant ? constant.name() : NONE;
    }

    private static Object call(Object binding, String name) {
        if (!present(binding)) return null;
        try {
            Method method = COMBO.getMethod(name);
            return method.invoke(binding);
        } catch (ReflectiveOperationException | LinkageError e) {
            // A Controlling without it
            return null;
        }
    }
}
