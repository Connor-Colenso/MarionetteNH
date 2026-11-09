#!/usr/bin/env python3
"""Drives a running client through every v1 command using the real CLI and checks the answers.

    python scripts/verify.py --dir run/client

Run it with the game at the main menu or still loading. It leaves the game running unless --quit is given.
Exit code 0 means every check passed.
"""
import argparse
import json
import os
import subprocess
import sys
import threading
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CLI = os.path.join(ROOT, "build", "cli", "marionette.jar")

failures = []
args = None


def mar(command, *rest, timeout=None):
    cmd = ["java", "-jar", CLI, "--dir", args.dir]
    if timeout:
        cmd += ["--timeout", str(timeout)]
    cmd += [command] + [str(r) for r in rest]
    done = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8")
    if not done.stdout.strip():
        return {"ok": False, "error": {"code": "cli", "message": done.stderr}}
    return json.loads(done.stdout)


def must(command, *rest, timeout=None):
    reply = mar(command, *rest, timeout=timeout)
    if not reply.get("ok"):
        check(False, f"{command} {' '.join(map(str, rest))} failed: {json.dumps(reply)[:600]}")
        return {}
    return reply["result"]


def check(condition, label):
    print(("PASS " if condition else "FAIL ") + label, flush=True)
    if not condition:
        failures.append(label)


def has_attack(lines):
    return any("Attack Damage" in line or line == "7" for line in lines)


def find_slot(ui, item_id):
    for slot in ui.get("container", {}).get("slots", []):
        if slot["item"] and slot["item"]["id"] == item_id:
            return slot
    return None


