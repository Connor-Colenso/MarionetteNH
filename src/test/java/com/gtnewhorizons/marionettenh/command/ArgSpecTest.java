package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;

class ArgSpecTest {

    @Test
    void numbersMustBeFiniteAndInRange() {
        ArgSpec seconds = ArgSpec.number("seconds", "");
        assertThrows(ArgException.class, () -> seconds.coerce("NaN"));
        assertThrows(ArgException.class, () -> seconds.coerce("Infinity"));
        assertThrows(ArgException.class, () -> seconds.coerce(Double.POSITIVE_INFINITY));
        assertEquals(1.5, seconds.coerce(" 1.5 "));
        ArgSpec ranged = ArgSpec.number("scale", "")
            .range(0, 2);
        assertThrows(ArgException.class, () -> ranged.coerce("2.5"));
        assertThrows(ArgException.class, () -> ranged.coerce(-1L));
        assertEquals(2.0, ranged.coerce(2L));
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
}
