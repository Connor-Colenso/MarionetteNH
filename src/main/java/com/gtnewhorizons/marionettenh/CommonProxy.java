package com.gtnewhorizons.marionettenh;

import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/** Dedicated servers get nothing from this mod. The socket only ever opens on a client. */
public class CommonProxy {

    public void preInit(FMLPreInitializationEvent event) {}
}
