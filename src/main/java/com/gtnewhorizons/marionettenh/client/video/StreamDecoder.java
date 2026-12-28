package com.gtnewhorizons.marionettenh.client.video;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

import com.gtnewhorizons.marionettenh.util.PcmMix;

import paulscode.sound.FilenameURL;
import paulscode.sound.ICodec;
import paulscode.sound.SoundBuffer;
import paulscode.sound.SoundSystemConfig;

/**
 * Decodes music and records a second time, since the engine throws a stream's samples away once they're played. On its
 * own thread, a few seconds ahead of the mix.
 */
final class StreamDecoder implements Runnable {

    private static final double AHEAD_SECONDS = 4;
    private static final long PATIENCE_MS = 3000;

    private static final class Piece {

        final long start;
        final byte[] data;
        final int frames;

        Piece(long start, byte[] data, int frames) {
            this.start = start;
            this.data = data;
            this.frames = frames;
        }
    }

    private final FilenameURL file;
    private final boolean loop;
    private final Deque<Piece> pieces = new ArrayDeque<>();
    private long decoded;
    /** Seconds in. Pieces before needed can go, and decoding runs ahead of wanted. */
    private double needed;
    private double wanted;
    private long length = Long.MAX_VALUE;
    private boolean closed;
    volatile int channels;
    volatile int bits;
    volatile double rate;

    StreamDecoder(FilenameURL file, boolean loop, float fromMs) {
        this.file = file;
        this.loop = loop;
        needed = fromMs / 1000.0;
        wanted = needed;
        Thread thread = new Thread(this, "Marionette sound decoder");
        thread.setDaemon(true);
        thread.start();
    }

    /** Waits until it's known what the samples look like. False when there won't be any. */
    synchronized boolean awaitFormat() throws InterruptedException {
        await(1);
        return rate > 0;
    }

    /** Waits until this many frames are decoded or there are no more. Not for long, a stuck decoder is just silent. */
    private void await(double frames) throws InterruptedException {
        long deadline = System.currentTimeMillis() + PATIENCE_MS;
        while (!closed && decoded < Math.min(frames, length)) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return;
            wait(left);
        }
    }

    /** Frames in all, or a very big number while that isn't known. */
    synchronized double length() {
        return length;
    }

    synchronized void close() {
        closed = true;
        pieces.clear();
        notifyAll();
    }

    synchronized void add(float[] mix, int frames, double position, double step, float left, float leftTo, float right,
        float rightTo) throws InterruptedException {
        needed = position / rate;
        wanted = (position + frames * step) / rate;
        notifyAll();
        await(position + frames * step);
        for (Iterator<Piece> each = pieces.iterator(); each.hasNext();) {
            Piece piece = each.next();
            if (piece.start + piece.frames <= position) {
                each.remove();
                continue;
            }
            int from = Math.max(0, (int) Math.ceil((piece.start - position) / step));
            int to = Math.min(frames, (int) Math.ceil((piece.start + piece.frames - position) / step));
            if (from >= frames) break;
            if (to <= from) continue;
            float a = (float) from / frames;
            float b = (float) to / frames;
            PcmMix.add(
                mix,
                from,
                to,
                piece.data,
                channels,
                bits,
                position + from * step - piece.start,
                step,
                left + (leftTo - left) * a,
                left + (leftTo - left) * b,
                right + (rightTo - right) * a,
                right + (rightTo - right) * b);
        }
    }

    @Override
    public void run() {
        try {
            boolean more;
            do {
                more = decodeOnce();
            } while (more && loop);
        } catch (InterruptedException e) {
            // closed
        } catch (Exception | LinkageError e) {
            VideoRecorder.LOG.warn("Marionette could not decode {} for a recording", file.getFilename(), e);
        }
        synchronized (this) {
            length = decoded;
            notifyAll();
        }
    }

    /** False once nobody wants more, or there was nothing to decode. */
    private boolean decodeOnce() throws InterruptedException {
        ICodec codec = SoundSystemConfig.getCodec(file.getFilename());
        if (codec == null) return false;
        long before = decoded;
        try {
            // Little endian, as the engine asks for the ones it plays through OpenAL
            codec.reverseByteOrder(true);
            if (!codec.initialize(file.getURL())) return false;
            while (true) {
                synchronized (this) {
                    while (!closed && rate > 0 && decoded / rate - wanted > AHEAD_SECONDS) wait();
                    if (closed) return false;
                }
                SoundBuffer buffer = codec.endOfStream() ? null : codec.read();
                if (buffer == null || buffer.audioData == null || buffer.audioData.length == 0) break;
                int frameBytes = buffer.audioFormat.getChannels() * buffer.audioFormat.getSampleSizeInBits() / 8;
                int frames = buffer.audioData.length / frameBytes;
                synchronized (this) {
                    channels = buffer.audioFormat.getChannels();
                    bits = buffer.audioFormat.getSampleSizeInBits();
                    rate = buffer.audioFormat.getSampleRate();
                    // What's already been played is only counted
                    if ((decoded + frames) / rate > needed) {
                        pieces.add(new Piece(decoded, buffer.audioData, frames));
                    }
                    decoded += frames;
                    notifyAll();
                }
            }
            return decoded > before;
        } finally {
            codec.cleanup();
        }
    }
}
