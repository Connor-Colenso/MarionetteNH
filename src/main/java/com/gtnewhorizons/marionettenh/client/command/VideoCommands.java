package com.gtnewhorizons.marionettenh.client.command;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.video.VideoRecorder;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;

/** Recording the game's picture and sound. */
final class VideoCommands extends ClientCommands {

    private static final double DEFAULT_LIMIT_SECONDS = 600;

    VideoCommands(ClientRuntime runtime) {
        super(runtime);
    }

    Object video(Map<String, Object> args) {
        VideoRecorder current = runtime.video;
        if (Boolean.TRUE.equals(args.get("stop"))) {
            if (current == null) throw new CommandException("not_recording", "nothing has been recorded");
            boolean ended = !current.running() && current.state() != VideoRecorder.State.FINISHING;
            current.stop();
            if (!ended) return whenDone(current);
            Map<String, Object> last = new LinkedHashMap<>(current.result());
            last.put("note", "nothing was recording any more, this is the last one");
            return last;
        }
        boolean start = Boolean.TRUE.equals(args.get("start"));
        Number seconds = (Number) args.get("seconds");
        if (!start && seconds == null) {
            if (current == null) return map("recording", Boolean.FALSE);
            Map<String, Object> out = current.progress();
            if (current.state() == VideoRecorder.State.DONE) out.put("last", current.result());
            return out;
        }
        if (current != null && (current.running() || current.state() == VideoRecorder.State.FINISHING))
            throw new CommandException("busy", "a recording is still going, video --stop ends it");
        String name = (String) args.get("name");
        if (name == null) name = "marionette-" + CommonCommands.uniqueStamp();
        if (!SAFE_NAME.matcher(name)
            .matches()) throw new CommandException("bad_args", "bad video name: " + name);
        File dir = new File(new File(mc.mcDataDir, "marionette"), "videos");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new CommandException("failed", "could not make " + dir);
        VideoRecorder.Options options = new VideoRecorder.Options();
        options.file = new File(dir, name);
        options.seconds = seconds == null ? DEFAULT_LIMIT_SECONDS : seconds.doubleValue();
        options.fps = intArg(args, "fps");
        options.width = intArg(args, "width");
        options.audio = Boolean.TRUE.equals(args.get("audio"));
        options.convert = !"mov".equals(args.get("format"));
        options.sheet = intArg(args, "sheet");
        VideoRecorder recorder = new VideoRecorder(mc, options);
        runtime.video = recorder;
        if (!start) return whenDone(recorder);
        // Answers once it's rolling, so what comes next is in it
        return (Deferred) phase -> {
            if (recorder.state() == VideoRecorder.State.STARTING) return null;
            if (recorder.state() == VideoRecorder.State.FAILED) recorder.result();
            return recorder.progress();
        };
    }

    /** Whoever asked may go away. The recording carries on to its end, and video says where it is. */
    private Deferred whenDone(VideoRecorder recorder) {
        return phase -> {
            switch (recorder.state()) {
                case DONE:
                    Map<String, Object> out = recorder.result();
                    runtime.event("video", map("path", out.get("file")));
                    return out;
                case FAILED:
                    return recorder.result();
                default:
                    return null;
            }
        };
    }
}
