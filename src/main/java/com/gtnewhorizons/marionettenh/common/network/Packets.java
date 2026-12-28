package com.gtnewhorizons.marionettenh.common.network;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.server.MinecraftServer;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.inspect.Peek;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;

/**
 * packets: what crosses the wire for a few seconds, by packet class and FML channel, each way, for the bugs where the
 * server has something and the client doesn't. Taps each connection's pipeline next to FML's handler, where packets
 * are already decoded and custom payloads still carry their channel. Over a real connection two more taps measure the
 * frames the packets travel in. A singleplayer connection passes packet objects straight across and never encodes
 * them, so there only custom payloads have a size.
 */
public final class Packets implements Deferred {

    private static final AtomicInteger IDS = new AtomicInteger();
    private static final int MAX_ROWS = 150;

    private static final class Stat {

        final AtomicLong count = new AtomicLong();
        final AtomicLong bytes = new AtomicLong();
        volatile boolean sized;
    }

    private final Map<String, Stat> received = new ConcurrentHashMap<>();
    private final Map<String, Stat> sent = new ConcurrentHashMap<>();
    private final List<Object> dumps = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger dumped = new AtomicInteger();
    private final Pattern match;
    private final int limit;
    private final String side;
    private final long started = System.currentTimeMillis();
    private final long endMs;
    private final List<Object[]> installed = new ArrayList<>();
    private boolean anyLocal;

    private Packets(String side, Map<String, Object> args) {
        this.side = side;
        match = CommonCommands.pattern(args, "class", 0);
        limit = ((Long) args.get("limit")).intValue();
        endMs = started + (long) (((Number) args.get("seconds")).doubleValue() * 1000);
    }

    public static Packets watch(Collection<NetworkManager> connections, String side, Map<String, Object> args) {
        if (connections.isEmpty()) {
            throw new CommandException(
                "no_connection",
                "client".equals(side) ? "not connected to a server" : "no players are connected");
        }
        Packets watch = new Packets(side, args);
        try {
            for (NetworkManager connection : connections) watch.install(connection);
        } catch (RuntimeException e) {
            // Nobody gets this watch to cancel, so taps already in an earlier connection would stay there for good.
            watch.remove();
            if (e instanceof CommandException) throw e;
            throw new CommandException("internal", "can't tap the connection: " + e);
        }
        return watch;
    }

