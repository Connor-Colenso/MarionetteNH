package com.gtnewhorizons.marionettenh.client.command;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.network.play.client.C14PacketTabComplete;
import net.minecraft.network.play.server.S3APacketTabComplete;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.common.network.RoundTrip;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

/**
 * Waits until the server has handled everything this client sent, ticked, and its answers are in. Replaces a guessed
 * sleep between doing something and reading what came of it, which is worst when nothing should have come of it: too
 * short a sleep looks exactly like a pass.
 * <p>
 * It asks with a tab completion for a name no player can have. The server answers those in order with everything else,
 * on any server, with an empty list.
 */
final class Sync implements Deferred {

    private static final String QUESTION = "marionette:sync";

    private final Minecraft mc = Minecraft.getMinecraft();
    private final ClientRuntime runtime;
    private final int rounds;
    private final long started = System.currentTimeMillis();
    private final long deadline;
    private RoundTrip trip;
    private int asked;
    /** What had been changed when this began, all of which the server will have handled by the end. */
    private final long mark;
    /** Client ticks still to finish before the next step. The first lets queued key and mouse presses be sent. */
    private int settle = 2;

    Sync(ClientRuntime runtime, int ticks, double timeoutSeconds) {
        this.runtime = runtime;
        rounds = ticks + 1;
        mark = runtime.settling.mark();
        deadline = started + (long) (timeoutSeconds * 1000);
        if (mc.thePlayer == null || mc.getNetHandler() == null) {
            throw new CommandException("no_player", "not connected to a world");
        }
    }

    @Override
    public Object poll(Phase phase) {
        if (phase != Phase.CLIENT_END) return null;
        if (mc.thePlayer == null || mc.getNetHandler() == null) {
            throw new CommandException("no_player", "left the world while waiting for the server");
        }
        if (runtime.ticks.frozen()) {
            throw new CommandException(
                "frozen",
                "the world is frozen, so the server won't handle anything: tick-unfreeze first");
        }
        if (mc.isGamePaused()) {
            throw new CommandException("game_paused", "an open screen pauses the singleplayer server, close it first");
        }
        if (System.currentTimeMillis() > deadline) {
            throw new CommandException(
                "timeout",
                "the server hasn't answered after " + (deadline - started) / 1000
                    + "s, "
                    + answers()
                    + " of "
                    + rounds);
        }
        // An answer counts once a whole tick has started and ended after it, so this end has handled it too
        if (asked > answers()) {
            settle = asked == rounds ? 2 : 1;
            return null;
        }
        if (settle > 0) {
            settle--;
            if (settle > 0) return null;
        }
        if (asked == rounds) {
            trip.stop();
            // Without a tick a block placed just now may still not answer a click
            if (rounds > 1) runtime.settling.settled(mark);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("synced", Boolean.TRUE);
            out.put("serverTicks", (long) rounds - 1);
            out.put("ms", System.currentTimeMillis() - started);
            return out;
        }
        if (trip == null) {
            trip = new RoundTrip(
                mc.getNetHandler()
                    .getNetworkManager(),
                packet -> packet instanceof S3APacketTabComplete);
        }
        asked++;
        mc.getNetHandler()
            .addToSendQueue(new C14PacketTabComplete(QUESTION));
        return null;
    }

    private int answers() {
        return trip == null ? 0 : trip.answers();
    }

    @Override
    public void cancel() {
        if (trip != null) trip.stop();
    }
}
