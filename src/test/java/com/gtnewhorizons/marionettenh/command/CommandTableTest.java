package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    /** Cut down to an int, a too big number was quietly some other number. */
    @Test
    void anIntegerThatDoesNotFitIsRefused() {
        ArgSpec x = ArgSpec.integer("x", "");
        assertEquals((long) Integer.MIN_VALUE, x.coerce("-2147483648"));
        for (Object raw : new Object[] { "2147483648", Long.MIN_VALUE, 1e30 }) {
            assertThrows(ArgSpec.ArgException.class, () -> x.coerce(raw));
        }
        assertEquals(
            Long.MIN_VALUE,
            x.wide()
                .def(1L)
                .coerce(Long.MIN_VALUE));
    }

    @Test
    void cursorsAndSeedsCanBeAnyLong() {
        assertEquals(
            1L << 40,
            CommandTable.get("logs")
                .arg("cursor")
                .coerce(1L << 40));
        assertEquals(
            1L << 40,
            CommandTable.get("events")
                .arg("since")
                .coerce(1L << 40));
        assertEquals(
            Long.MIN_VALUE,
            CommandTable.get("world")
                .arg("seed")
                .coerce(Long.MIN_VALUE));
    }
}
