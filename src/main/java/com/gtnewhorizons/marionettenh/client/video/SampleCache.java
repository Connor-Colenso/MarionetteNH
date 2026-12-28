package com.gtnewhorizons.marionettenh.client.video;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import paulscode.sound.FilenameURL;
import paulscode.sound.ICodec;
import paulscode.sound.SoundBuffer;
import paulscode.sound.SoundSystemConfig;

/**
 * The samples of short sounds. The engine's own when it still has them. Hodgepodge's sound library, which every GTNH
 * pack runs, drops them as soon as OpenAL has its copy, so then they're decoded again. One thread only.
 */
final class SampleCache {

    private static final long MAX_BYTES = 64L << 20;

    static final class Samples {

        final byte[] pcm;
        final int channels;
        final int bits;
        final double rate;
        final int frames;

        Samples(SoundBuffer buffer) {
            pcm = buffer.audioData;
            channels = buffer.audioFormat.getChannels();
            bits = buffer.audioFormat.getSampleSizeInBits();
            rate = buffer.audioFormat.getSampleRate();
            frames = pcm.length / (channels * bits / 8);
        }
    }

    private final LinkedHashMap<String, Samples> decoded = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;

    /** Null when there are none to be had. */
    Samples get(String name, SoundBuffer kept, FilenameURL file) {
        if (usable(kept)) return new Samples(kept);
        Samples samples = decoded.get(name);
        if (samples != null || file == null || decoded.containsKey(name)) return samples;
        SoundBuffer buffer = null;
        try {
            buffer = decode(file);
        } catch (Exception | LinkageError e) {
            VideoRecorder.LOG.warn("Marionette could not decode {} for a recording", name, e);
        }
        samples = usable(buffer) ? new Samples(buffer) : null;
        decoded.put(name, samples);
        if (samples == null) return null;
        bytes += samples.pcm.length;
        for (Iterator<Map.Entry<String, Samples>> each = decoded.entrySet()
            .iterator(); bytes > MAX_BYTES && each.hasNext();) {
            Samples oldest = each.next()
                .getValue();
            if (oldest == null || oldest == samples) continue;
            bytes -= oldest.pcm.length;
            each.remove();
        }
        return samples;
    }

    private static boolean usable(SoundBuffer buffer) {
        return buffer != null && buffer.audioFormat != null && buffer.audioData != null && buffer.audioData.length > 0;
    }

    private static SoundBuffer decode(FilenameURL file) {
        ICodec codec = SoundSystemConfig.getCodec(file.getFilename());
        if (codec == null) return null;
        try {
            // Little endian, as the engine asks for the ones it plays through OpenAL
            codec.reverseByteOrder(true);
            return codec.initialize(file.getURL()) ? codec.readAll() : null;
        } finally {
            codec.cleanup();
        }
    }

    void close() {
        decoded.clear();
        bytes = 0;
    }
}
