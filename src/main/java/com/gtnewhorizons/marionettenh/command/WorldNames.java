package com.gtnewhorizons.marionettenh.command;

import java.util.regex.Pattern;

/** The save folder and copy names Marionette takes, checked by launch before it starts anything and by the game. */
public final class WorldNames {

    public static final String RULE = "a world name is 1 to 80 letters, digits, spaces, dashes and underscores, with no"
        + " space at either end";

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-](?:[A-Za-z0-9_ -]{0,78}[A-Za-z0-9_-])?");

    private WorldNames() {}

    public static boolean valid(String name) {
        return name != null && VALID.matcher(name)
            .matches();
    }
}
