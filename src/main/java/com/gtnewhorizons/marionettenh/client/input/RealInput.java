package com.gtnewhorizons.marionettenh.client.input;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

/**
 * Whether the person at the machine has touched the game. Each key, click and mouse move the game reads carries the
 * time it happened, so a new time is new input whether a screen or the world took it.
 */
public final class RealInput {

    private long lastKey;
    private long lastMouse;

    /** Since the last call. Client thread, every frame. */
    public boolean happened() {
        long key = Keyboard.getEventNanoseconds();
        long mouse = Mouse.getEventNanoseconds();
        boolean changed = key != lastKey || mouse != lastMouse;
        lastKey = key;
        lastMouse = mouse;
        // The cursor crossing the window on its way to another one isn't someone playing
        return changed && Display.isActive();
    }
}
