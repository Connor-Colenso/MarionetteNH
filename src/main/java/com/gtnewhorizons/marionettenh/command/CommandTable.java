package com.gtnewhorizons.marionettenh.command;

import static com.gtnewhorizons.marionettenh.command.ArgSpec.bool;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.choice;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.integer;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.number;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.string;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one table of commands. The CLI's help and argument checks, the socket's validation, docs/commands.md and the MCP
 * tools are all generated from it, so adding a command here and a handler in GameCommands is all a command needs.
 */
public final class CommandTable {

    public static final String SESSION = "Session";
    public static final String OBSERVE = "Observe";
    public static final String ACT = "Act";
    public static final String TIME = "Time";
    public static final String DUMP = "Dump";

    private static final ArgSpec TIMEOUT_30 = number("timeout", "Give up after this many seconds.").def(30L);

    public static final List<CommandSpec> ALL = Collections.unmodifiableList(
        Arrays.asList(
            CommandSpec.of("hello", SESSION, "Check the connection and see which game is on the other end.")
                .returns(
                    "Mod, Minecraft and Java versions, game folder, input backend, whether the client thread is"
                        + " pumping, how long since its last frame, and its stack when it looks stuck.")
                .socketThread()
                .example("marionette hello")
                .build(),
            CommandSpec.of("quit", SESSION, "Close the game cleanly through mc.shutdown().")
                .returns("{stopping:true}. The socket closes shortly after.")
                .build(),

            CommandSpec.of("state", OBSERVE, "Snapshot of the client: screen, world, player, ticks, fps, event cursor.")
                .returns("Screen, world, player, what the crosshair is on, tick counters, fps and the event cursor.")
                .example("marionette state")
                .build(),
            CommandSpec.of("inventory", OBSERVE, "The player's inventory, without needing a screen open.")
                .returns("hotbar slot, armor, and every occupied inventory slot.")
                .example("marionette inventory")
                .build(),
            CommandSpec.of("ui", OBSERVE, "Widgets of the open screen: buttons, text fields, container slots.")
                .arg(bool("empty-slots", "Include empty container slots.").def(Boolean.FALSE))
                .returns("Screen class and size. Buttons and fields with GUI coordinates, slots with their contents.")
                .example("marionette ui")
                .build(),
            CommandSpec
                .of(
                    "tooltip",
                    OBSERVE,
                    "Hover the real mouse over a slot or point and capture what NEI actually draws.")
                .arg(integer("slot", "Container slot index, as listed by ui."))
                .arg(integer("x", "GUI x to hover, with y."))
                .arg(integer("y", "GUI y to hover, with x."))
                .arg(integer("frames", "Frames to hover before giving up on a tooltip.").def(5L).range(1, 600))
                .exactlyOneOf("slot", "x")
                .returns("Lines with formatting codes, the same lines as plain text, and the hovered item.")
                .example("marionette tooltip --slot 9")
                .build(),
            CommandSpec
                .of("events", OBSERVE, "Read the event log from a cursor. Screen changes, chat, world changes, input.")
                .arg(integer("since", "Return events after this sequence number.").def(0L))
                .arg(integer("limit", "Most events to return.").def(200L).range(1, 4096))
                .arg(string("type", "Only this event type."))
                .returns(
                    "events, next (pass as since to continue) and dropped (true when the ring buffer overran your"
                        + " cursor).")
                .example("marionette events --since 42")
                .build(),
            CommandSpec.of("logs", OBSERVE, "Tail a game log, or read the newest crash report.")
                .arg(choice("source", "Which log to read.", "latest", "fml", "crash").def("latest"))
                .arg(integer("lines", "Most lines to return.").def(200L).range(1, 100000))
                .arg(string("grep", "Only lines matching this regex."))
                .returns(
                    "path, lines, total line count and the charset it was decoded with. When the game is gone the CLI"
                        + " reads the files itself and marks the reply offline:true.")
                .offline()
                .example("marionette logs --source crash")
                .build(),
            CommandSpec
                .of(
                    "wait-for",
                    OBSERVE,
                    "Block until a condition holds. Time passes in the game while this waits, other commands still run.")
                .arg(
                    bool(
                        "ready",
                        "Wait until the game has finished loading. Works before the socket is up, and with any pack's menu."))
                .arg(string("screen", "Screen class simple name, or none for no screen."))
                .arg(bool("world", "Wait until in a world (true) or out of one (false)."))
                .arg(integer("ticks", "Wait this many client ticks.").range(1, 1000000))
                .arg(string("event", "Wait for an event of this type after since."))
                .arg(string("item", "Wait for this registry name in the slot given by slot."))
                .arg(integer("slot", "Container slot index for item."))
                .arg(integer("since", "Event cursor for event. Default is the current cursor."))
                .arg(TIMEOUT_30)
                .exactlyOneOf("ready", "screen", "world", "ticks", "event", "item")
                .returns("matched:true, waitedMs and the screen now open. Fails with code timeout when the condition never held, and says which screen is open.")
                .example("marionette wait-for --screen GuiInventory --timeout 10")
                .build(),
            CommandSpec.of("screenshot", OBSERVE, "Save a screenshot of the finished frame through the game's own path.")
                .arg(string("name", "File name without .png. Letters, digits, dot, dash and underscore."))
                .returns("path, width, height and bytes.")
                .example("marionette screenshot --name after-click")
                .build(),

            CommandSpec
                .of(
                    "click-slot",
                    ACT,
                    "Click a container slot with a real mouse event, through the normal GUI and NEI handling.")
                .arg(integer("slot", "Container slot index, as listed by ui.").required())
                .arg(choice("button", "Mouse button.", "left", "right", "middle").def("left"))
                .arg(bool("shift", "Hold shift during the click.").def(Boolean.FALSE))
                .arg(
                    integer("settle-ticks", "Client ticks to wait for the server's answer afterwards.").def(5L)
                        .range(0, 400))
                .returns("The slot and held item before and after, plus every slot that changed.")
                .example("marionette click-slot --slot 36 --button right")
                .build(),
            CommandSpec.of("click-at", ACT, "Click a GUI point with a real mouse event. For buttons and NEI panels.")
                .arg(integer("x", "GUI x, as listed by ui.").required())
                .arg(integer("y", "GUI y, as listed by ui.").required())
                .arg(choice("button", "Mouse button.", "left", "right", "middle").def("left"))
                .arg(bool("shift", "Hold shift during the click.").def(Boolean.FALSE))
                .arg(integer("settle-ticks", "Client ticks to wait afterwards.").def(2L).range(0, 400))
                .returns("The screen before and after.")
                .example("marionette click-at --x 200 --y 120")
                .build(),
            CommandSpec.of("key", ACT, "Press a key with a real keyboard event. KeyBindings and GUIs see it normally.")
                .arg(string("key", "LWJGL key name such as E, ESCAPE or RETURN.").required())
                .arg(integer("hold-ticks", "Client ticks to hold it down.").def(1L).range(1, 1200))
                .returns("key, code and the screen afterwards.")
                .example("marionette key --key E")
                .build(),
            CommandSpec.of("type", ACT, "Type text with real keyboard events, into whatever has focus.")
                .arg(string("text", "ASCII letters, digits, space and common punctuation.").required())
                .returns("typed count.")
                .example("marionette type --text iron")
                .build(),
            CommandSpec.of("look", ACT, "Turn the player, by angles or towards a world position.")
                .arg(number("yaw", "Yaw in degrees."))
                .arg(number("pitch", "Pitch in degrees, 90 is straight down."))
                .arg(number("x", "World x to look at, with y and z."))
                .arg(number("y", "World y to look at, with x and z."))
                .arg(number("z", "World z to look at, with x and y."))
                .returns("yaw, pitch and what the crosshair is on afterwards.")
                .example("marionette look --pitch 90")
                .build(),
            CommandSpec.of("use", ACT, "Right click in the world with a real mouse event. Places blocks, opens machines.")
                .arg(integer("ticks", "Client ticks to hold the button.").def(1L).range(1, 12000))
                .returns("What the crosshair was on and the screen afterwards.")
                .example("marionette use")
                .build(),
            CommandSpec.of("attack", ACT, "Left click in the world with a real mouse event, held long enough to break things.")
                .arg(integer("ticks", "Client ticks to hold the button.").def(1L).range(1, 12000))
                .returns("What the crosshair was on before and after.")
                .example("marionette attack --ticks 40")
                .build(),
            CommandSpec.of("chat", ACT, "Send a chat message or /command as the player would.")
                .arg(string("text", "Message, or a command with its leading slash.").required())
                .returns("{sent:true}. Read the answer from events.")
                .example("marionette chat --text \"/give @p minecraft:stone 64\"")
                .build(),
            CommandSpec.of("world", ACT, "Create or load a singleplayer world from the main menu.")
                .arg(string("name", "Save folder name. Letters, digits, dash and underscore.").def("marionette-test"))
                .arg(integer("seed", "World seed.").def(1L))
                .arg(choice("mode", "Game mode. Survival by default, creative redirects the inventory screen.",
                    "survival", "creative").def("survival"))
                .arg(bool("flat", "Superflat world.").def(Boolean.TRUE))
                .arg(bool("cheats", "Allow commands, needed for /give.").def(Boolean.TRUE))
                .returns("{starting:true}. Follow with wait-for --world true.")
                .example("marionette world --name mytest")
                .build(),

            CommandSpec
                .of("tick-freeze", TIME, "Stop the world in singleplayer. GUIs and rendering keep running.")
                .returns("frozen:true and the world time it stopped at.")
                .example("marionette tick-freeze")
                .build(),
            CommandSpec.of("tick-unfreeze", TIME, "Let the world run again.")
                .returns("frozen:false.")
                .build(),
            CommandSpec.of("tick-step", TIME, "While frozen, run exactly N ticks and stop again.")
                .arg(integer("ticks", "Ticks to run.").def(1L).range(1, 72000))
                .arg(TIMEOUT_30)
                .returns("The integrated server's world time before and after.")
                .example("marionette tick-step --ticks 20")
                .build(),

            CommandSpec
                .of(
                    "dump-tooltips",
                    DUMP,
                    "Write the tooltip of every NEI item to a file. Needs an open container screen.")
                .arg(choice("mode", "hover uses the real mouse, one item per frame. nei calls NEI's tooltip path "
                    + "directly, which is much faster for a whole pack.", "hover", "nei").def("hover"))
                .arg(string("filter", "Only items whose registry name matches this regex."))
                .arg(integer("limit", "Stop after this many items.").range(1, 10000000))
                .arg(string("out", "Output file name, inside marionette/dumps."))
                .arg(integer("slot", "Slot to place items in for hover mode. Default is the first slot."))
                .arg(number("timeout", "Give up after this many seconds.").def(1800L))
                .returns("path, count, mode, and errors for items whose tooltip threw.")
                .example("marionette dump-tooltips --filter ^minecraft: --out vanilla.jsonl")
                .build(),
            CommandSpec
                .of(
                    "dump-recipes",
                    DUMP,
                    "Write recipes to a file: crafting, furnace, GregTech maps and NEI handlers. The game stalls while it runs.")
                .arg(choice("source", "Which recipes.", "all", "vanilla", "furnace", "gt", "nei").def("all"))
                .arg(string("out", "Output file name, inside marionette/dumps."))
                .arg(number("timeout", "Give up after this many seconds.").def(600L))
                .returns("path, count, rows per source, and problems for any GT map or NEI handler that threw.")
                .example("marionette dump-recipes --source gt --out gt.jsonl")
                .build(),
            CommandSpec.of("dump-ores", DUMP, "Write the ore dictionary to a file.")
                .arg(string("filter", "Only ore names matching this regex."))
                .arg(string("out", "Output file name, inside marionette/dumps."))
                .arg(number("timeout", "Give up after this many seconds.").def(120L))
                .returns("path and count.")
                .example("marionette dump-ores --filter ^ingot")
                .build(),
            CommandSpec
                .of(
                    "dump-config",
                    DUMP,
                    "Write every file in the config folder to a file, with each Forge .cfg setting as its own row.")
                .arg(string("filter", "Only config paths matching this regex."))
                .arg(string("out", "Output file name, inside marionette/dumps."))
                .arg(number("timeout", "Give up after this many seconds.").def(120L))
                .returns("path and count.")
                .example("marionette dump-config --filter gregtech")
                .build()));

    private static final Map<String, CommandSpec> BY_NAME = new LinkedHashMap<>();

    static {
        for (CommandSpec spec : ALL) {
            if (BY_NAME.put(spec.name, spec) != null) {
                throw new IllegalStateException("duplicate command " + spec.name);
            }
        }
    }

    private CommandTable() {}

    public static CommandSpec get(String name) {
        return BY_NAME.get(name);
    }

    /** Groups in table order. */
    public static List<String> groups() {
        List<String> groups = new ArrayList<>();
        for (CommandSpec spec : ALL) {
            if (!groups.contains(spec.group)) groups.add(spec.group);
        }
        return groups;
    }
}
