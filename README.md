# MarionetteNH

A control socket inside a running GTNH 1.7.10 client, so a CLI or agent can stay attached to one game and drive it,
instead of writing a one-off harness, rebuilding, launching, reading logs and exiting for every check.

Development only. Anything that can reach the socket can effectively run commands as you, so don't put this in a
release pack and don't run it on a machine you share.

## Quick start

It needs no mod besides Forge and UniMixins. Commands for GregTech, NEI, BetterQuesting, OpenComputers and the like say
so when the mod isn't there, and everything else works in any 1.7.10 game.

First time after cloning, build a release (needs a Java 17+ JDK for Gradle):

```bash
python3 scripts/release.py --install-hooks
```

```bash
python3 scripts/release.py
```

Then from the repo of the mod you're testing, start its dev client in a creative test world. This blocks until you're in,
muted, safe from mobs, and with the user's own mouse and keyboard locked out:

```bash
/path/to/MarionetteNH/bin/marionette launch --task runClient --install --world test --label "what this is for"
```

Look round, do something, check it, and close the game:

```bash
bin/marionette state
```

```bash
bin/marionette give --item minecraft:chest --hotbar 0
```

```bash
bin/marionette logs --problems
```

```bash
bin/marionette stop
```

Five habits that save most of the time:

1. Run a test as one script, not a command at a time. `session --quiet` or the Python class under "From a script".
2. Never sleep for a guessed time. `--sync` or `sync` for one round trip, `wait-for` for anything longer.
3. Anything over a minute goes in the background with `monitor` next to it, so a crash, a launch that died, or a game
   left idle by a script that ended early is heard about at once and not when a timeout runs out.
4. Changed some code? `hotswap` takes seconds. If it must be a relaunch, `launch --replay` skips Gradle.
5. Read `alerts` and `error` in every reply before carrying on. A failure says what to do next.

"What replaces what" further down maps the usual ways of doing things to commands.

## Using it

`bin/marionette` runs the release built from master. Every commit, merge or amend that moves master starts
`scripts/release.py` in the background, which builds that commit in `releases/build` (a clone, so nobody's half done
working tree gets in), runs the tests, and puts the CLI and both mod jars in `releases/<commit>/`. Once it passes,
`releases/current` points at it and the next `bin/marionette` call runs it. A commit that fails keeps the last good
release, and `bin/marionette version` says which release this is, whether master has moved on, and why it hasn't
moved yet (building, or failed with the log). Releases are never changed once built, so a running CLI or game is never
pulled out from under. After cloning, run `python scripts/release.py --install-hooks` once, then
`python scripts/release.py` for the first release.

So finish a change, test it, and commit it on master, or no other session ever sees it. A Stop hook in
`~/.claude/settings.json` runs `scripts/commit_check.py`, which stops a session from ending its turn while files it
edited here sit uncommitted, once per state of the tree.

Working on Marionette itself, `bin/marionette-dev` runs `build/cli/marionette.jar` from the working tree instead
(`./gradlew cliJar`), with `--install` taking the newest jars in `build/libs`. A dev run loads the working tree too:

```bash
./gradlew runClient
```

Then, from this repo or anywhere with `--dir`:

```bash
bin/marionette state
```

```bash
bin/marionette --dir run/fullpack/Client help
```

`bin/marionette launch` starts the game from a Gradle task and blocks until it has loaded, in any GTNH repo whose game
has this mod in it, on the runtime classpath or in `mods/`:

```bash
bin/marionette launch --task runFullPackClient --world mytest --restart
```

Another repo's dev run loads it from `mods/`, and `--install` puts the release's `-dev` jar there. It takes any other Marionette jar out of `mods/` first, whatever it's called, so two can't load as duplicates.
Without it, and with nothing in that repo's build naming Marionette, `launch` refuses with `no_marionette` before Gradle
starts, since the game would load without it and nothing would ever answer. A game Marionette can't start in fails
fast instead of at `--timeout`: `fml_error` as soon as FML stops on its own error screen before any mod's preInit
(duplicate mods, a missing dependency), and `loaded_without_marionette` ten seconds after FML has loaded with nothing
answering. Either way `launch` closes that game, since nothing can drive it.

```bash
bin/marionette launch --project ../MatterManipulator --install --world test
```

It fails straight away with the end of the log and the newest crash report if the launch dies. `bin/marionette stop` quits
and waits for the process to end, and kills it if it hangs. Both also work on a dedicated server (`--task runServer` or
`runFullPackServer`, EULA accepted for you).

A full pack launched from this repo (`runFullPackClient17` and the rest) gets the release's own reobfuscated jar through
`-PfullPack.selfJar`, rather than building whatever the working tree holds. Launch's reply says so in `selfJar`.

