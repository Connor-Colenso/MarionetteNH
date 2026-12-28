package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class LaunchLabelTest {

    @Test
    void givenLabelWins() {
        assertEquals("Claude: pr 9062 review", Launcher.label("  Claude: pr 9062 review ", "agent-2", "titletest"));
    }

    @Test
    void sessionNameWhenNoLabel() {
        assertEquals("Claude: agent-2", Launcher.label(null, "agent-2", null));
        assertEquals("Claude: agent-2", Launcher.label("  ", "agent-2", null));
    }

    @Test
    void claudeSessionIdIsCutShort() {
        assertEquals("Claude: 32a9b98a", Launcher.label(null, "32a9b98a-d067-401e-9296-7a42104c3063", null));
    }

    @Test
    void instanceOrUsernameGoesAfter() {
        assertEquals("Claude: agent-2 (titletest)", Launcher.label(null, "agent-2", "titletest"));
    }

    @Test
    void noSessionNoLabel() {
        assertNull(Launcher.label(null, null, "titletest"));
    }
}
