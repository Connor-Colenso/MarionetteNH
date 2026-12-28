package com.gtnewhorizons.marionettenh.common.world;

import java.util.Map;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * Block coordinates and angles off a command, checked. A number too big for an int used to wrap round to somewhere
 * else, and made a box's volume overflow past its own size limit, so one bad fill ran on the server for good.
 */
public final class Coordinates {

    /** Vanilla's own edge of the world. */
    static final long EDGE = 30_000_000L;

    private Coordinates() {}

    public static int block(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) throw new CommandException("bad_args", "give x, y and z, there is no crosshair on a server");
        return (int) inWorld(name, ((Number) value).longValue());
    }

    static double inWorld(String name, double value) {
        // Not Math.abs, which leaves the smallest long negative
        if (value > EDGE || value < -EDGE) {
            throw new CommandException(
                "bad_args",
                name + " " + (long) value + " is past the edge of the world, " + EDGE);
        }
        return value;
    }

    /** How many blocks a box holds, both corners included. Can't overflow for corners inside the world. */
    public static long volume(int x, int y, int z, int x2, int y2, int z2) {
        return (Math.abs((long) x2 - x) + 1) * (Math.abs((long) y2 - y) + 1) * (Math.abs((long) z2 - z) + 1);
    }

    /**
     * A yaw the game can take. Vanilla brings an angle back into range 360 degrees at a time, and past about ten
     * million a float no longer moves by that much, so the game thread went round that loop for ever.
     */
    public static float yaw(double degrees) {
        return (float) (degrees % 360);
    }
}
