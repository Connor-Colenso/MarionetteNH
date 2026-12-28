package com.gtnewhorizons.marionettenh.cli.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class LaunchLabelTest {

    @Test
    void givenLabelWins() {
        assertEquals(
            "Claude: pr 9062 review",
            Launcher.label("  Claude: pr 9062 review ", "Agent", "agent-2", "titletest"));
    }

    @Test
    void sessionNameWhenNoLabel() {
        assertEquals("Agent: agent-2", Launcher.label(null, "Agent", "agent-2", null));
        assertEquals("Agent: agent-2", Launcher.label("  ", "Agent", "agent-2", null));
    }

    @Test
    void aUuidIsCutShort() {
        assertEquals("Agent: 32a9b98a", Launcher.label(null, "Agent", "32a9b98a-d067-401e-9296-7a42104c3063", null));
    }

    @Test
    void instanceOrUsernameGoesAfter() {
        assertEquals("Agent: agent-2 (titletest)", Launcher.label(null, "Agent", "agent-2", "titletest"));
    }

    @Test
    void noSessionNoLabel() {
        assertNull(Launcher.label(null, "Agent", null, "titletest"));
    }
}
