package com.gtnewhorizons.marionettenh.common.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.network.CommandException;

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

        static final java.util.Map<String, Integer> KEYED = new java.util.HashMap<>();

        static {
            KEYED.put("a[0]", 1);
            KEYED.put("b]", 2);
            KEYED.put("plain", 3);
        }

        static String boxed(Boolean flag, Character letter) {
            return flag + "/" + letter;
        }

        static char next(char letter) {
            return (char) (letter + 1);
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

    @Test
    void aMapKeyWithBracketsInQuotesIsFound() throws Exception {
        assertEquals(1, call("KEYED[\"a[0]\"]"));
        assertEquals(2, call("KEYED[\"b]\"]"));
        assertEquals(3, call("KEYED[plain]"));
        assertEquals("bad_args", assertThrows(CommandException.class, () -> call("KEYED]")).code);
    }

    @Test
    void aMapKeyWithBracketsCanBePoked() throws Exception {
        Peek.write(new Peek.Statics(Calls.class), "KEYED[\"a[0]\"]", "9", 1);
        assertEquals(9, call("KEYED[\"a[0]\"]"));
        Peek.write(new Peek.Statics(Calls.class), "KEYED[\"a[0]\"]", "1", 1);
    }

    @Test
    void charactersAndBoxedBooleansCanBePassed() throws Exception {
        assertEquals("true/x", call("boxed(true, x)"));
        assertEquals("null/x", call("boxed(null, \"x\")"));
        assertEquals('b', call("next(a)"));
        assertEquals('b', call("next('a')"));
        assertThrows(CommandException.class, () -> call("next(ab)"));
    }

    @Test
    void peekPathsSplitOnTopLevelDotsOnly() throws Exception {
        java.lang.reflect.Method split = Class.forName("com.gtnewhorizons.marionettenh.common.inspect.Peek")
            .getDeclaredMethod("split", String.class);
        split.setAccessible(true);
        assertEquals(
            Arrays.asList("a", "b[0.5]", "c(\"x.y\",1)", "d"),
            (List<?>) split.invoke(null, "a.b[0.5].c(\"x.y\",1).d"));
    }
}
