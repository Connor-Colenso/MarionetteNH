package com.gtnewhorizons.marionettenh.common.network;

import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import net.minecraft.network.NetworkManager;

import com.gtnewhorizons.marionettenh.network.CommandException;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;

/**
 * Watches one connection for the answer to a harmless vanilla packet. Both ends queue ordinary packets and handle them
 * in order, so once the other end has answered it has dealt with everything sent before the question, and everything it
 * sent before its answer is in this end's queue.
 */
public final class RoundTrip {

    private static final AtomicInteger IDS = new AtomicInteger();

    private final ChannelPipeline pipeline;
    private final String id = "marionette:sync:" + IDS.incrementAndGet();
    private volatile int answers;

    public RoundTrip(NetworkManager connection, Predicate<Object> isAnswer) {
        try {
            pipeline = Packets.channel(connection)
                .pipeline();
        } catch (IllegalAccessException | RuntimeException e) {
            throw new CommandException("internal", "can't reach the connection's channel: " + e);
        }
        String anchor = pipeline.get("fml:packet_handler") != null ? "fml:packet_handler" : "packet_handler";
        pipeline.addBefore(anchor, id, new ChannelInboundHandlerAdapter() {

            @Override
            public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                // Passed on first, so it's in the queue, behind everything sent before it, by the time it counts
                ctx.fireChannelRead(msg);
                if (isAnswer.test(msg)) answers++;
            }
        });
    }

    /** How many answers have come in. */
    public int answers() {
        return answers;
    }

    public void stop() {
        try {
            pipeline.remove(id);
        } catch (NoSuchElementException e) {
            // The connection closed and took its pipeline with it.
        }
    }
}
