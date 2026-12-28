package com.gtnewhorizons.marionettenh.common.network;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.util.ChatComponentText;

import com.gtnewhorizons.marionettenh.common.world.WorldTools;
import com.gtnewhorizons.marionettenh.network.CommandException;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.channel.socket.SocketChannel;
import io.netty.util.ReferenceCountUtil;

/**
 * drop-connection: closes a player's channel from the server's end. The network tick that follows sees it closed and
 * calls onDisconnect, the same as for a player whose network died, so the save order of a real log out is what runs.
 */
public final class DropConnection {

    private static final long CLOSE_WAIT_MS = 2000;

    private DropConnection() {}

    public static Object run(Map<String, Object> args) {
        EntityPlayerMP player = WorldTools.player(args);
        NetworkManager network = player.playerNetServerHandler.netManager;
        String how = String.valueOf(args.get("how"));
        ChannelPipeline pipeline = NetLag.pipeline(network);
        Channel channel = pipeline.channel();
        if (!"close".equals(how) && !(channel instanceof SocketChannel)) {
            throw new CommandException(
                "singleplayer",
                "a singleplayer connection never leaves the game, so it can only close. Use a dedicated server for "
                    + how);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("player", player.getCommandSenderName());
        out.put("how", how);
        out.put(
            "window",
            player.openContainer.getClass()
                .getName());
        if ("silence".equals(how)) {
            // Ahead of the timeout handler, which would count what still arrives
            if (pipeline.get(Silence.NAME) == null) pipeline.addFirst(Silence.NAME, new Silence());
            out.put("closed", !network.isChannelOpen());
            return out;
        }
        // Closing with no time to linger sends a reset in place of the usual goodbye
        if ("reset".equals(how)) {
            channel.config()
                .setOption(ChannelOption.SO_LINGER, 0);
        }
        network.closeChannel(new ChatComponentText("Connection dropped by Marionette"));
        // The channel closes on its own thread. Waiting keeps a singleplayer client from stopping the server first
        long end = System.currentTimeMillis() + CLOSE_WAIT_MS;
        while (network.isChannelOpen() && System.currentTimeMillis() < end) Thread.yield();
        out.put("closed", !network.isChannelOpen());
        return out;
    }

    /** A pulled cable: nothing gets through either way, and neither end is told. */
    static final class Silence extends ChannelDuplexHandler {

        static final String NAME = "marionette:silence";

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            ReferenceCountUtil.release(msg);
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
            ReferenceCountUtil.release(msg);
            promise.trySuccess();
        }
    }
}
