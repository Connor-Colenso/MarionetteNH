package com.gtnewhorizons.marionettenh.util;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Writes a QuickTime file of JPEG frames and 16 bit stereo sound as they come in, with nothing but the JDK. Each frame
 * says how long it is shown, so a game that stutters stays in step with its sound. The index sits in room kept for it
 * at the front and is written again at every checkpoint, so a file whose game crashed still plays up to there.
 */
public final class MovWriter implements Closeable {

    public static final int AUDIO_RATE = 44100;
    private static final int AUDIO_FRAME_BYTES = 4;
    /** Audio is gathered into pieces this long, so the index stays small. */
    private static final int AUDIO_CHUNK_BYTES = AUDIO_RATE / 4 * AUDIO_FRAME_BYTES;
    private static final int TIMESCALE = 1000;
    private static final int FTYP_BYTES = 20;
    private static final int MDAT_HEADER = 16;

    private final RandomAccessFile out;
    private final int width;
    private final int height;
    private final boolean sound;
    private final int maxFrames;
    private final int maxAudioChunks;
    private final int indexBytes;
    private final long dataStart;

    private long end;
    private int frames;
    private long[] frameOffsets = new long[1024];
    private int[] frameSizes = new int[1024];
    private long[] frameTimes = new long[1024];
    private int audioChunks;
    private long[] audioOffsets = new long[256];
    private int[] audioFrames = new int[256];
    private long audioTotal;
    private final byte[] pending = new byte[AUDIO_CHUNK_BYTES];
    private int pendingBytes;
    private boolean closed;

    public MovWriter(File file, int width, int height, boolean sound, int maxFrames, int maxSeconds)
        throws IOException {
        this.width = width;
        this.height = height;
        this.sound = sound;
        this.maxFrames = maxFrames;
        maxAudioChunks = maxSeconds * 4 + 8;
        indexBytes = 4096 + maxFrames * 20 + maxAudioChunks * 20;
        dataStart = FTYP_BYTES + indexBytes + MDAT_HEADER;
        out = new RandomAccessFile(file, "rw");
        try {
            out.setLength(0);
            Box ftyp = new Box("ftyp");
            ftyp.text("qt  ");
            ftyp.u32(0x200);
            ftyp.text("qt  ");
            out.write(ftyp.done());
            end = dataStart;
            checkpoint();
        } catch (IOException e) {
            out.close();
            throw e;
        }
    }

    /** A frame shown from this many ms after the start. False when there is no room in the index for more. */
    public synchronized boolean frame(byte[] jpeg, int length, long ms) throws IOException {
        if (closed || frames == maxFrames) return false;
        if (frames == frameOffsets.length) {
            int size = Math.min(maxFrames, frames * 2);
            frameOffsets = Arrays.copyOf(frameOffsets, size);
            frameSizes = Arrays.copyOf(frameSizes, size);
            frameTimes = Arrays.copyOf(frameTimes, size);
        }
        frameOffsets[frames] = append(jpeg, length);
        frameSizes[frames] = length;
        // Players choke on a frame shown for no time at all
        frameTimes[frames] = frames == 0 ? 0 : Math.max(ms, frameTimes[frames - 1] + 1);
        frames++;
        return true;
    }

    /** Little endian 16 bit stereo at AUDIO_RATE, following on from the last call's. */
    public synchronized void audio(byte[] pcm, int length) throws IOException {
        if (closed || !sound) return;
        for (int from = 0; from < length;) {
            int some = Math.min(length - from, pending.length - pendingBytes);
            System.arraycopy(pcm, from, pending, pendingBytes, some);
            pendingBytes += some;
            from += some;
            if (pendingBytes == pending.length) flushAudio();
        }
    }

    private void flushAudio() throws IOException {
        int count = pendingBytes / AUDIO_FRAME_BYTES;
        pendingBytes = 0;
        if (count == 0 || audioChunks == maxAudioChunks) return;
        if (audioChunks == audioOffsets.length) {
            audioOffsets = Arrays.copyOf(audioOffsets, audioChunks * 2);
            audioFrames = Arrays.copyOf(audioFrames, audioChunks * 2);
        }
        audioOffsets[audioChunks] = append(pending, count * AUDIO_FRAME_BYTES);
        audioFrames[audioChunks++] = count;
        audioTotal += count;
    }

    private long append(byte[] data, int length) throws IOException {
        long at = end;
        out.seek(at);
        out.write(data, 0, length);
        end += length;
        return at;
    }

    /** Makes the file playable up to here. */
    public synchronized void checkpoint() throws IOException {
        if (!closed) writeIndex(frames == 0 ? 0 : frameTimes[frames - 1] + 1);
    }

    /** Writes what's left, with the last frame shown until endMs. */
    public synchronized void finish(long endMs) throws IOException {
        if (closed) return;
        flushAudio();
        writeIndex(frames == 0 ? 0 : Math.max(endMs, frameTimes[frames - 1] + 1));
        close();
    }

