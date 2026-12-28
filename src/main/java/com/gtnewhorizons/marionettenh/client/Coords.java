package com.gtnewhorizons.marionettenh.client;

/** Converts GUI coordinates to raw mouse pixels so that GuiScreen's own rounding lands on the wanted GUI point. */
public final class Coords {

    private Coords() {}

    /** The raw x that handleMouseInput's {@code rawX * guiWidth / displayWidth} turns back into guiX. */
    public static int rawX(int guiX, int guiWidth, int displayWidth) {
        // Far off the screen the sums below overflow, and the loop then never ends
        guiX = Math.max(0, Math.min(guiWidth - 1, guiX));
        int scale = Math.max(1, displayWidth / Math.max(1, guiWidth));
        int raw = (int) ((long) guiX * displayWidth / guiWidth) + scale / 2;
        while ((long) raw * guiWidth / displayWidth < guiX) raw++;
        while (raw > 0 && (long) raw * guiWidth / displayWidth > guiX) raw--;
        return Math.max(0, Math.min(displayWidth - 1, raw));
    }

    /** Raw y counts from the bottom of the window and GUI y from the top, otherwise the same as rawX. */
    public static int rawY(int guiY, int guiHeight, int displayHeight) {
        return rawX(guiHeight - guiY - 1, guiHeight, displayHeight);
    }
}
