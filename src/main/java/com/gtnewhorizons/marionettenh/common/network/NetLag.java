package com.gtnewhorizons.marionettenh.common.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Queue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;

import com.gtnewhorizons.marionettenh.common.world.WorldTools;
import com.gtnewhorizons.marionettenh.network.CommandException;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;

/**
 * net-lag: holds every packet on a connection back for a while, so a click, a window or a machine meets the latency a
 * real server gives it. Packets never overtake each other, as they can't on a real connection either. It works on a
 * singleplayer connection too, since that goes through the same pipeline.
 */
public final class NetLag {

    static final String NAME = "marionette:lag";

    private NetLag() {}

    /** The server's side: one player's connection, or everybody's. */
    public static Object server(Map<String, Object> args) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        Map<String, NetworkManager> connections = new LinkedHashMap<>();
        List<?> players = args.get("player") == null ? server.getConfigurationManager().playerEntityList
            : Collections.singletonList(WorldTools.player(args));
        for (Object entry : players) {
            EntityPlayerMP player = (EntityPlayerMP) entry;
            connections.put(player.getCommandSenderName(), player.playerNetServerHandler.netManager);
        }
        return run(connections, "server", args);
    }

    /** Connections by the player on the other end, or at this one on a client. */
    public static Object run(Map<String, NetworkManager> connections, String side, Map<String, Object> args) {
        if (connections.isEmpty()) {
            throw new CommandException(
                "no_connection",
                "client".equals(side) ? "not connected to a server" : "no players are connected");
        }
        boolean off = Boolean.TRUE.equals(args.get("off"));
        boolean set = args.get("ms") != null || args.get("jitter") != null;
        if (off && set)
            throw new CommandException("bad_args", "off takes the lag away, so it goes without ms or jitter");
        List<Object> rows = new ArrayList<>();
        for (Map.Entry<String, NetworkManager> entry : connections.entrySet()) {
            ChannelPipeline pipeline = pipeline(entry.getValue());
            Lag lag = (Lag) pipeline.get(NAME);
            if (off && lag != null) {
                remove(pipeline);
                lag = null;
            } else if (set) {
                if (lag == null) {
                    lag = new Lag();
                    lag.set(args);
                    pipeline.addBefore(anchor(pipeline), NAME, lag);
                } else {
                    lag.set(args);
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("player", entry.getKey());
            row.put("ms", lag == null ? 0 : lag.ms);
            row.put("jitter", lag == null ? 0 : lag.jitter);
            if (lag != null) {
                row.put("way", lag.way);
                row.put("held", (long) lag.received.size + lag.sent.size);
            }
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("side", side);
        out.put("connections", rows);
        return out;
    }

    static ChannelPipeline pipeline(NetworkManager connection) {
        try {
            return Packets.channel(connection)
                .pipeline();
        } catch (IllegalAccessException | RuntimeException e) {
            throw new CommandException("internal", "can't reach the connection's channel: " + e);
        }
    }

    /** Between the wire and FML's handler, where packets are whole and nothing has acted on them yet. */
    static String anchor(ChannelPipeline pipeline) {
        String name = pipeline.get("fml:packet_handler") != null ? "fml:packet_handler" : "packet_handler";
        if (pipeline.get(name) == null) throw new CommandException("no_connection", "the connection has closed");
        return name;
    }

    private static void remove(ChannelPipeline pipeline) {
        try {
            pipeline.remove(NAME);
        } catch (NoSuchElementException e) {
            // The connection closed and took its pipeline with it.
        }
    }

    private static final class Held {

        final long dueNs;
        final Object message;
        final ChannelPromise promise;

        Held(long dueNs, Object message, ChannelPromise promise) {
            this.dueNs = dueNs;
            this.message = message;
            this.promise = promise;
        }
    }

    /** One direction. Only its connection's own thread touches it, apart from reading size. */
    private static final class Line {

        private final Queue<Held> queue = new ArrayDeque<>();
        private final Consumer<Held> pass;
        private final Runnable passed;
        private long lastDueNs;
        volatile int size;

        Line(Consumer<Held> pass, Runnable passed) {
            this.pass = pass;
            this.passed = passed;
        }

        void add(ChannelHandlerContext ctx, long delayNs, Object message, ChannelPromise promise) {
            long now = System.nanoTime();
            long due = now + delayNs;
            // Whatever came before goes first, also when that one drew the longer delay
            if (!queue.isEmpty() && lastDueNs - due > 0) due = lastDueNs;
            lastDueNs = due;
            boolean first = queue.isEmpty();
            queue.add(new Held(due, message, promise));
            size = queue.size();
            if (first) wake(ctx, due - now);
        }

        private void wake(ChannelHandlerContext ctx, long inNs) {
            ctx.executor()
                .schedule(() -> release(ctx, false), Math.max(0, inNs), TimeUnit.NANOSECONDS);
        }

        void release(ChannelHandlerContext ctx, boolean all) {
            boolean any = false;
            Held next;
            while ((next = queue.peek()) != null && (all || next.dueNs - System.nanoTime() <= 0)) {
                queue.remove();
                pass.accept(next);
                any = true;
            }
            size = queue.size();
            if (any) passed.run();
            if (next != null) wake(ctx, next.dueNs - System.nanoTime());
        }
    }

    static final class Lag extends ChannelDuplexHandler {

        private volatile long ms;
        private volatile long jitter;
        private volatile String way = "both";
        private ChannelHandlerContext context;
        private final Line received = new Line(
            held -> context.fireChannelRead(held.message),
            () -> context.fireChannelReadComplete());
        private final Line sent = new Line(held -> context.write(held.message, held.promise), () -> context.flush());

        void set(Map<String, Object> args) {
            ms = args.get("ms") == null ? 0 : ((Number) args.get("ms")).longValue();
            jitter = args.get("jitter") == null ? 0 : ((Number) args.get("jitter")).longValue();
            way = String.valueOf(args.get("way"));
        }

        /** 0 for a way that has no lag. */
        private long delayNs(String direction) {
            if (!"both".equals(way) && !direction.equals(way)) return 0;
            long random = jitter == 0 ? 0
                : ThreadLocalRandom.current()
                    .nextLong(jitter * 1_000_000 + 1);
            return ms * 1_000_000 + random;
        }

        @Override
        public void handlerAdded(ChannelHandlerContext ctx) {
            context = ctx;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            long delay = delayNs("received");
            if (delay == 0 && received.size == 0) ctx.fireChannelRead(msg);
            else received.add(ctx, delay, msg, null);
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
            long delay = delayNs("sent");
            if (delay == 0 && sent.size == 0) ctx.write(msg, promise);
            else sent.add(ctx, delay, msg, promise);
        }

        /** What was sent before a close still arrives on a real connection. */
        @Override
        public void close(ChannelHandlerContext ctx, ChannelPromise promise) {
            sent.release(ctx, true);
            ctx.close(promise);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            received.release(ctx, true);
            ctx.fireChannelInactive();
        }

        /** Everything still held goes at once, in order. */
        @Override
        public void handlerRemoved(ChannelHandlerContext ctx) {
            received.release(ctx, true);
            sent.release(ctx, true);
        }
    }
}
