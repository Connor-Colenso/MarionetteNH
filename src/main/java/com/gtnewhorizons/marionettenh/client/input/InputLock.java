package com.gtnewhorizons.marionettenh.client.input;

/**
 * Whether the real mouse and keyboard are locked out of the game. The MouseHelper mixin reads it on every grab, so this
 * class stays tiny and loads nothing else. The dropping itself is in InputDriver.
 */
public final class InputLock {

    /** launch sets this so the lock is on from the first frame. */
    public static final String ENV = "MARIONETTE_INPUT_LOCK";

    public static volatile boolean on = fromEnvironment();

    private InputLock() {}

    private static boolean fromEnvironment() {
        String value = System.getProperty("marionette.inputLock");
        if (value == null || value.isEmpty()) value = System.getenv(ENV);
        return "true".equalsIgnoreCase(value);
    }
}
