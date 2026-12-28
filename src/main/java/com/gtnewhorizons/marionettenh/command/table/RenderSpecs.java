package com.gtnewhorizons.marionettenh.command.table;

import static com.gtnewhorizons.marionettenh.command.ArgSpec.bool;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.choice;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.integer;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.number;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.string;

import java.util.Arrays;
import java.util.List;

import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

/** What gets drawn. */
public final class RenderSpecs {

    private RenderSpecs() {}

    public static final List<CommandSpec> ALL = Arrays.asList(
        CommandSpec.of(
            "render-list",
            CommandTable.RENDER,
            "Record the tile entities the client draws with a special renderer over the next frames: pass, position, classes and whether the tile is stale.")
            .arg(
                integer("frames", "Frames to record.").def(1L)
                    .range(1, 600))
            .arg(string("class", "Only tiles or renderers whose class matches this regex."))
            .arg(number("radius", "Only tiles within this many blocks of the camera."))
            .arg(bool("stack", "Also say where each draw was called from, one stack per call site.").def(Boolean.FALSE))
            .arg(
                integer("limit", "Most tiles to list.").def(200L)
                    .range(1, 20000))
            .arg(SharedArgs.TIMEOUT_30)
            .returns(
                "frames, draws, byPass and byRenderer counts, and tiles with position, pass, tile and renderer class, distance, draws, invalid, stale"
                    + " (the world has a different tile or none there), shadow (drawn by a shader pack's shadow pass) and stack. Tiles drawn"
                    + " from a baked mesh never reach a renderer and don't show up.")
            .example("marionette render-list --frames 5 --class Portal --stack")
            .build(),
        CommandSpec.of(
            "f3",
            CommandTable.RENDER,
            "Angelica's F3 screen: list its entries, switch one, or open and close the overlay. The world visualisers (solid faces, light levels, section visibility) live here.")
            .arg(string("id", "Entry id such as minecraft:visualize_solid_faces."))
            .arg(choice("status", "What to set the entry to.", "alwaysOn", "inOverlay", "never"))
            .arg(string("filter", "Only list entries whose id matches this regex."))
            .arg(bool("show", "Open (true) or close (false) the F3 overlay."))
            .arg(
                bool("save", "Keep the change in Angelica's config. Without it the change lasts this session.")
                    .def(Boolean.FALSE))
            .returns("overlay, and entries with id, name, status, enabled and whether they can be alwaysOn.")
            .example("marionette f3 --id minecraft:visualize_solid_faces --status alwaysOn")
            .build(),
        CommandSpec.of(
            "capture-frame",
            CommandTable.RENDER,
            "Take a RenderDoc capture of the next frames. The game has to have RenderDoc loaded from the start (launch --renderdoc), run on LWJGL3 (Java 17+) and use a core profile context, which in GTNH means Angelica. In the full pack the game has crashed shortly after every capture so far, so expect to relaunch.")
            .arg(
                integer("frames", "Frames to capture.").def(1L)
                    .range(1, 10))
            .arg(
                string(
                    "name",
                    "Capture file name prefix, inside marionette/captures. Letters, digits, dot, dash and underscore."))
            .arg(SharedArgs.TIMEOUT_30)
            .returns("paths of the new .rdc files, frames and the RenderDoc API version.")
            .example("marionette capture-frame --name portal")
            .build());
}
