#!/usr/bin/env python3
"""Launches the Java 17+ full pack client under a hard time limit, the way Prism would.

Needs `gradlew prepareFullPackClient17` first to install the daily and inject this mod. The launch recipe (classpath,
JVM args, main class) comes from the patches inside the daily's mmcprism zip, and the libraries come from Prism's own
library cache, so Prism must have launched a Java 17+ GTNH on this machine at least once.

    python scripts/run_fullpack17.py --zip ~/.gradle/caches/gtnh-fullpack/GTNH-daily-...-java17-26.zip --limit 2400
"""
import argparse
import json
import os
import subprocess
import sys
import time
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def library_path(libraries, name):
    parts = name.split(":")
    group, artifact, version = parts[0], parts[1], parts[2]
    suffix = f"-{parts[3]}" if len(parts) > 3 else ""
    return os.path.join(libraries, *group.split("."), artifact, version, f"{artifact}-{version}{suffix}.jar")


def rule_allows(rules):
    if not rules:
        return True
    allowed = False
    for rule in rules:
        os_rule = rule.get("os")
        if os_rule is None or os_rule.get("name") == "windows":
            allowed = rule["action"] == "allow"
    return allowed


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--zip", required=True)
    parser.add_argument("--instance", default=os.path.join(ROOT, "run", "fullpack", "Client17"))
    parser.add_argument("--java", default=os.path.expanduser("~/.gradle/jdks/azul_systems__inc_-21-amd64-windows.2/bin/java.exe"))
    parser.add_argument("--xmx", default="6G")
    parser.add_argument("--limit", type=int, default=2400, help="kill the game after this many seconds")
    parser.add_argument("--prism-libraries", default=os.path.expandvars(r"%APPDATA%\PrismLauncher\libraries"))
    parser.add_argument("--assets", default=os.path.expanduser("~/.gradle/caches/retro_futura_gradle/assets"))
    parser.add_argument("--username", default="Developer")
    parser.add_argument("--jvm-arg", action="append", default=[])
    args = parser.parse_args()

    zf = zipfile.ZipFile(args.zip)
    patches = {}
    for name in zf.namelist():
        if "/patches/" in name and name.endswith(".json"):
            patch = json.loads(zf.read(name))
            patches[patch["uid"]] = patch
    instance = os.path.abspath(args.instance)
    fp_name = next(n for n in zf.namelist() if n.endswith("forgePatches.jar") and "/libraries/" in n)
    fullpack = os.path.join(instance, ".fullpack")
    os.makedirs(fullpack, exist_ok=True)
    forge_patches = os.path.join(fullpack, os.path.basename(fp_name))
    with open(forge_patches, "wb") as out:
        out.write(zf.read(fp_name))

    # Later components override earlier ones, the same as Prism. Forge's Guava has to replace Minecraft's.
    by_artifact = {}
    missing = []
    for uid in ("org.lwjgl3", "net.minecraft", "net.minecraftforge"):
        patch = patches[uid]
        for lib in patch.get("libraries", []) + patch.get("+libraries", []):
            if not rule_allows(lib.get("rules")):
                continue
            name = lib["name"]
            # LWJGL2-era platform libraries only have natives classifiers, nothing a Java 17+ launch puts on the classpath.
            if lib.get("downloads") and "artifact" not in lib["downloads"]:
                continue
            if ":natives-windows" in name and ("arm64" in name or "x86" in name):
                continue
            if "natives-linux" in name or "natives-macos" in name or "natives-freebsd" in name:
                continue
            path = library_path(args.prism_libraries, name)
            if name.endswith(":forgePatches"):
                continue
            parts = name.split(":")
            by_artifact[(parts[0], parts[1], parts[3] if len(parts) > 3 else "")] = path
    classpath = [forge_patches]
    for path in by_artifact.values():
        (classpath.append(path) if os.path.isfile(path) else missing.append(path))
    main_jar = patches["net.minecraft"].get("mainJar", {}).get("name")
    jar = library_path(args.prism_libraries, main_jar)
    (classpath.append(jar) if os.path.isfile(jar) else missing.append(jar))
    if missing:
        print("missing from Prism's library cache:", *missing, sep="\n  ")
        return 3

    jvm = patches["me.eigenraven.lwjgl3ify.forgepatches"].get("+jvmArgs", [])
    main_class = patches["me.eigenraven.lwjgl3ify.launchargs"].get("mainClass")
    tweakers = patches["net.minecraftforge"].get("+tweakers", [])
    command = [args.java, f"-Xmx{args.xmx}", f"-Xms{args.xmx}", "-Dfml.readTimeout=180"] + jvm + args.jvm_arg
    command += ["-cp", os.pathsep.join(classpath), main_class]
    command += ["--username", args.username, "--version", "1.7.10", "--gameDir", instance]
    command += ["--assetsDir", args.assets, "--assetIndex", "1.7.10", "--uuid", "0", "--accessToken", "0"]
    command += ["--userProperties", "{}", "--userType", "legacy"]
    for tweak in tweakers:
        command += ["--tweakClass", tweak]

    print("launching", main_class, "with", len(classpath), "classpath entries, limit", args.limit, "s", flush=True)
    process = subprocess.Popen(command, cwd=instance)
    deadline = time.time() + args.limit
    while process.poll() is None and time.time() < deadline:
        time.sleep(2)
    if process.poll() is None:
        print("time limit reached, killing the game", flush=True)
        process.kill()
        process.wait(30)
    print("game exited with", process.returncode, flush=True)
    return process.returncode or 0


if __name__ == "__main__":
    sys.exit(main())
