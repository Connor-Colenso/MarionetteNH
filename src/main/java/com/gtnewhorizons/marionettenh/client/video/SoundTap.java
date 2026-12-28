package com.gtnewhorizons.marionettenh.client.video;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;

import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.SoundCategory;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.audio.SoundManager;

import org.lwjgl.openal.AL;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.compat.hodgepodge.StereoSounds;
import com.gtnewhorizons.marionettenh.util.MovWriter;
import com.gtnewhorizons.marionettenh.util.PcmMix;

import paulscode.sound.Library;
import paulscode.sound.ListenerData;
import paulscode.sound.SoundBuffer;
import paulscode.sound.SoundSystem;
import paulscode.sound.SoundSystemConfig;
import paulscode.sound.Source;

/**
 * Hears what the game plays without touching the speakers. One thread keeps looking at which sources the game's sound
 * engine is playing and notes where, how loud and how fast. Another mixes the same samples again a moment later, so it
 * can wait for one to be decoded and nothing is cut short. That needs no loopback device, works the same on every
 * system and Java version, and the game can stay muted. Sounds a mod plays through OpenAL itself, past Minecraft's
 * sound engine, aren't in it.
 */
final class SoundTap {

    /** Minecraft skips every sound at master volume 0, so a muted game is recorded at this, 80 dB down. */
    private static final float QUIET = 0.0001f;
    private static final int RATE = MovWriter.AUDIO_RATE;
    /** A sound that stops this close to its end is played out. OpenAL is always a little ahead of us. */
    private static final double TAIL_SECONDS = 0.15;
    private static final int MAX_NAMES = 200;
    private static final Stretch END = new Stretch(0);

    private static final Field MANAGER = Reflect.field(SoundHandler.class, "sndManager", "field_147694_f");
    private static final Field SYSTEM = Reflect.field(SoundManager.class, "sndSystem", "field_148620_e");
    private static final Field LOADED = Reflect.field(SoundManager.class, "loaded", "field_148617_f");
    private static final Field LIBRARY = Reflect.field(SoundSystem.class, "soundLibrary");
    private static final Field BUFFERS = Reflect.field(Library.class, "bufferMap");

    private final Minecraft mc;
    private boolean raised;

    // Only the thread that looks uses these
    private final Map<Source, Voice> playing = new IdentityHashMap<>();
    private long looked;

    private final LinkedBlockingQueue<Stretch> noted = new LinkedBlockingQueue<>();

    // Only the thread that mixes uses these
    private final SampleCache samples = new SampleCache();
    private final List<Voice> tails = new ArrayList<>();
    private final Set<StreamDecoder> streams = new HashSet<>();
    private volatile boolean givenUp;
    private final Map<String, Heard> heard = new LinkedHashMap<>();
    private long mixed;
    private float peak;
    private long sounds;
    private long missed;
    private float[] mix = new float[0];
    private byte[] pcm = new byte[0];

    private static final class Heard {

        long times;
        double first;
        float loudest;
    }

    /** One playing of one source. */
    private static final class Voice {

        // Set as it starts, and only read after that
        final String name;
        final SoundBuffer buffer;
        final Source source;
        final boolean streamed;
        final boolean loop;
        final float startedMs;

        // The looking thread's
        float playedMs;
        boolean seen;

        // The mixing thread's
        boolean started;
        SampleCache.Samples data;
        StreamDecoder stream;
        double position;
        float pitch;
        float left;
        float right;
        Heard heard;

        Voice(Source source, SoundBuffer buffer, float startedMs) {
            this.source = source;
            this.buffer = buffer;
            this.startedMs = startedMs;
            name = source.filenameURL == null ? source.sourcename : source.filenameURL.getFilename();
            streamed = source.toStream;
            loop = source.toLoop;
        }

        boolean silent() {
            return data == null && stream == null;
        }

        double rate() {
            return stream != null ? stream.rate : data.rate;
        }

        int channels() {
            return stream != null ? stream.channels : data.channels;
        }

        double length() {
            return stream != null ? stream.length() : data.frames;
        }
    }

