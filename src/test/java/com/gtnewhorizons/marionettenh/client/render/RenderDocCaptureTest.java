package com.gtnewhorizons.marionettenh.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

class RenderDocCaptureTest {

    /** The shapes LWJGL's JNI class has, including the ones that would cut a pointer in half on Windows. */
    @SuppressWarnings("unused")
    static final class FakeJni {

        public static void invokePPNV(long a, long b, long c, long fn) {}

        public static void invokePNPV(long a, long b, long c, long fn) {}

        public static void invokePPJV(long a, long b, long c, long fn) {}

        public static void invokePPPV(long a, long b, long c, long fn) {}

        public static int invokePI(int a, long b, long fn) {
            return 0;
        }

        public static int invokePPPPI(long a, long b, long c, long d, long fn) {
            return 0;
        }
    }

    @Test
    void threePointersAlwaysGetThePointerHelper() throws Exception {
        Method m = RenderDocCapture.helper(FakeJni.class, new Object[] { 1L, 2L, 3L }, "V", false);
        assertEquals("invokePPPV", m.getName());
    }

    @Test
    void intArgumentsAreNotInTheName() {
        Method m = RenderDocCapture.helper(FakeJni.class, new Object[] { 10102, 5L }, "I", false);
        assertEquals("invokePI", m.getName());
    }

    @Test
    void anIntFirstHelperThatIsMissingFallsBackToAllPointers() {
        Object[] getCapture = { 0, 1L, 2L, 3L };
        assertNull(RenderDocCapture.helper(FakeJni.class, getCapture, "I", false));
        assertEquals(
            "invokePPPPI",
            RenderDocCapture.helper(FakeJni.class, getCapture, "I", true)
                .getName());
    }
}
