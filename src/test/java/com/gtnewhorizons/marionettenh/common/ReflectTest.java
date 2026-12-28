package com.gtnewhorizons.marionettenh.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class ReflectTest {

    static class Base {

        boolean isSelected(int row) {
            return row == 2;
        }
    }

    /** JourneyMap's list has one of its own that takes something else. */
    static class Mod extends Base {

        boolean isSelected(String name) {
            return false;
        }
    }

    @Test
    void picksTheMethodThatTakesTheArguments() throws Exception {
        assertEquals(
            true,
            Reflect.methodTaking(new Mod(), "isSelected", 2)
                .invoke(new Mod(), 2));
        assertEquals(
            false,
            Reflect.methodTaking(new Mod(), "isSelected", "a")
                .invoke(new Mod(), "a"));
        assertNull(Reflect.methodTaking(new Mod(), "isSelected", 2, 3));
        assertNull(Reflect.methodTaking(new Mod(), "isSelected", new Object[] { null, 1 }));
        assertNull(Reflect.methodTaking(new Mod(), "isSelected", 2.5));
    }
}
