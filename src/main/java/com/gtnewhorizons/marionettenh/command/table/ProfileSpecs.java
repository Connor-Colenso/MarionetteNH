package com.gtnewhorizons.marionettenh.command.table;

import static com.gtnewhorizons.marionettenh.command.ArgSpec.choice;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.integer;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.number;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.string;

import java.util.Arrays;
import java.util.List;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

/** Tick times and profiles. */
public final class ProfileSpecs {

    private ProfileSpecs() {}

    public static final List<CommandSpec> ALL = Arrays.asList(
        CommandSpec.of(
            "perf",
            CommandTable.PROFILE,
            "Measure the running game for a few seconds: frame times, server tick times, GC, allocation and what's loaded.")
            .arg(number("seconds", "How long to measure.").def(5L))
            .returns(
                "frames with fps and percentile ms, server mspt and tps over the ticks meanwhile (the last 100 at most), gc, allocation rate, heap, and the top entity and tile entity classes.")
            .onDedicated()
            .example("marionette perf --seconds 10")
            .build(),
        CommandSpec.of(
            "profile",
            CommandTable.PROFILE,
            "Sample where a thread spends its time and return the hottest methods. Wall clock by default, so time in file IO, sleeping, parked or blocked counts too. The file is kept for anything deeper.")
            .arg(number("seconds", "How long to record.").def(15L))
            .arg(
                string(
                    "thread",
                    "Only samples from this thread. Default is the main game thread, use all for every thread."))
            .arg(
                choice(
                    "mode",
                    "wall samples the thread every interval whatever it is doing, labelled running, native, blocked, waiting, sleeping or parked. cpu is a JFR recording, which only sees Java and native code: better for pure CPU hot spots, blind to waiting.",
                    "wall",
                    "cpu").def("wall"))
            .arg(
                number(
                    "interval",
                    "With mode wall, milliseconds between samples. Each sample stops the thread briefly, so use 10 or more with thread all.")
                        .def(2L))
            .arg(
                integer("top", "How many methods to list.").def(25L)
                    .range(1, 500))
            .arg(number("timeout", "Give up after this many seconds, counting parsing the file.").def(180L))
            .returns(
                "mode, path to the file (folded stacks for wall, .jfr for cpu), samples, self (hottest top frames) and inclusive (methods anywhere on the stack). wall adds states (share of samples running, native, blocked, waiting, sleeping, parked), seconds and sweeps. cpu adds javaSamples and nativeSamples.")
            .onDedicated()
            .example("marionette profile --seconds 20")
            .build());
}