`bin/marionette help` lists everything, `docs/commands.md` is the full reference (generated, don't edit it). Each
command prints one JSON object and exits non-zero if it says `"ok":false`.

`bin/marionette session` keeps one connection open and takes commands on stdin, which is the cheap way for an agent to
stay attached. It stops at the first command that fails or expect that doesn't hold, with a last `session_stopped` line
saying where, so one miss doesn't turn into a run of failures that all follow from it. An expect straight after a failed
command still gets to check it, for a failure the script wants. `session --keep-going` runs on past failures. A failed
action, wait or expect carries `error.context`: the open screen, where the player is and looks, what they hold and what
the crosshair is on. `session --quiet` prints only failures, lines that ask for `--fields`, and a last line saying
how many commands ran. `bin/marionette mcp` serves the same commands as MCP tools on stdio.

### From a script

Every CLI call starts a JVM, about 0.3 seconds. A script that makes more than a few should keep one `session` open on a
pipe rather than call the CLI each time or talk to the socket itself:

```python
import json, os, subprocess

# The full path to this repo's bin, Windows won't start a relative one
CLI = os.path.abspath("bin/marionette" + (".cmd" if os.name == "nt" else ""))

class Game:
    def __init__(self, target):
        # 0 lets it run past the 110 seconds a session gets under Claude Code, for a script run in the background
        env = dict(os.environ, MARIONETTE_MAX_BLOCK_SECONDS="0")
        self.cli = subprocess.Popen([CLI, "session", "--keep-going"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                    text=True, encoding="utf-8", env=env)
        self.target = target

    def __call__(self, line):
        self.cli.stdin.write(self.target + " " + line + "\n")
        self.cli.stdin.flush()
        reply = json.loads(self.cli.stdout.readline())
        if not reply["ok"]:
            raise RuntimeError(line + ": " + reply["error"]["message"])
        return reply["result"]

client = Game("@client")
client("give --item minecraft:chest --hotbar 0")
client("use --x 10 --y 3 --z 10 --side up --move --sync")
client("use --x 10 --y 4 --z 10 --expect-screen GuiChest --sync")
print(client("player")["container"])
```

What saves the most time and wrong results in a script like that:

- `sync`, or `--sync` on `use`, `attack`, `key`, `click-slot`, `click-at`, `window-click` and `send-packet`, instead of
  a sleep. It answers once the server has handled what was sent and run a tick, usually in 0.2 seconds. A sleep that's too
  short looks just like "nothing happened".
- `player` for what the server thinks: the held item, the open container, health, what they ride. A client can show a
  screen the server refused to open.
- `use --expect-screen GuiChest` when a screen should open, and `wait-for --peek` when something takes a while.
- `use` and `attack` wait for the server and client to catch up by themselves when something changed just before, so a
  click straight after a `fill` or on a machine placed a moment ago isn't lost. `--settle false` clicks at once. Other
  commands don't, so `sync` between `give` and `click-slot`, say.
- `tp` rather than `command --text "tp ..."`, which adds half a block to whole numbers and leaves the player falling.
- `give --slot` when a screen is open. `--hotbar` also changes the held slot.
- `poke --undo` at the end, or at the start of the next run after one that was killed.

Under Claude Code, where a Bash call is killed at its timeout and the CLI with it, one run of the CLI blocks for 110
seconds at most, inside the 120 second default (or `BASH_DEFAULT_TIMEOUT_MS` less ten seconds, when that's set). A
call given a longer Bash timeout can set `MARIONETTE_MAX_BLOCK_SECONDS` to match, 540 for 600. `launch` and `wait-for`
that run out of that answer `still_waiting`, with `next`: the commands that carry on from there, and for `launch`
`progress`, the last lines of its log, so you can see how far it got. The game keeps loading meanwhile, and a file wait picks up where it stopped (`--since`,
`--from-byte`). Anything else that would block longer is refused up front with `too_long`, and a session stops before a
line with `out_of_time` and the lines it didn't run. `MARIONETTE_MAX_BLOCK_SECONDS` sets another limit, and 0 turns it
off for a call run in the background.

`--fields player.x,screen`, before the command or among its args, prints only those values of an ok reply, with paths
as `expect` takes them and any that aren't there listed under `missing`. A failure always prints whole:

```sh
bin/marionette state --fields screen,player.target.block
{"ok":true,"result":{"screen":null,"player.target.block":"minecraft:grass"}}
```

`@client`, `@server` or `@<game folder>` in front of a command picks the game, so a server and its client can be driven
side by side without juggling `--dir`. In a session it goes at the start of a line, and `use @server` changes where
lines without one go. MCP tools take it as `target`. A client playing on a server on the
same machine passes on what only a server can do (`tp`, `give`, `fill`, `peek` and so on) by itself, and the reply says
`ranOn`.

```bash
bin/marionette @server launch --task runServer
bin/marionette @client launch --task runClient --server localhost
bin/marionette @server op --player Developer
```

Several agent sessions can work in one checkout at once, each with a game of its own. A session is named by
`MARIONETTE_SESSION`, or else `CLAUDE_CODE_SESSION_ID`, which Claude Code sets for every command it runs. `launch` writes
the session into `marionette/owner.json` in the game folder, and from then on:

- a command with no target goes to this session's own game, wherever it is, before anything newer someone else started
- another session's commands to that game are refused with `other_session` (`hello` and `logs` still work), and so is
  their `launch` into that folder, `--restart` or not
- `--take-over` before the command drives it anyway and makes it theirs
- once the game is gone the folder is free again

A game started without `launch`, with a plain java command from a session's shell, writes that session as its owner
itself (`byHand` in the file), so a server started that way isn't nobody's.

So a second session starts its own game next to the first rather than over it:

```bash
bin/marionette launch --instance b --world test
bin/marionette state
bin/marionette @client:b state
```

### Games nobody uses any more

A game closes itself, saving first, once nothing has used it for 30 minutes. Use is a command, a player on a dedicated
server, or someone at the keyboard of a client whose input is unlocked, which gets 2 hours since it was probably handed
over for a look. `hello`, `threads` and `monitor` don't count, so a monitor left behind doesn't hold its game open, but
a command that is still running does. For the last 5 minutes the title bar and the log count down, and `monitor` prints
`closing_soon`. The next command into that folder says that it closed itself and when. Jars that
`--with-mod` or `--without-mod` swapped go back at the next `stop` or `launch` there.

```bash
bin/marionette keep --for 3h     # hold this game open, --off takes it back
bin/marionette keep              # when does it close?
bin/marionette launch --replay --keep 3h
```

Use `keep` for a long test nothing sends commands to, and on a client that is only driven through its server, since
commands to one don't count for the other. Only a game some session started, or one a command has driven, closes
itself. One you start and play yourself never does. `-Dmarionette.idle=1h`, or `MARIONETTE_IDLE`, sets another limit
for a game as it starts, and 0 turns it off. A server started through a script that restarts it, such as the pack's own
`startserver`, only comes back up, so run the java line itself.

`games` lists every game with Marionette in it on the machine, with its session, RAM and how long it has been idle,
dedicated servers included, which have no window to spot them by.

```bash
bin/marionette games
bin/marionette games --stop-idle              # close those unused for 10 minutes, whoever's they are
bin/marionette games --stop-idle --idle-for 25m
```

`--stop-idle` asks a game to save and close and never kills it. It leaves alone a game with players on, one being kept, an unlocked client within its 2 hours and any it
can't tell about, and says why for each.

### Several games from one folder

`--instance b` makes `run/client-b` on first use, sharing `mods/` and `config/` with `run/client` but with its own
saves, logs and options. It builds and starts through Gradle like a plain launch (an init script moves the task's
working folder), or from the recorded command with `--replay`. Both games run off the same build, so rebuilding while
the other one runs can still break it.

Every game records how it was started in its own folder, so once each session launches an instance of its own, the
base folder's record falls behind. `--replay` starts from the newest record among the folder and its instances, and
swaps any jar from a project's `build/libs` for the newest build of the same mod there, so a dev run replays what is
built now. The reply's `replayRecord` and `newerBuilds` say which record it used and what it swapped. A full pack's
mods live in `mods/`, which a replay leaves alone, so a new Marionette jar there needs `--install`.

A jar changed under a running game breaks it, sometimes much later, on the next class it loads from that jar. So
`launch` refuses with `mods_in_use`, before touching anything, when `--install`, `--without-mod`, `--with-mod` or a Gradle full pack
task would change the jars in a `mods/` that another live game loads from, whichever session it belongs to. A second
game next to a running one goes in with `--replay`, and `--install` of the same jar is fine. Before copying a jar into
`mods/` by hand, `mods-in-use` lists who is using it:

```bash
bin/marionette --dir run/fullpack/Client mods-in-use
```

Instance and `--username` folders stay after their game stops. Most of one is links into its base folder, so deleting
it by hand can delete through a link into the base's `mods/` or `config/`. `instances` lists them with who launched
each last and how much is their own, and `--remove` takes the links away first and only then deletes the rest. It
won't touch a folder a game is running in, or one another session launched last unless `--force`:

```bash
bin/marionette --dir run/fullpack/Client instances
bin/marionette --dir run/fullpack/Client instances --remove titletest
```

With several games open their windows all have the same title, so a session's game says whose it is in its title bar.
`launch` puts `Claude: <session>` there as soon as the mod loads, with the instance or `--username` after it, and
`--label` picks the text instead. `window-title --text` changes it on a game that's already up, such as one you took
over. A person launching with no session gets the pack's usual title.

```bash
bin/marionette launch --label "Claude: GT5U pr 9062 review" --world test
bin/marionette window-title --text "Claude: GT5U pr 9062 review (second try)"
```

With neither variable set (a person at a terminal) nothing is checked, and a launch there clears any session's claim.

Arguments that aren't ASCII (Cyrillic, CJK) get through on Windows too. Java reads its command line in the ANSI code
page, so `bin/marionette` also hands them over in an environment variable, and from anywhere else the CLI asks Windows
for its real command line when an argument has a `?` in it.

A typical run:

```bash
bin/marionette launch --task runFullPackClient --world mytest
bin/marionette chat --text "/give @p minecraft:diamond_sword"
bin/marionette key --key E
bin/marionette ui
bin/marionette tooltip --slot 36
bin/marionette click-slot --slot 36
```

A game Marionette launches starts muted, saved in `options.txt` as well, and `hello` says `muted` (`--sound` keeps
sound on). With `--world` the player is made safe the moment they're in: `safe` makes them creative, flying if in the
air, full health, peaceful everywhere with mob spawning off, and kills hostile mobs nearby, and its reply in `safe`
says so, with a warning when there's no ground under them. `--safe false` is for a test that needs survival or mobs.
Run `safe` again after a respawn, a dimension change or a long teleport. It runs on the server thread, so it works the
same in a dev run, a full pack and on a dedicated server, with no field names to get right.

`python scripts/verify.py --dir run/client` runs through every command against a live game and checks the answers.
Use it after changing anything on the game's side, with `--gt` when GregTech is there.

### Recording video and sound

```bash
bin/marionette video --seconds 10 --name portal        # records, then answers with the file
bin/marionette video --start --name flow               # or around a few commands
bin/marionette video --stop
```

Recordings go in `<game>/marionette/videos`, with a `-sheet.png` next to each one: frames side by side with their
times, for whoever can look at a picture but not play a video. The reply lists every sound that was heard, how often,
when it first played and how loud, so "did it make a noise" needs no ears.

It's recorded inside the game with nothing but Java and OpenGL, so it works the same on Windows, Linux and macOS and on
Java 8 and newer, and the window can be behind others. The sound is the game's own: Marionette watches what the game's
sound engine plays and mixes the same samples again. That needs no loopback device, leaves other programs out, and works
in a muted game without making a noise.

- An mp4 is made with the `ffmpeg` on the `PATH` (or in `MARIONETTE_FFMPEG`), or with macOS's own converter. With
  neither it stays a `.mov` of Motion JPEG, which is about ten times the size and plays in VLC and mpv.
- A machine with no sound device still gets sound with `ALSOFT_DRIVERS=null` in the game's environment, on Java 17+.
- Sounds a mod plays through OpenAL directly, past Minecraft's sound engine, aren't in it. OpenComputers' beeps are one.
- A frame costs the game about a millisecond (`grabMs`). When compressing falls behind, frames are left out (`dropped`)
  and the sound stays in step.
- If the game crashes, the `.mov` still plays up to the last few seconds.

### When it goes wrong

A client notices the screens that mean something went wrong the moment they open: the death screen, a disconnect, a
crash screen (BetterCrashes' in GTNH), FML's load error screens and vanilla's error and out of memory screens. A
singleplayer join that is still waiting a minute after its server came up is trouble too (`join_stalled`), since a
local connection never times out on its own. Each one is trouble, and three things happen:

- Any command that takes a while (`wait-for`, `world`, `connect`, `tick-step` and the rest) stops at once with code
  `trouble` and the details, rather than sitting out its timeout on a death screen. A wait for that very screen still
  gets its answer.
- The next reply carries it in `alerts`, once, so nobody carries on blind. Trouble nobody has been told about stops the
  next wait straight away too.
- It goes in the event log as `trouble`.

`launch` fails with code `crashed` as soon as the game writes a crash report while loading, even when it stays up on a
crash screen, and with `trouble` when it comes up on one. `hello` has `trouble` while such a screen is open.

A game that hangs is caught too. A hung client thread never gets to a command or its timeout, so while a command waits
for its reply the CLI checks every few seconds that the game still runs frames (ticks, for a server). Once it hasn't for
60 seconds, the command stops with code `stalled` and the stacks of the client and server threads, which is usually
enough to see the deadlock. Loading a world or reloading resources gets 300 seconds, since both run no frames for a
while in a full pack, and a thread busy with one of Marionette's own commands (a dump, a profile) isn't hung at all, so
that command's own timeout is what ends the wait. `--stall SECONDS` or `MARIONETTE_STALL_SECONDS` changes the limit, 0 turns it off. The command
may still run if the game comes back, and its late reply is dropped rather than taken for the next one.

A wait also stops when what it waits on has failed. `wait-for` on a screen, event, item, log line, peek value or
file fails with `problem_logged` as soon as a new exception (a stack trace, or a FATAL) lands in the log, with the
message and the top of the stack in the error. Exceptions that kept repeating before the wait started count as noise and
are left alone, `--ignore-log REGEX` leaves out more and `--fail-on-problems false` turns it off. `--fail-log REGEX`
stops on a line of your own, and `--stuck SECONDS` stops a peek value or a file that has stopped moving. `chat` with a
/command and `command` fail when the command answers in red, the way vanilla and Forge say it failed:
`unknown_command`, `no_permission`, `command_usage` or `command_failed`.

```bash
bin/marionette chat --text "/multicalc_parity full"
bin/marionette wait-for --file run/client/multicalc-parity.log --matches "^Checked \d+" --timeout 600
```

To hear about it without asking, `monitor` prints a JSON line for each thing worth knowing as it happens: trouble,
`ready` when a load finishes, world changes, a new crash report, `stalled` when the client thread stops drawing, log
lines matching `--log`, `idle` once nothing has sent the game a command for a minute (`--idle SECONDS`), and `exited`,
which also covers a launch that died before its game was up and has the end of its log. Started before the launch, it
needs `--dir`, as there's no game to find yet. In Claude Code, run it with the Monitor tool so each line arrives as a
notification, or in the background with `--until` so it ends on the first one. It only reads, so it works on another
session's game and never takes the alerts meant for whoever drives it. Alerts belong to the game they happened in,
so with several sessions each one only hears about its own games, and `monitor` with no `--dir` picks the caller's own
game like every other command.

```bash
bin/marionette monitor --until trouble,exited
bin/marionette monitor --log "Exception|ERROR.*gregtech" --timeout 600
```

### What replaces what

| Instead of | Use |
| --- | --- |
| a throwaway class to read a tile entity or field | `block`, `peek` |
| `setBlock` loops to build a test multiblock | `gt-place`, `gt-build`, `gt-machine` |
| reading a save's NBT to see why a machine stopped | `gt-machine --check` in the loaded world |
| powering and filling a machine by hand to test a recipe | `gt-feed --item ... --fluid ... --fix --run` |
| `javap` on pack jars | `class-info`, mixins included |
| a six minute launch that dies with NoSuchFieldError because a branch jar is newer or older than the pack | `link-scan --inject <jars>` first, a few seconds |
| singleplayer tests to show server code never calls client only code, which they can't (singleplayer strips nothing) | `side-check` in the mod's repo, offline in seconds, `--diff origin/master...` for a review |
| grep the log in a loop | `wait-for --log REGEX` |
| wondering if the client got the NBT | `block` shows both sides and the keys that differ |
| Flyby plus hand-parsing JFR | `perf`, `profile` |
| grepping source for a recipe | `items`, then `recipes` |
| clicking Multiplayer, Direct Connect and Join by coordinates | `connect --address localhost`, or `launch --server` |
| editing options.txt and restarting for another language | `language --code ru_RU` |
| `command --text "op Name"` on an offline server | `op --player Name` |
| clicking a language, world or server list row | `ui` lists the rows, then `click-list --index n` |
| two `--dir` calls to test a server and its client | `@server` and `@client`, in `session` as well |
| moving a mod's jar out of `mods/` for a "client without the mod" test | `launch --without-mod tempora`, `stop` puts it back |
| opening the inventory to read the held item's tooltip | `tooltip --held` or `tooltip --hotbar 3` |
| a hand rolled PNG decoder to check a colour is on screen | `screenshot --count x0,y0,x1,y1 --rgb-min r,g,b --rgb-max r,g,b` |
| rain or nightfall spoiling a batch of screenshots | `weather --set clear --time 6000` (holds by default) |
| a player logged in so machines on a server keep ticking (an empty dimension stops a minute after it empties) | `chunk-load --x .. --z .. --radius 1`, `--release` when done |
| opening a mod's SQLite log from Python | `sqlite --file <db> --query "..."`, read only |
| GL probing to find which tile entity drew something | `render-list --frames 3 --class Portal --stack` |
| F3 combos and Angelica's visualisers by hand | `key --key G --with F3`, `f3 --id minecraft:visualize_solid_faces --status alwaysOn` |
| attaching RenderDoc and pressing F12 at the right moment | `launch --renderdoc true`, then `capture-frame` (Java 17+) |
| keeping hands off the mouse while a screenshot run goes | nothing, `launch` locks your input out of the game. `input-lock --off` to take it back |
| relaunching the pack to try a changed method | `gradlew reobfJar`, then `hotswap --from build/libs`. In a dev run `gradlew classes`, then `hotswap` |
| a rebuild to flip a debug flag or config field | `poke --root class --class x.Config --path flag --value true` |
| a `/setblock` loop to clear or floor a test area (1.7.10 has no `/fill`) | `fill --x .. --y .. --z .. --x2 .. --y2 .. --z2 .. --block minecraft:stone` |
| rockets and portals to test something in another dimension | `tp --dim -1` |
| swapping a fixed jar into `mods/` by hand to compare it with the shipped one | `launch --replay --with-mod <jar>`, `stop` puts the pack's own back. `hotswap --from` is quicker for method bodies |
| a sleep after a click or a packet, so the server has time to handle it | `sync`, or `--sync` on the command |
| `peek` calls for a player's held slot, open container or health on the server | `player`, `--player Name` for one of several |
| a `finally` that pokes the old values back | `poke --undo`, `poke --list` shows them |
| `/give`, then shuffling the item into the hand | `give --item modid:name@meta --hotbar 0`, `--nbt` for a tag |
| mobs and dropped items left over from the last test | `entities --kill`, or `--class EntityItem` to see what dropped |
| scrolling the log for exceptions after a change | `logs --problems`, then `--cursor` from its reply to see only new ones |
| a screen recorder pointed at the game's window, or a row of screenshots to see something move | `video --seconds 10` |
| diffing two screenshots in Python | `screenshot --name after --diff before` |
| waiting out a slow reactor, crop or long recipe in real time | `tick-warp --speed 0`, which also speeds up AE2, conduits and gates |
| a client and a player to place ProjectRed wires, gates or covers | `use-item --item ... --x .. --y .. --z ..` as a fake player |
| a throwaway mod logging a field or redstone every tick | `watch --path heat` or `watch --power`, one line per change |
| decoding ProjectRed wire and gate NBT by hand | `block`, its `parts` have colours, signals, directions and gate inputs |
| reflection to see what power a block gets | `redstone`, per side, or `--x2 ..` for a whole box |
| a hopper or a GUI to reset a machine's contents | `inv`, then `inv-set --slot n --item ... --nbt ...` |
| relaunching or rebuilding a test area after each run | `snapshot` once, `restore` before every run |
| editing a quest in the GUI, `/bq_admin default save`, then copying DefaultQuests by hand | `quest-edit ... --save`, or `quest-save --to <modpack>/config/betterquesting/DefaultQuests` |
| hand editing a quest's JSON file, and its formatting drifting from BetterQuesting's | `quest --out q.json`, edit it, `quest-edit --from q.json` |
| `key --key ESCAPE` to close a screen, which opens the pause menu and pauses a singleplayer server when none is open | `close`, which does nothing with no screen open. A bare Escape is refused (`would_pause`), and server commands fail with `game_paused` while the pause menu is up |
| a loop of `peek` calls waiting for a value | `wait-for --peek path --equals value`, or `--changes` |
| Python around a session to check its replies | `expect --path player.gameMode --equals creative` lines in the session file |
| guessing what crosses the wire | `packets --seconds 5`, `--class` to dump fields |
| a fresh world and a rebuilt test setup every run | `world --leave`, `world --snapshot base` once, `world --restore base` |
| a second machine or account for a two player test | `world --lan`, then `launch --username Other --server localhost:25565` and `@client:Other` |
| two agent sessions sharing `run/client`, one's commands landing in the other's game | nothing, each session's commands go to its own game, and `launch --instance <name>` gives the second one a game of its own |
| copying the Marionette jar into another repo's `mods/` | `launch --install` |
| sitting out `launch`'s whole timeout on a game that came up without Marionette, or stuck on FML's duplicate or missing mods screen | nothing, a dev run with no Marionette jar in `mods/` is refused with `no_marionette` (pass `--install`), FML's screen fails at once with `fml_error`, and a game that loads without Marionette fails with `loaded_without_marionette`. launch closes the game in both |
| `gradlew reobfJar` then `hotswap --from build/libs` | `hotswap --build` |
| `-XX` flags by hand so hotswap takes more than method bodies | `launch --structural`, and `--java jbr` for any change |
| going through Gradle to relaunch a game | `launch --replay`, which also picks up a dev run's newest build from `build/libs` |
| reading every load error again after each launch | `logs --problems --cursor <launch's logCursor>`, or `--baseline file` |
| copying a jar into a `mods/` folder another session's game is running from | `mods-in-use` first, and `launch --install`, which won't change a jar under a running game |
| looking through java processes for a server someone forgot | `games`, and `games --stop-idle` to close the unused ones |
| a game that closed itself in the middle of a long quiet test | `keep --for 3h`, or `launch --keep 3h` |
| deleting an `--instance` folder by hand | `instances --remove`, which never follows a link into the base |
| sitting out a command's timeout on a hung game | nothing, a call stops with `stalled` and the stuck threads' stacks after 60 seconds without a frame |
| `until [ -s report.log ]; do sleep 10; done` after a chat command | `wait-for --file report.log`, `--matches REGEX` for a line in a file written bit by bit |
| sitting out a wait's timeout when the command behind it threw | nothing, waits stop with `problem_logged` and the stack. `--fail-log REGEX` for your own failure line, `--stuck 30` for a value or file that stops moving |
| reading chat replies to see whether a command worked | nothing, `chat` and `command` fail with `unknown_command`, `command_usage` or `command_failed` when it answered in red |
| reading a whole session's output for the first failure, and the failures that followed from it | nothing, `session` stops at the first one with `session_stopped`. `--keep-going` for the old way |
| a `state` call after a failed click or wait to see where the player ended up | nothing, the failure has `error.context` |
| `look --x 962.5 --y 4.5 --z -598.5` then `use`, which can land on the block next to it and carry on | `use --x 962 --y 4 --z -598`, which checks the raytrace first and fails `wrong_target` without clicking |
| `tp` close, `look`, `use`, then `wait-for --screen` | `use --x .. --y .. --z .. --move --expect-screen GuiChest` |
| `ui` to find a button's x and y, then `click-at` | `click-at --text Done` |
| piping a reply through python, jq or grep for two values | `--fields a.b,c` |
| a session's whole output read back for a run that worked | `session --quiet` |
| a launch or long wait killed with its Bash call, or a background call left for ten minutes, then guessing where it got to | nothing, it stops at 110s with `still_waiting`, how far it got and the commands that carry on |
| `./gradlew runFullPackClient` and a few minutes' wait | `--task runFullPackClient17`, in a world in about a third of the time |
| a dozen commands after every launch to mute the game and make the player creative and peaceful, with names that differ between a dev run and a pack | nothing, `launch` mutes it and `--world` runs `safe`. `safe` again after a respawn or a dimension change |
| `poke mWorks true` before `gt-feed --run` | nothing, `--run` switches it on, or `gt-feed --enable` |
| polling `state` to spot a death, disconnect or crash screen, or a wait sitting out its timeout on one | nothing, waits stop with code `trouble` and replies carry `alerts`. `monitor --until trouble` to be told while doing something else |
| ores placed with `use-item`, which miners ignore | `gt-ores --material Copper`, natural like world gen's |

## How it works

Everything is under `src/main/java/com/gtnewhorizons/marionettenh`:

| Package | What's in it |
| --- | --- |
| `command` | The commands' names, arguments and help, one class per group in `command/table`. The CLI's help, both sides' argument checks, `docs/commands.md` and the MCP tools all come from it |
| `cli` | `bin/marionette`: targets, sessions, `mcp`, `monitor`. Starting games is in `cli/launch`, `side-check` and `link-scan` in `cli/analysis` |
| `network` | The control socket. It binds to loopback only and wants the token on every request. The port and token are in `<game>/marionette/control.json`, written fresh each launch and removed on exit |
| `client` | The game side. `client/command` has a class per kind of command, listed in `GameCommands`. `client/input` feeds and locks the mouse and keyboard, `client/render` is RenderDoc and `render-list` |
| `common` | What also runs on a dedicated server: `command` (listed in `ServerCommands`), `world`, `inspect` (peek, poke, watch, record), `network` (packets), `profiling`, `hotswap` and `data` (dumps, SQLite) |
| `compat` | Everything that needs another mod, a package each. All of it is optional and checks the mod is there first |
| `session`, `log`, `util` | Plain Java the CLI and the game share: the files that say which game is running, log reading, JSON |
| `mixins` | A coremod with early mixins (UniMixins, already in every GTNH pack), see below |
| `agent` | The Java agent `hotswap` loads into the game. All it does is keep the `Instrumentation` it is handed. It ships in the CLI jar, which is also the agent jar |

- To add a command, add a row in its group's class in `command/table` and a handler in `GameCommands` or
  `ServerCommands`, then run `./gradlew generateDocs`. A test fails when the docs go stale.
- Client handlers run on the client thread, pumped from the tick and render events. Anything that spans frames (a click,
  a hover, a wait) is a `Deferred` polled each frame. Only `hello` is answered on the socket thread, so you can tell a
  hung client from a dead one.
- Commands that touch the world run on the server thread, pumped between ticks, and from a client they go to the
  integrated server's thread the same way. They still answer while the world is frozen.
- `agent`, `cli`, `command`, `log`, `session` and `util` make up the CLI jar, so they use no game classes, and `common`
  and `network` use nothing from `client`. `PackagesTest` checks both.
- The mixins are an inject on `TileEntityRendererDispatcher` for `render-list`, which costs a static boolean read per draw
  when nothing is recording, one on `MouseHelper` so `input-lock` can stop the game grabbing or warping the cursor, and
  one on `NetworkSystem` that fixes a vanilla race which now and then left a singleplayer world loading for ever. The coremod also loads RenderDoc before the window opens when
  `launch --renderdoc` asks for it.

### Real input

`click-slot`, `click-at`, `key` and `type` append real events to LWJGL's own input queues, so the game reads them with
`Mouse.next()` and `Keyboard.next()` like anything else and GuiScreen, NEI and KeyBinding all behave normally. Clicks
also hold `Mouse.isButtonDown` for a tick, since GuiSlot lists (languages, worlds, servers) poll that in `drawScreen`
and never look at the event. `scroll` sends wheel events the same way.
`InputDriver` has one backend for LWJGL2 (Java 8) and one for lwjgl3ify (Java 17+), because lwjgl3ify replaces those
classes' internals.

`use` and `attack` with `--x --y --z` (and `--side`) aim at that block before pressing anything. They turn the player at
the face's selection box, the middle first and then points further out, and run the game's own raytrace after each try.
Only a crosshair that lands on that block and face gets a click. Otherwise it fails with `wrong_target`, saying what the
crosshair hit and whether the block is out of reach, behind something or facing away, and nothing is clicked. `--move`
teleports to a free spot in front of the face first when it can't be clicked from where you are.
`--expect-screen GuiChest` then waits for the screen it should open, and `click-at --text Done` clicks a button by its
label, so a GUI flow needs neither `ui` for coordinates nor a separate `wait-for`.

`input-lock` keeps your real mouse and keyboard out while Marionette drives, and `launch` turns it on from the first
frame (`--input-lock false` to skip it). On LWJGL2 the wrapper around LWJGL's input implementation reads the real events
and throws them away, freezes the polled cursor and wipes key and button state. On lwjgl3ify the real input arrives as
SDL events, so those event types get switched off in SDL. Marionette's own events never go through either path, so they
still land. A `MouseHelper` mixin stops the game grabbing the cursor or warping it to the middle of the window, so the
pointer stays yours for other windows. Closing the window still works. `input-lock --off` hands everything back.

`tooltip` moves the real mouse and reads back what actually gets drawn. On LWJGL2 the position is pinned at LWJGL's own
poll, because Angelica polls in the middle of a frame and would otherwise overwrite it. With ChromaticTooltips installed,
as in the pack, the text comes from its `TooltipContext` (`source: chromatictooltips`). Without it the text comes from the
end of NEI's handler chain (`source: nei`), which includes NEI's "Unnamed" fallback when `getTooltip` throws. The reply's
`landed` field says whether the mouse really reached the slot, so an empty tooltip means something.

### Quests

GTNH edits its quest book in game and saves it with `/bq_admin default save`, so the files always come out in
BetterQuesting's own format. The quest commands keep that: a change is made on a copy of the quest or line, the way the
editor makes it, and handed to the same server code the editor's packets reach (`NetQuestEdit` and the chapter
equivalent). `quest-save` is BetterQuesting's own save and waits for its IO threads to finish every file. Run them in a
singleplayer world, or against a server with `@server`.

```bash
bin/marionette quest-load --from ../GT-New-Horizons-Modpack/config/betterquesting/DefaultQuests --edit-mode true
bin/marionette quest --quest "Baked Potatoes"
bin/marionette quest-edit --quest "Baked Potatoes" --desc "First line.\n\nSecond paragraph." --dry-run
bin/marionette quest-edit --quest "Baked Potatoes" --task-add bq_standard:retrieval --task-items minecraft:carrot*3
bin/marionette quest-save --to ../GT-New-Horizons-Modpack/config/betterquesting/DefaultQuests
```

`quest-save --to` makes the checkout's folder exactly what the save wrote, writing only files that changed, and says
which. On Windows a quest whose name only changed case keeps its old file name, the same as git there would, and
line endings don't count as a change. Bigger edits are easiest as a file: `quest --out q.json`, edit it, then
`quest-edit --from q.json`, which reads it back the way loading DefaultQuests does.

BetterQuesting is a compile time dependency only (3.9.4-GTNH). Without it the quest commands answer
`no_betterquesting`.

### Hot swap

`hotswap` puts rebuilt classes into the running game through the JVM's class redefinition, so trying a changed method
doesn't cost a relaunch. That needs a Java agent, and the game can't give itself one, so the first `hotswap` has the CLI
attach to the game and load its own jar as the agent (through a JDK from `~/.gradle/jdks` when the CLI's
own Java is a bare JRE).

New bytes don't go to the JVM as they are. They go through `LaunchClassLoader`'s transformer chain first, the same as
a normal load, so the swapped class is deobfuscated, access transformed and has its mixins applied. On Java 17+ the
RetroFuturaBootstrap chain runs as well. A changed mixin class is handed to Mixin's own `reload`, and the classes it
targets are rebuilt from their original bytes and swapped.

What counts as changed: for a jar, any class whose bytes differ from what the game loads (or from the last swap). For
the class folders a dev run loads from, any class file written since the game started. A changed class that wasn't
loaded yet is loaded and then swapped, so it can't turn up later with stale code.

The JVM swaps method bodies. Java 8 to 12, so the Java 8 pack, also takes new private static methods, which is what a
new lambda compiles to. A new field or any other new or removed method is refused, the reply's `failed` says which
class and why, and that one needs a relaunch. On Java 13+ `launch --jvm -XX:+AllowRedefinitionToAddDeleteMethods` gets
the private methods back, and a JetBrains Runtime with `-XX:+AllowEnhancedClassRedefinition` takes anything.

Redefinition never runs a static initialiser again, so code that only runs once stays as it was: a changed constant,
a table built in a static block, a recipe or block registered at load. That needs a relaunch too.

Checked in the Java 8 full pack on 2026-11-16: a changed handler, a changed mixin body (its vanilla target rebuilt and
swapped) and a new private static method all went live in about six seconds of `reobfJar` plus the swap, against two
and a half minutes for a relaunch. A new field came back in `failed` with the JVM's reason.

`hotswap --build` runs the right Gradle task for the game first. `staticInitChanged` in the reply lists swapped classes
whose static initialiser or constants changed, which keep their old values until a relaunch. `launch --structural`
starts a Java 9+ JVM with the flags above, and `launch --java jbr` replays the game on a JetBrains Runtime from
`~/.gradle/jdks`, where a new field or method goes in too (checked 2026-11-27 with `runClient21`).

### Tick freeze

`tick-freeze` is the same thing the pause menu does. The client gets the game's paused flag set at the start of each
tick, and the integrated server thread parks at the start of its tick. GUIs and rendering keep going. The server also
stops processing packets, so a slot click while frozen shows up on the client but only lands on the server at the next
step or unfreeze, same as clicking while paused.

### Full pack

```bash
./gradlew runFullPackClient
./gradlew runFullPackClient17
```

`gradle/fullpack.gradle.kts` (from GT5-Unofficial) downloads a GTNH daily, swaps this mod's reobfuscated jar in and runs
the whole pack. Instances live in `run/fullpack`. Everything reflective goes through `Reflect` with MCP and SRG names,
since a real pack only has SRG.

`runFullPackClient` runs the Java 8 pack in `run/fullpack/Client`. `runFullPackClient17` runs the Java 17+ pack in
`run/fullpack/Client17` on Java 21 (`-PfullPack.clientJava`), started the way Prism would from the patches in the
daily's zip, with the libraries they name downloaded once into Gradle's cache. Here a `launch --replay` of it is in a
world in about 70 seconds, where the Java 8 pack takes 150 to 250. With `launch --structural --java jbr` it takes any
class change in a hot swap. Use the Java 8 one when a bug might be Java 8's or LWJGL 2's.

## Building

Gradle needs Java 17 or newer (`JAVA_HOME`). The mod and CLI themselves run on Java 8.

```bash
./gradlew build
```

After changing the command table:

```bash
./gradlew generateDocs
```
