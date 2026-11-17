package com.gtnewhorizons.marionettenh.agent;

import java.lang.instrument.Instrumentation;

/**
 * The Java agent half of hotswap. The CLI loads its own jar into the running game as an agent, which lands on the
 * system class loader, a different one from the mod's. Hotswap asks the system loader for this class and reads the
 * handle off it.
 */
public final class Agent {

    public static volatile Instrumentation instrumentation;

    private Agent() {}

    public static void premain(String args, Instrumentation handle) {
        instrumentation = handle;
    }

    public static void agentmain(String args, Instrumentation handle) {
        instrumentation = handle;
    }
}
