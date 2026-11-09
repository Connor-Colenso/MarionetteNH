package com.gtnewhorizons.marionettenh;

import com.gtnewhorizons.marionettenh.common.ServerRuntime;

import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/** The dedicated server side. ClientProxy replaces this entirely in a client. */
public class CommonProxy {

    public void preInit(FMLPreInitializationEvent event) {
        if (Boolean.getBoolean("marionette.disable")) {
            MarionetteNH.LOG.info("MarionetteNH disabled by -Dmarionette.disable=true");
            return;
        }
        // The folder holding config is the server's root.
        new ServerRuntime(
            event.getModConfigurationDirectory()
                .getParentFile()
                .getAbsoluteFile()).start();
    }
}
