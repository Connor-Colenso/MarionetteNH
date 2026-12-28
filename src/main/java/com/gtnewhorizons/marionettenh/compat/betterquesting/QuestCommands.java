package com.gtnewhorizons.marionettenh.compat.betterquesting;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.server.MinecraftServer;

import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;

import cpw.mods.fml.common.Loader;

/**
 * The quest commands without a single BetterQuesting type in sight, so a pack without it never loads Quests. Each
 * handler checks first and only then calls into it.
 */
public final class QuestCommands {

    static final String[] NAMES = { "quests", "quest", "quest-edit", "quest-create", "quest-delete", "quest-line",
        "quest-save", "quest-load" };

    private QuestCommands() {}

    public static Map<String, Handler> handlers() {
        Map<String, Handler> h = new LinkedHashMap<>();
        for (String name : NAMES) h.put(name, args -> run(name, args));
        return h;
    }

    private static Object run(String name, Map<String, Object> args) throws Exception {
        if (!Loader.isModLoaded("betterquesting")) {
            throw new CommandException("no_betterquesting", "BetterQuesting isn't loaded in this game");
        }
        if (MinecraftServer.getServer() == null) throw new CommandException("no_server", "no server is running");
        try {
            return Quests.run(name, args);
        } catch (NoSuchMethodError | NoSuchFieldError | NoClassDefFoundError e) {
            throw new CommandException(
                "bq_version",
                "this BetterQuesting doesn't have what Marionette was built against (3.9.4-GTNH): " + e);
        }
    }
}
