package com.gtnewhorizons.marionettenh.client;

import org.lwjgl.opengl.Display;

/**
 * The label in the game window's title bar, so someone with several games open can tell whose each one is. lwjgl3ify
 * swaps its own Display in for this one on Java 17+, so the same calls work there.
 */
public final class WindowTitle {

    /** launch sets this from --label, so the window is labelled from the moment the mod loads. */
    public static final String ENV = "MARIONETTE_TITLE";

    /** What this mod last put in the title bar, or null when it hasn't. Read by hello on a socket thread. */
    static volatile String label;

    private WindowTitle() {}

    /** Client thread only. */
    public static void set(String text) {
        Display.setTitle(text);
        label = text;
    }

    /** Client thread only. The pack sets its own title once while the game starts, before any mod loads. */
    static void applyFromEnvironment() {
        String value = System.getProperty("marionette.title");
        if (value == null || value.trim()
            .isEmpty()) value = System.getenv(ENV);
        if (value != null && !value.trim()
            .isEmpty()) set(value.trim());
    }
}
