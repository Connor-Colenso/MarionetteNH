#!/usr/bin/env python3
"""Checks a running dedicated server through the real CLI.

    python scripts/verify_server.py --dir run/server

Exit code 0 means every check passed. Add --gt on a server with GregTech, --quit to stop it afterwards.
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


def mar(command, *rest):
    done = subprocess.run(["java", "-jar", CLI, "--dir", args.dir, command] + [str(r) for r in rest],
                          capture_output=True, text=True, encoding="utf-8")
    if not done.stdout.strip():
        return {"ok": False, "error": {"code": "cli", "message": done.stderr}}
    return json.loads(done.stdout)


def must(command, *rest):
    reply = mar(command, *rest)
    if not reply.get("ok"):
        check(False, f"{command} {' '.join(map(str, rest))} failed: {json.dumps(reply)[:600]}")
        return {}
    return reply["result"]


def check(condition, label):
    print(("PASS " if condition else "FAIL ") + label, flush=True)
    if not condition:
        failures.append(label)


def main():
    global args
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dir", default="run/server")
    parser.add_argument("--gt", action="store_true")
    parser.add_argument("--quit", action="store_true")
    args = parser.parse_args()

    hello = must("hello")
    print(json.dumps(hello))
    check(hello.get("side") == "server" and hello.get("pid", 0) > 0, "hello says it is a server")
    if not hello:
        print(f"\n{len(failures)} failed")
        return 1
    must("wait-for", "--ready", "--timeout", 60)
    state = must("state")
    check(state.get("side") == "server" and len(state.get("worlds", [])) > 0, "state lists the worlds")
    ticks = must("wait-for", "--ticks", 5, "--timeout", 20)
    check(ticks.get("matched") is True, "wait-for counts server ticks")

    needs_client = mar("ui")
    check(not needs_client.get("ok") and needs_client["error"]["code"] == "not_on_this_side", "client commands say why they can't run")
    screen = mar("wait-for", "--screen", "none", "--timeout", 1)
    check(not screen.get("ok") and screen["error"]["code"] == "needs_client", "wait-for only offers what a server has")

    done = must("command", "--text", "/time set 6000")
    check(done.get("result") == 1 and any("6000" in line for line in done.get("output", [])), "command returns its output")
    # Only spawn chunks are loaded with nobody online, and /setblock refuses anywhere else.
    spawn = state["worlds"][0]["spawn"]
    sx, sz = spawn["x"], spawn["z"]
    world_y = 200
    placed_block = must("command", "--text", f"/setblock {sx} {world_y} {sz} minecraft:furnace")
    check(placed_block.get("result") == 1, f"setblock works in a spawn chunk ({placed_block.get('output')})")
    block = must("block", "--x", sx, "--y", world_y, "--z", sz)
    check(block.get("block") == "minecraft:furnace" and "nbt" in block, "block reads the server's world")
    check("client" not in block, "block has no client side here")
    scan = must("scan", "--x", sx, "--y", world_y, "--z", sz, "--radius", 2)
    check(scan.get("tileCount") == 1, "scan finds the tile entity")
    must("command", "--text", f"/setblock {sx} {world_y} {sz} minecraft:air")
    furnace = mar("block", "--x", sx, "--y", world_y, "--z", sz, "--nbt", "false")
    check(furnace.get("result", {}).get("block") == "minecraft:air", "the block is gone again")
    missing_coord = mar("block")
    check(not missing_coord.get("ok") and missing_coord["error"]["code"] == "bad_args", "no crosshair on a server is a clean error")
    server = must("peek", "--root", "server", "--depth", 0)
    check("DedicatedServer" in server.get("class", ""), "peek reads the server")

    result = {}
    waiter = threading.Thread(target=lambda: result.update(mar("wait-for", "--log", "marionette-log-check", "--timeout", 15)))
    waiter.start()
    time.sleep(1)
    must("command", "--text", "/say marionette-log-check")
    waiter.join()
    check(result.get("ok") and "marionette-log-check" in result["result"].get("line", ""), "wait-for sees a new log line")

    mods = must("mods", "--filter", "marionettenh")
    check(mods.get("count") == 1, "mods lists this mod")
    info = must("class-info", "--name", "com.gtnewhorizons.marionettenh.MarionetteNH", "--member", "preInit")
    check(any("preInit" in m for m in info.get("methods", [])), "class-info reads a loaded class")
    recipes = must("recipes", "--source", "vanilla", "--output", "minecraft:stick", "--limit", 2)
    check(recipes.get("matched", 0) >= 1, "recipes works without a client")
    dump = must("dump-ores", "--filter", "^ingotIron$", "--out", "verify-server-ores.jsonl")
    check(dump.get("count", 0) >= 0 and os.path.isfile(dump.get("path", "")), "dumps work without a client")
    logs = must("logs", "--lines", 5)
    check(len(logs.get("lines", [])) > 0, "logs reads the server log")
    fml = must("logs", "--source", "fml", "--lines", 5)
    check("fml-server" in fml.get("path", ""), "logs finds the server's fml log")

    perf = must("perf", "--seconds", 2)
    check(perf.get("ticks", {}).get("count", 0) > 0 and "server" in perf, "perf measures ticks")
    profile = must("profile", "--seconds", 3, "--top", 5, "--timeout", 60)
    check(profile.get("thread") == "Server thread" and os.path.isfile(profile.get("path", "")), f"profile records the server thread ({profile.get('samples')} samples)")

    if args.gt:
        # The world survives between runs, so each run builds somewhere the last one didn't.
        y = 100 + int(time.time()) % 30 * 5
        placed = must("gt-place", "--id", 1000, "--x", sx, "--y", y, "--z", sz, "--facing", 2)
        check(placed.get("placed") is True, "gt-place works on a server")
        built = must("gt-build", "--x", sx, "--y", y, "--z", sz)
        check(len(built.get("structureErrors", [])) > 0, f"gt-build works on a server ({built.get('structureErrors')})")
        for machine, dx, dy, dz in ((41, -1, 0, 1), (71, 1, 0, 1), (81, 0, 0, 2), (90, -1, 0, 2), (91, 0, 3, 1)):
            must("gt-place", "--id", machine, "--x", sx + dx, "--y", y + dy, "--z", sz + dz, "--facing", 4)
        machine = must("gt-machine", "--x", sx, "--y", y, "--z", sz, "--check")
        check(machine.get("formed") is True, f"the furnace forms on a server ({machine.get('structureErrors')})")
        fed = must("gt-feed", "--x", sx, "--y", y, "--z", sz, "--power", "--fix")
        check(fed.get("power", {}).get("storedEU", 0) > 0 and fed.get("fixed") is True, "gt-feed works on a server")
        mx = sx + 6
        must("gt-place", "--id", 301, "--x", mx, "--y", y, "--z", sz, "--facing", 2)
        must("wait-for", "--ticks", 10, "--timeout", 30)
        ran = must("gt-feed", "--x", mx, "--y", y, "--z", sz, "--item", "minecraft:cobblestone", "--run", "--timeout", 30)
        check(ran.get("run", {}).get("finished") is True, f"a whole recipe runs on a server ({ran.get('run')})")

    if args.quit:
        must("quit")
    print(f"\n{len(failures)} failed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