    /** How a voice sounded at the end of a stretch. */
    private static final class Note {

        final Voice voice;
        final float gain;
        final float pan;
        final float pitch;
        final boolean positional;

        Note(Voice voice, float gain, float pan, float pitch, boolean positional) {
            this.voice = voice;
            this.gain = gain;
            this.pan = pan;
            this.pitch = pitch;
            this.positional = positional;
        }
    }

    /** What played for this many frames, and what stopped in them. */
    private static final class Stretch {

        final int frames;
        final List<Note> notes = new ArrayList<>();
        final List<Voice> stopped = new ArrayList<>();
        boolean stereoPlaced;

        Stretch(int frames) {
            this.frames = frames;
        }
    }

    SoundTap(Minecraft mc) {
        this.mc = mc;
    }

    private SoundSystem system() throws IllegalAccessException {
        SoundHandler handler = mc.getSoundHandler();
        if (handler == null) return null;
        Object manager = MANAGER.get(handler);
        return LOADED.getBoolean(manager) ? (SoundSystem) SYSTEM.get(manager) : null;
    }

    /** Why there's nothing to hear, or null when there is. */
    String problem() throws IllegalAccessException {
        SoundSystem system = system();
        Library library = system == null ? null : (Library) LIBRARY.get(system);
        if (library == null) return "the game's sound system isn't up";
        return silent(library)
            ? "the game's sound engine could not start, so it plays nothing. On a machine without a sound"
                + " device, ALSOFT_DRIVERS=null in the game's environment gives it one that goes nowhere"
            : null;
    }

    /** What the engine falls back to when OpenAL won't start. */
    private static boolean silent(Library library) {
        return library.getClass() == Library.class;
    }

    boolean isSilent() throws IllegalAccessException {
        SoundSystem system = system();
        Library library = system == null ? null : (Library) LIBRARY.get(system);
        return library != null && silent(library);
    }

    /**
     * Starts a silent engine again. Without Hodgepodge, vanilla often starts it twice while loading and the second
     * start fails on the OpenAL context the first one left behind, which leaves the game silent for good. False when it
     * isn't silent.
     */
    boolean revive() throws IllegalAccessException {
        if (!isSilent()) return false;
        if (AL.isCreated()) AL.destroy();
        ((SoundManager) MANAGER.get(mc.getSoundHandler())).reloadSoundSystem();
        return true;
    }

    /** Lets a muted game play into the recording. Again now and then, since a volume slider would undo it. */
    void unmute() throws IllegalAccessException {
        if (audible()) return;
        SoundSystem system = system();
        if (system == null) return;
        raised = true;
        system.setMasterVolume(QUIET);
    }

    boolean audible() {
        return SoundSystemConfig.getMasterGain() > 0;
    }

    void restoreVolume() throws IllegalAccessException {
        if (!raised) return;
        raised = false;
        SoundSystem system = system();
        if (system != null) system.setMasterVolume(mc.gameSettings.getSoundLevel(SoundCategory.MASTER));
    }

    /** Notes what plays now, for the frames since the last look. */
    void look(long untilFrame) throws IllegalAccessException {
        if (untilFrame <= looked) return;
        Stretch stretch = new Stretch((int) (untilFrame - looked));
        looked = untilFrame;
        for (Voice voice : playing.values()) voice.seen = false;
        SoundSystem system = system();
        try {
            if (system != null) {
                stretch.stereoPlaced = StereoSounds.placed();
                // The engine's own lock, which its thread and the game's take around every change to the sources
                synchronized (SoundSystemConfig.THREAD_SYNC) {
                    Library library = (Library) LIBRARY.get(system);
                    // Taken apart by a resource reload, which doesn't take the lock, it has no sources for a moment
                    if (library != null && library.getSources() != null) look(library, stretch);
                }
            }
        } finally {
            // Also when that failed, or everything after it would play too early
            note(stretch);
        }
    }

