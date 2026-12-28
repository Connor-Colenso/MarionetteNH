package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.Expect;
import com.gtnewhorizons.marionettenh.command.Json;

class FieldsTest {

    @Test
    void lookupWalksMapsAndListsAndKnowsMissingFromNull() {
        Object reply = Json.parse(
            "{\"player\":{\"gameMode\":\"creative\",\"hp\":20},\"quests\":[{\"name\":\"a\"},{\"name\":\"b\"}],\"none\":null}");
        assertEquals("creative", Expect.lookup(reply, "player.gameMode"));
        assertEquals("b", Expect.lookup(reply, "quests[1].name"));
        assertEquals("b", Expect.lookup(reply, "quests.-1.name"));
        assertSame(Expect.MISSING, Expect.lookup(reply, "quests[2].name"));
        assertNull(Expect.lookup(reply, "none"));
        assertSame(Expect.MISSING, Expect.lookup(reply, "player.nope"));
    }
}