    /** The server's side: every connected player's connection. */
    public static Object server(Map<String, Object> args) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        List<NetworkManager> connections = new ArrayList<>();
        for (Object player : server.getConfigurationManager().playerEntityList) {
            connections.add(((EntityPlayerMP) player).playerNetServerHandler.netManager);
        }
        return watch(connections, "server", args);
    }

    static Channel channel(NetworkManager connection) throws IllegalAccessException {
        return (Channel) Reflect.field(NetworkManager.class, "channel", "field_150746_k")
            .get(connection);
    }

    private void install(NetworkManager connection) {
        Channel channel;
        try {
            channel = channel(connection);
        } catch (IllegalAccessException | RuntimeException e) {
            throw new CommandException("internal", "can't reach the connection's channel: " + e);
        }
        ChannelPipeline pipeline = channel.pipeline();
        String anchor = pipeline.get("fml:packet_handler") != null ? "fml:packet_handler" : "packet_handler";
        // The frame taps hang off the decoder and the prepender, so all of those have to be there
        boolean framed = pipeline.get("decoder") != null && pipeline.get("encoder") != null
            && pipeline.get("prepender") != null;
        if (!framed) anyLocal = true;
        String id = "marionette:packets:" + IDS.incrementAndGet();
        Queue<Integer> inSizes = new ConcurrentLinkedQueue<>();
        Queue<String> outNames = new ConcurrentLinkedQueue<>();
        Tap tap = new Tap(framed ? inSizes : null, framed ? outNames : null);
        if (!framed) {
            pipeline.addBefore(anchor, id, tap);
            installed.add(new Object[] { pipeline, tap });
        } else {
            // Inbound runs head to tail, so this sees each frame before the decoder turns it into a packet.
            ChannelHandler frameIn = new ChannelInboundHandlerAdapter() {

                @Override
                public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                    if (msg instanceof ByteBuf) inSizes.add(((ByteBuf) msg).readableBytes());
                    ctx.fireChannelRead(msg);
                }
            };
            // Outbound runs tail to head, so this sees what the encoder made of the packet the tap just saw.
            ChannelHandler frameOut = new ChannelOutboundHandlerAdapter() {

                @Override
                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
                    if (msg instanceof ByteBuf) {
                        String name = outNames.poll();
                        if (name != null) add(sent, name, ((ByteBuf) msg).readableBytes());
                    }
                    ctx.write(msg, promise);
                }
            };
            // The end of each packet's way first. The other way round, one crossing right now leaves a name or a size
            // with nothing to match, and every size after it goes to the packet before
            pipeline.addAfter("prepender", id + ":out", frameOut);
            installed.add(new Object[] { pipeline, frameOut });
            pipeline.addBefore(anchor, id, tap);
            installed.add(new Object[] { pipeline, tap });
            pipeline.addBefore("decoder", id + ":in", frameIn);
            installed.add(new Object[] { pipeline, frameIn });
        }
    }

    private final class Tap extends ChannelDuplexHandler {

        private final Queue<Integer> inSizes;
        private final Queue<String> outNames;

        Tap(Queue<Integer> inSizes, Queue<String> outNames) {
            this.inSizes = inSizes;
            this.outNames = outNames;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            if (msg instanceof Packet) {
                String name = name(msg);
                Integer size = inSizes == null ? payloadSize(msg) : inSizes.poll();
                add(received, name, size == null ? -1 : size);
                dump("received", name, msg);
            }
            ctx.fireChannelRead(msg);
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof Packet) {
                String name = name(msg);
                if (outNames != null) {
                    // Counted when its frame passes, so the size goes with it.
                    outNames.add(name);
                } else {
                    Integer size = payloadSize(msg);
                    add(sent, name, size == null ? -1 : size);
                }
                dump("sent", name, msg);
            }
            ctx.write(msg, promise);
        }
    }

    private static void add(Map<String, Stat> stats, String name, int bytes) {
        Stat stat = stats.computeIfAbsent(name, k -> new Stat());
        stat.count.incrementAndGet();
        if (bytes >= 0) {
            stat.bytes.addAndGet(bytes);
            stat.sized = true;
        }
    }

    /** The class, and for a custom payload its channel, which is where every mod's traffic goes. */
    static String name(Object packet) {
        String simple = packet.getClass()
            .getSimpleName();
        if (packet instanceof FMLProxyPacket) return simple + "[" + ((FMLProxyPacket) packet).channel() + "]";
        if (simple.contains("CustomPayload")) {
            String channel = firstField(packet, String.class);
            if (channel != null) return simple + "[" + channel + "]";
        }
        return simple;
    }

    /** Only for a local connection, where nothing is encoded: what a custom payload carries. */
    private static Integer payloadSize(Object packet) {
        if (packet instanceof FMLProxyPacket) {
            ByteBuf payload = ((FMLProxyPacket) packet).payload();
            return payload == null ? null : payload.readableBytes();
        }
        byte[] data = firstField(packet, byte[].class);
        return data == null ? null : data.length;
    }

    @SuppressWarnings("unchecked")
    private static <T> T firstField(Object owner, Class<T> type) {
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getType() != type || Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    return (T) field.get(owner);
                } catch (IllegalAccessException | RuntimeException e) {
                    return null;
                }
            }
        }
        return null;
    }

    private void dump(String direction, String name, Object packet) {
        if (match == null || !match.matcher(name)
            .find() || dumped.incrementAndGet() > limit) return;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("direction", direction);
        row.put("packet", name);
        row.put("msAfterStart", System.currentTimeMillis() - started);
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Class<?> c = packet.getClass(); c != null && c != Packet.class
            && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(packet);
                    if (value instanceof byte[]) fields.put(field.getName(), "byte[" + ((byte[]) value).length + "]");
                    else if (value instanceof ByteBuf)
                        fields.put(field.getName(), "ByteBuf(" + ((ByteBuf) value).readableBytes() + " bytes)");
                    else fields.put(field.getName(), Peek.view(value, 0));
                } catch (IllegalAccessException | RuntimeException e) {
                    fields.put(field.getName(), "unreadable: " + e);
                }
            }
        }
        row.put("fields", fields);
        dumps.add(row);
    }

    @Override
    public Object poll(Phase phase) {
        if (System.currentTimeMillis() < endMs) return null;
        remove();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("side", side);
        out.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
        out.put(
            "connections",
            (long) installed.stream()
                .filter(o -> o[1] instanceof Tap)
                .count());
        if (anyLocal) {
            out.put(
                "note",
                "a singleplayer connection never encodes packets, so only custom payloads have bytes there");
        }
        out.put("received", rows(received));
        out.put("sent", rows(sent));
        out.put("totals", totals());
        if (match != null) {
            out.put("dumps", new ArrayList<>(dumps));
            if (dumped.get() > limit) out.put("dumpsLeftOut", (long) (dumped.get() - limit));
        }
        return out;
    }

    @Override
    public void cancel() {
        remove();
    }

    private void remove() {
        for (Object[] pair : installed) {
            try {
                ((ChannelPipeline) pair[0]).remove((ChannelHandler) pair[1]);
            } catch (RuntimeException e) {
                // The connection closed while we watched, and took its pipeline with it.
            }
        }
    }

    private static List<Object> rows(Map<String, Stat> stats) {
        List<Map.Entry<String, Stat>> sorted = new ArrayList<>(stats.entrySet());
        sorted.sort((a, b) -> Long.compare(b.getValue().count.get(), a.getValue().count.get()));
        List<Object> out = new ArrayList<>();
        for (Map.Entry<String, Stat> e : sorted) {
            if (out.size() >= MAX_ROWS) {
                out.add("... " + (sorted.size() - MAX_ROWS) + " more");
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("packet", e.getKey());
            row.put("count", e.getValue().count.get());
            row.put("bytes", e.getValue().sized ? e.getValue().bytes.get() : null);
            out.add(row);
        }
        return out;
    }

    private Map<String, Object> totals() {
        Map<String, Object> out = new LinkedHashMap<>();
        long[] in = sum(received);
        long[] outward = sum(sent);
        out.put("receivedCount", in[0]);
        out.put("receivedBytes", in[1]);
        out.put("sentCount", outward[0]);
        out.put("sentBytes", outward[1]);
        return out;
    }

    private static long[] sum(Map<String, Stat> stats) {
        long[] out = new long[2];
        for (Stat stat : stats.values()) {
            out[0] += stat.count.get();
            out[1] += stat.bytes.get();
        }
        return out;
    }
}