    private void note(Stretch stretch) {
        for (Iterator<Voice> each = playing.values()
            .iterator(); each.hasNext();) {
            Voice voice = each.next();
            if (voice.seen) continue;
            stretch.stopped.add(voice);
            each.remove();
        }
        noted.add(stretch);
    }

    /** No more looks are coming. */
    void done() {
        noted.add(END);
    }

    private void look(Library library, Stretch stretch) throws IllegalAccessException {
        Map<?, ?> buffers = (Map<?, ?>) BUFFERS.get(library);
        ListenerData listener = library.getListenerData();
        for (Source source : library.getSources()
            .values()) {
            if (source == null || !source.playing()) continue;
            float played = source.millisecondsPlayed();
            Voice voice = playing.get(source);
            // The same source played again from the top
            if (voice != null && !voice.loop && played < voice.playedMs - 50) {
                stretch.stopped.add(voice);
                voice = null;
            }
            if (voice == null) {
                SoundBuffer buffer = source.soundBuffer;
                if ((buffer == null || buffer.audioData == null) && buffers != null && source.filenameURL != null) {
                    buffer = (SoundBuffer) buffers.get(source.filenameURL.getFilename());
                }
                // Copied out, since the engine empties a buffer it is done with
                voice = new Voice(
                    source,
                    buffer == null || buffer.audioData == null ? null
                        : new SoundBuffer(buffer.audioData, buffer.audioFormat),
                    played);
                playing.put(source, voice);
            }
            voice.seen = true;
            voice.playedMs = played;
            float gain = source.gain * source.sourceVolume;
            if (source.attModel == SoundSystemConfig.ATTENUATION_ROLLOFF) {
                gain /= 1 + source.distOrRoll * (Math.max(1, source.distanceFromListener) - 1);
            }
            float pan = listener == null ? 0
                : PcmMix.pan(
                    source.position.x - listener.position.x,
                    source.position.y - listener.position.y,
                    source.position.z - listener.position.z,
                    listener.lookAt.x,
                    listener.lookAt.y,
                    listener.lookAt.z,
                    listener.up.x,
                    listener.up.y,
                    listener.up.z);
            stretch.notes.add(
                new Note(voice, gain, pan, source.getPitch(), source.attModel != SoundSystemConfig.ATTENUATION_NONE));
        }
    }

    /** Leaves the rest unmixed. */
    void giveUp() {
        givenUp = true;
        noted.add(END);
    }

    /** Mixes stretch after stretch until there are no more. */
    void mixAll(MovWriter to) throws Exception {
        try {
            while (true) {
                Stretch stretch = noted.take();
                if (stretch == END || givenUp) return;
                mix(stretch, to);
            }
        } finally {
            // Music is usually still playing, and its decoder would wait for good to be asked for more
            for (StreamDecoder stream : streams) stream.close();
            streams.clear();
            noted.clear();
            samples.close();
        }
    }

    private void mix(Stretch stretch, MovWriter to) throws Exception {
        int frames = stretch.frames;
        if (mix.length < frames * 2) {
            mix = new float[frames * 2];
            pcm = new byte[frames * 4];
        }
        Arrays.fill(mix, 0, frames * 2, 0f);
        for (Note note : stretch.notes) {
            Voice voice = note.voice;
            boolean fresh = !voice.started;
            if (fresh) start(voice, note, frames);
            voice.heard.loudest = Math.max(voice.heard.loudest, note.gain);
            if (voice.silent()) continue;
            float left = note.gain;
            float right = note.gain;
            if (stretch.stereoPlaced ? note.positional : voice.channels() == 1) {
                // A stereo sound straight ahead keeps its full level on both sides
                float front = voice.channels() == 1 ? 1 : (float) Math.sqrt(2);
                left *= Math.min(1, front * PcmMix.leftGain(note.pan));
                right *= Math.min(1, front * PcmMix.leftGain(-note.pan));
            }
            if (fresh) {
                voice.left = left;
                voice.right = right;
            }
            voice.pitch = note.pitch;
            add(voice, frames, left, right, voice.loop);
        }
        for (Iterator<Voice> each = tails.iterator(); each.hasNext();) {
            Voice voice = each.next();
            add(voice, frames, voice.left, voice.right, false);
            if (voice.position < voice.length()) continue;
            close(voice);
            each.remove();
        }
        for (Voice voice : stretch.stopped) {
            if (!voice.started || voice.silent()) continue;
            if (voice.length() - voice.position < TAIL_SECONDS * voice.rate()) {
                add(voice, frames, voice.left, voice.right, false);
                tails.add(voice);
            } else {
                // Cut short, so faded within this stretch rather than with a click
                add(voice, frames, 0, 0, voice.loop);
                close(voice);
            }
        }
        peak = Math.max(peak, PcmMix.toPcm(mix, frames, pcm));
        to.audio(pcm, frames * 4);
        mixed += frames;
    }

