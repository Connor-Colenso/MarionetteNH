package com.gtnewhorizons.marionettenh.client.command;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.network.play.client.C0EPacketClickWindow;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * window-click: send a vanilla slot click straight to the server, the way a modified client would. The open screen
 * never
 * sees it, so checks a mod only made in its GuiContainer don't apply and the server's container answers alone.
 */
final class WindowClick {

    private WindowClick() {}

    static Object send(Map<String, Object> args) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.getNetHandler() == null) {
            throw new CommandException("no_player", "not connected to a world");
        }
        Long given = (Long) args.get("window");
        int window = given == null ? mc.thePlayer.openContainer.windowId : given.intValue();
        int slot = ((Long) args.get("slot")).intValue();
        int button = ((Long) args.get("button")).intValue();
        int mode = ((Long) args.get("mode")).intValue();
        int count = ((Long) args.get("count")).intValue();
        for (int i = 0; i < count; i++) {
            // The transaction number only has to differ from the client's own, which count up from 1.
            short action = (short) (-1 - i);
            mc.getNetHandler()
                .addToSendQueue(new C0EPacketClickWindow(window, slot, button, mode, null, action));
        }
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("window", window);
        reply.put("slot", slot);
        reply.put("button", button);
        reply.put("mode", mode);
        reply.put("sent", count);
        return reply;
    }
}
