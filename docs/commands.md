# marionette commands

Generated from `CommandTable`. Do not edit by hand. Run `gradlew generateDocs` after changing it.

## Session

### `hello`

Check the connection and see which game is on the other end.

MCP tool: `hello`

Answered on the socket thread, it never touches game state.

Returns: Mod, Minecraft and Java versions, game folder, input backend, whether the client thread is pumping, how long since its last frame, and its stack when it looks stuck.

```bash
marionette hello
```

### `quit`

Close the game cleanly through mc.shutdown().

MCP tool: `quit`

Returns: {stopping:true}. The socket closes shortly after.

## Observe

### `state`

Snapshot of the client: screen, world, player, ticks, fps, event cursor.

MCP tool: `state`

Returns: Screen, world, player, what the crosshair is on, tick counters, fps and the event cursor.

```bash
marionette state
```

### `inventory`

The player's inventory, without needing a screen open.

MCP tool: `inventory`

Returns: hotbar slot, armor, and every occupied inventory slot.

```bash
marionette inventory
```

### `ui`

Widgets of the open screen: buttons, text fields, container slots.

MCP tool: `ui`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--empty-slots` | boolean | no | `false` | Include empty container slots. |

Returns: Screen class and size. Buttons and fields with GUI coordinates, slots with their contents.

```bash
marionette ui
```

### `tooltip`

Hover the real mouse over a slot or point and capture what NEI actually draws.

MCP tool: `tooltip`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--slot` | integer | no |  | Container slot index, as listed by ui. |
| `--x` | integer | no |  | GUI x to hover, with y. |
| `--y` | integer | no |  | GUI y to hover, with x. |
| `--frames` | integer | no | `5` | Frames to hover before giving up on a tooltip. |

Give exactly one of `slot`, `x`.

Returns: Lines with formatting codes, the same lines as plain text, and the hovered item.

```bash
marionette tooltip --slot 9
```

### `events`

Read the event log from a cursor. Screen changes, chat, world changes, input.

MCP tool: `events`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--since` | integer | no | `0` | Return events after this sequence number. |
| `--limit` | integer | no | `200` | Most events to return. |
| `--type` | string | no |  | Only this event type. |

Returns: events, next (pass as since to continue) and dropped (true when the ring buffer overran your cursor).

```bash
marionette events --since 42
```

### `logs`

Tail a game log, or read the newest crash report.

MCP tool: `logs`

The CLI can answer this from the game folder when the game is not reachable.

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--source` | latest \| fml \| crash | no | `latest` | Which log to read. |
| `--lines` | integer | no | `200` | Most lines to return. |
| `--grep` | string | no |  | Only lines matching this regex. |

Returns: path, lines, total line count and the charset it was decoded with. When the game is gone the CLI reads the files itself and marks the reply offline:true.

```bash
marionette logs --source crash
```

### `wait-for`

Block until a condition holds. Time passes in the game while this waits, other commands still run.

MCP tool: `wait_for`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--ready` | boolean | no |  | Wait until the game has finished loading. Works before the socket is up, and with any pack's menu. |
| `--screen` | string | no |  | Screen class simple name, or none for no screen. |
| `--world` | boolean | no |  | Wait until in a world (true) or out of one (false). |
| `--ticks` | integer | no |  | Wait this many client ticks. |
| `--event` | string | no |  | Wait for an event of this type after since. |
| `--item` | string | no |  | Wait for this registry name in the slot given by slot. |
| `--slot` | integer | no |  | Container slot index for item. |
| `--since` | integer | no |  | Event cursor for event. Default is the current cursor. |
| `--timeout` | number | no | `30` | Give up after this many seconds. |

Give exactly one of `ready`, `screen`, `world`, `ticks`, `event`, `item`.

Returns: matched:true, waitedMs and the screen now open. Fails with code timeout when the condition never held, and says which screen is open.

```bash
marionette wait-for --screen GuiInventory --timeout 10
```

### `screenshot`

Save a screenshot of the finished frame through the game's own path.

MCP tool: `screenshot`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--name` | string | no |  | File name without .png. Letters, digits, dot, dash and underscore. |

Returns: path, width, height and bytes.

```bash
marionette screenshot --name after-click
```

## Act

### `click-slot`

Click a container slot with a real mouse event, through the normal GUI and NEI handling.

MCP tool: `click_slot`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--slot` | integer | yes |  | Container slot index, as listed by ui. |
| `--button` | left \| right \| middle | no | `left` | Mouse button. |
| `--shift` | boolean | no | `false` | Hold shift during the click. |
| `--settle-ticks` | integer | no | `5` | Client ticks to wait for the server's answer afterwards. |

Returns: The slot and held item before and after, plus every slot that changed.

```bash
marionette click-slot --slot 36 --button right
```

### `click-at`

Click a GUI point with a real mouse event. For buttons and NEI panels.

MCP tool: `click_at`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--x` | integer | yes |  | GUI x, as listed by ui. |
| `--y` | integer | yes |  | GUI y, as listed by ui. |
| `--button` | left \| right \| middle | no | `left` | Mouse button. |
| `--shift` | boolean | no | `false` | Hold shift during the click. |
| `--settle-ticks` | integer | no | `2` | Client ticks to wait afterwards. |

Returns: The screen before and after.

```bash
marionette click-at --x 200 --y 120
```

### `key`

