package com.gtnewhorizons.marionettenh;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;

import cpw.mods.fml.common.event.FMLPreInitializationEvent;

public class ClientProxy extends CommonProxy {

    @Override
    public void preInit(FMLPreInitializationEvent event) {
        if (Boolean.getBoolean("marionette.disable")) {
            MarionetteNH.LOG.info("MarionetteNH disabled by -Dmarionette.disable=true");
            return;
        }
        // preInit rather than later, so a CLI can attach and watch a slow full-pack load.
        new ClientRuntime().start();
    }
}
