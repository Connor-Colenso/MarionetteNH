package com.gtnewhorizons.marionettenh.common.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;

import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/**
 * safe: makes a test player safe in one go and says so. Creative, flying, full health, peaceful everywhere, nothing
 * spawning and no hostile mob nearby. A test world in a full pack has mobs, fall damage and mods that fight back, and a
 * test player has died to a slime and to the End void before. Runs on the server thread, so the same in singleplayer
 * and on a dedicated server, with no field names that differ between a dev run and a pack.
 */
public final class Safety {

    /** How far down to look for ground before calling it the void. */
    private static final int GROUND_SEARCH = 64;

    private Safety() {}

    /**
     * Forge puts every dimension back on the difficulty in the options or server.properties each time one loads, so
     * the first trip to another dimension brought the monsters back.
     */
    public static final class StayPeaceful {

        private static boolean started;
        private boolean again;

        static void start() {
            if (started) return;
            started = true;
            StayPeaceful keeper = new StayPeaceful();
            MinecraftForge.EVENT_BUS.register(keeper);
            FMLCommonHandler.instance()
                .bus()
                .register(keeper);
        }

        @SubscribeEvent
        public void onWorldLoad(WorldEvent.Load event) {
            if (!(event.world instanceof WorldServer)) return;
            WorldServer overworld = DimensionManager.getWorld(0);
            // Another save being opened starts afresh. Several can load in one tick, and only the first sees it
            // peaceful
            if (event.world == overworld) again = false;
            else again |= overworld != null && overworld.difficultySetting == EnumDifficulty.PEACEFUL;
        }

        @SubscribeEvent
        public void onServerTick(TickEvent.ServerTickEvent event) {
            if (!again) return;
            again = false;
            MinecraftServer.getServer()
                .func_147139_a(EnumDifficulty.PEACEFUL);
        }
    }

    public static Object run(Map<String, Object> args) {
        EntityPlayerMP player = WorldTools.player(args);
        // Health alone brings them back only on the server, and the client stays a corpse that can't move
        if (!player.isEntityAlive()) {
            throw new CommandException(
                "dead",
                player.getCommandSenderName()
                    + " is dead and has to respawn first: marionette click-at --text Respawn, then safe again");
        }
        MinecraftServer server = MinecraftServer.getServer();
        int radius = ((Long) args.get("radius")).intValue();
        boolean fly = !Boolean.FALSE.equals(args.get("fly"));

        player.setGameType(WorldSettings.GameType.CREATIVE);
        player.capabilities.allowFlying = true;
        // Only in the air: a client turns flying straight off when the player stands on the ground, as vanilla does
        if (fly && !player.onGround) player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.setHealth(player.getMaxHealth());
        player.extinguish();
        player.fallDistance = 0;

        // Every dimension, and the game rule lives in the overworld's info, which the others read through
        server.func_147139_a(EnumDifficulty.PEACEFUL);
        StayPeaceful.start();
        server.worldServerForDimension(0)
            .getGameRules()
            .setOrCreateGameRule("doMobSpawning", "false");

        WorldServer world = player.getServerForPlayer();
        List<String> killed = new ArrayList<>();
        double reach = (double) radius * radius;
        for (Entity entity : new ArrayList<>(world.loadedEntityList)) {
            if (!(entity instanceof IMob) || entity.isDead || entity.getDistanceSqToEntity(player) > reach) continue;
            entity.setDead();
            killed.add(
                entity.getClass()
                    .getSimpleName());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("player", player.getCommandSenderName());
        out.put(
            "gameMode",
            player.theItemInWorldManager.getGameType()
                .getName());
        out.put("flying", player.capabilities.isFlying);
        out.put("onGround", player.onGround);
        out.put("health", (double) player.getHealth());
        out.put("difficulty", world.difficultySetting.name());
        out.put(
            "mobSpawning",
            world.getGameRules()
                .getGameRuleBooleanValue("doMobSpawning"));
        out.put("killed", killed);
        out.put("dimension", (long) player.dimension);
        out.put("x", player.posX);
        out.put("y", player.posY);
        out.put("z", player.posZ);
        int x = MathHelper.floor_double(player.posX);
        int z = MathHelper.floor_double(player.posZ);
        int feet = MathHelper.floor_double(player.posY);
        int air = 0;
        while (air < GROUND_SEARCH && feet - 1 - air >= 0 && world.isAirBlock(x, feet - 1 - air, z)) air++;
        boolean void_ = feet - 1 - air < 0;
        out.put("airBelow", (long) air);
        out.put("overVoid", void_);
        List<String> warnings = new ArrayList<>();
        if (void_) warnings.add("nothing but air down to the void under the player, keep flying or put a block there");
        else if (air >= GROUND_SEARCH) warnings.add("no ground within " + GROUND_SEARCH + " blocks under the player");
        if (!player.capabilities.isFlying && air > 3) warnings.add("not flying and " + air + " blocks of air below");
        if (!warnings.isEmpty()) out.put("warnings", warnings);
        return out;
    }
}