    private void start(Voice voice, Note note, int frames) throws InterruptedException {
        voice.started = true;
        sounds++;
        Heard entry = heard.get(voice.name);
        if (entry == null) {
            entry = new Heard();
            entry.first = Math.max(0, (mixed + frames) / (double) RATE - voice.startedMs / 1000.0 / note.pitch);
            if (heard.size() < MAX_NAMES) heard.put(voice.name, entry);
        }
        entry.times++;
        voice.heard = entry;
        if (voice.streamed) {
            if (!voice.source.rawDataStream && voice.source.filenameURL != null) {
                StreamDecoder stream = new StreamDecoder(voice.source.filenameURL, voice.loop, voice.startedMs);
                streams.add(stream);
                if (stream.awaitFormat()) {
                    voice.stream = stream;
                } else {
                    stream.close();
                    streams.remove(stream);
                }
            }
        } else {
            voice.data = samples.get(voice.name, voice.buffer, voice.source.filenameURL);
        }
        if (voice.silent()) {
            missed++;
            return;
        }
        // Where it was as this stretch began, below zero when it started partway through
        voice.position = (voice.startedMs / 1000.0 - frames / (double) RATE * note.pitch) * voice.rate();
    }

    private void add(Voice voice, int frames, float left, float right, boolean loop) throws InterruptedException {
        double step = voice.rate() / RATE * voice.pitch;
        if (voice.stream != null) {
            voice.stream.add(mix, frames, voice.position, step, voice.left, left, voice.right, right);
            voice.position += frames * step;
        } else {
            int length = voice.data.frames;
            for (int from = 0; from < frames;) {
                // A loop's next turn starts partway through the stretch
                int to = !loop ? frames
                    : Math.min(frames, from + Math.max(1, (int) Math.ceil((length - voice.position) / step)));
                float a = (float) from / frames;
                float b = (float) to / frames;
                voice.position = PcmMix.add(
                    mix,
                    from,
                    to,
                    voice.data.pcm,
                    voice.data.channels,
                    voice.data.bits,
                    voice.position,
                    step,
                    voice.left + (left - voice.left) * a,
                    voice.left + (left - voice.left) * b,
                    voice.right + (right - voice.right) * a,
                    voice.right + (right - voice.right) * b);
                if (loop && voice.position >= length) voice.position %= length;
                from = to;
            }
        }
        voice.left = left;
        voice.right = right;
    }

    private void close(Voice voice) {
        if (voice.stream == null) return;
        voice.stream.close();
        streams.remove(voice.stream);
    }

    /** What was heard, which is all of it that whoever can't listen gets. Once the mixing is over. */
    Map<String, Object> describe() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sounds", sounds);
        out.put("peak", Math.round(peak * 1000) / 1000.0);
        List<Object> list = new ArrayList<>();
        for (Map.Entry<String, Heard> entry : heard.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sound", entry.getKey());
            row.put("times", entry.getValue().times);
            row.put("firstAt", Math.round(entry.getValue().first * 100) / 100.0);
            row.put("volume", Math.round(entry.getValue().loudest * 1000) / 1000.0);
            list.add(row);
        }
        out.put("heard", list);
        if (missed > 0) {
            out.put("missed", missed);
            out.put("missedWhy", "their samples could not be read or decoded again");
        }
        return out;
    }
}