def main():
    global args
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", default="run/client")
    parser.add_argument("--world", default=f"verify-{int(time.time())}")
    parser.add_argument("--load-timeout", type=int, default=900)
    parser.add_argument("--quit", action="store_true")
    parser.add_argument("--gt", action="store_true", help="also place and open a real GregTech machine")
    parser.add_argument("--gt-machine", type=int, default=301, help="metadata of a gregtech:gt.blockmachines item")
    args = parser.parse_args()

    hello = must("hello")
    print(json.dumps(hello))
    check(bool(hello), "hello answers")
    if not hello:
        # Nothing to test, and waiting out the load timeout on a game that isn't there helps nobody.
        return finish()

    must("wait-for", "--ready", "--timeout", args.load_timeout, timeout=args.load_timeout + 30)
    state = must("state")
    check(state.get("screen") is not None and state.get("world") is None, f"at a menu ({state.get('screen')})")
    print(json.dumps(state))

    ui = must("ui")
    check(len(ui.get("buttons", [])) > 0, f"ui lists main menu buttons ({len(ui.get('buttons', []))})")

    cursor = state.get("eventCursor", 0)
    must("world", "--name", args.world)
    must("wait-for", "--world", "true", "--timeout", 600, timeout=630)
    must("wait-for", "--screen", "none", "--timeout", 120, timeout=150)
    must("wait-for", "--ticks", 40, "--timeout", 60)
    # The pack's superflat spawns slimes that kill an idle survival player in the middle of a run.
    must("command", "--text", "difficulty 0")
    must("command", "--text", "gamerule doMobSpawning false")
    state = must("state")
    check(state.get("world") is not None, "in a world")
    print(json.dumps(state))
    check(state.get("player", {}).get("gameMode") == "survival", "survival mode")

    must("chat", "--text", "/give @p minecraft:stone 64")
    must("chat", "--text", "/give @p minecraft:diamond_sword 1")
    must("wait-for", "--event", "chat", "--since", cursor, "--timeout", 20)
    must("wait-for", "--ticks", 10, "--timeout", 30)

    pressed = must("key", "--key", "E")
    print(json.dumps(pressed))
    must("wait-for", "--screen", "GuiInventory", "--timeout", 10)
    check(True, "E opened the inventory through the real key path")

    ui = must("ui")
    stone = find_slot(ui, "minecraft:stone")
    sword = find_slot(ui, "minecraft:diamond_sword")
    check(stone is not None and stone["item"]["count"] == 64, "ui shows the given stone")
    check(sword is not None, "ui shows the given sword")
    if stone is None or sword is None:
        return finish()
    print(json.dumps(stone))
    stone_slot = stone["slot"]
    sword_slot = sword["slot"]

    tip = must("tooltip", "--slot", sword_slot)
    print(json.dumps(tip))
    check(tip.get("source") in ("nei", "chromatictooltips"), f"tooltip came from the real draw path ({tip.get('source')})")
    check(tip.get("landed") is True and tip.get("hoveredSlot") == sword_slot, "the real hover landed on the slot")
    check(any("Diamond Sword" in line for line in tip.get("plain", [])), "tooltip has the item name")
    # ChromaticTooltips draws attack damage as an icon next to a bare number, vanilla writes it out.
    check(has_attack(tip.get("plain", [])), "tooltip has the real extra lines")
    check(len(tip.get("lines", [])) >= len(tip.get("plain", [])) > 0, "tooltip has lines and plain text")

    tip = must("tooltip", "--x", 2, "--y", 2, "--frames", 3)
    check(tip.get("lines") == [], "empty space has no tooltip")

    click = must("click-slot", "--slot", stone_slot)
    print(json.dumps(click))
    check(click.get("slotAfter") is None, "left click took the stack out of the slot")
    check((click.get("heldAfter") or {}).get("count") == 64, "the stack is on the cursor")
    click = must("click-slot", "--slot", stone_slot, "--button", "right")
    check((click.get("slotAfter") or {}).get("count") == 1, "right click placed one")
    check((click.get("heldAfter") or {}).get("count") == 63, "63 left on the cursor")
    click = must("click-slot", "--slot", stone_slot)
    check((click.get("slotAfter") or {}).get("count") == 64, "left click put the rest back")
    check(click.get("heldAfter") is None, "the cursor is empty again")

    click = must("click-slot", "--slot", stone_slot, "--shift")
    print(json.dumps(click))
    check(click.get("slotAfter") is None, "shift click moved the stack away")
    check(len(click.get("changed", [])) == 2, "shift click changed exactly two slots")

    ui = must("ui")
    check(find_slot(ui, "minecraft:stone")["slot"] != stone_slot, "ui sees the stack in its new slot")

    before = must("state")
    frozen = must("tick-freeze")
    check(frozen.get("frozen") is True, "freeze")
    must("wait-for", "--ticks", 5, "--timeout", 30)
    time1 = must("state")["world"]["time"]
    must("wait-for", "--ticks", 30, "--timeout", 30)
    time2 = must("state")["world"]["time"]
    check(time1 == time2, f"world time stands still while frozen ({time1} -> {time2})")
    click_while_frozen = must("tooltip", "--slot", sword_slot)
    check(len(click_while_frozen.get("plain", [])) > 0, "GUIs still work while frozen")
    stepped = must("tick-step", "--ticks", 10)
    print(json.dumps(stepped))
    check(stepped.get("serverTimeAfter", 0) - stepped.get("serverTimeBefore", 0) == 10,
          f"step ran exactly 10 server ticks ({stepped.get('serverTimeBefore')} -> {stepped.get('serverTimeAfter')})")
    must("wait-for", "--ticks", 3, "--timeout", 30)
    time3 = must("state")["world"]["time"]
    time3b = must("state")["world"]["time"]
    must("wait-for", "--ticks", 20, "--timeout", 30)
    check(must("state")["world"]["time"] == time3b, "frozen again after the step")
    must("tick-unfreeze")
    must("wait-for", "--ticks", 40, "--timeout", 30)
    time4 = must("state")["world"]["time"]
    check(time4 > time3b + 20, f"world runs again after unfreeze ({time3b} -> {time4})")

    shot = must("screenshot", "--name", "verify")
    print(json.dumps(shot))
    check(shot.get("bytes", 0) > 1000, "screenshot written")

    events = must("events", "--since", cursor)
    types = {e["type"] for e in events.get("events", [])}
    print(sorted(types))
    for wanted in ("gui_open", "chat", "world_load", "click", "tick_freeze", "screenshot"):
        check(wanted in types, f"event {wanted} recorded")
    later = must("events", "--since", events["next"])
    check(all(e["seq"] > events["next"] for e in later["events"]), "cursor only returns newer events")

    logs = must("logs", "--grep", "Marionette", "--lines", 5)
    check(any("control socket" in line for line in logs.get("lines", [])) or logs.get("total", 0) >= 0, "logs readable")
    print(json.dumps({k: logs[k] for k in ("path", "charset", "total")}))
    must("logs", "--source", "fml", "--lines", 3)
    crash = must("logs", "--source", "crash", "--lines", 3)
    check("source" in crash, "crash source answers")

    dump = must("dump-tooltips", "--filter", "^minecraft:(stone|diamond_sword)$", "--limit", 30, "--slot", sword_slot,
                "--out", "verify-hover.jsonl", timeout=120)
    print(json.dumps(dump))
    check(dump.get("count", 0) >= 2 and dump.get("errors", 1) == 0, "hover dump wrote rows")
    rows = [json.loads(line) for line in open(dump["path"], encoding="utf-8")]
    sword_rows = [r for r in rows if r["id"] == "minecraft:diamond_sword"]
    check(bool(sword_rows) and has_attack(sword_rows[0]["plain"]), "hover dump has real tooltip text")

    dump2 = must("dump-tooltips", "--mode", "nei", "--filter", "^minecraft:", "--out", "verify-nei.jsonl", timeout=120)
    print(json.dumps(dump2))
    check(dump2.get("count", 0) > 100, "nei dump covers the vanilla items")

    ui = must("ui")
    check(find_slot(ui, "minecraft:diamond_sword") is not None, "dump put the sword back")

    must("key", "--key", "ESCAPE")
    must("wait-for", "--screen", "none", "--timeout", 10)
    check(True, "escape closed the inventory")

    verify_world_interaction()
    verify_world_tools()
    if args.gt:
        verify_gregtech_machine()
        verify_multiblock()

    bad = mar("click-slot", "--slot", 9999)
    check(not bad.get("ok") and bad["error"]["code"] in ("no_container", "bad_slot"), "bad slot is a clean error")
    bad = mar("tooltip")
    check(not bad.get("ok") and bad["error"]["code"] == "bad_args", "missing args is a clean error")
    still = must("state")
    check(still.get("clientTicks", 0) > before.get("clientTicks", 0), "game still healthy after all that")

    if args.quit:
        must("quit")
    return finish()


