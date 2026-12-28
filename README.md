# MarionetteNH

Drive a running Minecraft 1.7.10 game from the command line. Marionette is a mod with a control socket, and a CLI that
talks to it: click, type, place and read blocks, run machines, take screenshots, record video, hot swap code, profile,
and hear about it when something breaks. It works on clients and dedicated servers, from a dev run to the full GTNH
pack, for people, scripts and agents alike.

It replaces the one-off harness: write a test class, rebuild, launch, read the log, exit, for every check.

> **Development only.** Whatever can reach the socket can run commands as you. Don't ship it in a pack and don't run it
> on a machine you share.

## Quick start

It needs Forge and UniMixins, nothing else. Commands for GregTech, NEI, BetterQuesting, OpenComputers and the like say
so when the mod isn't there. Gradle needs a Java 17+ JDK. After cloning, build a release once:

```bash
python3 scripts/release.py --install-hooks
```

```bash
python3 scripts/release.py
```

Then, from the repo of the mod you're testing, start its dev client in a creative test world. This blocks until you're
in, muted, safe from mobs, and with your own mouse and keyboard locked out of the game:

```bash
/path/to/MarionetteNH/bin/marionette launch --task runClient --install --world test
```

`--install` puts the mod in that game's `mods/`. Now look round, do something, check it, and close the game:

```bash
bin/marionette state
```

```bash
bin/marionette give --item minecraft:chest --hotbar 0
```

```bash
bin/marionette screenshot --name first
```

```bash
bin/marionette logs --problems
```

```bash
bin/marionette stop
```

Every command prints one JSON object and exits non-zero when it says `"ok":false`. A failure says what went wrong and
usually what to do next. `bin/marionette help` lists them all.

## What it can do

| | |
| --- | --- |
| Play | `click-slot`, `click-at`, `key`, `type`, `use`, `attack`, and `play` to walk, jump and fight, through the game's own input, so GUIs, NEI and key bindings behave as they do for a player |
| See | `state`, `ui`, `tooltip`, `screenshot` with pixel counts and diffs, `video` with sound, `render-list` |
| Know | `block` and `peek` read any tile entity or field on both sides, `packets`, `recipes`, `events`, `logs --problems` |
| Change | `fill`, `give`, `tp`, `inv-set`, `poke`, `snapshot` and `restore`, quests |
| GregTech | `gt-place`, `gt-build` a multiblock, `gt-feed` it a recipe, `gt-machine --check` why it won't run |
| Time | freeze, step, or run a test area at many times the speed |
| Code | `hotswap` a changed method in seconds, `side-check` for client code on a server, `link-scan` jars before a launch, `perf` and `profile` |
| Wait | `wait-for` a screen, log line, value or file, `sync` with the server, `monitor` for crashes and hangs |

## Habits that save the most time

1. Run a test as one script, not a command at a time: `session`, or a [few lines of Python](docs/guide.md#from-a-script).
2. Never sleep for a guessed time. `--sync` or `sync` for one round trip, `wait-for` for anything longer.
3. Run `monitor` next to anything over a minute, so a crash or a launch that died is heard about at once.
4. Changed some code? `hotswap` takes seconds. If it must be a relaunch, `launch --replay` skips Gradle.
5. Read `alerts` and `error` in every reply before carrying on.

## Documentation

- [Driving a game](docs/guide.md): launching, scripts, several games at once, recording, when things go wrong
- [Commands](docs/commands.md): every command and argument, generated from the code
- [What replaces what](docs/instead-of.md): the usual way of doing something, and the command for it
- [Agents](docs/agents.md): MCP, time limits, sessions, and setup for Claude Code and others
- [How it works](docs/internals.md): the packages, real input, hot swap, the full pack, releases

## Building

Gradle needs Java 17 or newer (`JAVA_HOME`). The mod and CLI themselves run on Java 8.

```bash
./gradlew build
```

After changing the command table:

```bash
./gradlew generateDocs
```

`bin/marionette` runs the last commit on master that built and passed its tests. `bin/marionette-dev` runs this working
tree's own build:

```bash
./gradlew cliJar
```

`python3 scripts/verify.py --dir run/client` runs through every command against a live game and checks the answers, with
`--gt` when GregTech is there. `scripts/verify_server.py` does the same on a dedicated server.
