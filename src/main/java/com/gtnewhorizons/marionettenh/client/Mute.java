package com.gtnewhorizons.marionettenh.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.SoundCategory;

/**
 * Games Marionette launches start muted, so a test never blasts sound at whoever sits at the machine. launch sets
 * MARIONETTE_MUTE, and launch --sound leaves sound on. A game started some other way keeps its own settings.
 */
final class Mute {

    static final String ENV = "MARIONETTE_MUTE";

    private Mute() {}

    static boolean wanted() {
        return "true".equals(System.getProperty("marionette.mute", System.getenv(ENV)));
    }

    /**
     * Client thread, first tick. The option goes into the sound system now if it's up, and the sound system reads it
     * when it finishes loading otherwise. Saved too, so the game stays quiet when started again by hand.
     */
    static void apply(Minecraft mc) {
        mc.gameSettings.setSoundLevel(SoundCategory.MASTER, 0.0F);
        mc.gameSettings.saveOptions();
        if (mc.getSoundHandler() != null) mc.getSoundHandler()
            .stopSounds();
    }

    /** Whether master volume is off, for hello. */
    static boolean muted(Minecraft mc) {
        return mc.gameSettings != null && mc.gameSettings.getSoundLevel(SoundCategory.MASTER) <= 0.0F;
    }
}
