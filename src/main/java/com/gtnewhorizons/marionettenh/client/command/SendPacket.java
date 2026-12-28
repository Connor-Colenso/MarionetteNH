package com.gtnewhorizons.marionettenh.client.command;

import java.util.Map;
import java.util.TreeSet;

import net.minecraft.client.Minecraft;

import com.gtnewhorizons.marionettenh.common.network.PacketParts;
import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.network.FMLEmbeddedChannel;
import cpw.mods.fml.common.network.FMLOutboundHandler;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/**
 * send-packet: write a payload by hand and send it to the server on a mod's FML channel, the way a modified client
 * would. The bytes go out through the channel's own outbound pipeline (FMLProxyPacket passes the mod's codec
 * untouched), so the server decodes and handles them exactly as if the mod had sent them.
 */
final class SendPacket {

    private static final int MAX_PAYLOAD = 32767;

    private SendPacket() {}

    static Object send(Map<String, Object> args) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.getNetHandler() == null) {
            throw new CommandException("no_player", "not connected to a world");
        }
        String channel = (String) args.get("channel");
        FMLEmbeddedChannel embedded = NetworkRegistry.INSTANCE.getChannel(channel, Side.CLIENT);
        if (embedded == null) {
            throw new CommandException("no_channel", "no FML channel called " + channel + ". Known: " + channels());
        }
        ByteBuf payload = PacketParts.parse((String) args.get("parts"));
        int size = payload.readableBytes();
        if (size > MAX_PAYLOAD) {
            throw new CommandException(
                "too_big",
                size + " bytes, a client to server custom payload holds at most " + MAX_PAYLOAD);
        }
        int count = ((Long) args.get("count")).intValue();
        for (int i = 0; i < count; i++) {
            FMLProxyPacket packet = new FMLProxyPacket(payload.copy(), channel);
            embedded.attr(FMLOutboundHandler.FML_MESSAGETARGET)
                .set(FMLOutboundHandler.OutboundTarget.TOSERVER);
            embedded.writeAndFlush(packet);
        }
        return PacketParts.reply(channel, payload, count);
    }

    private static String channels() {
        // NetworkRegistry has no public list of channel names, so read its map.
        try {
            java.lang.reflect.Field field = NetworkRegistry.class.getDeclaredField("channels");
            field.setAccessible(true);
            Object sides = field.get(NetworkRegistry.INSTANCE);
            Object client = ((Map<?, ?>) sides).get(Side.CLIENT);
            TreeSet<String> names = new TreeSet<>();
            for (Object key : ((Map<?, ?>) client).keySet()) names.add(String.valueOf(key));
            return names.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "(could not list them: " + e + ")";
        }
    }
}
