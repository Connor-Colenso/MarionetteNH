package com.gtnewhorizons.marionettenh.client;

import org.lwjgl.opengl.Display;

import com.gtnewhorizons.marionettenh.command.Durations;

/** Says in the title bar that an idle game is about to close, and puts the title back once something uses it. */
final class IdleCountdown {

    private boolean showing;
    private String before;
    private long shownSeconds;

    /** Client thread, every frame. Milliseconds left, or -1 when it isn't about to close. */
    void show(long closesInMs, boolean handedOver) {
        if (closesInMs < 0) {
            if (!showing) return;
            showing = false;
            // window-title may have given it a new label meanwhile
            Display.setTitle(WindowTitle.label != null ? WindowTitle.label : before);
            return;
        }
        long seconds = (closesInMs + 999) / 1000;
        if (showing && seconds == shownSeconds) return;
        if (!showing) before = Display.getTitle();
        showing = true;
        shownSeconds = seconds;
        Display.setTitle(
            (WindowTitle.label != null ? WindowTitle.label : before) + " - idle, closing in "
                + Durations.format(seconds * 1000)
                + (handedOver ? ", press any key to keep it" : ""));
    }
}