    @Override
    public synchronized void close() throws IOException {
        closed = true;
        out.close();
    }

    public synchronized int frames() {
        return frames;
    }

    public synchronized long bytes() {
        return end;
    }

    public synchronized long frameTime(int index) {
        return frameTimes[index];
    }

    /** One frame's JPEG, read back from the file after finish. */
    public synchronized byte[] frame(File file, int index) throws IOException {
        byte[] jpeg = new byte[frameSizes[index]];
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            in.seek(frameOffsets[index]);
            in.readFully(jpeg);
        }
        return jpeg;
    }

    private void writeIndex(long videoMs) throws IOException {
        byte[] moov = moov(videoMs);
        int spare = indexBytes - moov.length;
        if (spare < 8) throw new IOException("the index outgrew the room kept for it");
        out.seek(FTYP_BYTES);
        out.write(moov);
        out.writeInt(spare);
        out.write("free".getBytes(StandardCharsets.US_ASCII));
        out.seek(dataStart - MDAT_HEADER);
        // Size 1 says a 64 bit size follows, since a long recording goes past 4 GB
        out.writeInt(1);
        out.write("mdat".getBytes(StandardCharsets.US_ASCII));
        out.writeLong(MDAT_HEADER + end - dataStart);
    }

    private byte[] moov(long videoMs) throws IOException {
        long audioMs = audioTotal * TIMESCALE / AUDIO_RATE;
        boolean withSound = sound && audioChunks > 0;
        Box moov = new Box("moov");
        Box mvhd = moov.full("mvhd");
        mvhd.zeros(8);
        mvhd.u32(TIMESCALE);
        mvhd.u32(withSound ? Math.max(videoMs, audioMs) : videoMs);
        mvhd.u32(0x10000);
        mvhd.u16(0x100);
        mvhd.zeros(10);
        mvhd.matrix();
        mvhd.zeros(24);
        mvhd.u32(3);
        moov.add(mvhd);
        if (frames > 0) moov.add(videoTrack(moov, videoMs));
        if (withSound) moov.add(audioTrack(moov, audioMs));
        return moov.done();
    }

    private Box videoTrack(Box parent, long ms) throws IOException {
        Box trak = track(parent, 1, ms, 0, width, height);
        Box mdia = trak.child("mdia");
        mdia.add(mediaHeader(mdia, TIMESCALE, ms));
        mdia.add(handler(mdia, "mhlr", "vide"));
        Box minf = mdia.child("minf");
        Box vmhd = minf.full("vmhd");
        vmhd.flags(1);
        vmhd.zeros(8);
        minf.add(vmhd);
        Box stbl = sampleTable(minf);
        Box stsd = stbl.full("stsd");
        stsd.u32(1);
        Box jpeg = stsd.child("jpeg");
        jpeg.zeros(6);
        jpeg.u16(1);
        jpeg.zeros(16);
        jpeg.u16(width);
        jpeg.u16(height);
        jpeg.u32(72 << 16);
        jpeg.u32(72 << 16);
        jpeg.u32(0);
        jpeg.u16(1);
        jpeg.zeros(32);
        jpeg.u16(24);
        jpeg.u16(0xFFFF);
        stsd.add(jpeg);
        stbl.add(stsd);

        Box runs = new Box(null);
        int runCount = 0;
        for (int i = 0; i < frames;) {
            long duration = duration(i, ms);
            int from = i;
            while (i < frames && duration(i, ms) == duration) i++;
            runs.u32(i - from);
            runs.u32(duration);
            runCount++;
        }
        Box stts = stbl.full("stts");
        stts.u32(runCount);
        stts.add(runs);
        stbl.add(stts);
        Box stsc = stbl.full("stsc");
        stsc.u32(1);
        stsc.u32(1);
        stsc.u32(1);
        stsc.u32(1);
        stbl.add(stsc);
        Box stsz = stbl.full("stsz");
        stsz.u32(0);
        stsz.u32(frames);
        for (int i = 0; i < frames; i++) stsz.u32(frameSizes[i]);
        stbl.add(stsz);
        stbl.add(offsets(stbl, frameOffsets, frames));
        minf.add(stbl);
        mdia.add(minf);
        trak.add(mdia);
        return trak;
    }

    private long duration(int frame, long endMs) {
        return (frame + 1 < frames ? frameTimes[frame + 1] : endMs) - frameTimes[frame];
    }

    private Box audioTrack(Box parent, long ms) throws IOException {
        Box trak = track(parent, 2, ms, 0x100, 0, 0);
        Box mdia = trak.child("mdia");
        mdia.add(mediaHeader(mdia, AUDIO_RATE, audioTotal));
        mdia.add(handler(mdia, "mhlr", "soun"));
        Box minf = mdia.child("minf");
        Box smhd = minf.full("smhd");
        smhd.zeros(4);
        minf.add(smhd);
        Box stbl = sampleTable(minf);
        Box stsd = stbl.full("stsd");
        stsd.u32(1);
        // Plain little endian PCM
        Box sowt = stsd.child("sowt");
        sowt.zeros(6);
        sowt.u16(1);
        sowt.zeros(8);
        sowt.u16(2);
        sowt.u16(16);
        sowt.zeros(4);
        sowt.u32((long) AUDIO_RATE << 16);
        stsd.add(sowt);
        stbl.add(stsd);
        Box stts = stbl.full("stts");
        stts.u32(1);
        stts.u32(audioTotal);
        stts.u32(1);
        stbl.add(stts);
        Box runs = new Box(null);
        int runCount = 0;
        for (int i = 0; i < audioChunks; i++) {
            if (i > 0 && audioFrames[i] == audioFrames[i - 1]) continue;
            runs.u32(i + 1);
            runs.u32(audioFrames[i]);
            runs.u32(1);
            runCount++;
        }
        Box stsc = stbl.full("stsc");
        stsc.u32(runCount);
        stsc.add(runs);
        stbl.add(stsc);
        Box stsz = stbl.full("stsz");
        stsz.u32(AUDIO_FRAME_BYTES);
        stsz.u32(audioTotal);
        stbl.add(stsz);
        stbl.add(offsets(stbl, audioOffsets, audioChunks));
        minf.add(stbl);
        mdia.add(minf);
        trak.add(mdia);
        return trak;
    }

    private static Box track(Box parent, int id, long ms, int volume, int width, int height) throws IOException {
        Box trak = parent.child("trak");
        Box tkhd = trak.full("tkhd");
        tkhd.flags(3);
        tkhd.zeros(8);
        tkhd.u32(id);
        tkhd.zeros(4);
        tkhd.u32(ms);
        tkhd.zeros(12);
        tkhd.u16(volume);
        tkhd.zeros(2);
        tkhd.matrix();
        tkhd.u32((long) width << 16);
        tkhd.u32((long) height << 16);
        trak.add(tkhd);
        return trak;
    }

    private static Box mediaHeader(Box parent, int timescale, long duration) throws IOException {
        Box mdhd = parent.full("mdhd");
        mdhd.zeros(8);
        mdhd.u32(timescale);
        mdhd.u32(duration);
        mdhd.zeros(4);
        return mdhd;
    }

    private static Box handler(Box parent, String type, String subtype) throws IOException {
        Box hdlr = parent.full("hdlr");
        hdlr.text(type);
        hdlr.text(subtype);
        hdlr.zeros(13);
        return hdlr;
    }

    /** The sample table, once minf has the parts that say the data is in this same file. */
    private static Box sampleTable(Box minf) throws IOException {
        minf.add(handler(minf, "dhlr", "url "));
        Box dinf = minf.child("dinf");
        Box dref = dinf.full("dref");
        dref.u32(1);
        Box url = dref.full("url ");
        url.flags(1);
        dref.add(url);
        dinf.add(dref);
        minf.add(dinf);
        return minf.child("stbl");
    }

    private static Box offsets(Box parent, long[] offsets, int count) throws IOException {
        Box co64 = parent.full("co64");
        co64.u32(count);
        for (int i = 0; i < count; i++) co64.u64(offsets[i]);
        return co64;
    }

    /** A size, a four letter name and what's inside. Without a name just the inside. */
    private static final class Box {

        private final String name;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final DataOutputStream data = new DataOutputStream(bytes);
        private boolean versioned;
        private int flags;

        Box(String name) {
            this.name = name;
        }

        Box child(String name) {
            return new Box(name);
        }

        /** One with a version and flags in front. */
        Box full(String name) {
            Box box = new Box(name);
            box.versioned = true;
            return box;
        }

        void flags(int value) {
            flags = value;
        }

        void u16(int value) throws IOException {
            data.writeShort(value);
        }

        void u32(long value) throws IOException {
            data.writeInt((int) value);
        }

        void u64(long value) throws IOException {
            data.writeLong(value);
        }

        void text(String value) throws IOException {
            data.write(value.getBytes(StandardCharsets.US_ASCII));
        }

        void zeros(int count) throws IOException {
            for (int i = 0; i < count; i++) data.write(0);
        }

        void matrix() throws IOException {
            for (int value : new int[] { 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000 }) data.writeInt(value);
        }

        void add(Box child) throws IOException {
            data.write(child.done());
        }

        byte[] done() throws IOException {
            if (name == null) return bytes.toByteArray();
            ByteArrayOutputStream whole = new ByteArrayOutputStream(bytes.size() + 12);
            DataOutputStream to = new DataOutputStream(whole);
            to.writeInt(8 + (versioned ? 4 : 0) + bytes.size());
            to.write(name.getBytes(StandardCharsets.US_ASCII));
            if (versioned) to.writeInt(flags);
            bytes.writeTo(to);
            return whole.toByteArray();
        }
    }
}
