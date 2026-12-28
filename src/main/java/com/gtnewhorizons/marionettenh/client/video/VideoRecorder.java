package com.gtnewhorizons.marionettenh.client.video;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.IntBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import net.minecraft.client.Minecraft;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.util.ContactSheet;
import com.gtnewhorizons.marionettenh.util.MovWriter;
import com.gtnewhorizons.marionettenh.util.VideoConverter;

/**
 * One recording of the game's picture and sound. The client thread only starts the copy of a frame and picks up an
 * older one. Compressing, mixing, writing and converting happen on threads of their own, and when they fall behind
 * frames are left out rather than the game held up.
 */
public final class VideoRecorder {

    static final Logger LOG = LogManager.getLogger("MarionetteNH");
    private static final float QUALITY = 0.85f;
    /** Frames waiting to be compressed. */
    private static final int POOL = 8;
    /** Compressed frames waiting to be written, past which a slow disk costs frames rather than memory. */
    private static final int MAX_ENCODED = 64;
    private static final long CHECKPOINT_NANOS = 5_000_000_000L;
    private static final long MIN_FREE_BYTES = 1L << 30;
    private static final long AUDIO_STEP_MS = 10;
    private static final long MIX_WAIT_MS = 30_000;
    private static final long SOUND_WAIT_NANOS = 5_000_000_000L;
    private static final int SHEET_COLUMNS = 4;
    private static final int SHEET_TILE_WIDTH = 400;

    public enum State {
        STARTING,
        RECORDING,
        FINISHING,
        DONE,
        FAILED
    }

    /** What to record. */
    public static final class Options {

        public File file;
        public double seconds;
        public int fps;
        public int width;
        public boolean audio;
        public boolean convert;
        public int sheet;
    }

    /** One frame on its way through, used over and over. */
    private static final class Frame {

        final BufferedImage image;
        final int[] pixels;
        long nanos;

        Frame(int width, int height) {
            image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            pixels = ((DataBufferInt) image.getRaster()
                .getDataBuffer()).getData();
        }
    }

    private static final class Jpeg {

        final byte[] data;
        final long nanos;

        Jpeg(byte[] data, long nanos) {
            this.data = data;
            this.nanos = nanos;
        }
    }

    /** Each compressing thread's own, since neither the encoder nor its buffer can be shared. */
    private static final class Encoder {

        final ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg")
            .next();
        final ImageWriteParam param = writer.getDefaultWriteParam();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(256 * 1024);

        Encoder() {
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
        }

        byte[] encode(BufferedImage image) throws IOException {
            bytes.reset();
            try (MemoryCacheImageOutputStream to = new MemoryCacheImageOutputStream(bytes)) {
                writer.setOutput(to);
                writer.write(null, new IIOImage(image, null, null), param);
            }
            return bytes.toByteArray();
        }
    }

    private final Minecraft mc;
    private final Options options;
    private final File mov;
    private final long frameNanos;
    private final BlockingQueue<Frame> free = new ArrayBlockingQueue<>(POOL);
    private final BlockingQueue<Future<Jpeg>> encoded = new LinkedBlockingQueue<>(MAX_ENCODED);
    private final ThreadLocal<Encoder> encoders = ThreadLocal.withInitial(Encoder::new);
    private final ExecutorService pool;
    private final FrameGrabber.Sink sink = this::arrived;
    private final Thread onExit = new Thread(this::exiting, "Marionette recording at exit");

    private volatile State state = State.STARTING;
    private volatile Throwable failure;
    private volatile Map<String, Object> result;
    private volatile String endedEarly;
    private volatile long started;
    private volatile long stopped;
    private volatile boolean framesDone;
    private int width;
    private int height;
    private MovWriter writer;
    private FrameGrabber grabber;
    private SoundTap tap;
    private volatile String noAudio;
    private Thread writing;
    private Thread mixing;
    private final long asked = System.nanoTime();
    private boolean revived;
    private long nextDue;
    private long dropped;
    private long grabs;
    private long grabNanos;
    private long worstGrabNanos;

    public VideoRecorder(Minecraft mc, Options options) {
        this.mc = mc;
        this.options = options;
        String name = options.file.getName();
        mov = new File(options.file.getParentFile(), name + ".mov");
        frameNanos = 1_000_000_000L / options.fps;
        int threads = Math.max(
            2,
            Math.min(
                4,
                Runtime.getRuntime()
                    .availableProcessors() / 3));
        pool = Executors.newFixedThreadPool(threads, task -> daemon(task, "Marionette video encoder"));
        if (options.audio) tap = new SoundTap(mc);
        else noAudio = "turned off";
    }

