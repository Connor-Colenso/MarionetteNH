package com.gtnewhorizons.marionettenh;

import java.io.File;

import com.gtnewhorizons.marionettenh.common.ServerRuntime;

import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.relauncher.FMLInjectionData;

/** The dedicated server side. ClientProxy replaces this entirely in a client. */
public class CommonProxy {

    public void preInit(FMLPreInitializationEvent event) {
        if (Boolean.getBoolean("marionette.disable")) {
            MarionetteNH.LOG.info("MarionetteNH disabled by -Dmarionette.disable=true");
            return;
        }
        new ServerRuntime(gameDir()).start();
    }

    /**
     * The folder the server runs in, as Forge was given it. Not the config folder's parent: Forge resolves links in
     * that, and an --instance folder's config is a link into the folder it shares with, so its server answered from
     * there and launch never found it.
     */
    private static File gameDir() {
        Object home = FMLInjectionData.data()[6];
        return (home instanceof File ? (File) home : new File(".")).toPath()
            .toAbsolutePath()
            .normalize()
            .toFile();
    }
}
