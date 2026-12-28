package com.gtnewhorizons.marionettenh.command;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A command a client can't do for want of a server, on its way to the server the client is on. The client's failure
 * carries the server's port and the arguments, and the CLI takes them out again and runs it on the game on that port.
 */
public final class ServerForward {

    public static final String KEY = "forServer";

    public final long port;
    public final Map<String, Object> args;

    private ServerForward(long port, Map<String, Object> args) {
        this.port = port;
        this.args = args;
    }

    /** Takes it out of a failed reply, so it's never printed. Null when there is none. */
    public static ServerForward take(Map<String, Object> reply) {
        if (!(reply.get("error") instanceof Map<?, ?>error)) return null;
        if (!(error.remove(KEY) instanceof Map<?, ?>forward)) return null;
        if (!(forward.get("port") instanceof Number port) || !(forward.get("args") instanceof Map<?, ?>given)) {
            return null;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        for (Map.Entry<?, ?> arg : given.entrySet()) args.put(String.valueOf(arg.getKey()), arg.getValue());
        return new ServerForward(port.longValue(), args);
    }
}
