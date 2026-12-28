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
    public static final String RENDER = "Render";
    public static final String QUESTS = "Quests";

    private static final ArgSpec TIMEOUT_30 = number("timeout", "Give up after this many seconds.").def(30L);

    private static final ArgSpec EXPECT_SCREEN = string(
        "expect-screen",
        "After the click, wait for this screen to open, as wait-for --screen takes it (none for a screen to close). Fails"
            + " with screen_not_opened when it doesn't, or problem_logged when something threw meanwhile.");
    private static final ArgSpec SYNC = bool(
        "sync",
        "Then wait as the sync command does, until the server has handled it and its answers are in. Adds sync to the"
            + " reply, the screen open by then, and problem when an exception was logged in this game meanwhile.")
                .def(Boolean.FALSE);
    private static final ArgSpec SETTLE = bool(
        "settle",
        "First wait for the server and client to catch up, when something changed since they last did (a command, a"
            + " click, or anything at all on a dedicated server). About 0.2s. Without it a click straight after placing a"
            + " block can miss it, or be ignored by a GT machine that hasn't ticked yet, and nothing says so. Skipped"
            + " while the world is frozen.").def(Boolean.TRUE);
    private static final ArgSpec ROOT_PLAYER = string(
        "player",
        "With root player on the server, which one. Default is you, or the only player on a server.");
    private static final ArgSpec SCREEN_TICKS = integer("screen-ticks", "Client ticks to wait for --expect-screen.")
        .def(100L)
        .range(1, 2400);

    private static ArgSpec[] clickTarget(String verb) {
        return new ArgSpec[] {
            integer(
                "x",
                "Block x to " + verb
                    + ", with y and z. The crosshair is put on it and checked with the game's own raytrace before"
                    + " anything is pressed, and nothing is pressed when it lands elsewhere (wrong_target, with what it"
                    + " hit, the distance and reach)."),
            integer("y", "Block y, with x and z."), integer("z", "Block z, with x and y."),
            string(
                "side",
                "Face to " + verb + ": down, up, north, south, west, east or 0 to 5. Default is any face you can see."),
            bool(
                "move",
                "When the block can't be clicked from here (out of reach, behind something, or the face points away),"
                    + " teleport to a free spot in front of the face first, flying if you can. Singleplayer only.")
                        .def(Boolean.FALSE) };
    }

    private static final ArgSpec QUEST_ARG = string(
        "quest",
        "Quest id as Copy Quest ID gives it (the == is optional), an old number id, or the exact name.").required();
    private static final ArgSpec QUEST_SAVE = bool("save", "Run quest-save afterwards.").def(Boolean.FALSE);
    /**
     * Where the world ends. Past it the client's collision walks every chunk on the way, and a tp to 1e300 froze the
     * game for good.
     */
    static final long WORLD_EDGE = 30_000_000L;
    /** Far beyond any build height, still small enough to fall from. */
    static final long WORLD_HEIGHT = 1_000_000L;
    private static final ArgSpec QUEST_TIMEOUT = number("timeout", "Give up after this many seconds.").def(120L);

    /** The changes quest-edit and quest-create both take. */
    private static CommandSpec.Builder questEdit(CommandSpec.Builder b) {
        return b.arg(string("desc", "New description. \\n in it becomes a new line."))
            .arg(string("desc-file", "Read the new description from this UTF-8 file instead.").localPath())
            .arg(string("icon", "Icon item, modid:name@meta as items prints it."))
            .arg(
                string(
                    "props",
                    "JSON object of quest properties to set, such as {\"isMain\":true,\"visibility\":\"ALWAYS\"}. A"
                        + " property keeps the type it already has."))
            .arg(string("prereq-add", "Quests to add as prerequisites, ids or exact names, comma separated."))
            .arg(choice("prereq-type", "How prereq-add's lines show.", "normal", "implicit", "hidden"))
            .arg(string("prereq-remove", "Prerequisites to take out, comma separated."))
            .arg(string("task-add", "Add a task of this type, such as bq_standard:retrieval."))
            .arg(
                string(
                    "task-items",
                    "The added task's items, comma separated: modid:name@meta*count, ore:name*count, and {nbt} after the"
                        + " meta for a tag. @* is any meta."))
            .arg(string("task-remove", "Task indexes to take out, comma separated, as quest lists them."))
            .arg(string("reward-add", "Add a reward of this type, such as bq_standard:item or bq_standard:choice."))
            .arg(string("reward-items", "The added reward's items, written like task-items."))
            .arg(string("reward-remove", "Reward indexes to take out, comma separated."))
            .arg(
                string(
                    "patch",
                    "JSON merged into the quest's file form, keys with or without their :type suffix. null takes a key"
                        + " out and a list is patched by index, such as {\"tasks\":{\"0\":{\"consume\":1}}}."));
    }

    public static final List<CommandSpec> ALL = Collections.unmodifiableList(
        Arrays.asList(
            CommandSpec.of(
                "version",
                SESSION,
                "Which Marionette this CLI is. bin/marionette runs the release built from master's last commit that"
                    + " built and passed its tests (scripts/release.py, started by the git hooks after every commit),"
                    + " bin/marionette-dev the working tree's build/cli. Needs no game.")
                .returns(
                    "cli (the jar), release, commit, subject and built, or release null with a note for a working tree"
                        + " build. master is master's commit now and upToDate whether this release is it, and when it"
                        + " isn't, current (a newer release the next call runs), failed (master's commit didn't build,"
                        + " with its log) or building, and a hint.")
                .cliOnly()
                .example("marionette version")
                .build(),
            CommandSpec.of("hello", SESSION, "Check the connection and see which game is on the other end.")
                .returns(
                    "Mod, Minecraft and Java versions, game folder, input backend, whether the client thread is"
                        + " pumping, how long since its last frame, and its stack when it looks stuck. label is what"
                        + " Marionette put in the title bar, trouble the death, crash or error screen open now (see"
                        + " monitor). idle says how long nothing has used the game and when it closes because of that,"
                        + " see keep, and a server adds players.")
                .socketThread()
                .onDedicated()
                .example("marionette hello")
                .build(),
            CommandSpec.of(
                "launch",
                SESSION,
                "Start the game from a Gradle task and block until it has loaded. Fails straight away if the launch dies. FML's missing blocks/items screen and other startup questions get answered yes (pass --jvm -Dfml.queryResult=cancel for no).")
                .arg(string("task", "Gradle task to run.").def("runClient"))
                .arg(string("command", "Run this shell command instead of Gradle. Needs --dir."))
                .arg(
                    string(
                        "gradle-args",
                        "More Gradle arguments, space separated. To test another repo's mod in this repo's Java 17 pack:"
                            + " --task runFullPackClient17 --gradle-args -PfullPack.extraMods=../GT5-Unofficial/build/libs/gregtech.jar"))
                .arg(string("project", "Folder with gradlew in it. Default is the current folder."))
                .arg(
                    string(
                        "world",
                        "Also load or create this world and wait until you are in it, then make the player safe (see"
                            + " safe) unless --safe false."))
                .arg(
                    bool(
                        "safe",
                        "With --world, run safe once in the world: creative, flying, peaceful, no mob spawning and no"
                            + " hostile mob near. false for a test that needs survival or mobs.").def(Boolean.TRUE))
                .arg(
                    bool(
                        "sound",
                        "Keep the game's sound on. By default it starts muted, saved in options.txt as well, and hello"
                            + " says muted.").def(Boolean.FALSE))
                .arg(
                    string(
                        "server-args",
                        "Arguments for a dedicated server itself, space separated, such as --port 25566 or --world bench"
                            + " for a world of its own. A later --replay keeps them."))
                .arg(string("server", "Also join this server, host or host:port, and wait until you are in."))
                .arg(bool("restart", "Stop a game already running in that folder first.").def(Boolean.FALSE))
                .arg(
                    string(
                        "keep",
                        "Hold the game open for this long whether anything uses it or not, such as 3h, see keep. For a"
                            + " long test nobody sends commands to. Without it an idle game closes itself."))
                .arg(
                    string(
                        "jvm",
                        "Extra JVM arguments for this launch, such as -Duser.language=de. A later --replay leaves them out."))
                .arg(
                    string(
                        "without-mod",
                        "Modids, comma separated, whose jars in mods/ sit out this run. They go back on stop or the next launch."
                            + " Refused while another game loads from the same mods/, see mods-in-use."))
                .arg(
                    string(
                        "with-mod",
                        "With replay: jars, comma separated, to load this run in place of the pack's own jars of the same"
                            + " mods, to compare a fix with what the pack ships. The pack's go back on stop or the next"
                            + " launch. Refused while another game loads from the same mods/. A change to method bodies"
                            + " alone is quicker with hotswap --from. For a server and a client, launch each with it."))
                .arg(
                    string(
                        "renderdoc",
                        "Load RenderDoc into the game before its window opens, so capture-frame works. Path to renderdoc.dll or"
                            + " librenderdoc.so, or true for the usual install folder."))
                .arg(
                    bool(
                        "input-lock",
                        "Lock the real mouse and keyboard out from the first frame, see input-lock. false leaves them working.")
                            .def(Boolean.TRUE))
                .arg(
                    string(
                        "label",
                        "Put this in the window's title bar from the moment the mod loads, so you can tell whose game"
                            + " it is. Under an agent session it is Claude: and the session's name when left out, with the"
                            + " instance or username after it. See window-title."))
                .arg(
                    bool(
                        "install",
                        "Put the Marionette jar that goes with this CLI in the game's mods/ first (its release's for"
                            + " bin/marionette, the newest in build/libs for bin/marionette-dev), -dev for a dev run and"
                            + " reobfuscated for a full pack, and take any other Marionette jar out of mods/ and"
                            + " mods/1.7.10/, whatever it's"
                            + " called, so two can't load as duplicates. Leaves an identical jar alone,"
                            + " and is refused when it would change mods/ while another game loads from it. Needed the first"
                            + " time in another repo's dev run, which launch refuses with no_marionette without it.")
                                .def(Boolean.FALSE))
                .arg(
                    bool(
                        "structural",
                        "Start the JVM so hotswap takes more than method bodies: new private methods on Java 13+, and any"
                            + " change at all on a JetBrains Runtime (see java). Harmless on Java 8, which takes new private"
                            + " static methods anyway.").def(Boolean.FALSE))
                .arg(
                    bool(
                        "replay",
                        "Start the game from the command it recorded on its last launch, skipping Gradle and any build."
                            + " The newest record among the folder and its --instance and --username folders, with any"
                            + " jar from a project's build/libs swapped for the newest build of the same mod there.")
                                .def(Boolean.FALSE))
                .arg(
                    string(
                        "username",
                        "Start a second player under this name: the recorded command, as them, in a game folder of their"
                            + " own next to this one that shares its mods and config. Aim at it with @client:<name>."))
                .arg(
                    string(
                        "instance",
                        "Start another game in a folder of its own next to the usual one, sharing its mods and config,"
                            + " so two sessions can each drive a game. Built and started through Gradle like a plain"
                            + " launch, or from the recorded command with replay. Aim at it with the target in the reply,"
                            + " @client:<name> for a client."))
                .arg(
                    string(
                        "java",
                        "Replay on this JVM: a JDK folder, its java, or jbr for a JetBrains Runtime of the same Java"
                            + " version from ~/.gradle/jdks. With structural that takes any class change."))
                .arg(number("timeout", "Give up after this many seconds. The game is left running.").def(600L))
                .atMostOneOf("world", "server")
                .returns(
                    "ready, seconds and usualSeconds (how long it has taken here before), gameDir, log, logCursor (pass to"
                        + " logs --problems --cursor to see only what goes wrong from now on) and the hello reply, whose"
                        + " label is what the game put in its title bar."
                        + " withMods with with-mod (jar, what it replaced, and the modids and versions loaded from it),"
                        + " withoutMods when jars were set aside, installed with install, selfJar when this repo's full"
                        + " pack got the release's own mod jar (-PfullPack.selfJar) rather than building the working"
                        + " tree, redefinition with structural,"
                        + " replayed (the java it ran), replayRecord (the record it started from) and newerBuilds (jars"
                        + " swapped for newer builds), and instance and target for a second player or instance. On"
                        + " failure, other_session when another session's game is there, else whether the process is"
                        + " alive, its exit code, the end of its log, the newest crash report and usualSeconds. Under"
                        + " Claude Code it stops waiting at 110s, before a Bash call with the default timeout is killed,"
                        + " and fails with code still_waiting, next, the commands that finish what it had left, and"
                        + " progress, the last lines of its log, while the game carries on loading"
                        + " (MARIONETTE_MAX_BLOCK_SECONDS changes the 110, 540 suits a 600s Bash timeout, 0 turns it"
                        + " off). Fails"
                        + " with code crashed as soon as the game writes a crash report while loading, even if it stays"
                        + " up on a crash screen, and with code trouble when it comes up on a death, crash or error"
                        + " screen, or its --world join is stuck for a minute. alerts carries any trouble seen on the"
                        + " way. Fails with code mods_in_use, before"
                        + " touching anything, when --install, --without-mod, --with-mod or a Gradle full pack task would change the"
                        + " jars in a mods/ folder another live game loads from, which --instance folders share with"
                        + " their base. A Gradle dev run with no Marionette jar in mods/, and nothing in the project's"
                        + " build or --gradle-args naming it, is refused with code no_marionette before Gradle starts:"
                        + " pass --install. Fails with code fml_error as soon as FML stops before any mod's preInit"
                        + " (duplicate mods, a missing dependency, wrong Minecraft version, a dependency cycle), with"
                        + " fmlErrors saying which, since Marionette never starts there. A game that finishes loading"
                        + " with no Marionette answering fails with code loaded_without_marionette ten seconds after FML"
                        + " says it has loaded, with loadedLine. Either way that's well before the timeout, and launch"
                        + " closes the game it started (closedGame) since nothing can drive it.")
                .cliOnly()
                .example("marionette launch --task runFullPackClient --world mytest --restart")
                .build(),
            CommandSpec.of(
                "stop",
                SESSION,
                "Quit the game and wait until it has gone. Kills it if it won't quit or answer. A game a launch is still starting is waited for, then stopped.")
                .arg(number("timeout", "Seconds to wait before killing it.").def(30L))
                .returns("stopped, forced and seconds, and restoredMods when launch --without-mod had set jars aside.")
                .cliOnly()
                .example("marionette stop")
                .build(),
            CommandSpec.of(
                "keep",
                SESSION,
                "Hold this game open, or see when it would close. A game a session started, or a command has driven,"
                    + " saves and closes itself once nothing has used it for 30 minutes: no commands, no players on a"
                    + " server. A client whose mouse and keyboard are unlocked gets 2 hours without a key, click or mouse"
                    + " move. The title bar and the log count down the last 5 minutes. monitor and hello don't count as"
                    + " use, a command that is still running does, and a client driven only through its server needs"
                    + " this. A game you start yourself and never drive stays open. -Dmarionette.idle=1h (or"
                    + " MARIONETTE_IDLE) changes both limits, 0 turns them off.")
                .arg(string("for", "How long from now, such as 45m, 3h or 1h30m, at most a week."))
                .arg(bool("off", "Take back an earlier keep. The usual limit starts over.").def(Boolean.FALSE))
                .atMostOneOf("for", "off")
                .returns(
                    "idleSeconds, limitSeconds, keptSeconds and closesInSeconds, which is null when it won't close by"
                        + " itself. closingSoon in the last 5 minutes.")
                .onDedicated()
                .example("marionette keep --for 3h")
                .build(),
            CommandSpec.of(
                "games",
                SESSION,
                "List every game with Marionette in it running on this machine, whichever session, project or folder it"
                    + " belongs to, dedicated servers included, and close the ones nobody uses.")
                .arg(
                    bool(
                        "stop-idle",
                        "Save and close every game that nothing has used for --idle-for, whichever session it belongs"
                            + " to. It asks and never kills. Leaves alone one with players on, one being kept, one no session started and an"
                            + " unlocked client someone may be looking at.").def(Boolean.FALSE))
                .arg(string("idle-for", "How long unused counts as idle for --stop-idle.").def("10m"))
                .returns(
                    "games, the largest first, each with dir, side, pid, label, session and mine, byHand when it wasn't"
                        + " started with launch, ramMb, upSeconds, idleSeconds, keptSeconds and closesInSeconds, players on"
                        + " a server, and loading, trouble, inputLocked false or answering false when that's so."
                        + " idleTimer says when its Marionette is too old to have one. ramMb is all of them together."
                        + " With stop-idle, stopped, and leftOpen with a reason each.")
                .cliOnly()
                .example("marionette games")
                .example("marionette games --stop-idle --idle-for 20m")
                .build(),
            CommandSpec.of(
                "mods-in-use",
                SESSION,
                "List the live games loading their mods from this game folder's mods/, which --instance and --username"
                    + " folders share with their base, whichever session they belong to. Run it before copying a jar"
                    + " into a mods/ folder by hand: a jar changed under a running game breaks it.")
                .returns(
                    "mods (the real folder, links followed), games with dir, session, pid and mine for each, and free when"
                        + " none is running.")
                .cliOnly()
                .example("marionette --dir run/fullpack/Client mods-in-use")
                .build(),
            CommandSpec.of(
                "instances",
                SESSION,
                "List the folders launch --instance and --username made next to this game folder, or remove some. Most"
                    + " of such a folder is links into the base (mods, config and more), so never delete one by hand:"
                    + " --remove takes the links away first and only then deletes what's left.")
                .arg(string("remove", "Instance names, comma separated, to remove. Refused while a game runs in one."))
                .arg(bool("force", "Also remove one another session launched last, saves and all.").def(Boolean.FALSE))
                .returns(
                    "base, and instances with name, dir, session and mine (who launched it last), live, pid, lastUsed"
                        + " and ownBytes (not counting what's behind a link). With remove, removed (freedBytes each)"
                        + " and refused with a reason, or code refused when nothing could go.")
                .cliOnly()
                .example("marionette --dir run/fullpack/Client instances --remove titletest")
                .build(),
            CommandSpec.of(
                "monitor",
                SESSION,
                "Print a JSON line for each thing worth knowing about the game the moment it happens: trouble (a"
                    + " death, disconnect, crash or error screen, or a singleplayer join stuck for a minute), ready when"
                    + " a load finishes, world_load, world_unload,"
                    + " connected, disconnected, crash_report for a new report, stalled when the client thread stops"
                    + " drawing for 10 seconds, idle when nothing has used the game for a minute (see idle), closing_soon"
                    + " when an idle game is about to close itself (see keep), log for --log matches, and exited, also"
                    + " when a launch dies before its game is up, with the end of its log. Made for Claude Code's Monitor tool,"
                    + " which turns each line into a notification, or a background run with --until that ends on the"
                    + " first one. Only reads, so it also works on another session's game, and it never takes the"
                    + " alerts meant for whoever drives it. Over MCP the lines come back together at the end.")
                .arg(
                    string(
                        "until",
                        "Stop at the first line of these types, comma separated, such as trouble,exited. Default: run"
                            + " until the game exits or the timeout."))
                .arg(number("timeout", "Stop after this many seconds. 0 for no limit.").def(0L))
                .arg(string("events", "More event log types to pass on, comma separated, such as chat,gui_open."))
                .arg(
                    integer(
                        "idle",
                        "Print an idle line once nothing has sent the game a command for this many seconds, so a script"
                            + " that ended early is noticed. Not while the game's input is unlocked for a person. 0 for"
                            + " never.").def(60L)
                                .range(0, 86400))
                .arg(string("log", "Also print each new FML log line matching this regex."))
                .returns(
                    "One line per thing that happened, each with type and atSeconds. Then stopped (the type it stopped"
                        + " at, timeout or exited), lines and seconds, and events with every line over MCP.")
                .cliOnly()
                .example("marionette monitor --until trouble,exited")
                .build(),
            CommandSpec.of(
                "expect",
                SESSION,
                "Fail when the reply before this one isn't what it should be. A session file of commands and expects"
                    + " is a test: session exits non-zero at the end when any expect failed.")
                .arg(
                    string(
                        "path",
                        "Where in that reply to look, dotted with [n] for list items, such as player.gameMode or"
                            + " quests[0].name. It starts in the result, unless it starts with ok, error or result."))
                .arg(string("equals", "The value is this: the same text, number or JSON."))
                .arg(string("not-equals", "The value is anything but this."))
                .arg(string("matches", "The value matches this regex."))
                .arg(number("min", "The value is a number of at least this."))
                .arg(number("max", "The value is a number of at most this."))
                .arg(string("contains", "A list holds this, text has it in it, or an object has this key."))
                .arg(bool("exists", "The path is there (true) or isn't (false)."))
                .arg(bool("ok", "The reply was ok (true) or a failure (false)."))
                .arg(string("label", "A name for this check, put in front of the failure message."))
                .returns(
                    "held, path and value. When it doesn't hold, ok:false with code expect_failed, the value and why.")
                .cliOnly()
                .example("marionette expect --path player.gameMode --equals creative")
                .build(),
            CommandSpec.of(
                "quit",
                SESSION,
                "Close the game cleanly, through mc.shutdown() or the server's own shutdown.")
                .returns("{stopping:true}. The socket closes shortly after.")
                .onDedicated()
                .build(),

            CommandSpec.of("state", OBSERVE, "Snapshot of the client: screen, world, player, ticks, fps, event cursor.")
                .returns(
                    "Screen, world, player, what the crosshair is on, tick counters, fps and the event cursor. The player's y is at the eyes, feetY is the feet. On a dedicated server: worlds (frozen on one that stopped ticking its entities and tile entities because it has no players and no chunk tickets), and players as the player command gives them.")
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
            CommandSpec
                .of(
                    "packets",
                    OBSERVE,
                    "Watch what crosses the wire for a few seconds: every packet by class and FML channel, how many and"
                        + " how many bytes each way. For when the server has something and the client doesn't.")
                .arg(number("seconds", "How long to watch.").def(5L))
                .arg(
                    choice(
                        "side",
                        "Whose connection. client is this client's own, server is every player's on the server (the"
                            + " integrated one in singleplayer). Default is client in a client.",
                        "client",
                        "server"))
                .arg(string("class", "Also dump the fields of packets whose class or channel matches this regex."))
                .arg(
                    integer("limit", "Most packets to dump.").def(20L)
                        .range(1, 1000))
                .returns(
                    "side, seconds, connections, received and sent (packet, count, bytes) busiest first, totals, and with"
                        + " class the dumps (direction, packet, msAfterStart, fields). Bytes are the frame sizes on a real"
                        + " connection. Singleplayer never encodes packets, so there only custom payloads have bytes.")
                .onDedicated()
                .example("marionette packets --seconds 5 --class gregtech")
                .build(),
            CommandSpec.of(
                "player",
                OBSERVE,
                "What the server has down for a player, which isn't always what their client shows: a screen can be open"
                    + " on the client after the server refused it, or the held slots can differ.")
                .arg(string("player", "Player name. Default is you, or the only player on a server."))
                .returns(
                    "name, dimension, x, y (the feet), z, yaw, pitch, gameMode, health, food, dead, onGround, flying,"
                        + " sneaking, hotbarSlot, held, cursor (the stack on the mouse), container (class, window and slots"
                        + " of what the server has open for them, null for only their inventory) and riding.")
                .onDedicated()
                .example("marionette @server player --player Developer")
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
            CommandSpec.of(
                "tooltip",
                OBSERVE,
                "Hover the real mouse over a slot or point and capture what NEI actually draws. Or read the tooltip of the held or a hotbar item with no screen open.")
                .arg(integer("slot", "Container slot index, as listed by ui."))
                .arg(integer("x", "GUI x to hover, with y."))
                .arg(integer("y", "GUI y to hover, with x."))
                .arg(bool("held", "The item in the player's hand. No screen needed."))
                .arg(integer("hotbar", "Hotbar slot 0 to 8. No screen needed.").range(0, 8))
                .arg(
                    integer("frames", "Frames to hover before giving up on a tooltip.").def(5L)
                        .range(1, 600))
                .exactlyOneOf("slot", "x", "held", "hotbar")
                .returns(
                    "Lines with formatting codes, the same lines as plain text, and the hovered item. For held and hotbar also"
                        + " glint, rarity and lore, built the way the pack's tooltip mod would draw them.")
                .example("marionette tooltip --slot 9")
                .build(),
            CommandSpec
                .of(
                    "events",
                    OBSERVE,
                    "Read the event log from a cursor. Screen changes, chat, world changes, input, and trouble: a"
                        + " death, disconnect, crash or error screen opening, or a singleplayer join stuck for a"
                        + " minute.")
                .arg(
                    integer(
                        "since",
                        "Return events after this sequence number. state's eventCursor is the newest, to see only what comes after it.")
                            .wide()
                            .def(0L))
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
                .arg(
                    choice(
                        "source",
                        "Which log to read. Default is latest, or with problems fml, which has every mod's lines.",
                        "latest",
                        "fml",
                        "crash"))
                .arg(
                    integer("lines", "Most lines to return.").def(200L)
                        .range(1, 100000))
                .arg(string("grep", "Only lines matching this regex."))
                .arg(
                    bool(
                        "problems",
                        "Instead of lines, list the errors, fatals and stack traces, repeats folded together.")
                            .def(Boolean.FALSE))
                .arg(bool("warnings", "With problems, count WARN lines too.").def(Boolean.FALSE))
                .arg(
                    integer(
                        "cursor",
                        "With problems, only look at what was logged after this cursor, as returned by an earlier call"
                            + " or by launch.").wide()
                                .range(0, Long.MAX_VALUE))
                .arg(
                    string(
                        "baseline",
                        "With problems, leave out the ones listed in this file, as save-baseline wrote it. For the"
                            + " errors a pack always logs while loading.").localPath())
                .arg(
                    string(
                        "save-baseline",
                        "With problems, write every problem found (and any baseline's) to this file, to pass as"
                            + " baseline next time.").localPath())
                .returns(
                    "path, lines, total line count and the charset it was decoded with. When the game is gone the CLI"
                        + " reads the files itself and marks the reply offline:true. With problems: distinct, occurrences,"
                        + " problems (level, logger, thread, message, count, line, stack) and cursor, to pass back next time"
                        + " so only new ones show.")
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
                .arg(
                    string(
                        "peek",
                        "Wait on a value read like peek reads it, a path such as mMetaTileEntity.mMaxProgresstime. Give"
                            + " equals, changes or another check with it."))
                .arg(
                    string(
                        "file",
                        "Wait until this file is written: created or changed after the wait starts, then left alone for"
                            + " half a second. Relative to the folder the command runs in. For a report a command"
                            + " writes when it's done, instead of a sleep loop.").localPath())
                .arg(
                    bool(
                        "exists",
                        "With file, an old copy counts too: wait until it exists and isn't empty. Delete it first for a"
                            + " fresh result."))
                .arg(
                    integer("show", "With file, put this many of its last lines in the reply.").def(0L)
                        .range(0, 200))
                .arg(string("equals", "With peek, wait until the value is this: the same text, number or JSON."))
                .arg(string("not-equals", "With peek, wait until the value is anything but this."))
                .arg(
                    string(
                        "matches",
                        "With peek, wait until the value matches this regex. With file, until a line of the file"
                            + " does, for a file written bit by bit."))
                .arg(number("min", "With peek, wait until the value is at least this."))
                .arg(number("max", "With peek, wait until the value is at most this."))
                .arg(
                    bool("changes", "With peek, wait until the value is different from what it is now.")
                        .def(Boolean.FALSE))
                .arg(
                    choice(
                        "root",
                        "With peek, where the path starts, as in peek.",
                        "tile",
                        "world",
                        "server",
                        "player",
                        "mc",
                        "screen",
                        "class").def("tile"))
                .arg(string("class", "With peek and root class, the class whose statics to read."))
                .arg(choice("side", "With peek, which side to read.", "server", "client").def("server"))
                .arg(integer("x", "With peek, block x. Default is what the crosshair is on."))
                .arg(integer("y", "With peek, block y."))
                .arg(integer("z", "With peek, block z."))
                .arg(integer("dim", "With peek, dimension. Default is the player's."))
                .arg(
                    number(
                        "stuck",
                        "With peek or file, fail with code stuck once the value (or the file, after it first changes)"
                            + " hasn't changed for this many seconds. For a machine or job that stops making progress."))
                .arg(
                    bool(
                        "fail-on-problems",
                        "Fail at once with code problem_logged when a new exception (a stack trace, or a FATAL) is"
                            + " logged during the wait. Ones that kept repeating before the wait started don't count."
                            + " On by default for screen, event, item, log, peek and file, off for ready, world and"
                            + " ticks."))
                .arg(
                    string("fail-log", "Also fail at once, with code fail_log, on a new log line matching this regex."))
                .arg(
                    string(
                        "ignore-log",
                        "Leave log problems whose message matches this regex out of fail-on-problems."))
                .arg(
                    number(
                        "since",
                        "With event: the event cursor to look from. Default is the current cursor. With file: a copy"
                            + " written since this time, in epoch milliseconds, counts as if the wait had"
                            + " started then. still_waiting's next command sets it, to pick a file wait back up."))
                .arg(
                    integer("from-byte", "With file and matches: read on from this byte. still_waiting sets it too.")
                        .range(0, Long.MAX_VALUE))
                .arg(ROOT_PLAYER)
                .arg(TIMEOUT_30)
                .exactlyOneOf("ready", "screen", "world", "ticks", "event", "item", "log", "peek", "file")
                .returns(
                    "matched:true, waitedMs and the screen now open, with peek also value, first and polls, and with"
                        + " file its path, bytes, modified, the matching line and tail. Fails with code timeout when the"
                        + " condition never held, says which screen is open, what the value was or what the file looks"
                        + " like, and how long the same wait has taken here before. Fails early with code stuck, with"
                        + " problem_logged and the problem (message and stack) when something threw, and with fail_log"
                        + " and the line. Under Claude Code a wait that would outlast the Bash call (110s in all, see"
                        + " launch) fails with still_waiting and next, the command that waits the rest. Fails at once"
                        + " with code trouble when a death, disconnect, crash or error screen"
                        + " opens meanwhile, unless that screen is what it waits for, or a singleplayer join is stuck"
                        + " for a minute, and so does every other command that takes a while.")
                .onDedicated()
                .example("marionette wait-for --peek mMetaTileEntity.mMaxProgresstime --equals 0 --x 10 --y 4 --z 10")
                .example("marionette wait-for --file run/client/report.log --matches \"^Checked \\d+\" --timeout 600")
                .build(),
            CommandSpec
                .of("screenshot", OBSERVE, "Save a screenshot of the finished frame through the game's own path.")
                .arg(string("name", "File name without .png. Letters, digits, dot, dash and underscore."))
                .arg(bool("clean", "Hide the HUD and chat for this shot, like F1.").def(Boolean.FALSE))
                .arg(
                    string(
                        "count",
                        "Count pixels in this region, x0,y0,x1,y1 in image pixels from the top left, ends included. Whole"
                            + " image when only colours are given."))
                .arg(string("rgb-min", "Lowest r,g,b a counted pixel may have, 0 to 255 each. Default 0,0,0."))
                .arg(string("rgb-max", "Highest r,g,b a counted pixel may have. Default 255,255,255."))
                .arg(
                    string(
                        "diff",
                        "Compare with an earlier screenshot of this name (no .png) and say how many pixels differ."))
                .arg(
                    integer("tolerance", "With diff, how far apart a colour channel may be before a pixel counts.")
                        .def(0L)
                        .range(0, 255))
                .arg(
                    string(
                        "ignore",
                        "With diff, regions to leave out, x0,y0,x1,y1 each, separated by ;. For clouds, the held item's"
                            + " bob or the HUD, which move between two shots of the same scene."))
                .arg(string("diff-region", "With diff, only compare inside this region, x0,y0,x1,y1."))
                .arg(
                    string(
                        "hover",
                        "Hold the mouse at this GUI point, x,y, for a few frames first and during the shot. Works on any"
                            + " open screen, for chat hovers and button tooltips that tooltip can't reach."))
                .returns(
                    "path, width, height, bytes and the open screen, with a warning when there is one. With count or a colour: region, total, matched, fraction and the mean colour of the region."
                        + " With diff: same, different, fraction, maxDelta, meanDelta, the box around what changed, and image,"
                        + " a copy with the changed pixels in magenta.")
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
                .arg(string("with", "Other keys held during the click, comma separated, such as LCONTROL."))
                .arg(
                    integer("settle-ticks", "Client ticks to wait for the server's answer afterwards.").def(5L)
                        .range(0, 400))
                .arg(SYNC)
                .returns("The slot and held item before and after, plus every slot that changed.")
                .example("marionette click-slot --slot 36 --button right")
                .build(),
            CommandSpec.of(
                "click-at",
                ACT,
                "Click a GUI point with a real mouse event. For buttons, NEI panels and lists. The button stays down for a tick, as a real one does.")
                .arg(integer("x", "GUI x, as listed by ui, with y. A point off the screen is refused."))
                .arg(integer("y", "GUI y, as listed by ui, with x."))
                .arg(
                    string(
                        "text",
                        "Click the middle of the button with this label instead, ignoring case and colour codes. Part of a"
                            + " label is enough when only one button has it. Fails with no_button and the labels there"
                            + " are, ambiguous, or button_disabled when it stays greyed out for 2s (Respawn is grey for"
                            + " its first second, so clicking it straight after a death waits)."))
                .arg(choice("button", "Mouse button.", "left", "right", "middle").def("left"))
                .arg(bool("shift", "Hold shift during the click.").def(Boolean.FALSE))
                .arg(string("with", "Other keys held during the click, comma separated, such as LCONTROL."))
                .arg(
                    bool("double", "Double click, which joins a server or opens a world in a list.").def(Boolean.FALSE))
                .arg(
                    bool(
                        "quick",
                        "Press and let go in the same frame, so the game reads both in one tick, the way a fast real click often lands. Catches screens that open another from a click and break on the events left in that tick.")
                            .def(Boolean.FALSE))
                .arg(
                    integer("settle-ticks", "Client ticks to wait afterwards.").def(2L)
                        .range(0, 400))
                .arg(EXPECT_SCREEN)
                .arg(SCREEN_TICKS)
                .exactlyOneOf("x", "text")
                .arg(SYNC)
                .returns("The point clicked and the screen before and after.")
                .example("marionette click-at --x 200 --y 120")
                .example("marionette click-at --text \"Singleplayer\" --expect-screen GuiSelectWorld")
                .build(),
            CommandSpec.of(
                "drag",
                ACT,
                "Press a mouse button at one GUI point, move to another a step a frame while it's held, and let go. Drags panels, sliders, item stacks and 3D views.")
                .arg(integer("x", "GUI x to press at, as listed by ui.").required())
                .arg(integer("y", "GUI y to press at.").required())
                .arg(integer("x2", "GUI x to let go at.").required())
                .arg(integer("y2", "GUI y to let go at.").required())
                .arg(choice("button", "Mouse button.", "left", "right", "middle").def("left"))
                .arg(
                    integer("steps", "How many frames the move takes.").def(10L)
                        .range(1, 600))
                .arg(
                    integer("settle-ticks", "Client ticks to wait afterwards.").def(2L)
                        .range(0, 400))
                .returns("Where it pressed and let go, and the screen before and after.")
                .example("marionette drag --x 200 --y 120 --x2 260 --y2 120")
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
            CommandSpec.of(
                "key",
                ACT,
                "Press a key with a real keyboard event. KeyBindings and GUIs see it normally. To close a screen use close: Escape with no screen open is refused, since it opens the pause menu and that pauses a singleplayer server.")
                .arg(
                    string(
                        "key",
                        "LWJGL key name such as E, ESCAPE, RETURN or LSHIFT. The keyboard layout's name, such as LEFT SHIFT, works too.")
                            .required())
                .arg(
                    string(
                        "with",
                        "Keys held around it, comma separated, such as F3 for F3+G or LSHIFT,LCONTROL. Pressed first, let go last."))
                .arg(
                    integer("hold-ticks", "Client ticks to hold it down.").def(1L)
                        .range(1, 1200))
                .arg(
                    bool("allow-pause", "Press Escape even with no screen open, to open the pause menu on purpose.")
                        .def(Boolean.FALSE))
                .arg(SYNC)
                .returns("key, code, the keys held with it and the screen afterwards.")
                .example("marionette key --key G --with F3")
                .build(),
            CommandSpec.of(
                "close",
                ACT,
                "Close the open screen with a real Escape, the way a player would. Does nothing when no screen is open, so unlike key --key ESCAPE it can never open the pause menu.")
                .returns(
                    "closed, the screen it closed (null when none was open), and screen, what's open afterwards. Fails with not_closed when the screen ignores Escape, as the death screen does.")
                .example("marionette close")
                .build(),
            CommandSpec.of("type", ACT, "Type text with real keyboard events, into whatever has focus.")
                .arg(string("text", "ASCII letters, digits, space and common punctuation.").required())
                .returns(
                    "typed count, the screen, and fieldText, what the focused text field holds afterwards, so text that didn't land shows.")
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
            CommandSpec.of(
                "chat-print",
                ACT,
                "Print a chat component into your own chat from JSON, read the same way a chat packet is, to check how custom components (GTNHLib's and other mods') deserialise and draw.")
                .arg(string("json", "The component as /tellraw JSON, custom components included.").required())
                .arg(
                    bool(
                        "client-click",
                        "Also give it GTNHLib's ClientClickEvent, which adds a client_click event when the text is clicked (try chat-click).")
                            .def(Boolean.FALSE))
                .returns(
                    "class, the formatted and plain text as the client draws it, and clientClick when one was attached.")
                .example("marionette chat-print --json '{\"text\":\"hello\"}' --client-click true")
                .build(),
            CommandSpec.of(
                "send-packet",
                ACT,
                "Send the server a payload written by hand on a mod's FML channel, the way a modified client would, to"
                    + " prove what a packet handler accepts. It goes out through the channel's own pipeline, so the"
                    + " server decodes and handles it like one the mod sent.")
                .arg(string("channel", "FML channel name, such as modularui or LogisticsPipes.").required())
                .arg(
                    string(
                        "parts",
                        "JSON array of the payload in order. Each part is \"type:value\": byte, short, int and long"
                            + " (a number, #modid:name for an item's id or #block:modid:name for a block's), float,"
                            + " double, bool, varint, utf (varint length and UTF-8), text (UTF-8 bytes alone), hex,"
                            + " item (vanilla PacketBuffer stack, modid:name@meta{nbt}*count or null), nbt (vanilla"
                            + " compressed compound with its short length, or null) and gzipnbt (the gzip bytes"
                            + " alone). [\"varlen\", parts...], shortlen and intlen put the inner parts after their"
                            + " length in bytes.").required())
                .arg(
                    integer("count", "How many times to send it.").def(1L)
                        .range(1, 1000))
                .arg(SYNC)
                .returns("channel, bytes (payload size), sent, and hex, the payload's first 256 bytes.")
                .example(
                    "marionette send-packet --channel examplemod --parts '[\"byte:1\",\"utf:hello\",\"int:42\",\"bool:true\"]'")
                .build(),
            CommandSpec.of(
                "sync",
                ACT,
                "Wait until the server has handled everything this client has sent, run a tick on it, and its answers"
                    + " have arrived. Use it instead of a sleep between doing something and checking what came of it,"
                    + " most of all to show that nothing did. Works on any server, it asks for an ordinary tab completion.")
                .arg(
                    integer("ticks", "Whole server ticks to let pass at least, after it has handled what was sent.")
                        .def(1L)
                        .range(0, 200))
                .arg(TIMEOUT_30)
                .returns(
                    "synced, serverTicks and ms. Doesn't wait for work the server put off for longer than those ticks."
                        + " Fails with frozen, game_paused or timeout when the server isn't answering.")
                .example("marionette sync")
                .build(),
            CommandSpec.of(
                "window-click",
                ACT,
                "Send the server a vanilla slot click written by hand, the way a modified client would, to prove what a"
                    + " container accepts. It skips the open screen and its checks, and no screen has to be open. For a"
                    + " click like a real player's use click-slot.")
                .arg(integer("slot", "Slot number in the server's container, -999 for outside the window.").required())
                .arg(
                    integer(
                        "button",
                        "Mouse button. With mode 2 the hotbar slot 0 to 8, with mode 4 0 drops one and 1 the stack.")
                            .def(0L))
                .arg(
                    integer(
                        "mode",
                        "0 click, 1 shift click, 2 hotbar number key, 3 middle click, 4 drop, 5 drag, 6 double click.")
                            .def(0L))
                .arg(
                    integer(
                        "window",
                        "Window id. Default is the open container's, 0 being the player's inventory. The server counts"
                            + " up by one for each window it opens, 1 to 100, so the next one can be guessed."))
                .arg(
                    integer("count", "How many times to send it.").def(1L)
                        .range(1, 1000))
                .arg(SYNC)
                .returns(
                    "window, slot, button, mode and sent. Without --sync the server's answer isn't waited for."
                        + " Read the container afterwards with ui or peek.")
                .example("marionette window-click --slot 0 --button 0 --mode 2")
                .build(),
            CommandSpec.of("look", ACT, "Turn the player, by angles or towards a world position.")
                .arg(number("yaw", "Yaw in degrees."))
                .arg(number("pitch", "Pitch in degrees, 90 is straight down.").range(-90, 90))
                .arg(number("x", "World x to look at, with y and z."))
                .arg(number("y", "World y to look at, with x and z."))
                .arg(number("z", "World z to look at, with x and y."))
                .returns("yaw, pitch and what the crosshair is on afterwards.")
                .example("marionette look --pitch 90")
                .build(),
            CommandSpec.of(
                "use",
                ACT,
                "Right click in the world with a real mouse event. Places blocks, opens machines. With --x --y --z it"
                    + " aims at that block first, so a click a little off can't land on the block next to it.")
                .arg(
                    integer("ticks", "Client ticks to hold the button.").def(1L)
                        .range(1, 12000))
                .args(clickTarget("use"))
                .arg(string("with", "Keys held during the click, comma separated, such as LSHIFT to sneak."))
                .arg(EXPECT_SCREEN)
                .arg(SCREEN_TICKS)
                .arg(SETTLE)
                .arg(SYNC)
                .returns(
                    "What the crosshair was on before and after and the screen afterwards, movedTo after a --move and settledMs when it waited first.")
                .example("marionette use")
                .example("marionette use --x 10 --y 4 --z 10 --side up --move --expect-screen GuiContainer")
                .build(),
            CommandSpec.of(
                "attack",
                ACT,
                "Left click in the world with a real mouse event, held long enough to break things. With --x --y --z"
                    + " it aims at that block first.")
                .arg(
                    integer("ticks", "Client ticks to hold the button.").def(1L)
                        .range(1, 12000))
                .args(clickTarget("attack"))
                .arg(string("with", "Keys held during the click, comma separated, such as LSHIFT to sneak."))
                .arg(EXPECT_SCREEN)
                .arg(SCREEN_TICKS)
                .arg(SETTLE)
                .arg(SYNC)
                .returns(
                    "What the crosshair was on before and after, movedTo after a --move and settledMs when it waited first.")
                .example("marionette attack --ticks 40")
                .build(),
            CommandSpec.of("chat", ACT, "Send a chat message or /command as the player would.")
                .arg(string("text", "Message, or a command with its leading slash.").required())
                .arg(
                    integer("reply-ticks", "Client ticks to collect the answer for.").def(3L)
                        .range(0, 200))
                .arg(
                    bool(
                        "fail-on-problems",
                        "With a /command, also fail when a new exception is logged during the reply ticks. On by"
                            + " default, see wait-for."))
                .returns(
                    "{sent:true} and replies, the chat lines that arrived in those ticks. A /command fails when it"
                        + " answers in red, the way vanilla and Forge say a command failed: code unknown_command,"
                        + " no_permission, command_usage or command_failed, with the replies and its translation key. It"
                        + " also fails with command_failed when it threw (the problem and its stack are in the error),"
                        + " or a client command failed. Give enough reply-ticks for the server's answer to arrive.")
                .example("marionette chat --text \"/give @p minecraft:stone 64\"")
                .build(),
            CommandSpec.of("world", ACT, "Create or load a singleplayer world from the main menu.")
                .arg(
                    string("name", "Save folder name. Letters, digits, spaces, dash and underscore.")
                        .def("marionette-test"))
                .arg(
                    integer("seed", "World seed.").wide()
                        .def(1L))
                .arg(
                    choice(
                        "mode",
                        "Game mode. Survival by default, creative redirects the inventory screen.",
                        "survival",
                        "creative").def("survival"))
                .arg(bool("flat", "Superflat world.").def(Boolean.TRUE))
                .arg(bool("cheats", "Allow commands, needed for /give.").def(Boolean.TRUE))
                .arg(
                    bool(
                        "leave",
                        "Leave the world you are in for the main menu, and wait until it has saved and stopped. Also"
                            + " shuts down the server of a singleplayer join that got stuck.").def(Boolean.FALSE))
                .arg(
                    number(
                        "timeout",
                        "With --leave, give up after this many seconds. A full pack can take a while to save.")
                            .def(120L))
                .arg(
                    string(
                        "snapshot",
                        "Copy the save called name aside under this snapshot name, for restore. The world can't be loaded."))
                .arg(
                    string(
                        "restore",
                        "Put this snapshot back as the save called name, then load it, for a known starting state."))
                .arg(bool("snapshots", "List the snapshots.").def(Boolean.FALSE))
                .arg(
                    bool(
                        "lan",
                        "Open the world you are in to LAN for a second player (see launch --username), with account checks"
                            + " off so a dev client gets in. Players joining start in creative.").def(Boolean.FALSE))
                .atMostOneOf("leave", "snapshot", "restore", "snapshots", "lan")
                .returns(
                    "{starting:true}, follow with wait-for --world true. leave: left and seconds. snapshot: files and"
                        + " bytes. restore: what came back, then starting. snapshots: the list. lan: port.")
                .example("marionette world --name mytest")
                .build(),
            CommandSpec.of(
                "connect",
                ACT,
                "Join a multiplayer server from the menus, the same way Direct Connect does, and wait until in the world.")
                .arg(string("address", "host or host:port.").required())
                .arg(
                    number(
                        "timeout",
                        "Give up after this many seconds. A server that says it is still starting is tried again until then.")
                            .def(120L))
                .returns(
                    "connected, address, seconds, the screen, and tries when it took more than one. Fails with code disconnected and the server's reason when it won't let you in.")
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

            CommandSpec
                .of(
                    "input-lock",
                    ACT,
                    "Lock your real mouse and keyboard out of the game, so only Marionette drives it. No keys, chat,"
                        + " Escape, looking or clicks get through, and the game never grabs the cursor. On by default"
                        + " after launch.")
                .arg(bool("off", "Give the game back to the real mouse and keyboard.").def(Boolean.FALSE))
                .returns("inputLocked, and mouseGrabbed, which is false while locked.")
                .example("marionette input-lock --off")
                .build(),
            CommandSpec
                .of(
                    "window-title",
                    SESSION,
                    "Read or set the game window's title bar, so someone with several games open can tell whose this"
                        + " one is. launch sets it from --label already, this is for a game that's already up or one"
                        + " you took over. It lasts until the game closes.")
                .arg(string("text", "The new title. Leave out to read it."))
                .returns("title, and before when it was set.")
                .example("marionette window-title --text \"Claude: GT5U pr 9062 review\"")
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
            CommandSpec.of(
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
                    "result and output, the lines it printed. A warning when op or deop would pick the wrong UUID on an"
                        + " offline server. Fails when the command answered in red with result 0, the way vanilla and"
                        + " Forge say it failed: code unknown_command, no_permission, command_usage or command_failed,"
                        + " with output, result and the translation key.")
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
                "push-packet",
                WORLD,
                "Send a player's client a payload written by hand on a mod's FML channel, the way any server they join"
                    + " could, to prove what the client's handler accepts. The other direction of send-packet.")
                .arg(string("player", "Player name.").required())
                .arg(string("channel", "FML channel name.").required())
                .arg(string("parts", "JSON array of the payload in order, as send-packet takes it.").required())
                .arg(
                    integer("count", "How many times to send it.").def(1L)
                        .range(1, 1000))
                .returns("channel, bytes (payload size), sent, and hex, the payload's first 256 bytes.")
                .onDedicated()
                .example(
                    "marionette push-packet --player Developer --channel examplemod --parts '[\"byte:1\",\"utf:hello\"]'")
                .build(),
            CommandSpec.of(
                "weather",
                WORLD,
                "Set the weather and time of day, and hold them so rain or nightfall can't spoil a run of screenshots. With neither, holds what's there now.")
                .arg(choice("set", "Weather to switch to.", "clear", "rain", "thunder"))
                .arg(integer("time", "Time of day in ticks, 0 to 23999. 6000 is noon, 18000 midnight.").range(0, 23999))
                .arg(
                    bool(
                        "hold",
                        "Keep it this way: the daylight cycle stops and the weather timers can't run out. false lets both run again.")
                            .def(Boolean.TRUE))
                .returns(
                    "weather, time, held, and per dimension raining, thundering and the ticks left on each timer. A client snaps its own sky to match instead of fading."
                        + " With time, timeNow read back a few ticks later, and a warning when something set it back.")
                .onDedicated()
                .example("marionette weather --set clear --time 6000")
                .build(),
            CommandSpec.of(
                "safe",
                WORLD,
                "Make a test player safe in one go: creative, flying, full health, peaceful in every dimension, mob"
                    + " spawning off, and every hostile mob within the radius gone. Run it before driving a player,"
                    + " after a dimension change or respawn, and whenever state looks off. Same in a dev run, a full"
                    + " pack and on a dedicated server, no field names to get right.")
                .arg(string("player", "Player name. Default is the only player on."))
                .arg(
                    integer("radius", "Kill hostile mobs this many blocks round the player.").def(64L)
                        .range(0, 256))
                .arg(
                    bool(
                        "fly",
                        "Turn flying on when the player is in the air. On the ground the game turns it off by itself.")
                            .def(Boolean.TRUE))
                .returns(
                    "player, gameMode, flying, onGround, health, difficulty, mobSpawning, killed (the mobs it removed), dimension,"
                        + " x, y, z, airBelow and overVoid, and warnings when there is no ground under the player.")
                .onDedicated()
                .example("marionette safe")
                .build(),
            CommandSpec.of(
                "drop-connection",
                WORLD,
                "Cut a player's connection from the server's end, the way a lost network does, with whatever window they"
                    + " have open left open. The server then runs its normal log out code. world --leave doesn't in"
                    + " singleplayer, it stops the server instead, so use this to test what a log out saves.")
                .arg(string("player", "Player name. Default is the only player on."))
                .returns(
                    "player, window (the container class they had open) and closed. In singleplayer the world stops"
                        + " straight after, so load it again with world.")
                .onDedicated()
                .example("marionette drop-connection")
                .build(),
            CommandSpec.of(
                "chunk-load",
                WORLD,
                "Hold chunks loaded with a Forge chunk ticket, so machines keep running on a server with nobody online."
                    + " A dimension with no players and no tickets stops ticking entities and tile entities a minute after"
                    + " it empties, and one ticket keeps every loaded chunk in that dimension ticking. Tickets are saved"
                    + " with the world and come back after a restart, until released.")
                .arg(integer("x", "Block x inside the chunk to hold, with z. Default is where the player stands."))
                .arg(integer("z", "Block z, with x."))
                .arg(integer("dim", "Dimension. Default is the player's, or the overworld on a server."))
                .arg(
                    integer("radius", "Also hold this many chunks out on every side.").def(0L)
                        .range(0, 8))
                .arg(
                    bool(
                        "release",
                        "Let the chunks go instead. Without x and z, everything Marionette holds, in every dimension.")
                            .def(Boolean.FALSE))
                .arg(bool("list", "Only list what Marionette holds.").def(Boolean.FALSE))
                .atMostOneOf("release", "list")
                .returns(
                    "dim, chunk (the centre chunk), forced and alreadyHeld, or released, and held: per dimension the"
                        + " tickets and chunks Marionette holds.")
                .onDedicated()
                .example("marionette chunk-load --x -1560 --z 350 --radius 1")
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
                        "Dotted path such as mMetaTileEntity.mEfficiency, list[0] or getStackInSlot(1). Call arguments are numbers, true or false, null, \"quoted text\", enum names, fluid:amount or a quoted modid:name@meta{nbt}*count for an item, and a varargs method takes its extra arguments as they are, like openRecipeGui(\"id\") or format(\"key\", 5). For a method that wants a live object there are @player, @player:Name, @world, @world:dim, @tile:x:y:z, @tile:x:y:z:dim, @server, @class:full.Name and @root, each with a path after it if need be: canInteractWith(@player), get(@root.field) or @class:full.Name#FIELD. 5b, 5s and 5L are a byte, short and long for a map key. Empty shows the root."))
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
                .arg(ROOT_PLAYER)
                .returns(
                    "value and its class. In the pack vanilla members have SRG names like field_71439_g, mod members keep theirs.")
                .onDedicated()
                .example("marionette peek --path mMetaTileEntity.mEfficiency")
                .build(),
            CommandSpec
                .of(
                    "poke",
                    WORLD,
                    "Set a field on a live object by path: flip a config flag, force a machine's state, change a"
                        + " constant a test depends on. The write half of peek.")
                .arg(
                    string(
                        "path",
                        "Dotted path to a field, array slot, list element or map value, such as mMetaTileEntity.mEfficiency or stacks[2]."))
                .arg(
                    string(
                        "value",
                        "New value as text: a number, true or false, a string, an enum constant's name, a fluid as name:amount (water:1000), an item as modid:name@meta{nbt}*count, or null."))
                .arg(
                    bool(
                        "undo",
                        "Put everything poked on this side back to what it was before its first poke, newest first."))
                .arg(bool("list", "List what --undo would put back."))
                .exactlyOneOf("path", "undo", "list")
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
                .arg(string("class", "For root class, the class whose static members to set."))
                .arg(choice("side", "Which thread and world to write on.", "server", "client").def("server"))
                .arg(
                    integer("depth", "How many levels of object fields to expand in before and after.").def(1L)
                        .range(0, 4))
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(ROOT_PLAYER)
                .returns(
                    "owner, type, before and after. A warning for a static final field, whose users may have the old value compiled in."
                        + " --list: pokes, each path and its value before. --undo: undone, and gone for owners that no longer"
                        + " exist.")
                .onDedicated()
                .example("marionette poke --root class --class com.example.Config --path debugRender --value true")
                .build(),
            CommandSpec.of(
                "fill",
                WORLD,
                "Fill a box with a block, which 1.7.10 has no command for. Clears a test area or builds a floor or room in one go.")
                .arg(integer("x", "One corner's x.").required())
                .arg(integer("y", "One corner's y.").required())
                .arg(integer("z", "One corner's z.").required())
                .arg(integer("x2", "The opposite corner's x.").required())
                .arg(integer("y2", "The opposite corner's y.").required())
                .arg(integer("z2", "The opposite corner's z.").required())
                .arg(string("block", "Block as modid:name or modid:name@meta. air clears.").def("minecraft:air"))
                .arg(string("replace", "Only replace blocks whose id@meta matches this regex."))
                .arg(bool("hollow", "Only the outer shell gets the block, the inside becomes air.").def(Boolean.FALSE))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(
                    bool(
                        "update",
                        "Then tell the blocks placed and their neighbours, as placing by hand does, so torches drop"
                            + " and redstone reacts.").def(Boolean.FALSE))
                .returns(
                    "dim, block, meta, volume and changed. Neighbours aren't updated without update, so a torch stays up with its wall gone.")
                .onDedicated()
                .example("marionette fill --x 0 --y 4 --z 0 --x2 15 --y2 20 --z2 15")
                .build(),
            CommandSpec
                .of(
                    "entities",
                    WORLD,
                    "List the entities in a cube, and optionally remove them. scan only sees blocks.")
                .arg(integer("x", "Centre x. Default is the player."))
                .arg(integer("y", "Centre y."))
                .arg(integer("z", "Centre z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .arg(number("radius", "Half the side of the cube.").def(16L))
                .arg(string("class", "Only entities whose class or registered name matches this regex."))
                .arg(bool("nbt", "Include each entity's NBT.").def(Boolean.FALSE))
                .arg(bool("kill", "Remove the matching entities, players excepted.").def(Boolean.FALSE))
                .arg(
                    integer("limit", "Most entities to list.").def(100L)
                        .range(1, 5000))
                .returns(
                    "count, byClass and entities with id, class, type, name, position, health, the stack of a dropped item and nbt. killed with kill.")
                .onDedicated()
                .example("marionette entities --class EntityItem --kill")
                .build(),
            CommandSpec.of(
                "tp",
                WORLD,
                "Move a player anywhere, other dimensions included, with no portal or rocket. With only a dimension it goes to where a portal brings you there (the End's platform), else that world's spawn.")
                .arg(number("x", "World x, with z. Default is the dimension's spawn.").range(-WORLD_EDGE, WORLD_EDGE))
                .arg(
                    number(
                        "y",
                        "World y. Default is the highest spot with a floor and room to stand, under the roof in the nether. Fails with no_ground over the void rather than dropping the player.")
                            .range(-WORLD_HEIGHT, WORLD_HEIGHT))
                .arg(number("z", "World z, with x.").range(-WORLD_EDGE, WORLD_EDGE))
                .arg(integer("dim", "Dimension to go to. Default is where the player is."))
                .arg(number("yaw", "Yaw in degrees."))
                .arg(number("pitch", "Pitch in degrees.").range(-90, 90))
                .arg(string("player", "Player name. Default is you, or the only player on a server."))
                .returns(
                    "player, from, dim, x, y, z, yaw and pitch. In a client it answers once the client is in the new world.")
                .onDedicated()
                .example("marionette tp --dim -1")
                .build(),
            CommandSpec.of(
                "give",
                WORLD,
                "Put an exact stack in an exact slot, NBT included, and optionally in the hand. /give only finds the first free slot.")
                .arg(string("item", "Item as modid:name or modid:name@meta, as items prints it.").required())
                .arg(
                    integer("count", "Stack size.").def(1L)
                        .range(1, 64 * 36))
                .arg(
                    string(
                        "nbt",
                        "Tag as /give writes it, such as {display:{Name:\"Test\"}}. A byte array is [B;1,2,3]."))
                .arg(integer("hotbar", "Hotbar slot 0 to 8 to put it in, which also selects it.").range(0, 8))
                .arg(integer("slot", "Inventory slot 0 to 35 to put it in, 0 to 8 being the hotbar.").range(0, 35))
                .arg(string("player", "Player name. Default is you, or the only player on a server."))
                .atMostOneOf("hotbar", "slot")
                .returns(
                    "player, item, and slot and replaced when a slot was named, otherwise added and noRoomFor. With hotbar also"
                        + " held, whether the server has that slot selected, and clientKnows, whether the client has caught"
                        + " up with it (it waits up to 2s for that). A warning when they have a screen open.")
                .onDedicated()
                .example("marionette give --item gregtech:gt.metaitem.01@32600 --hotbar 0")
                .build(),
            CommandSpec.of(
                "use-item",
                WORLD,
                "Right-click a block face with an item as a fake player on the server. Places multiparts like ProjectRed wires and gates, and anything else with its own placement logic, with no player in the world.")
                .arg(string("item", "Item as modid:name or modid:name@meta, as items prints it.").required())
                .arg(integer("x", "Clicked block x.").required())
                .arg(integer("y", "Clicked block y.").required())
                .arg(integer("z", "Clicked block z.").required())
                .arg(
                    choice(
                        "side",
                        "Face clicked. A wire on the floor is placed by clicking the up face of the block under it.",
                        "down",
                        "up",
                        "north",
                        "south",
                        "west",
                        "east").def("up"))
                .arg(
                    number(
                        "yaw",
                        "Player yaw in degrees, for placement that follows the player's facing. 0 faces south.")
                            .def(0L))
                .arg(
                    number("pitch", "Player pitch in degrees.").def(0L)
                        .range(-90, 90))
                .arg(bool("sneak", "Sneak, so the clicked block isn't activated first.").def(Boolean.FALSE))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .returns(
                    "used, consumed, the clicked block and placedAt, the block next to the clicked face, with block, meta and tile class.")
                .onDedicated()
                .example(
                    "marionette use-item --item ProjRed|Transmission:projectred.transmission.wire@9 --x 47 --y 95 --z 16 --dim 180")
                .build(),
            CommandSpec.of(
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
                .arg(
                    choice(
                        "side",
                        "Also list the slots open from this side.",
                        "down",
                        "up",
                        "north",
                        "south",
                        "west",
                        "east"))
                .returns(
                    "tile, size, stackLimit, filled, and slots with their item, count and NBT. sideSlots with --side.")
                .onDedicated()
                .example("marionette inv --x 28 --y 92 --z 9 --dim 180")
                .build(),
            CommandSpec.of(
                "inv-set",
                WORLD,
                "Put an exact stack, NBT included, in one slot of any tile entity's inventory, or empty it. Resets a machine between test runs without a player.")
                .arg(integer("x", "Block x.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("slot", "Slot number, as inv lists them.").required())
                .arg(string("item", "Item as modid:name or modid:name@meta."))
                .arg(
                    integer("count", "Stack size. The inventory's own limit is not applied.").def(1L)
                        .range(1, 1000000))
                .arg(string("nbt", "Tag as /give writes it, such as {heat:0}. A byte array is [B;1,2,3]."))
                .arg(bool("clear", "Empty the slot."))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .exactlyOneOf("item", "clear")
                .returns("slot, before and after.")
                .onDedicated()
                .example(
                    "marionette inv-set --x 28 --y 92 --z 9 --dim 180 --slot 0 --item gregtech:gt.540k_Space_Coolantcell --nbt {heat:0}")
                .build(),
            CommandSpec.of(
                "watch",
                WORLD,
                "Record a value every server tick and write a line only when it changes, to read a race between machines tick by tick afterwards. Lines are: server tick, watch name, value. Keeps going through tick-warp's extra ticks.")
                .arg(
                    string(
                        "path",
                        "What to record, a peek path from the root, such as heat or getStackInSlot(4). Empty records the root itself."))
                .arg(bool("power", "Record the redstone power at x y z instead of a path.").def(Boolean.FALSE))
                .arg(
                    choice("root", "Where the path starts, as in peek.", "tile", "world", "server", "player", "class")
                        .def("tile"))
                .arg(string("class", "For root class, the class whose static members to read."))
                .arg(integer("x", "Block x for root tile or power."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .arg(
                    string(
                        "name",
                        "Name in the log and for --stop. Default w1, w2 and so on. Reusing a name replaces that watch."))
                .arg(
                    integer("depth", "How deep to expand an object value, as in peek.").def(0L)
                        .range(0, 4))
                .arg(
                    integer("every", "Only look every this many ticks.").def(1L)
                        .range(1, 72000))
                .arg(string("file", "Log file, relative to the game folder.").def("marionette/watch.log"))
                .arg(
                    integer("max-lines", "Stop writing after this many lines.").def(200000L)
                        .range(1, 100000000))
                .arg(bool("stop", "Stop the watch called --name, or every watch.").def(Boolean.FALSE))
                .arg(ROOT_PLAYER)
                .returns(
                    "Adding: name, file and the first value. --stop: what stopped with its line counts. Neither path nor power: every running watch.")
                .onDedicated()
                .example("marionette watch --name heat --dim 180 --x 28 --y 92 --z 9 --path heat")
                .build(),
            CommandSpec.of(
                "record",
                WORLD,
                "Write a CSV row for every server tick until stopped, for a long run or a graph where perf's few seconds are too short. Columns: tick, ms since the start, tickMs, heapMb, gcCount and gcMs since the last row, players, then one for each watch running when it starts and one for each --threads regex. A recording doesn't count as using the game, so for a long one use keep.")
                .arg(bool("start", "Start recording with the defaults.").def(Boolean.FALSE))
                .arg(
                    string(
                        "file",
                        "CSV file, relative to the game folder. Default is marionette/record.csv. Written over."))
                .arg(
                    string(
                        "threads",
                        "Comma separated regexes of thread names. Each gets a cpuMs column, the CPU time its threads"
                            + " used in that tick. On Windows that only moves in 15.6 ms steps, so add up a few seconds."))
                .arg(
                    integer("max-rows", "Stop after this many ticks.").def(1000000L)
                        .range(1, 10000000))
                .arg(bool("stop", "Stop recording.").def(Boolean.FALSE))
                .atMostOneOf("start", "stop")
                .returns(
                    "file, rows, watches, threads with how many match, and tickMs with mean, p50, p95, p99 and max so far. With no start, file or threads: the same for what's being recorded, and recording.")
                .onDedicated()
                .example("marionette record --start --threads \"Server thread\"")
                .build(),
            CommandSpec.of(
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
                .returns(
                    "name, file, dim, from, to, volume, blocks (not air), tiles and bytes. Without a name: dir and snapshots.")
                .onDedicated()
                .example("marionette snapshot --name gates --dim 180 --x 26 --y 90 --z 3 --x2 48 --y2 101 --z2 20")
                .build(),
            CommandSpec.of(
                "restore",
                WORLD,
                "Put a snapshot back: every block, its meta and its tile entity, multipart tiles included. Blocks that hang off a neighbour are placed again until they stay, without dropping items. Neighbours are updated at the end and again two ticks later, once tile entities have set themselves up, and the reply waits for that. Entities are not touched.")
                .arg(string("name", "Snapshot name.").required())
                .arg(integer("x", "Put it here instead, lowest corner x."))
                .arg(integer("y", "Lowest corner y."))
                .arg(integer("z", "Lowest corner z."))
                .arg(integer("dim", "Dimension. Default is the one it was saved in."))
                .returns(
                    "name, dim, from, to, blocksChanged, tilesRestored, and tilesFailed, missingBlocks or blocksThatWouldNotStay when something couldn't go back.")
                .onDedicated()
                .example("marionette restore --name gates")
                .build(),
            CommandSpec.of("items", WORLD, "Find items by display name or registry id, including every GT meta item.")
                .arg(string("search", "Regex on the display name, case insensitive."))
                .arg(string("id", "Regex on the registry name."))
                .arg(
                    integer("limit", "Most items to return.").def(30L)
                        .range(1, 100000))
                .arg(
                    integer("offset", "Skip this many matches first, for paging through a long list.").def(0L)
                        .range(0, Integer.MAX_VALUE))
                .atMostOneOf("search", "id")
                .returns(
                    "matched (every match, before offset and limit) and items with key (id@meta, which is what recipes"
                        + " matches on), id, meta and name.")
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
                    "class, name, power and progress, scanner lines, and for a multiblock formed, structureErrors, checkRecipeResult, efficiency, maintenance and hatches with their contents. frozen when a server with nobody on has stopped ticking it, see chunk-load.")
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
                .arg(
                    bool(
                        "enable",
                        "Switch it on, as a soft mallet would. A machine that shut down on power loss stays off until"
                            + " then. run does this too.").def(Boolean.FALSE))
                .arg(
                    bool("run", "Switch it on, keep it powered and wait for one recipe to start and finish.")
                        .def(Boolean.FALSE))
                .arg(TIMEOUT_30)
                .returns(
                    "What went in (item inserted, fluid filled, power), inventory, the same machine view as gt-machine, and with run: started, finished, recipeTicks and ticksWaited.")
                .onDedicated()
                .example("marionette gt-feed --x 10 --y 4 --z 10 --item minecraft:cobblestone --run")
                .build(),
            CommandSpec.of(
                "quests",
                QUESTS,
                "List the BetterQuesting quest lines, or find quests by name, text or quest line in the live quest database.")
                .arg(string("search", "Regex on the quest name, formatting codes stripped, case insensitive."))
                .arg(string("text", "Regex on the name or the description, case insensitive."))
                .arg(string("line", "Only quests in this quest line, by id or a regex on its name."))
                .arg(
                    integer("limit", "Most quests to return.").def(100L)
                        .range(1, 100000))
                .arg(
                    integer("offset", "Skip this many matches first, for paging.").def(0L)
                        .range(0, Integer.MAX_VALUE))
                .returns(
                    "Without search, text or line: lines (id, name, quests) and the quest total. Otherwise matched and"
                        + " quests with id, name, lines, main and how many tasks, rewards and prerequisites it has, plus x,"
                        + " y and size when line is given.")
                .onDedicated()
                .example("marionette quests --search \"Baked Potatoes\"")
                .build(),
            CommandSpec.of(
                "quest",
                QUESTS,
                "Show one quest the way the quest book holds it: name, description, icon, properties, prerequisites,"
                    + " tasks, rewards and where it sits in each quest line.")
                .arg(QUEST_ARG)
                .arg(
                    bool("json", "Also return the quest as its DefaultQuests file has it, typed keys and all.")
                        .def(Boolean.FALSE))
                .arg(
                    string(
                        "out",
                        "Write the quest in its DefaultQuests file form to this path, to edit and give back with quest-edit --from.")
                            .localPath())
                .returns(
                    "id, name, desc, icon, props, prerequisites (id, name, type), tasks and rewards (index, type, items and"
                        + " their other settings), lines (id, name, x, y, size) and file, where quest-save writes it.")
                .onDedicated()
                .example("marionette quest --quest AAAAAAAAAAAAAAAAAAABug==")
                .build(),
            questEdit(
                CommandSpec.of(
                    "quest-edit",
                    QUESTS,
                    "Change a quest through the same server path the in-game editor uses, so quest-save writes it exactly"
                        + " as /bq_admin default save would after an edit in the GUI.")
                    .arg(QUEST_ARG)
                    .arg(string("name", "New name, with section sign formatting codes if it has colours.")))
                        .arg(
                            string(
                                "from",
                                "Replace the whole quest with this file, in the DefaultQuests form quest --out writes.")
                                    .localPath())
                        .arg(bool("dry-run", "Say what would change and change nothing.").def(Boolean.FALSE))
                        .arg(QUEST_SAVE)
                        .arg(QUEST_TIMEOUT)
                        .returns(
                            "id, name, changes (path, before, after, in the file form) and file. With save, the quest-save reply as saved.")
                        .onDedicated()
                        .example("marionette quest-edit --quest \"Baked Potatoes\" --props {\"isMain\":true} --save")
                        .build(),
            questEdit(
                CommandSpec.of(
                    "quest-create",
                    QUESTS,
                    "Make a new quest like the designer's New Quest tool: a blank quest (or a copy of one) placed in a"
                        + " quest line, then any of quest-edit's changes on top.")
                    .arg(string("name", "Name of the new quest.").required()))
                        .arg(string("line", "Quest line to place it in, by id or a regex on its name."))
                        .arg(integer("x", "Its x in the line.").def(0L))
                        .arg(integer("y", "Its y in the line.").def(0L))
                        .arg(
                            integer("size", "Its icon size in the line.").def(24L)
                                .range(1, 1024))
                        .arg(string("copy-of", "Start from a copy of this quest instead of a blank one."))
                        .arg(QUEST_SAVE)
                        .arg(QUEST_TIMEOUT)
                        .returns(
                            "id, name, line, changes on top of the blank quest and file. With save, the quest-save reply.")
                        .onDedicated()
                        .example(
                            "marionette quest-create --name \"New Quest\" --line \"So, It Begins\" --x 48 --y 96 --task-add bq_standard:retrieval --task-items minecraft:potato")
                        .build(),
            CommandSpec.of(
                "quest-delete",
                QUESTS,
                "Delete a quest the way the editor does, which also takes it out of every quest line and every other"
                    + " quest's prerequisites.")
                .arg(QUEST_ARG)
                .arg(QUEST_SAVE)
                .arg(QUEST_TIMEOUT)
                .returns("id, name and the lines it was in. With save, the quest-save reply.")
                .onDedicated()
                .example("marionette quest-delete --quest AAAAAAAAAAAAAAAAAAABug==")
                .build(),
            CommandSpec.of(
                "quest-line",
                QUESTS,
                "Show a quest line or change it like the designer and line editor do: place, move or take out a quest,"
                    + " rename the line, move it in the list, or make a new one.")
                .arg(string("line", "Quest line id, or a regex on its name."))
                .arg(bool("create", "Make a new quest line called --name at the end of the list.").def(Boolean.FALSE))
                .arg(string("quest", "Quest to place, move or take out of the line."))
                .arg(integer("x", "Where to put the quest."))
                .arg(integer("y", "Where to put the quest."))
                .arg(
                    integer("size", "The quest's icon size. Default 24 for a quest new to the line, else what it has.")
                        .range(1, 1024))
                .arg(bool("remove", "Take --quest out of this line. The quest itself stays.").def(Boolean.FALSE))
                .arg(string("name", "New name for the line."))
                .arg(string("desc", "New description for the line. \\n becomes a new line."))
                .arg(string("icon", "New icon item for the line, modid:name@meta."))
                .arg(integer("order", "Move the line to this place in the list, 0 is the top.").range(0, 100000))
                .arg(QUEST_SAVE)
                .arg(QUEST_TIMEOUT)
                .returns(
                    "id, name, desc, icon, order and quests (id, name, x, y, size), plus changes when something changed. With save, the quest-save reply.")
                .onDedicated()
                .example("marionette quest-line --line \"So, It Begins\" --quest \"Baked Potatoes\" --x 120 --y 48")
                .build(),
            CommandSpec
                .of(
                    "quest-save",
                    QUESTS,
                    "Write the quest database out with BetterQuesting's own /bq_admin default save and wait until every"
                        + " file is on disk. Optionally mirror the result into a modpack checkout.")
                .arg(
                    string(
                        "to",
                        "Then replace this DefaultQuests folder with the result, such as a modpack checkout's"
                            + " config/betterquesting/DefaultQuests. It has to hold a quest database already, or be empty.")
                                .localPath())
                .arg(
                    bool(
                        "lang",
                        "Also export template.lang like /bq_admin default exportlang. It stays in the game folder, to"
                            + " never copies it.").def(Boolean.FALSE))
                .arg(QUEST_TIMEOUT)
                .returns(
                    "dir, quests, lines, files and seconds, langFile with lang, and with to: target, added, removed,"
                        + " changed and the first changed files.")
                .onDedicated()
                .example(
                    "marionette quest-save --to C:/code/GT-New-Horizons-Modpack/config/betterquesting/DefaultQuests")
                .build(),
            CommandSpec
                .of(
                    "quest-load",
                    QUESTS,
                    "Load the quest database from DefaultQuests like /bq_admin default load, after copying another"
                        + " DefaultQuests folder over it when from is given. Player progress stays.")
                .arg(string("from", "DefaultQuests folder to copy in first, such as a modpack checkout's.").localPath())
                .arg(bool("edit-mode", "Also switch the quest book's edit mode on or off, like /bq_admin edit."))
                .arg(QUEST_TIMEOUT)
                .returns("dir, quests, lines and editMode.")
                .onDedicated()
                .example(
                    "marionette quest-load --from C:/code/GT-New-Horizons-Modpack/config/betterquesting/DefaultQuests --edit-mode true")
                .build(),
            CommandSpec
                .of(
                    "gt-ores",
                    GREGTECH,
                    "Place GregTech ores the way world gen does, so they count as natural and an ore drilling plant or"
                        + " miner takes them. One block, or a box with x2, y2 and z2.")
                .arg(
                    string(
                        "material",
                        "Ore material by internal name, such as Copper or BandedIron. GT's own come first, bw: or gtpp:"
                            + " in front picks a bartworks or GT++ one.").required())
                .arg(bool("small", "Small ores instead.").def(Boolean.FALSE))
                .arg(
                    string(
                        "stone",
                        "Stone type for blocks that aren't a stone already, air included, such as Stone, Netherrack or"
                            + " Endstone. Where there is stone, the ore takes on that stone like world gen does.")
                                .def("Stone"))
                .arg(integer("x", "Block x. Default is what the crosshair is on."))
                .arg(integer("y", "Block y."))
                .arg(integer("z", "Block z."))
                .arg(integer("x2", "Opposite corner x, for a box."))
                .arg(integer("y2", "Opposite corner y."))
                .arg(integer("z2", "Opposite corner z."))
                .arg(integer("dim", "Dimension. Default is the player's."))
                .returns(
                    "material, small, placed, skipped, the block and meta at x, y, z, and natural, isSmall and stone as"
                        + " GT reads that ore back.")
                .onDedicated()
                .example("marionette gt-ores --material Copper --x 0 --y 10 --z 0 --x2 15 --y2 20 --z2 15")
                .build(),
            CommandSpec.of(
                "oc-analyze",
                WORLD,
                "What an OpenComputers geolyzer's analyze() reports for a block, without building a computer. Fires the same event the geolyzer does, so every mod's handler adds its fields.")
                .arg(integer("x", "Block x.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .returns("cancelled and data, the table a Lua script would get.")
                .onDedicated()
                .example("marionette oc-analyze --x 10 --y 4 --z 10")
                .build(),
            CommandSpec.of(
                "oc-call",
                WORLD,
                "Call a callback on the component OpenComputers gives a computer for a block face, such as getSensorInformation on a GT machine. The callback gets no context or arguments, so only ones that ignore them work.")
                .arg(integer("x", "Block x.").required())
                .arg(integer("y", "Block y.").required())
                .arg(integer("z", "Block z.").required())
                .arg(integer("dim", "Dimension. Default is the overworld."))
                .arg(
                    choice("side", "Face the computer touches.", "down", "up", "north", "south", "west", "east")
                        .def("up"))
                .arg(string("method", "Callback name.").required())
                .returns("environment (the class that answered), result, and the callbacks the block has.")
                .onDedicated()
                .example("marionette oc-call --x 10 --y 4 --z 10 --method getSensorInformation")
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
                "link-scan",
                CODE,
                "Check before a launch that the jars in mods/ still link: the classes, fields and methods one mod uses"
                    + " from another that the other jar doesn't have. Catches a NoSuchFieldError from a branch build"
                    + " that's newer or older than the pack in seconds instead of a failed launch. Only references from"
                    + " one jar into packages another mod jar owns are checked, so optional integrations with absent"
                    + " mods, a jar's own leftovers and members inherited from vanilla or the launcher's libraries"
                    + " don't show up.")
                .arg(
                    string(
                        "inject",
                        "Jars, comma separated, to check as if launch had injected them. Pack jars sharing a modid or"
                            + " file name stem with one are left out, as runFullPackClient does. Only problems the"
                            + " injected jars cause or have are listed, unless --all."))
                .arg(bool("all", "With --inject, also list problems the pack already had.").def(Boolean.FALSE))
                .arg(string("from", "Only references made by jars whose file name matches this regex."))
                .arg(string("to", "Only references to classes whose name matches this regex, such as ^gregtech\\."))
                .arg(
                    string(
                        "libs",
                        "Extra jars or folders, comma separated, to read parent classes from. The game folder's own"
                            + " jars, libraries/ and Forge from the Gradle cache are always used."))
                .arg(
                    integer("limit", "Most references to list. The count covers them all.").def(200L)
                        .range(1, 100000))
                .returns(
                    "missing, the count, and byJar, each referring jar with what it can't link and the jar that should"
                        + " have it. unresolved counts references whose parent chain left the readable jars. Also"
                        + " jars, classes, injected, replaced, scope, platformJars and seconds.")
                .cliOnly()
                .example(
                    "marionette link-scan --dir run/fullpack/Client --inject ../GT5-Unofficial/build/libs/gregtech-5.09.55.38.jar")
                .build(),
            CommandSpec.of(
                "side-check",
                CODE,
                "Find code that can run on a dedicated server but uses something client only. A server strips every"
                    + " @SideOnly(CLIENT) method and field as a class loads and won't load a @SideOnly(CLIENT) class, so"
                    + " that line throws NoSuchMethodError, NoSuchFieldError or NoClassDefFoundError the first time it"
                    + " runs there. Singleplayer strips nothing, so no singleplayer test catches it. Reads the mod's"
                    + " bytecode offline, no game needed. Code counts as client only, and isn't checked, when the method,"
                    + " its class or a class it's nested in is @SideOnly(CLIENT), it's a lambda, local class or other"
                    + " synthetic code only used from such code, or (unless --strict) its class extends a client only"
                    + " class or Forge's client API, it's the @SidedProxy client class, it overrides a @SideOnly(CLIENT)"
                    + " method, it takes a client only type, or its class is only ever used from client only code. Code"
                    + " that only runs on the client by convention (a tooltip helper, GT's getTexture) still shows up,"
                    + " see --assume. With --diff, calls from a changed method into the mod's own methods are followed"
                    + " three deep, so a helper doing it shows up with via.")
                .arg(
                    string(
                        "from",
                        "Jars or class folders to check, comma separated. Default is the project's newest -dev jar in"
                            + " build/libs or its build/classes, whichever was built last."))
                .arg(
                    string(
                        "project",
                        "The mod's repo, for its build, its Gradle classpath and --diff. Default is the current folder.")
                            .localPath())
                .arg(
                    string(
                        "classpath",
                        "More jars or class folders, comma separated, to read @SideOnly from. They come first, then"
                            + " Minecraft and Forge (build/classes/java/patchedMc, or ForgeGradle's forgeBin jar), then"
                            + " the project's Gradle classpath."))
                .arg(
                    bool(
                        "gradle",
                        "Ask Gradle for the project's compile and runtime classpath, so other mods' @SideOnly count too."
                            + " Cached in build/marionette until a build file changes.").def(Boolean.TRUE))
                .arg(
                    choice(
                        "side",
                        "client finds client only things used from code that can run on a server. server is the"
                            + " reverse, @SideOnly(SERVER) things used from code that can run on a client.",
                        "client",
                        "server").def("client"))
                .arg(
                    string(
                        "diff",
                        "Only methods changed since this git ref, working tree and untracked files included."
                            + " origin/master... compares the merge base with HEAD, for a review."))
                .arg(string("class", "Only check classes whose name matches this regex."))
                .arg(
                    string(
                        "assume",
                        "Also count methods whose Class.method name matches this regex as client only (server only with"
                            + " --side server), for code that only runs there by convention, such as \\.getTexture$."))
                .arg(
                    bool(
                        "strict",
                        "Only count code as client only through @SideOnly on it or what it's nested in, and lambdas and"
                            + " local classes used from such code. None of the rules marked unless --strict above.")
                                .def(Boolean.FALSE))
                .arg(
                    integer("limit", "Most findings to list. count covers them all.").def(200L)
                        .range(1, 100000))
                .returns(
                    "count and findings, each with class, method, line, source, kind (method, field or class), target"
                        + " (what it uses), why that is client only and, for a helper's use with --diff, via (the calls"
                        + " that get there). targets counts uses per target, most first."
                        + " clientOnlyMethods says how many methods were skipped as client only and why, checked how many"
                        + " were checked. Also input, classpath (where @SideOnly came from), classes, methods (with"
                        + " --diff, the changed ones), diff and seconds.")
                .cliOnly()
                .example("marionette side-check --diff origin/master...")
                .build(),
            CommandSpec.of(
                "hotswap",
                CODE,
                "Swap rebuilt classes into the running game, so a code change doesn't cost a relaunch. They go through"
                    + " the same transformers a normal load does, and changed mixins are reloaded and their targets"
                    + " rebuilt. Method bodies, plus new private static methods and lambdas on Java 8. A new field or"
                    + " other new method still needs a relaunch.")
                .arg(
                    string(
                        "from",
                        "Where the rebuilt classes are, comma separated: a jar, a classes folder, or a build/libs folder"
                            + " (newest jar of the right kind). Default is the class folders the game runs from, or in a"
                            + " Java 17+ dev run the project's build/classes/<language>/main, so a dev run after gradlew"
                            + " classes needs none."))
                .arg(string("class", "Only classes whose name matches this regex."))
                .arg(bool("dry-run", "Say what would be swapped and change nothing.").def(Boolean.FALSE))
                .arg(
                    bool(
                        "build",
                        "Build first, with the task that fits the game it talks to: gradlew classes for a dev run, gradlew"
                            + " reobfJar and its build/libs for a pack. Fails with the compiler's errors when the build"
                            + " breaks.").def(Boolean.FALSE))
                .arg(
                    string("project", "With build, the folder with gradlew in it. Default is the current folder.")
                        .localPath())
                .returns(
                    "sources, scanned, changed, redefined, loadedToSwap (changed classes that weren't loaded yet),"
                        + " added (new classes), notLoadedYet, notLoadable (the other side's classes), mixins (changed, reloaded, targetsRedefined) and failed with"
                        + " the JVM's reason for each class it refused. staticInitChanged lists swapped classes whose"
                        + " static initialiser or constants changed, which need a relaunch to take effect. Don't time"
                        + " anything after a swap: on Java 8 Thread.getStackTrace stays several times slower until a"
                        + " relaunch. With build,"
                        + " build (task and seconds).")
                .onDedicated()
                .example("marionette hotswap --build")
                .build(),
            CommandSpec.of(
                "sqlite",
                CODE,
                "Run a query on a SQLite file in the game folder, read only, with the SQLite driver a mod already brought (Tempora and the like).")
                .arg(string("file", "Database file, relative to the game folder.").required())
                .arg(string("query", "SQL to run. The file is opened read only, so writes fail.").required())
                .arg(
                    integer("limit", "Most rows to return.").def(200L)
                        .range(1, 100000))
                .arg(TIMEOUT_30)
                .returns("columns, rows (each a list in column order), count, truncated and the driver it used.")
                .onDedicated()
                .example("marionette sqlite --file World/logs.db --query \"select name from sqlite_master\"")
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
            CommandSpec.of(
                "profile",
                PROFILE,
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
                .build(),

            CommandSpec.of(
                "render-list",
                RENDER,
                "Record the tile entities the client draws with a special renderer over the next frames: pass, position, classes and whether the tile is stale.")
                .arg(
                    integer("frames", "Frames to record.").def(1L)
                        .range(1, 600))
                .arg(string("class", "Only tiles or renderers whose class matches this regex."))
                .arg(number("radius", "Only tiles within this many blocks of the camera."))
                .arg(
                    bool("stack", "Also say where each draw was called from, one stack per call site.")
                        .def(Boolean.FALSE))
                .arg(
                    integer("limit", "Most tiles to list.").def(200L)
                        .range(1, 20000))
                .arg(TIMEOUT_30)
                .returns(
                    "frames, draws, byPass and byRenderer counts, and tiles with position, pass, tile and renderer class, distance, draws, invalid, stale"
                        + " (the world has a different tile or none there), shadow (drawn by a shader pack's shadow pass) and stack. Tiles drawn"
                        + " from a baked mesh never reach a renderer and don't show up.")
                .example("marionette render-list --frames 5 --class Portal --stack")
                .build(),
            CommandSpec.of(
                "f3",
                RENDER,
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
                RENDER,
                "Take a RenderDoc capture of the next frames. The game has to have RenderDoc loaded from the start (launch --renderdoc), run on LWJGL3 (Java 17+) and use a core profile context, which in GTNH means Angelica. In the full pack the game has crashed shortly after every capture so far, so expect to relaunch.")
                .arg(
                    integer("frames", "Frames to capture.").def(1L)
                        .range(1, 10))
                .arg(
                    string(
                        "name",
                        "Capture file name prefix, inside marionette/captures. Letters, digits, dot, dash and underscore."))
                .arg(TIMEOUT_30)
                .returns("paths of the new .rdc files, frames and the RenderDoc API version.")
                .example("marionette capture-frame --name portal")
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
            CommandSpec.of(
                "dump-blocks",
                DUMP,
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
    /** A week. No wait is meant to be longer, and adding to Long.MAX_VALUE wraps round to a deadline long gone. */
    public static final long MAX_WAIT_MS = 7L * 24 * 3600 * 1000;

    public static long ownWaitMs(Map<String, Object> args) {
        long wait = 0;
        for (String name : new String[] { "timeout", "seconds" }) {
            Object value = args.get(name);
            if (value instanceof Number) wait = Math.max(wait, (long) (((Number) value).doubleValue() * 1000));
        }
        // Callers add their own grace to it, so keep well clear of overflowing into a deadline in the past.
        return Math.min(wait, MAX_WAIT_MS);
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
