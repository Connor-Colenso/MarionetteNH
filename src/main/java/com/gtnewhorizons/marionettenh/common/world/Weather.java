package com.gtnewhorizons.marionettenh.common.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import net.minecraft.network.play.server.S2BPacketChangeGameState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.ServerConfigurationManager;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldInfo;

import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;

/**
 * Weather and time of day that stay put. 1.7.10 has no doWeatherCycle rule, so holding the weather means pushing both
 * weather timers so far out they never run down during a test.
 */
public final class Weather {

    /** About three real years of ticks. Far enough, and still safe to add to. */
    static final int HELD_TICKS = 2_000_000_000;
    private static final Random RANDOM = new Random();

    private Weather() {}

    /** Ticks to wait before reading the time back, long enough for whatever resets it to have had its go. */
    private static final int CHECK_TICKS = 3;

    public static Object run(Map<String, Object> args) {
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
                tellPlayers(server, world, rain, thunder);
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
        if (time == null) return out;
        // Something can set the time straight back, NEI's per world time settings did once, and the reply would
        // still say what was asked for. So read it again a few ticks on.
        long setAt = overworld.getTotalWorldTime();
        long wanted = time;
        long deadline = System.currentTimeMillis() + 3000;
        return (Deferred) phase -> {
            long passed = overworld.getTotalWorldTime() - setAt;
            if (passed < CHECK_TICKS) {
                if (System.currentTimeMillis() < deadline) return null;
                out.put("timeChecked", Boolean.FALSE);
                out.put("note", "the server isn't ticking (frozen?), so the time couldn't be read back");
                return out;
            }
            long now = Math.floorMod(overworld.getWorldTime(), 24000L);
            long expected = Math.floorMod(wanted + (hold ? 0 : passed), 24000L);
            long off = Math.abs(now - expected);
            off = Math.min(off, 24000 - off);
            out.put("timeNow", now);
            out.put("timeChecked", Boolean.TRUE);
            if (off > CHECK_TICKS + 1) {
                out.put(
                    "warning",
                    "the time is " + now
                        + " a few ticks later, not "
                        + expected
                        + ", so something set it back. NEI's time settings for this world (its dawn, noon and dusk"
                        + " buttons can be disabled in saves/<world>/NEI) or another mod are the usual suspects");
            }
            return out;
        };
    }

    /** The world only tells them while the strength is changing, and snap has it there already. */
    private static void tellPlayers(MinecraftServer server, World world, boolean rain, boolean thunder) {
        int dim = world.provider.dimensionId;
        ServerConfigurationManager players = server.getConfigurationManager();
        players.sendPacketToAllPlayersInDimension(new S2BPacketChangeGameState(rain ? 1 : 2, 0), dim);
        players.sendPacketToAllPlayersInDimension(new S2BPacketChangeGameState(7, rain ? 1 : 0), dim);
        players.sendPacketToAllPlayersInDimension(new S2BPacketChangeGameState(8, thunder ? 1 : 0), dim);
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
