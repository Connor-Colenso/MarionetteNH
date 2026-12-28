package com.gtnewhorizons.marionettenh.util;

/** The sums of mixing sound: resampling, panning and adding up. */
public final class PcmMix {

    private PcmMix() {}

    /** One sample, -1 to 1. 16 bit is little endian and 8 bit unsigned, the way OpenAL takes them. */
    static float sample(byte[] pcm, int bits, int index) {
        if (bits == 8) return ((pcm[index] & 0xFF) - 128) / 128f;
        return (short) (pcm[2 * index] & 0xFF | pcm[2 * index + 1] << 8) / 32768f;
    }

    /**
     * Adds a stretch of sound to a stereo mix, resampled in a straight line between samples. Stops at the end of the
     * sound, or of what's wanted.
     *
     * @param position where in the sound the first frame wanted is, in frames. Below 0 the sound starts later
     * @param step     frames of sound per frame of mix
     * @param left     the left gain at the start, leftTo at the end, and the same for right
     * @return the position after the last frame wanted
     */
    public static double add(float[] mix, int from, int to, byte[] pcm, int channels, int bits, double position,
        double step, float left, float leftTo, float right, float rightTo) {
        int frames = pcm.length / (channels * bits / 8);
        float leftStep = to > from ? (leftTo - left) / (to - from) : 0;
        float rightStep = to > from ? (rightTo - right) / (to - from) : 0;
        for (int i = from; i < to; i++) {
            double at = position + (i - from) * step;
            if (at >= frames) break;
            if (at >= 0) {
                int first = (int) at;
                int second = Math.min(first + 1, frames - 1);
                float part = (float) (at - first);
                float a = sample(pcm, bits, first * channels);
                a += (sample(pcm, bits, second * channels) - a) * part;
                float b = a;
                if (channels > 1) {
                    b = sample(pcm, bits, first * channels + 1);
                    b += (sample(pcm, bits, second * channels + 1) - b) * part;
                }
                mix[2 * i] += a * left;
                mix[2 * i + 1] += b * right;
            }
            left += leftStep;
            right += rightStep;
        }
        return position + (to - from) * step;
    }

    /** Little endian 16 bit, held to the loudest it can be. Returns the highest peak, above 1 when it was cut off. */
    public static float toPcm(float[] mix, int frames, byte[] out) {
        float peak = 0;
        for (int i = 0; i < frames * 2; i++) {
            float value = mix[i];
            peak = Math.max(peak, Math.abs(value));
            int sample = Math.round(Math.max(-1f, Math.min(1f, value)) * 32767);
            out[2 * i] = (byte) sample;
            out[2 * i + 1] = (byte) (sample >> 8);
        }
        return peak;
    }

    /**
     * How far to the right a sound is, -1 to 1, from where the listener stands, looks and has their up.
     */
    public static float pan(float x, float y, float z, float lookX, float lookY, float lookZ, float upX, float upY,
        float upZ) {
        float rightX = lookY * upZ - lookZ * upY;
        float rightY = lookZ * upX - lookX * upZ;
        float rightZ = lookX * upY - lookY * upX;
        double length = Math.sqrt(x * x + y * y + z * z)
            * Math.sqrt(rightX * rightX + rightY * rightY + rightZ * rightZ);
        if (length < 1e-6) return 0;
        return (float) Math.max(-1, Math.min(1, (x * rightX + y * rightY + z * rightZ) / length));
    }

    /** The left ear's share for a pan. The right one's is the same for -pan. Equally loud all the way round. */
    public static float leftGain(float pan) {
        return (float) Math.sqrt((1 - pan) / 2);
    }
}