Press a key with a real keyboard event. KeyBindings and GUIs see it normally.

MCP tool: `key`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--key` | string | yes |  | LWJGL key name such as E, ESCAPE or RETURN. |
| `--hold-ticks` | integer | no | `1` | Client ticks to hold it down. |

Returns: key, code and the screen afterwards.

```bash
marionette key --key E
```

### `type`

Type text with real keyboard events, into whatever has focus.

MCP tool: `type`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--text` | string | yes |  | ASCII letters, digits, space and common punctuation. |

Returns: typed count.

```bash
marionette type --text iron
```

### `look`

Turn the player, by angles or towards a world position.

MCP tool: `look`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--yaw` | number | no |  | Yaw in degrees. |
| `--pitch` | number | no |  | Pitch in degrees, 90 is straight down. |
| `--x` | number | no |  | World x to look at, with y and z. |
| `--y` | number | no |  | World y to look at, with x and z. |
| `--z` | number | no |  | World z to look at, with x and y. |

Returns: yaw, pitch and what the crosshair is on afterwards.

```bash
marionette look --pitch 90
```

### `use`

Right click in the world with a real mouse event. Places blocks, opens machines.

MCP tool: `use`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--ticks` | integer | no | `1` | Client ticks to hold the button. |

Returns: What the crosshair was on and the screen afterwards.

```bash
marionette use
```

### `attack`

Left click in the world with a real mouse event, held long enough to break things.

MCP tool: `attack`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--ticks` | integer | no | `1` | Client ticks to hold the button. |

Returns: What the crosshair was on before and after.

```bash
marionette attack --ticks 40
```

### `chat`

Send a chat message or /command as the player would.

MCP tool: `chat`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--text` | string | yes |  | Message, or a command with its leading slash. |

Returns: {sent:true}. Read the answer from events.

```bash
marionette chat --text "/give @p minecraft:stone 64"
```

### `world`

Create or load a singleplayer world from the main menu.

MCP tool: `world`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--name` | string | no | `marionette-test` | Save folder name. Letters, digits, dash and underscore. |
| `--seed` | integer | no | `1` | World seed. |
| `--mode` | survival \| creative | no | `survival` | Game mode. Survival by default, creative redirects the inventory screen. |
| `--flat` | boolean | no | `true` | Superflat world. |
| `--cheats` | boolean | no | `true` | Allow commands, needed for /give. |

Returns: {starting:true}. Follow with wait-for --world true.

```bash
marionette world --name mytest
```

## Time

### `tick-freeze`

Stop the world in singleplayer. GUIs and rendering keep running.

MCP tool: `tick_freeze`

Returns: frozen:true and the world time it stopped at.

```bash
marionette tick-freeze
```

### `tick-unfreeze`

Let the world run again.

MCP tool: `tick_unfreeze`

Returns: frozen:false.

### `tick-step`

While frozen, run exactly N ticks and stop again.

MCP tool: `tick_step`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--ticks` | integer | no | `1` | Ticks to run. |
| `--timeout` | number | no | `30` | Give up after this many seconds. |

Returns: The integrated server's world time before and after.

```bash
marionette tick-step --ticks 20
```

## Dump

### `dump-tooltips`

Write the tooltip of every NEI item to a file. Needs an open container screen.

MCP tool: `dump_tooltips`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--mode` | hover \| nei | no | `hover` | hover uses the real mouse, one item per frame. nei calls NEI's tooltip path directly, which is much faster for a whole pack. |
| `--filter` | string | no |  | Only items whose registry name matches this regex. |
| `--limit` | integer | no |  | Stop after this many items. |
| `--out` | string | no |  | Output file name, inside marionette/dumps. |
| `--slot` | integer | no |  | Slot to place items in for hover mode. Default is the first slot. |
| `--timeout` | number | no | `1800` | Give up after this many seconds. |

Returns: path, count, mode, and errors for items whose tooltip threw.

```bash
marionette dump-tooltips --filter ^minecraft: --out vanilla.jsonl
```

### `dump-recipes`

Write recipes to a file: crafting, furnace, GregTech maps and NEI handlers. The game stalls while it runs.

MCP tool: `dump_recipes`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--source` | all \| vanilla \| furnace \| gt \| nei | no | `all` | Which recipes. |
| `--out` | string | no |  | Output file name, inside marionette/dumps. |
| `--timeout` | number | no | `600` | Give up after this many seconds. |

Returns: path, count, rows per source, and problems for any GT map or NEI handler that threw.

```bash
marionette dump-recipes --source gt --out gt.jsonl
```

### `dump-ores`

Write the ore dictionary to a file.

MCP tool: `dump_ores`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--filter` | string | no |  | Only ore names matching this regex. |
| `--out` | string | no |  | Output file name, inside marionette/dumps. |
| `--timeout` | number | no | `120` | Give up after this many seconds. |

Returns: path and count.

```bash
marionette dump-ores --filter ^ingot
```

### `dump-config`

Write every file in the config folder to a file, with each Forge .cfg setting as its own row.

MCP tool: `dump_config`

| Argument | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `--filter` | string | no |  | Only config paths matching this regex. |
| `--out` | string | no |  | Output file name, inside marionette/dumps. |
| `--timeout` | number | no | `120` | Give up after this many seconds. |

Returns: path and count.

```bash
marionette dump-config --filter gregtech
```