    /** Whether the sound is ready to go, or never will be. The engine starts and changes volume on its own threads. */
    private boolean soundReady(long now) {
        if (tap == null) return true;
        boolean patient = now - asked < SOUND_WAIT_NANOS;
        try {
            String problem = tap.problem();
            if (problem == null) {
                tap.unmute();
                return tap.audible() || !patient;
            }
            if (!revived && tap.revive()) {
                revived = true;
                return false;
            }
            if (patient && !tap.isSilent()) return false;
            noAudio = problem;
        } catch (IllegalAccessException | RuntimeException | LinkageError e) {
            LOG.warn("Marionette can't record sound", e);
            noAudio = "the game's sound engine can't be read: " + e;
        }
        tap = null;
        return true;
    }

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    public State state() {
        return state;
    }

    public boolean running() {
        return state == State.STARTING || state == State.RECORDING;
    }

    /** What came of it, once it's done. */
    public Map<String, Object> result() {
        Throwable t = failure;
        if (t instanceof CommandException known) throw known;
        if (t != null)
            throw new CommandException("failed", "the recording broke off: " + t + ". What it has is in " + mov);
        return result;
    }

    /** Client thread, as each frame is finished. */
    public void frameDrawn() {
        if (!running()) return;
        try {
            long now = System.nanoTime();
            if (state == State.STARTING) {
                if (!soundReady(now)) return;
                begin(now);
            }
            if (now - started >= (long) (options.seconds * 1e9)) {
                stop();
                return;
            }
            if (endedEarly != null || failure != null) {
                stop();
                return;
            }
            if (now < nextDue) return;
            // Keeps to the beat, but doesn't try to catch up on frames that were never drawn
            nextDue = Math.max(nextDue + frameNanos, now + frameNanos / 2);
            grabber.grab(mc.getFramebuffer(), mc.displayWidth, mc.displayHeight, now, sink);
            long took = System.nanoTime() - now;
            grabs++;
            grabNanos += took;
            worstGrabNanos = Math.max(worstGrabNanos, took);
        } catch (Throwable t) {
            fail(t);
        }
    }

    private void begin(long now) throws IOException {
        int fromWidth = mc.displayWidth;
        int fromHeight = mc.displayHeight;
        if (fromWidth < 16 || fromHeight < 16)
            throw new CommandException("no_picture", "the window is " + fromWidth + "x" + fromHeight);
        // Even sizes, which every video codec can take
        width = Math.min(options.width, fromWidth) & ~1;
        height = Math.max(2, Math.round((float) fromHeight * width / fromWidth) & ~1);
        long room = mov.getAbsoluteFile()
            .getParentFile()
            .getUsableSpace();
        if (room < MIN_FREE_BYTES) {
            throw new CommandException(
                "disk_full",
                "only " + (room >> 20) + " MB free where recordings go, and it stops below " + (MIN_FREE_BYTES >> 20));
        }
        for (int i = 0; i < POOL; i++) free.add(new Frame(width, height));
        grabber = new FrameGrabber(width, height);
        int maxSeconds = (int) Math.ceil(options.seconds) + 5;
        writer = new MovWriter(mov, width, height, tap != null, maxSeconds * options.fps * 2, maxSeconds);
        started = now;
        nextDue = now;
        state = State.RECORDING;
        writing = daemon(this::write, "Marionette video writer");
        writing.start();
        if (tap != null) {
            mixing = daemon(this::mix, "Marionette sound mixer");
            mixing.start();
            daemon(this::listen, "Marionette sound tap").start();
        }
        Runtime.getRuntime()
            .addShutdownHook(onExit);
    }

    private void arrived(IntBuffer pixels, long nanos) {
        Frame frame = failure != null || encoded.remainingCapacity() == 0 ? null : free.poll();
        if (frame == null) {
            dropped++;
            return;
        }
        pixels.get(frame.pixels);
        frame.nanos = nanos;
        encoded.add(pool.submit(() -> {
            try {
                return new Jpeg(
                    encoders.get()
                        .encode(frame.image),
                    frame.nanos);
            } finally {
                free.add(frame);
            }
        }));
    }

