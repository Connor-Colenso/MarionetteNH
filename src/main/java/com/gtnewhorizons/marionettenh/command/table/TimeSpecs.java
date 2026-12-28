package com.gtnewhorizons.marionettenh.command.table;

import static com.gtnewhorizons.marionettenh.command.ArgSpec.integer;

import java.util.Arrays;
import java.util.List;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

/** Freezing, stepping and speeding up time. */
public final class TimeSpecs {

    private TimeSpecs() {}

    public static final List<CommandSpec> ALL = Arrays.asList(
        CommandSpec
            .of("tick-freeze", CommandTable.TIME, "Stop the world in singleplayer. GUIs and rendering keep running.")
            .returns("frozen:true and the world time it stopped at.")
            .example("marionette tick-freeze")
            .build(),
        CommandSpec.of("tick-unfreeze", CommandTable.TIME, "Let the world run again.")
            .returns("frozen:false.")
            .build(),
        CommandSpec.of("tick-step", CommandTable.TIME, "While frozen, run exactly N ticks and stop again.")
            .arg(
                integer("ticks", "Ticks to run.").def(1L)
                    .range(1, 72000))
            .arg(SharedArgs.TIMEOUT_30)
            .returns("The integrated server's world time before and after.")
            .example("marionette tick-step --ticks 20")
            .build(),
        CommandSpec.of(
            "tick-warp",
            CommandTable.TIME,
            "Run the server faster than 20 ticks a second by adding whole extra ticks after each real one, FML tick events included, so AE2, conduits and gates keep their timing relative to tile entities.")
            .arg(
                integer("speed", "Ticks per real tick. 1 is normal, 0 runs as many as fit in each real tick.")
                    .range(0, 1000))
            .returns(
                "speed, ticksPerSecond actually reached, extraTicksRun and msPerExtraTick. Without --speed it only reports.")
            .onDedicated()
            .example("marionette tick-warp --speed 0")
            .build());
}
