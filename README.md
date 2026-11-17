# MarionetteNH

A control socket inside a running GTNH 1.7.10 client, so a CLI or agent can stay attached to one game and drive it,
instead of writing a one-off harness, rebuilding, launching, reading logs and exiting for every check.

Development only. Anything that can reach the socket can effectively run commands as you, so don't put this in a
release pack and don't run it on a machine you share.

## Using it

Put the jar in `mods/` next to NEI, or use a dev run:

```bash
./gradlew runClient
```

```bash
./gradlew cliJar
```

Then, from this repo or anywhere with `--dir`:

```bash
bin/marionette state
```

```bash
bin/marionette --dir run/fullpack/Client help
```

`bin/marionette launch` starts the game from a Gradle task and blocks until it has loaded, in any GTNH repo that has this
mod on its runtime classpath:

```bash
bin/marionette launch --task runFullPackClient --world mytest --restart
```

It fails straight away with the end of the log and the newest crash report if the launch dies. `bin/marionette stop` quits
and waits for the process to end, and kills it if it hangs. Both also work on a dedicated server (`--task runServer` or
`runFullPackServer`, EULA accepted for you).

`bin/marionette help` lists everything, `docs/commands.md` is the full reference (generated, don't edit it). Each
command prints one JSON object and exits non-zero if it says `"ok":false`.

`bin/marionette session` keeps one connection open and takes commands on stdin, which is the cheap way for an agent to
stay attached. `bin/marionette mcp` serves the same commands as MCP tools on stdio.

`@client`, `@server` or `@<game folder>` in front of a command picks the game, so a server and its client can be driven
side by side without juggling `--dir`. In a session it goes at the start of a line, and `use @server` changes where
lines without one go. MCP tools take it as `target`.

```bash
bin/marionette @server launch --task runServer
bin/marionette @client launch --task runClient --server localhost
bin/marionette @server op --player Developer
```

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

`python scripts/verify.py --dir run/client` runs through every command against a live game and checks the answers.
Use it after changing anything in `client/` or `common/`, with `--gt` when GregTech is there.

### What replaces what

| Instead of | Use |
| --- | --- |
| a throwaway class to read a tile entity or field | `block`, `peek` |
| `setBlock` loops to build a test multiblock | `gt-place`, `gt-build`, `gt-machine` |
| reading a save's NBT to see why a machine stopped | `gt-machine --check` in the loaded world |
| powering and filling a machine by hand to test a recipe | `gt-feed --item ... --fluid ... --fix --run` |
| `javap` on pack jars | `class-info`, mixins included |
| grep the log in a loop | `wait-for --log REGEX` |
| wondering if the client got the NBT | `block` shows both sides and the keys that differ |
| Flyby plus hand-parsing JFR | `perf`, `profile` |
| grepping source for a recipe | `items`, then `recipes` |
| clicking Multiplayer, Direct Connect and Join by coordinates | `connect --address localhost`, or `launch --server` |
| editing options.txt and restarting for another language | `language --code ru_RU` |
| `command --text "op Name"` on an offline server | `op --player Name` |
| clicking a language, world or server list row | `ui` lists the rows, then `click-list --index n` |
| two `--dir` calls to test a server and its client | `@server` and `@client`, in `session` as well |
| waiting out a slow reactor, crop or long recipe in real time | `tick-warp --speed 0`, which also speeds up AE2, conduits and gates |
| a client and a player to place ProjectRed wires, gates or covers | `use-item --item ... --x .. --y .. --z ..` as a fake player |
| a throwaway mod logging a field or redstone every tick | `watch --path heat` or `watch --power`, one line per change |
| decoding ProjectRed wire and gate NBT by hand | `block`, its `parts` have colours, signals, directions and gate inputs |
| reflection to see what power a block gets | `redstone`, per side, or `--x2 ..` for a whole box |
| a hopper or a GUI to reset a machine's contents | `inv`, then `inv-set --slot n --item ... --nbt ...` |
| relaunching or rebuilding a test area after each run | `snapshot` once, `restore` before every run |

## How it works

- `command/` is plain Java shared by the game and the CLI. `CommandTable` is the only list of commands. The CLI's help,
  both sides' argument checks, `docs/commands.md` and the MCP tools all come from it, and a test fails when the docs go
  stale. To add a command, add a row and a handler in `GameCommands`.
- `server/` is the socket. It binds to loopback only and wants the token on every request. The port and token are in
  `<game>/marionette/control.json`, written fresh each launch and removed on exit.
- `client/` is the game side. Handlers run on the client thread, pumped from the tick and render events. Anything that
  spans frames (a click, a hover, a wait) is a `Deferred` polled each frame. Only `hello` is answered on the socket
  thread, so you can tell a hung client from a dead one.
- `common/` is what also runs on a dedicated server. Commands that touch the world run on the server thread, pumped
  between ticks, and from a client they go to the integrated server's thread the same way. They still answer while the
  world is frozen.

### Real input

`click-slot`, `click-at`, `key` and `type` append real events to LWJGL's own input queues, so the game reads them with
`Mouse.next()` and `Keyboard.next()` like anything else and GuiScreen, NEI and KeyBinding all behave normally. Clicks
also hold `Mouse.isButtonDown` for a tick, since GuiSlot lists (languages, worlds, servers) poll that in `drawScreen`
and never look at the event. `scroll` sends wheel events the same way.
`InputDriver` has one backend for LWJGL2 (Java 8) and one for lwjgl3ify (Java 17+), because lwjgl3ify replaces those
classes' internals.

`tooltip` moves the real mouse and reads back what actually gets drawn. On LWJGL2 the position is pinned at LWJGL's own
poll, because Angelica polls in the middle of a frame and would otherwise overwrite it. With ChromaticTooltips installed,
as in the pack, the text comes from its `TooltipContext` (`source: chromatictooltips`). Without it the text comes from the
end of NEI's handler chain (`source: nei`), which includes NEI's "Unnamed" fallback when `getTooltip` throws. The reply's
`landed` field says whether the mouse really reached the slot, so an empty tooltip means something.

### Tick freeze

`tick-freeze` is the same thing the pause menu does. The client gets the game's paused flag set at the start of each
tick, and the integrated server thread parks at the start of its tick. GUIs and rendering keep going. The server also
stops processing packets, so a slot click while frozen shows up on the client but only lands on the server at the next
step or unfreeze, same as clicking while paused.

### Full pack

```bash
./gradlew runFullPackClient
```

`gradle/fullpack.gradle.kts` (from GT5-Unofficial) downloads a GTNH daily, swaps this mod's reobfuscated jar in and runs
the whole pack on Java 8. Instances live in `run/fullpack`. Everything reflective goes through `Reflect` with MCP and SRG
names, since a real pack only has SRG.

For Java 17+, run `./gradlew prepareFullPackClient17`, then `scripts/run_fullpack17.py --zip <the daily's java17 zip>`.
It builds the launch from the patches in the zip and takes libraries from Prism's cache.

## Building

Gradle needs Java 17 or newer (`JAVA_HOME`). The mod and CLI themselves run on Java 8.

```bash
./gradlew build
```

After changing the command table:

```bash
./gradlew generateDocs
```
