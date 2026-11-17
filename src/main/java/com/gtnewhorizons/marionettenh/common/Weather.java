package com.gtnewhorizons.marionettenh.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldInfo;

import com.gtnewhorizons.marionettenh.server.CommandException;

/**
 * Weather and time of day that stay put. 1.7.10 has no doWeatherCycle rule, so holding the weather means pushing both
 * weather timers so far out they never run down during a test.
 */
public final class Weather {

    /** About three real years of ticks. Far enough, and still safe to add to. */
    static final int HELD_TICKS = 2_000_000_000;
    private static final Random RANDOM = new Random();

    private Weather() {}

    static Object run(Map<String, Object> args) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || server.worldServers == null)
            throw new CommandException("no_server", "no server is running");
        String set = (String) args.get("set");
        Long time = (Long) args.get("time");
        boolean hold = !Boolean.FALSE.equals(args.get("hold"));
        List<Object> dims = new ArrayList<>();
        for (WorldServer world : server.worldServers) {
            if (world == null) continue;
            WorldInfo info = world.getWorldInfo();
            if (time != null) {
                long now = world.getWorldTime();
                world.setWorldTime(now - Math.floorMod(now, 24000L) + time);
            }
            if (set != null) {
                boolean rain = !"clear".equals(set);
                boolean thunder = "thunder".equals(set);
                info.setRaining(rain);
                info.setThundering(thunder);
                snap(world, rain, thunder);
            }
            if (hold) {
                info.setRainTime(HELD_TICKS);
                info.setThunderTime(HELD_TICKS);
            } else if (info.getRainTime() > 1_000_000) {
                // Back to the ranges vanilla picks itself, so the weather starts changing again.
                info.setRainTime(info.isRaining() ? RANDOM.nextInt(12000) + 12000 : RANDOM.nextInt(168000) + 12000);
                info.setThunderTime(
                    info.isThundering() ? RANDOM.nextInt(12000) + 3600 : RANDOM.nextInt(168000) + 12000);
            }
            world.getGameRules()
                .setOrCreateGameRule("doDaylightCycle", hold ? "false" : "true");
            dims.add(describe(world));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        WorldServer overworld = server.worldServers[0];
        out.put("weather", weatherName(overworld));
        out.put("time", Math.floorMod(overworld.getWorldTime(), 24000L));
        out.put("held", hold);
        out.put("dims", dims);
        return out;
    }

    /** Skips the fade, so the very next frame already has the new sky. */
    public static void snap(World world, boolean rain, boolean thunder) {
        float r = rain ? 1F : 0F;
        float t = thunder ? 1F : 0F;
        world.prevRainingStrength = r;
        world.rainingStrength = r;
        world.prevThunderingStrength = t;
        world.thunderingStrength = t;
    }

    public static String weatherName(World world) {
        WorldInfo info = world.getWorldInfo();
        return info.isThundering() && info.isRaining() ? "thunder" : info.isRaining() ? "rain" : "clear";
    }

    private static Map<String, Object> describe(WorldServer world) {
        WorldInfo info = world.getWorldInfo();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dim", (long) world.provider.dimensionId);
        out.put("raining", info.isRaining());
        out.put("thundering", info.isThundering());
        out.put("rainTime", (long) info.getRainTime());
        out.put("thunderTime", (long) info.getThunderTime());
        out.put(
            "doDaylightCycle",
            world.getGameRules()
                .getGameRuleBooleanValue("doDaylightCycle"));
        return out;
    }
}
