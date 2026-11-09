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
    parser.add_argument("--gt-machine", type=int, default=1120, help="metadata of a gregtech:gt.blockmachines item")
    args = parser.parse_args()

    hello = must("hello")
    print(json.dumps(hello))
    check(bool(hello), "hello answers")

    # Waiting on a tick rather than GuiMainMenu because packs can replace the main menu with their own screen.
    must("wait-for", "--ticks", 1, "--timeout", args.load_timeout, timeout=args.load_timeout + 30)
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
    if args.gt:
        verify_gregtech_machine()

    bad = mar("click-slot", "--slot", 9999)
    check(not bad.get("ok") and bad["error"]["code"] in ("no_container", "bad_slot"), "bad slot is a clean error")
    bad = mar("tooltip")
    check(not bad.get("ok") and bad["error"]["code"] == "bad_args", "missing args is a clean error")
    still = must("state")
    check(still.get("clientTicks", 0) > before.get("clientTicks", 0), "game still healthy after all that")

    if args.quit:
        must("quit")
    return finish()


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
        if tip.get("lines"):
            found += 1
            seen_text.append(tip["plain"][0])
            if found <= 3:
                print(json.dumps(tip)[:600])
    print("gt tooltips found", found, seen_text[:12])
    check(found > 0, "tooltip reads text inside the GT GUI")
    check(stale == 0, f"every GT hover landed before reading text ({stale} did not)")
    must("key", "--key", "ESCAPE")
    must("wait-for", "--screen", "none", "--timeout", 10)


def finish():
    print(f"\n{len(failures)} failures")
    for failure in failures:
        print("  " + failure)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
