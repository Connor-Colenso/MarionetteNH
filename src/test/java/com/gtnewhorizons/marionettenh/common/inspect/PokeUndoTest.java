package com.gtnewhorizons.marionettenh.common.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.network.CommandException;

class PokeUndoTest {

    static final class Box {

        static int shared = 1;
        int number = 1;
        int[] array = { 1, 2 };
        Map<String, Integer> map = new HashMap<>();
        Box inner;
    }

    static final class Calls {

        static String size(Object key) {
            return key.getClass()
                .getSimpleName();
        }

        static int twice(int value) {
            return value * 2;
        }

        static int add(int a, int b) {
            return a + b;
        }

        static Class<?> same(Class<?> type) {
            return type;
        }

        int number = 21;

        int plus(Calls other) {
            return number + other.number;
        }
    }

    @Test
    void undoGoesBackToBeforeTheFirstPoke() throws Exception {
        Box box = new Box();
        box.map.put("k", 5);
        box.inner = new Box();
        Peek.write(box, "number", "2", 0, "test");
        Peek.write(box, "number", "3", 0, "test");
        Peek.write(box, "array[1]", "9", 0, "test");
        Peek.write(box, "map[k]", "6", 0, "test");
        Peek.write(box, "inner.number", "8", 0, "test");
        Peek.write(box, "shared", "7", 0, "test");
        Peek.write(new Peek.Statics(Box.class), "shared", "8", 0, "test");
        Peek.write(box, "array[0]", "4", 0);
        assertEquals(
            5,
            ((List<?>) Pokes.list("test")
                .get("pokes")).size());
        assertEquals(
            5,
            ((List<?>) Pokes.undo("test")
                .get("undone")).size());
        assertEquals(1, box.number);
        assertEquals(2, box.array[1]);
        assertEquals(5, box.map.get("k"));
        assertEquals(1, box.inner.number);
        assertEquals(1, Box.shared);
        assertEquals(4, box.array[0], "a poke with no side isn't remembered");
        assertEquals(
            0,
            ((List<?>) Pokes.undo("test")
                .get("undone")).size());
    }

    @Test
    void callsTakeLiveObjectsAndSizedNumbers() throws Exception {
        Calls calls = new Calls();
        assertEquals(42, Peek.walk(calls, "plus(@root)"));
        assertEquals(42, Peek.walk(calls, "twice(@root.number)"));
        assertEquals(45, Peek.walk(calls, "add(@root.twice(@root.number), 3)"));
        assertEquals(44, Peek.walk(calls, "add(@root.add(20, 21), 3)"));
        assertEquals("Byte", Peek.walk(calls, "size(5b)"));
        assertEquals("Short", Peek.walk(calls, "size(-5s)"));
        assertEquals("Long", Peek.walk(calls, "size(5L)"));
        assertEquals(Box.class, Peek.walk(calls, "same(@class:" + Box.class.getName() + ")"));
        assertEquals(2, Peek.walk(calls, "twice(@class:" + Box.class.getName() + "#shared)"));
        assertThrows(CommandException.class, () -> Peek.walk(calls, "plus(@nonsense)"));
        assertEquals(
            "bad_args",
            assertThrows(CommandException.class, () -> Peek.walk(calls, "plus(@root.number)")).code);
    }
}