    private void write() {
        try {
            long lastCheckpoint = System.nanoTime();
            while (true) {
                boolean last = framesDone;
                Future<Jpeg> next = encoded.poll(50, TimeUnit.MILLISECONDS);
                if (next == null) {
                    if (last) return;
                    continue;
                }
                Jpeg jpeg = next.get();
                if (!writer.frame(jpeg.data, jpeg.data.length, (jpeg.nanos - started) / 1_000_000)) {
                    if (endedEarly == null) endedEarly = "there was no room for more frames";
                }
                if (System.nanoTime() - lastCheckpoint < CHECKPOINT_NANOS) continue;
                writer.checkpoint();
                lastCheckpoint = System.nanoTime();
                if (mov.getUsableSpace() < MIN_FREE_BYTES) endedEarly = "the disk is nearly full";
            }
        } catch (Throwable t) {
            // Seen by the next frame drawn, which ends the recording
            if (failure == null) failure = t;
            encoded.clear();
        }
    }

    private void listen() {
        try {
            long lastUnmute = System.nanoTime();
            long lastGood = lastUnmute;
            while (true) {
                long until = stopped;
                long now = until != 0 ? until : System.nanoTime();
                try {
                    tap.look((long) ((now - started) / 1e9 * MovWriter.AUDIO_RATE));
                    lastGood = now;
                } catch (RuntimeException e) {
                    // A resource reload takes the sound engine apart and starts another
                    if (now - lastGood > SOUND_WAIT_NANOS) throw e;
                }
                if (until != 0 || noAudio != null) return;
                Thread.sleep(AUDIO_STEP_MS);
                if (now - lastUnmute > 500_000_000L) {
                    tap.unmute();
                    lastUnmute = now;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
        } catch (Throwable t) {
            soundFailed(t);
        } finally {
            tap.done();
        }
    }

    private void mix() {
        try {
            tap.mixAll(writer);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
        } catch (Throwable t) {
            soundFailed(t);
        }
    }

    /** The picture is still worth having. */
    private void soundFailed(Throwable t) {
        LOG.error("Marionette's sound recording broke off", t);
        noAudio = "it broke off partway: " + t;
    }

    /** Client thread. Stops taking frames and leaves the rest to a thread of its own. */
    public void stop() {
        if (state == State.STARTING) {
            fail(new CommandException("nothing_recorded", "it was stopped before the first frame"));
            return;
        }
        if (state != State.RECORDING) return;
        stopped = System.nanoTime();
        state = State.FINISHING;
        try {
            grabber.drain(sink);
            grabber.delete();
        } catch (Throwable t) {
            failure = t;
        }
        framesDone = true;
        daemon(this::finish, "Marionette video finisher").start();
    }

    private void fail(Throwable t) {
        if (failure == null) failure = t;
        LOG.error("Marionette's recording broke off", t);
        if (state == State.RECORDING) {
            stop();
            return;
        }
        if (grabber != null) grabber.delete();
        letGoOfBuffers();
        try {
            if (writer != null) writer.close();
        } catch (IOException e) {
            LOG.warn("Marionette could not close {}", mov, e);
        }
        pool.shutdown();
        restoreSound();
        state = State.FAILED;
    }

    /** The runtime keeps the last recording to answer for it, which shouldn't keep a hundred megabytes of frames. */
    private void letGoOfBuffers() {
        grabber = null;
        free.clear();
        encoded.clear();
    }

    private void restoreSound() {
        if (tap == null) return;
        try {
            tap.restoreVolume();
        } catch (Throwable t) {
            LOG.error("Marionette could not put the volume back", t);
        }
    }

    private void finish() {
        try {
            writing.join();
            if (mixing != null) {
                mixing.join(MIX_WAIT_MS);
                if (mixing.isAlive()) {
                    tap.giveUp();
                    mixing.join(MIX_WAIT_MS / 6);
                    noAudio = "mixing it took too long, so it stops early";
                }
            }
            restoreSound();
            pool.shutdown();
            writer.finish((stopped - started) / 1_000_000);
            if (failure == null) result = describe();
        } catch (Throwable t) {
            if (failure == null) failure = t;
        } finally {
            try {
                Runtime.getRuntime()
                    .removeShutdownHook(onExit);
            } catch (IllegalStateException e) {
                // the game is closing
            }
            letGoOfBuffers();
            if (failure != null) LOG.error("Marionette's recording broke off", failure);
            state = failure == null ? State.DONE : State.FAILED;
        }
    }

    /** The game is closing with a recording still going. There's no time to convert it, but the file is whole. */
    private void exiting() {
        try {
            if (state == State.RECORDING) writer.finish((System.nanoTime() - started) / 1_000_000);
        } catch (IOException e) {
            LOG.error("Marionette could not finish the recording", e);
        }
    }

    private Map<String, Object> describe() throws IOException {
        double seconds = (stopped - started) / 1e9;
        int frames = writer.frames();
        if (frames == 0) throw new CommandException("nothing_recorded", "no frame was drawn while it recorded");
        Map<String, Object> out = new LinkedHashMap<>();
        File file = mov;
        String convertedBy = null;
        String convertError = null;
        String none = null;
        if (options.convert) {
            VideoConverter converter = VideoConverter.find(System.getenv(VideoConverter.FFMPEG), System.getenv("PATH"));
            if (converter == null) {
                none = "no ffmpeg on this machine to make an mp4 with, so it's Motion JPEG. VLC, mpv and ffmpeg play it";
            } else {
                File mp4 = new File(options.file.getParentFile(), options.file.getName() + ".mp4");
                convertError = converter.convert(mov, mp4, width, 60_000 + (long) (seconds * 5000));
                if (convertError == null) {
                    convertedBy = converter.name;
                    file = mp4;
                }
            }
        }
        out.put("file", file.getAbsolutePath());
        out.put("seconds", Math.round(seconds * 100) / 100.0);
        out.put("width", (long) width);
        out.put("height", (long) height);
        out.put("frames", (long) frames);
        out.put("fps", Math.round(frames / seconds * 10) / 10.0);
        out.put("dropped", dropped);
        out.put("bytes", file.length());
        if (convertedBy != null) out.put("convertedBy", convertedBy);
        if (convertError != null) out.put("convertError", convertError);
        if (none != null) out.put("note", none);
        if (endedEarly != null) out.put("endedEarly", endedEarly);
        out.put("grabMs", Math.round(grabNanos / 1e4 / Math.max(1, grabs)) / 100.0);
        out.put("worstGrabMs", Math.round(worstGrabNanos / 1e4) / 100.0);
        if (options.sheet > 0) out.put("sheet", sheet(frames).getAbsolutePath());
        Map<String, Object> audio = tap == null || mixing.isAlive() ? new LinkedHashMap<>() : tap.describe();
        if (noAudio != null) audio.put("none", noAudio);
        out.put("audio", audio);
        if (file != mov && !mov.delete()) out.put("leftOver", mov.getAbsolutePath());
        return out;
    }

    /** Evenly spread over the time, not over the frames, so a stutter doesn't bunch them up. */
    private File sheet(int frames) throws IOException {
        int tiles = Math.min(options.sheet, frames);
        int tileWidth = Math.min(SHEET_TILE_WIDTH, width);
        ContactSheet sheet = new ContactSheet(tiles, SHEET_COLUMNS, tileWidth, Math.max(1, height * tileWidth / width));
        long end = writer.frameTime(frames - 1);
        int frame = 0;
        for (int tile = 0; tile < tiles; tile++) {
            long at = tiles == 1 ? 0 : end * tile / (tiles - 1);
            while (frame + 1 < frames && writer.frameTime(frame + 1) <= at) frame++;
            sheet.put(tile, ImageIO.read(new ByteArrayInputStream(writer.frame(mov, frame))), writer.frameTime(frame));
        }
        File file = new File(options.file.getParentFile(), options.file.getName() + "-sheet.png");
        ImageIO.write(sheet.image(), "png", file);
        return file;
    }

    /** For a recording that's still going. */
    public Map<String, Object> progress() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recording", running());
        out.put(
            "state",
            state.name()
                .toLowerCase(java.util.Locale.ROOT));
        if (started != 0) {
            long until = stopped != 0 ? stopped : System.nanoTime();
            out.put("seconds", Math.round((until - started) / 1e7) / 100.0);
        }
        out.put("limit", options.seconds);
        out.put("file", mov.getAbsolutePath());
        if (writer != null) {
            out.put("frames", (long) writer.frames());
            out.put("bytes", writer.bytes());
        }
        out.put("dropped", dropped);
        if (noAudio != null) out.put("noAudio", noAudio);
        return out;
    }
}
