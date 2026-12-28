package com.gtnewhorizons.marionettenh.common.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import net.minecraft.network.NetworkManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.common.Reflect;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalEventLoopGroup;
import io.netty.channel.local.LocalServerChannel;

/** Over the kind of connection singleplayer has. */
class NetLagTest {

    private final LocalEventLoopGroup group = new LocalEventLoopGroup(2);
    private final BlockingQueue<Object> atClient = new LinkedBlockingQueue<>();
    private final BlockingQueue<Object> atServer = new LinkedBlockingQueue<>();
    private Channel client;
    private Channel server;
    private NetworkManager manager;

    private static ChannelInitializer<Channel> collecting(BlockingQueue<Object> into) {
        return new ChannelInitializer<Channel>() {

            @Override
            protected void initChannel(Channel channel) {
                channel.pipeline()
                    .addLast("packet_handler", new ChannelInboundHandlerAdapter() {

                        @Override
                        public void channelActive(ChannelHandlerContext ctx) {
                            into.add(ctx.channel());
                        }

                        @Override
                        public void channelRead(ChannelHandlerContext ctx, Object msg) {
                            into.add(msg);
                        }
                    });
            }
        };
    }

    @BeforeEach
    void connect() throws Exception {
        LocalAddress address = new LocalAddress("net-lag-test");
        new ServerBootstrap().group(group)
            .channel(LocalServerChannel.class)
            .childHandler(collecting(atServer))
            .bind(address)
            .sync();
        client = new Bootstrap().group(group)
            .channel(LocalChannel.class)
            .handler(collecting(atClient))
            .connect(address)
            .sync()
            .channel();
        server = (Channel) atServer.poll(5, TimeUnit.SECONDS);
        assertEquals(client, atClient.poll(5, TimeUnit.SECONDS));
        manager = new NetworkManager(true);
        Reflect.field(NetworkManager.class, "channel", "field_150746_k")
            .set(manager, client);
    }

    @AfterEach
    void close() {
        group.shutdownGracefully(0, 1, TimeUnit.SECONDS);
    }

    private String lag(Object... pairs) {
        Map<String, Object> args = new HashMap<>();
        args.put("way", "both");
        for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
        return String.valueOf(NetLag.run(Collections.singletonMap("me", manager), "client", args));
    }

    private static List<Object> take(BlockingQueue<Object> from, int count) throws InterruptedException {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(from.poll(5, TimeUnit.SECONDS));
        return out;
    }

    @Test
    void bothWaysWaitAndStayInOrder() throws Exception {
        lag("ms", 60L, "jitter", 60L);
        List<Object> wanted = new ArrayList<>();
        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            wanted.add(i);
            client.writeAndFlush(i);
            server.writeAndFlush(i);
        }
        assertEquals(wanted, take(atServer, 50));
        assertEquals(wanted, take(atClient, 50));
        assertTrue(System.nanoTime() - start >= 60_000_000);
    }

    @Test
    void onlyTheWayAskedForWaits() throws Exception {
        lag("ms", 5000L, "way", "sent");
        server.writeAndFlush("quick");
        assertEquals("quick", atClient.poll(2, TimeUnit.SECONDS));
        client.writeAndFlush("slow");
        assertEquals(null, atServer.poll(100, TimeUnit.MILLISECONDS));
        assertTrue(lag().contains("held=1"), lag());
    }

    @Test
    void offLetsEverythingThroughInOrder() throws Exception {
        lag("ms", 9000L);
        for (int i = 0; i < 5; i++) {
            client.writeAndFlush(i);
            server.writeAndFlush(i);
        }
        while (!lag().contains("held=10")) Thread.sleep(5);
        List<String> names = client.pipeline()
            .names();
        assertTrue(names.contains(NetLag.NAME));
        assertTrue(lag("off", true).contains("ms=0"));
        client.writeAndFlush(5);
        assertEquals(java.util.Arrays.<Object>asList(0, 1, 2, 3, 4, 5), take(atServer, 6));
        assertEquals(java.util.Arrays.<Object>asList(0, 1, 2, 3, 4), take(atClient, 5));
        assertTrue(
            !client.pipeline()
                .names()
                .contains(NetLag.NAME));
    }

    @Test
    void aCloseSendsWhatWasWaitingFirst() throws Exception {
        lag("ms", 9000L);
        client.writeAndFlush("bye");
        client.close()
            .sync();
        assertEquals("bye", atServer.poll(2, TimeUnit.SECONDS));
    }
}
