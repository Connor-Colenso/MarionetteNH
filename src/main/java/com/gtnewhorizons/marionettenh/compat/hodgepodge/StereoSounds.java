package com.gtnewhorizons.marionettenh.compat.hodgepodge;

import java.lang.reflect.Method;

/**
 * Whether Hodgepodge has OpenAL place stereo sounds in the world and play interface sounds straight to both ears.
 * Vanilla places every mono sound and no stereo one. By reflection, so Marionette loads without Hodgepodge.
 */
public final class StereoSounds {

    private static final Method ACTIVE = find();

    private StereoSounds() {}

    private static Method find() {
        try {
            return Class
                .forName(
                    "com.mitchej123.hodgepodge.client.sound.SpatializeSupport",
                    true,
                    StereoSounds.class.getClassLoader())
                .getMethod("active");
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    public static boolean placed() {
        try {
            return ACTIVE != null && Boolean.TRUE.equals(ACTIVE.invoke(null));
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }
}
