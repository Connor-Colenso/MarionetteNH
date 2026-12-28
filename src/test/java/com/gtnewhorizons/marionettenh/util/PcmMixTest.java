package com.gtnewhorizons.marionettenh.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PcmMixTest {

    private static byte[] pcm(int... samples) {
        byte[] out = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            out[2 * i] = (byte) samples[i];
            out[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return out;
    }

    @Test
    void readsBothWidths() {
        assertEquals(-0.5f, PcmMix.sample(pcm(0, -16384), 16, 1), 1e-6);
        assertEquals(0f, PcmMix.sample(new byte[] { (byte) 128 }, 8, 0), 1e-6);
        assertEquals(-1f, PcmMix.sample(new byte[] { 0 }, 8, 0), 1e-6);
    }

    @Test
    void addsUpAndResamples() {
        float[] mix = new float[8];
        mix[0] = 0.25f;
        double at = PcmMix.add(mix, 0, 4, pcm(0, 16384, 0), 1, 16, 0, 0.5, 1, 1, 0.5f, 0.5f);
        assertEquals(2.0, at, 1e-9);
        assertArrayEquals(new float[] { 0.25f, 0, 0.25f, 0.125f, 0.5f, 0.25f, 0.25f, 0.125f }, mix, 1e-6f);
    }

    @Test
    void startsLateAndStopsAtTheEnd() {
        float[] mix = new float[12];
        PcmMix.add(mix, 0, 6, pcm(16384, 16384), 1, 16, -2, 1, 1, 1, 1, 1);
        assertArrayEquals(new float[] { 0, 0, 0, 0, 0.5f, 0.5f, 0.5f, 0.5f, 0, 0, 0, 0 }, mix, 1e-6f);
    }

    @Test
    void stereoKeepsItsSides() {
        float[] mix = new float[2];
        PcmMix.add(mix, 0, 1, pcm(16384, -16384), 2, 16, 0, 1, 1, 1, 1, 1);
        assertArrayEquals(new float[] { 0.5f, -0.5f }, mix, 1e-6f);
    }

    @Test
    void tooLoudIsCutOffNotWrapped() {
        byte[] out = new byte[4];
        assertEquals(2.5f, PcmMix.toPcm(new float[] { 2.5f, -2.5f }, 1, out), 1e-6);
        assertArrayEquals(pcm(32767, -32767), out);
    }

    @Test
    void pansToWhereTheSoundIs() {
        // Looking north, so east is on the right
        assertEquals(1f, PcmMix.pan(5, 0, 0, 0, 0, -1, 0, 1, 0), 1e-6);
        assertEquals(-1f, PcmMix.pan(-5, 0, 0, 0, 0, -1, 0, 1, 0), 1e-6);
        assertEquals(0f, PcmMix.pan(0, 0, -5, 0, 0, -1, 0, 1, 0), 1e-6);
        assertEquals(0f, PcmMix.pan(0, 0, 0, 0, 0, -1, 0, 1, 0), 1e-6);
        assertEquals(0f, PcmMix.leftGain(1), 1e-6);
        assertEquals(1f, PcmMix.leftGain(-1), 1e-6);
    }
}
