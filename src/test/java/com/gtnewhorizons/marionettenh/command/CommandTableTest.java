package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class CommandTableTest {

    /** Two rows for one name each parse it their own way and the docs show both. */
    @Test
    void noCommandHasTheSameArgumentTwice() {
        for (CommandSpec spec : CommandTable.ALL) {
            Set<String> seen = new HashSet<>();
            for (ArgSpec arg : spec.args) assertTrue(seen.add(arg.name), spec.name + " has --" + arg.name + " twice");
        }
    }
}
