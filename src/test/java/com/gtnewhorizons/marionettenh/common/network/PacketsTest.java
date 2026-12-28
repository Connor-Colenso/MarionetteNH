package com.gtnewhorizons.marionettenh.common.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.client.C00PacketKeepAlive;
import net.minecraft.network.play.server.S00PacketKeepAlive;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;

class PacketsTest {

    /** Vanilla's handlers over a real connection, cut down to what a packet turns into at each. */
    private static EmbeddedChannel connection() {
        EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        // Back to front, and ahead of the channel's own sink for whatever comes in
        channel.pipeline()
            .addFirst("packet_handler", new ChannelInboundHandlerAdapter())
            .addFirst("encoder", new ChannelOutboundHandlerAdapter() {

                @Override
                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                    ctx.write(Unpooled.wrappedBuffer(new byte[7]), promise);
                }
            })
            .addFirst("prepender", new ChannelOutboundHandlerAdapter())
            .addFirst("decoder", new ChannelInboundHandlerAdapter() {

                @Override
                public void channelRead(ChannelHandlerContext ctx, Object msg) {
                    ctx.fireChannelRead(new S00PacketKeepAlive(1));
                }
            });
        return channel;
    }

    @Test
    void framesAreCountedWithTheirPacketAndTheTapsComeOut() throws Exception {
        EmbeddedChannel channel = connection();
        NetworkManager manager = new NetworkManager(true);
        Reflect.field(NetworkManager.class, "channel", "field_150746_k")
            .set(manager, channel);
        List<String> before = channel.pipeline()
            .names();
        Map<String, Object> args = new HashMap<>();
        args.put("limit", 10L);
        args.put("seconds", 0.0);
        Packets watch = Packets.watch(Collections.singletonList(manager), "client", args);
        ByteBuf in = Unpooled.wrappedBuffer(new byte[5]);
        channel.writeInbound(in);
        channel.writeOutbound(new C00PacketKeepAlive(1));
        channel.writeOutbound(new C00PacketKeepAlive(2));
        Thread.sleep(5);
        Object reply = null;
        for (Phase phase : Phase.values()) if (reply == null) reply = watch.poll(phase);
        String text = String.valueOf(reply);
        assertEquals(true, text.contains("bytes=5"), text);
        assertEquals(true, text.contains("bytes=14"), text);
        assertEquals(
            before,
            channel.pipeline()
                .names());
    }
}
