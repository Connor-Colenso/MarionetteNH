package com.gtnewhorizons.marionettenh.command.table;

import static com.gtnewhorizons.marionettenh.command.ArgSpec.choice;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.integer;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.number;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.string;

import java.util.Arrays;
import java.util.List;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

/** Whole registries written to a file, to diff. */
public final class DumpSpecs {

    private DumpSpecs() {}

    public static final List<CommandSpec> ALL = Arrays.asList(
        CommandSpec
            .of(
                "dump-tooltips",
                CommandTable.DUMP,
                "Write the tooltip of every NEI item to a file. Needs an open container screen.")
            .arg(
                choice(
                    "mode",
                    "hover uses the real mouse, one item per frame. nei calls NEI's tooltip path "
                        + "directly, which is much faster for a whole pack.",
                    "hover",
                    "nei").def("hover"))
            .arg(string("filter", "Only items whose registry name matches this regex."))
            .arg(integer("limit", "Stop after this many items.").range(1, 10000000))
            .arg(string("out", "Output file name, inside marionette/dumps."))
            .arg(integer("slot", "Slot to place items in for hover mode. Default is the first slot."))
            .arg(number("timeout", "Give up after this many seconds.").def(1800L))
            .returns("path, count, mode, and errors for items whose tooltip threw.")
            .example("marionette dump-tooltips --filter ^minecraft: --out vanilla.jsonl")
            .build(),
        CommandSpec.of(
            "dump-recipes",
            CommandTable.DUMP,
            "Write recipes to a file: crafting, furnace, GregTech maps and NEI handlers. The game stalls while it runs.")
            .arg(choice("source", "Which recipes.", "all", "vanilla", "furnace", "gt", "nei").def("all"))
            .arg(string("out", "Output file name, inside marionette/dumps."))
            .arg(number("timeout", "Give up after this many seconds.").def(600L))
            .returns("path, count, rows per source, and problems for any GT map or NEI handler that threw.")
            .onDedicated()
            .example("marionette dump-recipes --source gt --out gt.jsonl")
            .build(),
        CommandSpec.of("dump-ores", CommandTable.DUMP, "Write the ore dictionary to a file.")
            .arg(string("filter", "Only ore names matching this regex."))
            .arg(string("out", "Output file name, inside marionette/dumps."))
            .arg(number("timeout", "Give up after this many seconds.").def(120L))
            .returns("path and count.")
            .onDedicated()
            .example("marionette dump-ores --filter ^ingot")
            .build(),
        CommandSpec
            .of(
                "dump-blocks",
                CommandTable.DUMP,
                "Write every registered block to a file with its class chain, material, render type, light and plant"
                    + " interfaces. On a client it adds the icon name per meta.")
            .arg(string("filter", "Only block names matching this regex."))
            .arg(string("out", "Output file name, inside marionette/dumps."))
            .arg(number("timeout", "Give up after this many seconds.").def(120L))
            .returns("path and count.")
            .onDedicated()
            .example("marionette dump-blocks --filter ^BiomesOPlenty:")
            .build(),
        CommandSpec
            .of(
                "dump-config",
                CommandTable.DUMP,
                "Write every file in the config folder to a file, with each Forge .cfg setting as its own row.")
            .arg(string("filter", "Only config paths matching this regex."))
            .arg(string("out", "Output file name, inside marionette/dumps."))
            .arg(number("timeout", "Give up after this many seconds.").def(120L))
            .returns("path and count.")
            .onDedicated()
            .example("marionette dump-config --filter gregtech")
            .build());
}
