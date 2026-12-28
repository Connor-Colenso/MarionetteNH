package com.gtnewhorizons.marionettenh.common.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.network.CommandException;

class PeekViewTest {

    static final class Holder {

        static BigInteger big = BigInteger.ONE;
        static final int[] FOUR = new int[4];

        static long same(long value) {
            return value;
        }

        static void fails() {
            throw new IllegalStateException("the reason");
        }
    }

    private static Object at(String path) throws Exception {
        return Peek.walk(new Peek.Statics(Holder.class), path);
    }

    @Test
    void aNumberTooBigForALongKeepsItsDigits() {
        assertEquals(
            "1180591620717411303424",
            Peek.view(
                BigInteger.valueOf(2)
                    .pow(70),
                1));
        assertEquals(5L, Peek.view(BigInteger.valueOf(5), 1));
        assertEquals("1.5", Peek.view(new BigDecimal("1.5"), 1));
    }

    @Test
    void aBigNumberCanBeSet() throws Exception {
        Peek.write(new Peek.Statics(Holder.class), "big", "1180591620717411303424", 1);
        assertEquals(
            BigInteger.valueOf(2)
                .pow(70),
            Holder.big);
    }

    @Test
    void aMethodThatThrowsSaysWhat() {
        CommandException e = assertThrows(CommandException.class, () -> at("fails()"));
        assertEquals("threw", e.code);
        assertTrue(
            e.getMessage()
                .contains("the reason"),
            e.getMessage());
    }

    @Test
    void anArrayHasALengthAndALongItsSuffix() throws Exception {
        assertEquals(4, at("FOUR.length"));
        assertEquals(5L, at("same(5L)"));
    }

    @Test
    void aListHoldingItselfEnds() {
        List<Object> self = new ArrayList<>();
        for (int i = 0; i < 3; i++) self.add(self);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> Peek.view(self, 1));
    }
}
