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
    public static final String WORLD = "World";
    public static final String GREGTECH = "GregTech";
    public static final String CODE = "Code";
    public static final String PROFILE = "Profile";
    public static final String DUMP = "Dump";

    private static final ArgSpec TIMEOUT_30 = number("timeout", "Give up after this many seconds.").def(30L);

    public static final List<CommandSpec> ALL = Collections.unmodifiableList(
        Arrays.asList(
            CommandSpec.of("hello", SESSION, "Check the connection and see which game is on the other end.")
                .returns(
                    "Mod, Minecraft and Java versions, game folder, input backend, whether the client thread is"
                        + " pumping, how long since its last frame, and its stack when it looks stuck.")
                .socketThread()
                .onDedicated()
                .example("marionette hello")
                .build(),
            CommandSpec.of(
                "launch",
                SESSION,
                "Start the game from a Gradle task and block until it has loaded. Fails straight away if the launch dies.")
                .arg(string("task", "Gradle task to run.").def("runClient"))
                .arg(string("command", "Run this shell command instead of Gradle. Needs --dir."))
                .arg(string("project", "Folder with gradlew in it. Default is the current folder."))
                .arg(string("world", "Also load or create this world and wait until you are in it."))
                .arg(string("server", "Also join this server, host or host:port, and wait until you are in."))
                .arg(bool("restart", "Stop a game already running in that folder first.").def(Boolean.FALSE))
                .arg(string("jvm", "Extra JVM arguments, such as -Duser.language=de."))
                .arg(number("timeout", "Give up after this many seconds. The game is left running.").def(600L))
                .atMostOneOf("world", "server")
                .returns(
                    "ready, seconds, gameDir, log and the hello reply. On failure, whether the process is alive, its exit code, the end of its log and the newest crash report.")
                .cliOnly()
                .example("marionette launch --task runFullPackClient --world mytest --restart")
                .build(),
            CommandSpec
                .of("stop", SESSION, "Quit the game and wait until it has gone. Kills it if it won't quit or answer.")
                .arg(number("timeout", "Seconds to wait before killing it.").def(30L))
                .returns("stopped, forced and seconds.")
                .cliOnly()
                .example("marionette stop")
                .build(),
            CommandSpec
                .of("quit", SESSION, "Close the game cleanly, through mc.shutdown() or the server's own shutdown.")
                .returns("{stopping:true}. The socket closes shortly after.")
                .onDedicated()
                .build(),

            CommandSpec.of("state", OBSERVE, "Snapshot of the client: screen, world, player, ticks, fps, event cursor.")
                .returns(
                    "Screen, world, player, what the crosshair is on, tick counters, fps and the event cursor. On a dedicated server: players and worlds.")
                .onDedicated()
                .example("marionette state")
                .build(),
            CommandSpec
                .of("threads", OBSERVE, "Show what the game's threads are doing. Still answers when the game is hung.")
                .arg(string("filter", "Only threads whose name matches this regex."))
                .arg(
                    integer("frames", "Most stack frames per thread.").def(20L)
                        .range(1, 500))
                .returns("count, and threads with name, state and stack, sorted by name.")
                .socketThread()
                .onDedicated()
                .example("marionette threads --filter \"Server thread\"")
                .build(),
            CommandSpec.of("inventory", OBSERVE, "The player's inventory, without needing a screen open.")
                .returns("hotbar slot, armor, and every occupied inventory slot.")
                .example("marionette inventory")
                .build(),
            CommandSpec.of("ui", OBSERVE, "Widgets of the open screen: buttons, text fields, container slots, lists.")
                .arg(bool("empty-slots", "Include empty container slots.").def(Boolean.FALSE))
                .returns(
                    "Screen class and size. Buttons and fields with GUI coordinates, slots with their contents, ModularUI widgets as well."
                        + " Scrolling lists (GuiSlot, like languages, worlds and servers) with size, selection, scroll and where each visible row is.")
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
                .arg(
                    integer("frames", "Frames to hover before giving up on a tooltip.").def(5L)
                        .range(1, 600))
                .exactlyOneOf("slot", "x")
                .returns("Lines with formatting codes, the same lines as plain text, and the hovered item.")
                .example("marionette tooltip --slot 9")
                .build(),
            CommandSpec
                .of("events", OBSERVE, "Read the event log from a cursor. Screen changes, chat, world changes, input.")
                .arg(integer("since", "Return events after this sequence number.").def(0L))
                .arg(
                    integer("limit", "Most events to return.").def(200L)
                        .range(1, 4096))
                .arg(string("type", "Only this event type."))
                .returns(
                    "events, next (pass as since to continue) and dropped (true when the ring buffer overran your"
                        + " cursor).")
                .example("marionette events --since 42")
                .build(),
            CommandSpec.of("logs", OBSERVE, "Tail a game log, or read the newest crash report.")
                .arg(choice("source", "Which log to read.", "latest", "fml", "crash").def("latest"))
                .arg(
                    integer("lines", "Most lines to return.").def(200L)
                        .range(1, 100000))
                .arg(string("grep", "Only lines matching this regex."))
                .returns(
                    "path, lines, total line count and the charset it was decoded with. When the game is gone the CLI"
                        + " reads the files itself and marks the reply offline:true.")
                .offline()
                .onDedicated()
                .example("marionette logs --source crash")
                .build(),
            CommandSpec.of(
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
                .arg(string("log", "Wait for a new log line matching this regex."))
                .arg(bool("log-from-start", "With log, also search what is already in the log.").def(Boolean.FALSE))
                .arg(integer("slot", "Container slot index for item."))
                .arg(integer("since", "Event cursor for event. Default is the current cursor."))
                .arg(TIMEOUT_30)
                .exactlyOneOf("ready", "screen", "world", "ticks", "event", "item", "log")
                .returns(
                    "matched:true, waitedMs and the screen now open. Fails with code timeout when the condition never held, and says which screen is open.")
                .onDedicated()
                .example("marionette wait-for --screen GuiInventory --timeout 10")
                .build(),
            CommandSpec
                .of("screenshot", OBSERVE, "Save a screenshot of the finished frame through the game's own path.")
                .arg(string("name", "File name without .png. Letters, digits, dot, dash and underscore."))
                .arg(bool("clean", "Hide the HUD and chat for this shot, like F1.").def(Boolean.FALSE))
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
            CommandSpec.of(
                "click-at",
                ACT,
                "Click a GUI point with a real mouse event. For buttons, NEI panels and lists. The button stays down for a tick, as a real one does.")
                .arg(integer("x", "GUI x, as listed by ui.").required())
                .arg(integer("y", "GUI y, as listed by ui.").required())
                .arg(choice("button", "Mouse button.", "left", "right", "middle").def("left"))
                .arg(bool("shift", "Hold shift during the click.").def(Boolean.FALSE))
                .arg(
                    bool("double", "Double click, which joins a server or opens a world in a list.").def(Boolean.FALSE))
                .arg(
                    integer("settle-ticks", "Client ticks to wait afterwards.").def(2L)
                        .range(0, 400))
                .returns("The screen before and after.")
                .example("marionette click-at --x 200 --y 120")
                .build(),
            CommandSpec.of(
                "click-list",
                ACT,
                "Click a row of a scrolling list (GuiSlot) by index with a real mouse click, scrolling it into view first.")
                .arg(
                    integer("index", "Row, as listed by ui under lists.").required()
                        .range(0, 1000000))
                .arg(
                    integer("list", "Which list when the screen has more than one.").def(0L)
                        .range(0, 20))
                .arg(bool("double", "Double click, which joins a server or opens a world.").def(Boolean.FALSE))
                .arg(
                    integer("settle-ticks", "Client ticks to wait afterwards.").def(2L)
                        .range(0, 400))
                .returns(
                    "The row, where it clicked, the selected row before and after, and the screen before and after.")
                .example("marionette click-list --index 3")
                .build(),
            CommandSpec.of(
                "scroll",
                ACT,
                "Turn the mouse wheel with real events. Scrolls lists, NEI and chat, or the hotbar with no screen open.")
                .arg(
                    integer("amount", "Notches, positive scrolls up (away from you), negative down.").required()
                        .range(-200, 200))
                .arg(integer("x", "GUI x to scroll at, with y. Default is where the mouse is."))
                .arg(integer("y", "GUI y to scroll at, with x."))
                .arg(
                    integer("settle-ticks", "Client ticks to wait afterwards.").def(2L)
                        .range(0, 400))
                .returns(
                    "The screen, the hotbar slot before and after with no screen, and each list's scroll before and after.")
                .example("marionette scroll --amount -3 --x 200 --y 100")
                .build(),
            CommandSpec.of("key", ACT, "Press a key with a real keyboard event. KeyBindings and GUIs see it normally.")
                .arg(string("key", "LWJGL key name such as E, ESCAPE or RETURN.").required())
                .arg(
                    integer("hold-ticks", "Client ticks to hold it down.").def(1L)
                        .range(1, 1200))
                .returns("key, code and the screen afterwards.")
                .example("marionette key --key E")
                .build(),
            CommandSpec.of("type", ACT, "Type text with real keyboard events, into whatever has focus.")
                .arg(string("text", "ASCII letters, digits, space and common punctuation.").required())
                .returns("typed count.")
                .example("marionette type --text iron")
                .build(),
            CommandSpec
                .of("chat-click", ACT, "Click a piece of chat text with a real mouse event, the way a player would.")
                .arg(string("text", "Regex on the clickable chat text.").required())
                .arg(
                    integer("nth", "Which match to click, 0 is the newest.").def(0L)
                        .range(0, 1000))
                .arg(choice("button", "Mouse button.", "left", "right", "middle").def("left"))
                .arg(
                    integer("settle-ticks", "Client ticks to wait afterwards.").def(2L)
                        .range(0, 200))
                .returns(
                    "The text, its click action and value if vanilla can see one, where it clicked, and the screen before and after. Leaves chat open, as a real click does.")
                .example("marionette chat-click --text \"-605\"")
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
            CommandSpec
                .of("use", ACT, "Right click in the world with a real mouse event. Places blocks, opens machines.")
                .arg(
                    integer("ticks", "Client ticks to hold the button.").def(1L)
                        .range(1, 12000))
                .returns("What the crosshair was on and the screen afterwards.")
                .example("marionette use")
                .build(),
            CommandSpec
                .of("attack", ACT, "Left click in the world with a real mouse event, held long enough to break things.")
                .arg(
                    integer("ticks", "Client ticks to hold the button.").def(1L)
                        .range(1, 12000))
                .returns("What the crosshair was on before and after.")
                .example("marionette attack --ticks 40")
                .build(),
            CommandSpec.of("chat", ACT, "Send a chat message or /command as the player would.")
                .arg(string("text", "Message, or a command with its leading slash.").required())
                .arg(
                    integer("reply-ticks", "Client ticks to collect the answer for.").def(3L)
                        .range(0, 200))
                .returns("{sent:true} and replies, the chat lines that arrived in those ticks.")
                .example("marionette chat --text \"/give @p minecraft:stone 64\"")
                .build(),
            CommandSpec.of("world", ACT, "Create or load a singleplayer world from the main menu.")
                .arg(string("name", "Save folder name. Letters, digits, dash and underscore.").def("marionette-test"))
                .arg(integer("seed", "World seed.").def(1L))
                .arg(
                    choice(
                        "mode",
                        "Game mode. Survival by default, creative redirects the inventory screen.",
                        "survival",
                        "creative").def("survival"))
                .arg(bool("flat", "Superflat world.").def(Boolean.TRUE))
                .arg(bool("cheats", "Allow commands, needed for /give.").def(Boolean.TRUE))
                .returns("{starting:true}. Follow with wait-for --world true.")
                .example("marionette world --name mytest")
                .build(),
            CommandSpec.of(
                "connect",
                ACT,
                "Join a multiplayer server from the menus, the same way Direct Connect does, and wait until in the world.")
                .arg(string("address", "host or host:port.").required())
                .arg(number("timeout", "Give up after this many seconds.").def(120L))
                .returns(
                    "connected, address, seconds and the screen. Fails with code disconnected and the server's reason when it won't let you in.")
                .example("marionette connect --address localhost:25565")
                .build(),
            CommandSpec
                .of(
                    "language",
                    ACT,
                    "Switch the game's language and reload resources, the same as picking it in the language screen.")
                .arg(string("code", "Language code such as ru_RU or zh_CN. Leave out to list them."))
                .arg(number("timeout", "Give up after this many seconds, a full pack reload is slow.").def(600L))
                .returns(
                    "current, previous, unicode, bidirectional and seconds the reload took. Without code: current and every available language.")
                .example("marionette language --code ru_RU")
                .build(),

            CommandSpec.of("tick-freeze", TIME, "Stop the world in singleplayer. GUIs and rendering keep running.")
                .returns("frozen:true and the world time it stopped at.")
                .example("marionette tick-freeze")
                .build(),
            CommandSpec.of("tick-unfreeze", TIME, "Let the world run again.")
                .returns("frozen:false.")
                .build(),
            CommandSpec.of("tick-step", TIME, "While frozen, run exactly N ticks and stop again.")
                .arg(
                    integer("ticks", "Ticks to run.").def(1L)
                        .range(1, 72000))
                .arg(TIMEOUT_30)
                .returns("The integrated server's world time before and after.")
                .example("marionette tick-step --ticks 20")
                .build(),
            CommandSpec
                .of(
                    "tick-warp",
                    TIME,
                    "Run the server faster than 20 ticks a second by adding whole extra ticks after each real one, FML tick events included, so AE2, conduits and gates keep their timing relative to tile entities.")
                .arg(
                    integer("speed", "Ticks per real tick. 1 is normal, 0 runs as many as fit in each real tick.")
                        .range(0, 1000))
                .returns(
                    "speed, ticksPerSecond actually reached, extraTicksRun and msPerExtraTick. Without --speed it only reports.")
                .onDedicated()
                .example("marionette tick-warp --speed 0")
                .build(),

            CommandSpec
                .of(
                    "command",
                    WORLD,
                    "Run a server command as the console and get its output back directly. No player needed.")
                .arg(string("text", "Command, with or without the leading slash.").required())
                .returns(
                    "result (0 means it failed or doesn't exist) and output, the lines it printed. A warning when op or deop would pick the wrong UUID on an offline server.")
                .onDedicated()
                .example("marionette command --text \"/setblock 10 4 10 minecraft:stone\"")
                .build(),
            CommandSpec.of(
                "op",
                WORLD,
                "Op or deop a player with the UUID they really join with, which on an offline server is not the one vanilla op looks up.")
                .arg(string("player", "Player name.").required())
                .arg(bool("remove", "Deop instead.").def(Boolean.FALSE))
                .arg(number("timeout", "Wait this many seconds for the player to join first. 0 does it now.").def(0L))
                .returns(
                    "player, uuid, online, onlineMode, op, and removed, older entries for that name with another UUID.")
                .onDedicated()
                .example("marionette op --player Developer --timeout 120")
                .build(),
            CommandSpec.of(
                "block",
                WORLD,
                "Read a block and its tile entity from the server, and in a client compare it with what the client has.")
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(bool("nbt", "Include tile entity NBT.").def(Boolean.TRUE))
                .returns(
                    "block, meta, tile class, nbt, a gt summary when it's a GT machine and parts for a multipart, with ProjectRed wires and gates decoded: colour, signal or bundled channels, connections as directions, gate type, front and which inputs and outputs are on. In a client also client and sync, the NBT keys that differ between the two sides.")
                .onDedicated()
                .example("marionette block --x 10 --y 4 --z 10")
                .build(),
            CommandSpec.of("scan", WORLD, "Count the blocks in a cube and list its tile entities. Doesn't load chunks.")
                .arg(integer("x", "Centre x. Default is the player."))
                .arg(integer("y", "Centre y."))
                .arg(integer("z", "Centre z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(
                    integer("radius", "Half the side of the cube.").def(8L)
                        .range(0, 64))
                .arg(
                    integer("limit", "Most block types and most tile entities to list.").def(60L)
                        .range(1, 2000))
                .returns("counts by block@meta, tiles with positions, and how many columns were in unloaded chunks.")
                .onDedicated()
                .example("marionette scan --radius 16")
                .build(),
            CommandSpec
                .of(
                    "peek",
                    WORLD,
                    "Read any field or call a getter on a live object by path. Replaces writing a one-off probe class.")
                .arg(
                    string(
                        "path",
                        "Dotted path such as mMetaTileEntity.mEfficiency, list[0] or getStackInSlot(1). Empty shows the root."))
                .arg(
                    choice(
                        "root",
                        "Where the path starts.",
                        "tile",
                        "world",
                        "server",
                        "player",
                        "mc",
                        "screen",
                        "class").def("tile"))
                .arg(string("class", "For root class, the class whose static members to read."))
                .arg(choice("side", "Which thread and world to read.", "server", "client").def("server"))
                .arg(
                    integer("depth", "How many levels of object fields to expand.").def(1L)
                        .range(0, 4))
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .returns(
                    "value and its class. In the pack vanilla members have SRG names like field_71439_g, mod members keep theirs.")
                .onDedicated()
                .example("marionette peek --path mMetaTileEntity.mEfficiency")
                .build(),
            CommandSpec
                .of(
                    "use-item",
                    WORLD,
                    "Right-click a block face with an item as a fake player on the server. Places multiparts like ProjectRed wires and gates, and anything else with its own placement logic, with no player in the world.")
                .arg(string("item", "Item as modid:name or modid:name@meta, as items prints it.").required())
                .arg(integer("x", "Clicked block x.").required())
                .arg(integer("y", "Clicked block y.").required())
                .arg(integer("z", "Clicked block z.").required())
                .arg(choice("side", "Face clicked. A wire on the floor is placed by clicking the up face of the block under it.", "down", "up", "north", "south", "west", "east").def("up"))
                .arg(number("yaw", "Player yaw in degrees, for placement that follows the player's facing. 0 faces south.").def(0L))
                .arg(number("pitch", "Player pitch in degrees.").def(0L))
                .arg(bool("sneak", "Sneak, so the clicked block isn't activated first.").def(Boolean.FALSE))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .returns("used, consumed, the clicked block and placedAt, the block next to the clicked face, with block, meta and tile class.")
                .onDedicated()
                .example("marionette use-item --item ProjRed|Transmission:projectred.transmission.wire@9 --x 47 --y 95 --z 16 --dim 180")
                .build(),
            CommandSpec
                .of(
                    "redstone",
                    WORLD,
                    "Redstone power at a block as machines and conduits see it: what reaches it from each side and what it gives out. With a second corner, every powered block in the box.")
                .arg(integer("x", "Block x, or one corner.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("x2", "Opposite corner x, to list every powered block in a box."))
                .arg(integer("y2", "Opposite corner y."))
                .arg(integer("z2", "Opposite corner z."))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .returns(
                    "For a block: powered, power (strongest input), strongPower, inputs per side with the block it comes from, and outputs per side. For a box: powered blocks with their power.")
                .onDedicated()
                .example("marionette redstone --x 28 --y 92 --z 11 --dim 180")
                .build(),
            CommandSpec.of("inv", WORLD, "List the slots of any tile entity's inventory, NBT included.")
                .arg(integer("x", "Block x.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .arg(integer("from", "First slot to list."))
                .arg(integer("to", "Last slot to list."))
                .arg(bool("all", "Include empty slots.").def(Boolean.FALSE))
                .arg(choice("side", "Also list the slots open from this side.", "down", "up", "north", "south", "west", "east"))
                .returns("tile, size, stackLimit, filled, and slots with their item, count and NBT. sideSlots with --side.")
                .onDedicated()
                .example("marionette inv --x 28 --y 92 --z 9 --dim 180")
                .build(),
            CommandSpec
                .of(
                    "inv-set",
                    WORLD,
                    "Put an exact stack, NBT included, in one slot of any tile entity's inventory, or empty it. Resets a machine between test runs without a player.")
                .arg(integer("x", "Block x.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("slot", "Slot number, as inv lists them.").required())
                .arg(string("item", "Item as modid:name or modid:name@meta."))
                .arg(integer("count", "Stack size. The inventory's own limit is not applied.").def(1L).range(1, 1000000))
                .arg(string("nbt", "Tag as /give writes it, such as {heat:0}."))
                .arg(bool("clear", "Empty the slot."))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .exactlyOneOf("item", "clear")
                .returns("slot, before and after.")
                .onDedicated()
                .example("marionette inv-set --x 28 --y 92 --z 9 --dim 180 --slot 0 --item gregtech:gt.540k_Space_Coolantcell --nbt {heat:0}")
                .build(),
            CommandSpec
                .of(
                    "watch",
                    WORLD,
                    "Record a value every server tick and write a line only when it changes, to read a race between machines tick by tick afterwards. Lines are: server tick, watch name, value. Keeps going through tick-warp's extra ticks.")
                .arg(string("path", "What to record, a peek path from the root, such as heat or getStackInSlot(4). Empty records the root itself."))
                .arg(bool("power", "Record the redstone power at x y z instead of a path.").def(Boolean.FALSE))
                .arg(choice("root", "Where the path starts, as in peek.", "tile", "world", "server", "player", "class").def("tile"))
                .arg(string("class", "For root class, the class whose static members to read."))
                .arg(integer("x", "Block x for root tile or power."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .arg(string("name", "Name in the log and for --stop. Default w1, w2 and so on. Reusing a name replaces that watch."))
                .arg(integer("depth", "How deep to expand an object value, as in peek.").def(0L).range(0, 4))
                .arg(integer("every", "Only look every this many ticks.").def(1L).range(1, 72000))
                .arg(string("file", "Log file, relative to the game folder.").def("marionette/watch.log"))
                .arg(integer("max-lines", "Stop writing after this many lines.").def(200000L).range(1, 100000000))
                .arg(bool("stop", "Stop the watch called --name, or every watch.").def(Boolean.FALSE))
                .returns(
                    "Adding: name, file and the first value. --stop: what stopped with its line counts. Neither path nor power: every running watch.")
                .onDedicated()
                .example("marionette watch --name heat --dim 180 --x 28 --y 92 --z 9 --path heat")
                .build(),
            CommandSpec
                .of(
                    "snapshot",
                    WORLD,
                    "Save a box of blocks and tile entities to a file, to put back with restore. Without a name, lists the saved ones.")
                .arg(string("name", "Snapshot name, letters, digits, dot, dash and underscore."))
                .arg(integer("x", "One corner's x."))
                .arg(integer("y", "One corner's y."))
                .arg(integer("z", "One corner's z."))
                .arg(integer("x2", "The opposite corner's x."))
                .arg(integer("y2", "The opposite corner's y."))
                .arg(integer("z2", "The opposite corner's z."))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .returns("name, file, dim, from, to, volume, blocks (not air), tiles and bytes. Without a name: dir and snapshots.")
                .onDedicated()
                .example("marionette snapshot --name gates --dim 180 --x 26 --y 90 --z 3 --x2 48 --y2 101 --z2 20")
                .build(),
            CommandSpec
                .of(
                    "restore",
                    WORLD,
                    "Put a snapshot back: every block, its meta and its tile entity, multipart tiles included. Blocks that hang off a neighbour are placed again until they stay, without dropping items. Neighbours are updated at the end and again two ticks later, once tile entities have set themselves up, and the reply waits for that. Entities are not touched.")
                .arg(string("name", "Snapshot name.").required())
                .arg(integer("x", "Put it here instead, lowest corner x."))
                .arg(integer("y", "Lowest corner y."))
                .arg(integer("z", "Lowest corner z."))
                .arg(integer("dim", "Dimension. Default is the one it was saved in."))
                .returns("name, dim, from, to, blocksChanged, tilesRestored, and tilesFailed, missingBlocks or blocksThatWouldNotStay when something couldn't go back.")
                .onDedicated()
                .example("marionette restore --name gates")
                .build(),
            CommandSpec.of("items", WORLD, "Find items by display name or registry id, including every GT meta item.")
                .arg(string("search", "Regex on the display name, case insensitive."))
                .arg(string("id", "Regex on the registry name."))
                .arg(
                    integer("limit", "Most items to return.").def(30L)
                        .range(1, 2000))
                .atMostOneOf("search", "id")
                .returns("key (id@meta, which is what recipes matches on), id, meta and name.")
                .example("marionette items --search \"Electric Piston\"")
                .build(),
            CommandSpec.of("recipes", WORLD, "Look recipes up in the live game and return them directly.")
                .arg(string("output", "Regex on the outputs, matched against id@meta and fluid names."))
                .arg(string("input", "Regex on the inputs."))
                .arg(string("map", "Regex on the GT recipe map name."))
                .arg(
                    choice(
                        "source",
                        "Which recipes. fast is everything except NEI's handlers.",
                        "fast",
                        "all",
                        "vanilla",
                        "furnace",
                        "gt",
                        "nei").def("fast"))
                .arg(
                    integer("limit", "Most recipes to return.").def(30L)
                        .range(1, 2000))
                .returns("recipes, matched (the total before limit) and problems.")
                .onDedicated()
                .example("marionette recipes --output gt.metaitem.01@32642")
                .build(),
            CommandSpec.of(
                "gt-machine",
                GREGTECH,
                "Everything about a GT machine: scanner text, power, progress, why it isn't running, and for a multiblock its structure errors and hatches.")
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(bool("check", "Force a structure check first.").def(Boolean.FALSE))
                .returns(
                    "class, name, power and progress, scanner lines, and for a multiblock formed, structureErrors, checkRecipeResult, efficiency, maintenance and hatches with their contents.")
                .onDedicated()
                .example("marionette gt-machine --check")
                .build(),
            CommandSpec.of(
                "gt-build",
                GREGTECH,
                "Build a GT multiblock's casings around its controller through StructureLib, the same as a creative hologram projector.")
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(
                    integer("size", "Stack size given to the projector, which sets tier or length on most machines.")
                        .def(1L)
                        .range(1, 64))
                .returns(
                    "formed and structureErrors after a forced check. Hatches are not placed, use gt-place for those.")
                .onDedicated()
                .example("marionette gt-build")
                .build(),
            CommandSpec.of(
                "gt-place",
                GREGTECH,
                "Place a GT machine or hatch at a position through the item's own placement code, replacing what's there.")
                .arg(integer("id", "MetaTileEntity id, the meta of gregtech:gt.blockmachines.").required())
                .arg(integer("x", "Block x.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(integer("facing", "Front facing, 0 down, 1 up, 2 north, 3 south, 4 west, 5 east.").range(0, 5))
                .returns("placed, the block and the machine's class and name.")
                .onDedicated()
                .example("marionette gt-place --id 301 --x 10 --y 4 --z 10 --facing 2")
                .build(),
            CommandSpec.of(
                "gt-feed",
                GREGTECH,
                "Give a GT machine power, items, fluid or maintenance, and optionally wait for a recipe to run. Items and fluid go in the way a conveyor or pipe would, so the machine can refuse them.")
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(bool("power", "Fill its energy buffer, or the energy hatches on a multiblock.").def(Boolean.FALSE))
                .arg(string("item", "Item to put in, modid:name or modid:name@meta, as items prints it."))
                .arg(
                    integer("count", "How many of the item.").def(1L)
                        .range(1, 4096))
                .arg(string("fluid", "Fluid name to pump in."))
                .arg(
                    integer("amount", "Millibuckets of the fluid.").def(1000L)
                        .range(1, Integer.MAX_VALUE))
                .arg(bool("fix", "Clear every maintenance problem on a multiblock.").def(Boolean.FALSE))
                .arg(bool("run", "Keep it powered and wait for one recipe to start and finish.").def(Boolean.FALSE))
                .arg(TIMEOUT_30)
                .returns(
                    "What went in (item inserted, fluid filled, power), inventory, the same machine view as gt-machine, and with run: started, finished, recipeTicks and ticksWaited.")
                .onDedicated()
                .example("marionette gt-feed --x 10 --y 4 --z 10 --item minecraft:cobblestone --run")
                .build(),
            CommandSpec.of("mods", CODE, "List the loaded mods with versions and jars.")
                .arg(string("filter", "Only mods whose id or name matches this regex."))
                .returns("count and mods with modid, name, version and jar.")
                .onDedicated()
                .example("marionette mods --filter gregtech")
                .build(),
            CommandSpec.of(
                "class-info",
                CODE,
                "Show a class as it really is at runtime, mixins included, and which jar it came from. Replaces javap on pack jars.")
                .arg(string("name", "Fully qualified class name.").required())
                .arg(string("member", "Only members whose name matches this regex."))
                .arg(bool("inherited", "Include members from superclasses.").def(Boolean.FALSE))
                .arg(
                    integer("limit", "Most members to return.").def(300L)
                        .range(1, 5000))
                .returns("jar, superclass chain, interfaces, fields and methods.")
                .onDedicated()
                .example("marionette class-info --name gregtech.api.util.GTRecipe --member ^m")
                .build(),
            CommandSpec.of(
                "perf",
                PROFILE,
                "Measure the running game for a few seconds: frame times, server tick times, GC, allocation and what's loaded.")
                .arg(number("seconds", "How long to measure.").def(5L))
                .returns(
                    "frames with fps and percentile ms, server mspt and tps, gc, allocation rate, heap, and the top entity and tile entity classes.")
                .onDedicated()
                .example("marionette perf --seconds 10")
                .build(),
            CommandSpec
                .of(
                    "profile",
                    PROFILE,
                    "Run a JFR recording and return the hottest methods. The file is kept for anything deeper.")
                .arg(number("seconds", "How long to record.").def(15L))
                .arg(
                    string(
                        "thread",
                        "Only samples from this thread. Default is the main game thread, use all for every thread."))
                .arg(
                    integer("top", "How many methods to list.").def(25L)
                        .range(1, 500))
                .arg(number("timeout", "Give up after this many seconds, counting parsing the file.").def(180L))
                .returns(
                    "path to the .jfr, samples, self (hottest top frames) and inclusive (methods anywhere on the stack).")
                .onDedicated()
                .example("marionette profile --seconds 20")
                .build(),
            CommandSpec
                .of(
                    "dump-tooltips",
                    DUMP,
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
                DUMP,
                "Write recipes to a file: crafting, furnace, GregTech maps and NEI handlers. The game stalls while it runs.")
                .arg(choice("source", "Which recipes.", "all", "vanilla", "furnace", "gt", "nei").def("all"))
                .arg(string("out", "Output file name, inside marionette/dumps."))
                .arg(number("timeout", "Give up after this many seconds.").def(600L))
                .returns("path, count, rows per source, and problems for any GT map or NEI handler that threw.")
                .onDedicated()
                .example("marionette dump-recipes --source gt --out gt.jsonl")
                .build(),
            CommandSpec.of("dump-ores", DUMP, "Write the ore dictionary to a file.")
                .arg(string("filter", "Only ore names matching this regex."))
                .arg(string("out", "Output file name, inside marionette/dumps."))
                .arg(number("timeout", "Give up after this many seconds.").def(120L))
                .returns("path and count.")
                .onDedicated()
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
                .onDedicated()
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

    /**
     * How long a command says it will take, beyond the default wait for a reply. perf and profile run for seconds,
     * others
     * have a timeout.
     */
    public static long ownWaitMs(Map<String, Object> args) {
        long wait = 0;
        for (String name : new String[] { "timeout", "seconds" }) {
            Object value = args.get(name);
            if (value instanceof Number) wait = Math.max(wait, (long) (((Number) value).doubleValue() * 1000));
        }
        return wait;
    }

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