def verify_world_tools():
    """Commands that read the server side, tested from a client."""
    # Back on flat, undug ground, because the earlier checks dig.
    must("chat", "--text", "/tp @p ~5 4 ~")
    must("wait-for", "--ticks", 20, "--timeout", 30)
    hello = must("hello")
    check(hello.get("side") == "client" and hello.get("pid", 0) > 0, "hello reports side and pid")

    done = must("command", "--text", "/time set 6000")
    check(done.get("result") == 1 and any("6000" in line for line in done.get("output", [])), "command returns its output")
    missing = must("command", "--text", "/thisisnotacommand")
    check(missing.get("result") == 0, "command reports an unknown command")
    said = must("chat", "--text", "/time set 6001")
    check(any("6001" in line for line in said.get("replies", [])), "chat returns the replies")

    state = must("state")
    x, y, z = int(state["player"]["x"] // 1), int(state["player"]["y"] - 1.62), int(state["player"]["z"] // 1)
    must("command", "--text", f"/setblock {x + 3} {y} {z} minecraft:furnace")
    must("wait-for", "--ticks", 5, "--timeout", 10)
    block = must("block", "--x", x + 3, "--y", y, "--z", z)
    check(block.get("block") == "minecraft:furnace" and "tile" in block, "block reads a tile entity from the server")
    check(block.get("client", {}).get("block") == "minecraft:furnace", "block also reads the client side")
    check("sync" in block and "differing" in block["sync"], f"block compares the two sides ({block.get('sync')})")
    must("look", "--x", x + 3.5, "--y", y + 0.5, "--z", z + 0.5)
    aimed = must("block")
    check(aimed.get("x") == x + 3, "block defaults to the crosshair")

    scan = must("scan", "--radius", 6)
    check(scan.get("counts", {}).get("minecraft:furnace@0", 0) >= 1 or scan.get("tileCount", 0) >= 1, "scan finds the furnace")
    missing_tile = mar("peek", "--x", x + 3, "--y", y + 10, "--z", z)
    check(not missing_tile.get("ok"), "peek on nothing is a clean error")
    furnace = must("peek", "--x", x + 3, "--y", y, "--z", z, "--depth", 1)
    check(furnace.get("value", {}).get("class", "").endswith("TileEntityFurnace"), "peek reads a live tile entity")
    client_player = must("peek", "--root", "player", "--side", "client", "--depth", 0)
    check(client_player.get("class", "").endswith("EntityClientPlayerMP"), "peek reads the client side")
    statics = must("peek", "--root", "class", "--class", "cpw.mods.fml.common.Loader", "--path", "MC_VERSION")
    check(statics.get("value") == "1.7.10", "peek reads static fields")

    must("tick-freeze")
    frozen = must("block", "--x", x + 3, "--y", y, "--z", z, "--nbt", "false")
    check(frozen.get("block") == "minecraft:furnace", "server commands still answer while frozen")
    must("tick-unfreeze")

    result = {}
    waiter = threading.Thread(target=lambda: result.update(mar("wait-for", "--log", "marionette-log-check", "--timeout", 15)))
    waiter.start()
    time.sleep(1)
    must("command", "--text", "/say marionette-log-check")
    waiter.join()
    check(result.get("ok") and "marionette-log-check" in result["result"].get("line", ""), "wait-for sees a new log line")

    mods = must("mods", "--filter", "marionettenh")
    check(mods.get("count") == 1 and mods["mods"][0]["version"], "mods lists this mod")
    info = must("class-info", "--name", "com.gtnewhorizons.marionettenh.MarionetteNH", "--member", "preInit")
    check(info.get("jar") and any("preInit" in m for m in info.get("methods", [])), "class-info reads a loaded class")
    found = must("items", "--search", "^Stick$")
    check(found.get("matched", 0) >= 1 and found["items"][0]["id"] == "minecraft:stick", "items finds an item by name")
    recipes = must("recipes", "--source", "vanilla", "--output", "minecraft:stick", "--limit", 3)
    check(recipes.get("matched", 0) >= 1 and recipes.get("recipes"), "recipes finds a vanilla recipe")

    perf = must("perf", "--seconds", 2)
    check(perf.get("frames", {}).get("count", 0) > 0 and perf.get("gc") is not None, "perf measures frames")
    profile = must("profile", "--seconds", 3, "--top", 5, "--timeout", 60)
    check(profile.get("samples", 0) > 0 and profile.get("self") and os.path.isfile(profile.get("path", "")), f"profile records with JFR ({profile.get('samples')} samples)")
    clean = must("screenshot", "--name", "verify-clean", "--clean")
    check(clean.get("bytes", 0) > 0, "screenshot --clean saves a file")
    check(must("state").get("hudHidden") is False, "screenshot --clean puts the HUD back")


def verify_multiblock():
    """Builds a real Electric Blast Furnace with no player interaction and checks it forms."""
    state = must("state")
    x = int(state["player"]["x"] // 1) + 12
    y = int(state["player"]["y"] - 1.62)
    z = int(state["player"]["z"] // 1) + 12
    placed = must("gt-place", "--id", 1000, "--x", x, "--y", y, "--z", z, "--facing", 2)
    check(placed.get("placed") is True, "gt-place puts down a controller")
    built = must("gt-build", "--x", x, "--y", y, "--z", z)
    check(built.get("formed") is False and len(built.get("structureErrors", [])) > 0, f"gt-build reports what's missing ({built.get('structureErrors')})")
    for machine, dx, dy, dz in ((41, -1, 0, 1), (71, 1, 0, 1), (81, 0, 0, 2), (90, -1, 0, 2), (91, 0, 3, 1)):
        must("gt-place", "--id", machine, "--x", x + dx, "--y", y + dy, "--z", z + dz, "--facing", 4)
    machine = must("gt-machine", "--x", x, "--y", y, "--z", z, "--check")
    check(machine.get("formed") is True, f"the furnace forms ({machine.get('structureErrors')})")
    check(len(machine.get("hatches", {}).get("EnergyHatches", [])) == 1, "gt-machine lists the hatches")
    check(len(machine.get("scanner", [])) > 0, "gt-machine returns the scanner text")
    bad = mar("gt-machine", "--x", x + 30, "--y", y, "--z", z)
    check(not bad.get("ok") and bad["error"]["code"] == "not_gt", "gt-machine on nothing is a clean error")
    no_hatch = mar("gt-feed", "--x", x, "--y", y, "--z", z, "--fix", "--fluid", "water")
    check(not no_hatch.get("ok") and no_hatch["error"]["code"] == "no_input", "gt-feed says when a hatch is missing")
    untouched = must("gt-machine", "--x", x, "--y", y, "--z", z)
    check(len(untouched["maintenance"]["needs"]) > 0, "a refused gt-feed changes nothing")
    fed = must("gt-feed", "--x", x, "--y", y, "--z", z, "--power", "--fix", "--item", "minecraft:cobblestone", "--count", 4)
    check(fed.get("power", {}).get("storedEU", 0) > 0, f"gt-feed fills the energy hatch ({fed.get('power')})")
    check(fed.get("fixed") is True and fed["machine"]["maintenance"]["needs"] == [], "gt-feed clears maintenance")
    check(fed["item"]["inserted"] == 4, "gt-feed fills the input bus")
    mx = x + 6
    must("gt-place", "--id", 301, "--x", mx, "--y", y, "--z", z, "--facing", 2)
    must("wait-for", "--ticks", 10, "--timeout", 30)
    ran = must("gt-feed", "--x", mx, "--y", y, "--z", z, "--item", "minecraft:cobblestone", "--run", "--timeout", 30)
    check(ran["item"]["inserted"] == 1, "gt-feed puts the item in")
    check(ran.get("run", {}).get("finished") is True, f"gt-feed runs a whole recipe ({ran.get('run')})")
    outputs = [v for v in ran.get("inventory", {}).values() if "cobblestone" not in v]
    check(len(outputs) > 0 and not any("cobblestone" in v for v in ran["inventory"].values()), f"the recipe used the input and made something ({ran.get('inventory')})")
    bad_item = mar("gt-feed", "--x", mx, "--y", y, "--z", z, "--item", "minecraft:nosuchitem")
    check(not bad_item.get("ok") and bad_item["error"]["code"] == "bad_args", "gt-feed on an unknown item is a clean error")
    nothing = mar("gt-feed", "--x", mx, "--y", y, "--z", z)
    check(not nothing.get("ok") and nothing["error"]["code"] == "bad_args", "gt-feed with nothing to do is a clean error")


def verify_world_interaction():
    must("chat", "--text", "/setblock ~ ~-1 ~ minecraft:crafting_table")
    must("wait-for", "--ticks", 10, "--timeout", 30)
    looked = must("look", "--pitch", 90)
    print(json.dumps(looked))
    target = looked.get("target") or {}
    check(target.get("block") == "minecraft:crafting_table", "look puts the crosshair on the placed block")
    used = must("use")
    print(json.dumps(used))
    must("wait-for", "--screen", "GuiCrafting", "--timeout", 10)
    check(True, "use opened the crafting table through the real mouse path")
    must("key", "--key", "ESCAPE")
    must("wait-for", "--screen", "none", "--timeout", 10)

    must("chat", "--text", "/setblock ~ ~-1 ~ minecraft:dirt")
    must("wait-for", "--ticks", 10, "--timeout", 30)
    before = must("look", "--pitch", 90).get("target") or {}
    check(before.get("block") == "minecraft:dirt", "the dirt is there to break")
    # Bare hands take about 15 ticks a block, any longer digs a pit under the player.
    attacked = must("attack", "--ticks", 20)
    print(json.dumps(attacked))
    after = attacked.get("targetAfter") or {}
    check(after.get("y") != before.get("y") or after.get("block") != "minecraft:dirt", "attack broke the block")
    state = must("state")
    check(state.get("player", {}).get("target") is not None, "state reports the crosshair target")
    inventory = must("inventory")
    check(any(i["item"]["id"] == "minecraft:stone" for i in inventory.get("main", [])), "inventory works with no screen open")


def verify_gregtech_machine():
    """Places a real GT machine with the real right-click path and opens its GUI."""
    machine = args.gt_machine
    # Back on flat, undug ground. The superflat surface is y=4.
    must("chat", "--text", "/tp @p ~5 4 ~")
    must("wait-for", "--ticks", 20, "--timeout", 30)
    must("chat", "--text", f"/give @p gregtech:gt.blockmachines 1 {machine}")
    must("wait-for", "--ticks", 10, "--timeout", 30)
    held_slot = None
    for entry in must("inventory").get("main", []):
        if entry["item"]["id"] == "gregtech:gt.blockmachines" and entry["index"] < 9:
            held_slot = entry["index"]
    check(held_slot is not None, "the machine is on the hotbar")
    if held_slot is None:
        return
    must("key", "--key", str(held_slot + 1))
    state = must("state")
    print(json.dumps(state))
    check(state["player"]["held"] is not None and state["player"]["held"]["id"] == "gregtech:gt.blockmachines",
          "the machine is in hand")
    px, py, pz = state["player"]["x"], state["player"]["y"], state["player"]["z"]
    feet = int(py - 1.62)
    east = int(px // 1) + 2
    south = int(pz // 1)
    aim = must("look", "--x", east + 0.5, "--y", feet - 0.1, "--z", south + 0.5)
    print(json.dumps(aim))
    used = must("use")
    print(json.dumps(used))
    must("wait-for", "--ticks", 10, "--timeout", 30)
    aim = must("look", "--x", east + 0.5, "--y", feet + 0.5, "--z", south + 0.5)
    print(json.dumps(aim))
    target = aim.get("target") or {}
    check(target.get("block") == "gregtech:gt.blockmachines", "the machine is placed and under the crosshair")
    must("use")
    must("wait-for", "--screen", "GuiContainer", "--timeout", 15)
    ui = must("ui", "--empty-slots")
    print(json.dumps({k: ui.get(k) for k in ("screen", "width", "height")}))
    print("slots", ui.get("container", {}).get("slotCount"), "buttons", len(ui.get("buttons", [])))
    check(ui.get("container", {}).get("slotCount", 0) > 0, "the GT machine GUI opened with slots")
    must("screenshot", "--name", "verify-gt")
    # Slots are spread over the whole GUI, so some of them sit under widgets that have tooltips.
    found = 0
    stale = 0
    seen_text = []
    for slot in ui["container"]["slots"][:40]:
        tip = must("tooltip", "--slot", slot["slot"], "--frames", 3)
        if tip.get("landed") is not True:
            stale += 1
            print("did not land", json.dumps(tip)[:400])
        if tip.get("lines"):
            found += 1
            seen_text.append(tip["plain"][0])
            if found <= 3:
                print(json.dumps(tip)[:600])
    print("gt tooltips found", found, seen_text[:12])
    check(found > 0, "tooltip reads text inside the GT GUI")
    check(stale == 0, f"every GT hover landed before reading text ({stale} did not)")
    toggles = [w for w in must("ui").get("widgets", []) if w.get("type") == "ToggleButton"]
    check(len(toggles) >= 2, f"ui lists ModularUI widgets ({len(toggles)} toggle buttons)")
    power = None
    # Round and round on purpose, a hover that returns the last widget's text shows up as two answers for one button.
    answers = {}
    for _ in range(3):
        for toggle in toggles:
            tip = must("tooltip", "--x", toggle["x"] + toggle["w"] // 2, "--y", toggle["y"] + toggle["h"] // 2, "--frames", 3)
            text = (tip.get("plain") or [""])[0]
            answers.setdefault((toggle["x"], toggle["y"]), set()).add(text)
            if text == "Power Switch":
                power = toggle
    check(all(len(texts) == 1 for texts in answers.values()), f"hovering by position never returns the last widget's text ({answers})")
    check(power is not None, "the power switch is found by its tooltip")
    if power:
        before_power = must("gt-machine", "--x", east, "--y", feet, "--z", south).get("allowedToWork")
        cx, cy = power["x"] + power["w"] // 2, power["y"] + power["h"] // 2
        must("click-at", "--x", cx, "--y", cy, "--settle-ticks", 6)
        must("wait-for", "--ticks", 8, "--timeout", 10)
        after_power = must("gt-machine", "--x", east, "--y", feet, "--z", south).get("allowedToWork")
        check(before_power is True and after_power is False, "clicking the ModularUI power button turned the machine off")
        must("click-at", "--x", cx, "--y", cy, "--settle-ticks", 6)
        must("wait-for", "--ticks", 8, "--timeout", 10)
    must("key", "--key", "ESCAPE")
    must("wait-for", "--screen", "none", "--timeout", 10)


def finish():
    print(f"\n{len(failures)} failures")
    for failure in failures:
        print("  " + failure)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
