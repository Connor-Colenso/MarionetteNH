package com.gtnewhorizons.marionettenh.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.server.CommandException;

class PeekCallTest {

    static final class Calls {

        static int count(String id, Object... results) {
            return results == null ? -1 : results.length;
        }

        static String join(String separator, Object... parts) {
            StringBuilder out = new StringBuilder();
            for (Object part : parts) {
                if (out.length() > 0) out.append(separator);
                out.append(part);
            }
            return out.toString();
        }

        static int sum(int... values) {
            int total = 0;
            for (int value : values) total += value;
            return total;
        }

        static String describe(Object value) {
            return value.getClass()
                .getSimpleName() + ":"
                + value;
        }
    }

    private static Object call(String path) throws Exception {
        return Peek.walk(new Peek.Statics(Calls.class), path);
    }

    @Test
    void varargsTakeTheirExtraArgumentsAsTheyAre() throws Exception {
        assertEquals(0, call("count(\"id\")"));
        assertEquals(3, call("count(\"id\", \"a\", 2, true)"));
        assertEquals("a-1-2.5-false", call("join(\"-\", \"a\", 1, 2.5, false)"));
        assertEquals(6, call("sum(1, 2, 3)"));
        assertEquals(0, call("sum()"));
    }

    @Test
    void anExplicitNullStillGoesInAsTheArray() throws Exception {
        assertEquals(-1, call("count(\"id\", null)"));
    }

    @Test
    void objectParametersTakeTextNumbersAndBooleans() throws Exception {
        assertEquals("String:a.b", call("describe(\"a.b\")"));
        assertEquals("Integer:5", call("describe(5)"));
        assertEquals("Double:0.5", call("describe(0.5)"));
        assertEquals("Boolean:true", call("describe(true)"));
    }

    @Test
    void jdkVarargsPickTheOverloadThatFits() throws Exception {
        assertEquals("a-5", Peek.walk(new Peek.Statics(String.class), "format(\"%s-%d\", \"a\", 5)"));
    }

    @Test
    void varargsStillRefuseWhatTheyCantBuild() {
        assertThrows(CommandException.class, () -> call("count()"));
        assertThrows(CommandException.class, () -> call("sum(1, \"x\")"));
        assertThrows(CommandException.class, () -> call("describe(nope)"));
    }

    @Test
    void argumentsThatDontFitSayWhatTheMethodTakes() {
        CommandException e = assertThrows(CommandException.class, () -> call("sum(1, \"x\")"));
        assertEquals("bad_args", e.code);
        assertEquals(
            true,
            e.getMessage()
                .contains("It takes (int[])"),
            e.getMessage());
        assertEquals("not_found", assertThrows(CommandException.class, () -> call("summ(1)")).code);
    }
}
