package com.gtnewhorizons.marionettenh;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.gtnewhorizons.marionettenh.common.world.ChunkLoading;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.SidedProxy;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/** Dev-only control socket for a GTNH client. See README.md. */
@Mod(
    modid = MarionetteNH.MODID,
    version = Tags.VERSION,
    name = "MarionetteNH",
    acceptedMinecraftVersions = "[1.7.10]",
    acceptableRemoteVersions = "*",
    dependencies = "after:NotEnoughItems")
public class MarionetteNH {

    public static final String MODID = "marionettenh";
    public static final Logger LOG = LogManager.getLogger(MODID);

    @SidedProxy(
        clientSide = "com.gtnewhorizons.marionettenh.ClientProxy",
        serverSide = "com.gtnewhorizons.marionettenh.CommonProxy")
    public static CommonProxy proxy;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // Both sides, a client's integrated server loads saved tickets through the same callback.
        if (!Boolean.getBoolean("marionette.disable")) ChunkLoading.register(this);
        proxy.preInit(event);
    }
}
