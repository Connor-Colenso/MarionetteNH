package com.gtnewhorizons.marionettenh.common.network;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.util.ChatComponentText;

import com.gtnewhorizons.marionettenh.common.world.WorldTools;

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
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("player", player.getCommandSenderName());
        out.put(
            "window",
            player.openContainer.getClass()
                .getName());
        network.closeChannel(new ChatComponentText("Connection dropped by Marionette"));
        // The channel closes on its own thread. Waiting keeps a singleplayer client from stopping the server first
        long end = System.currentTimeMillis() + CLOSE_WAIT_MS;
        while (network.isChannelOpen() && System.currentTimeMillis() < end) Thread.yield();
        out.put("closed", !network.isChannelOpen());
        return out;
    }
}
