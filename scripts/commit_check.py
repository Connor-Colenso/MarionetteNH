#!/usr/bin/env python3
"""
Claude Code Stop hook: stops a session from ending its turn while files it edited in MarionetteNH sit uncommitted.

Sessions run the release built from master (see scripts/release.py), so work that never gets committed never
reaches them and goes stale in the working tree. A session that edited files here and left them dirty is asked once
to commit finished work on master, or to say why it's leaving it. It isn't asked again until the changes differ, and
sessions that didn't touch the dirty files are never asked, so another session's work in progress stops nobody.

Reads the hook's JSON on stdin. Prints {"decision": "block", "reason": ...} to stop the turn, nothing otherwise.
"""

import hashlib
import json
import os
import subprocess
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
EDIT_TOOLS = ("Edit", "Write", "MultiEdit", "NotebookEdit")
# No console window for git on Windows, the hook may have no console of its own to share
QUIET = {"creationflags": 0x08000000} if os.name == "nt" else {}


def norm(path):
    path = os.path.normpath(os.path.abspath(path))
    return os.path.normcase(path)


def dirty_files():
    """Paths with uncommitted changes, tracked or new, relative to the repo."""
    out = subprocess.run(
        ["git", "-C", str(REPO), "status", "--porcelain=v1", "-z", "--untracked-files=all"],
        capture_output=True, check=True, **QUIET).stdout.decode("utf-8", "replace")
    files = []
    entries = out.split("\0")
    i = 0
    while i < len(entries):
        entry = entries[i]
        i += 1
        if len(entry) < 4:
            continue
        files.append(entry[3:])
        # A rename lists the old path next, which isn't in the tree any more
        if entry[0] in "RC":
            i += 1
    return files


def edited(transcript):
    """Files this session's own edit tools wrote, normalised."""
    found = set()
    try:
        with open(transcript, encoding="utf-8", errors="replace") as f:
            for line in f:
                if '"file_path"' not in line and '"notebook_path"' not in line:
                    continue
                try:
                    entry = json.loads(line)
                except ValueError:
                    continue
                content = (entry.get("message") or {}).get("content")
                if not isinstance(content, list):
                    continue
                for block in content:
                    if not isinstance(block, dict) or block.get("type") != "tool_use":
                        continue
                    if block.get("name") not in EDIT_TOOLS:
                        continue
                    tool_input = block.get("input") or {}
                    path = tool_input.get("file_path") or tool_input.get("notebook_path")
                    if isinstance(path, str):
                        found.add(norm(path))
    except OSError:
        pass
    return found


def fingerprint(files):
    digest = hashlib.sha1()
    for name in sorted(files):
        path = REPO / name
        try:
            stat = path.stat()
            digest.update(("%s %d %d\n" % (name, stat.st_size, stat.st_mtime_ns)).encode("utf-8"))
        except OSError:
            digest.update(("%s gone\n" % name).encode("utf-8"))
    return digest.hexdigest()


def state_dir():
    common = subprocess.run(
        ["git", "-C", str(REPO), "rev-parse", "--git-common-dir"],
        capture_output=True, text=True, check=True, **QUIET).stdout.strip()
    folder = Path(common)
    if not folder.is_absolute():
        folder = REPO / folder
    folder = folder / "claude-commit-check"
    folder.mkdir(exist_ok=True)
    # Old sessions' notes
    week = time.time() - 7 * 24 * 3600
    for old in folder.iterdir():
        try:
            if old.stat().st_mtime < week:
                old.unlink()
        except OSError:
            pass
    return folder


def main():
    try:
        hook = json.load(sys.stdin)
    except ValueError:
        return 0
    if hook.get("stop_hook_active"):
        return 0
    transcript = hook.get("transcript_path")
    session = "".join(c for c in str(hook.get("session_id") or "unknown") if c.isalnum() or c in "-_")
    if not transcript:
        return 0
    dirty = dirty_files()
    if not dirty:
        return 0
    mine = edited(transcript)
    touched = [name for name in dirty if norm(REPO / name) in mine]
    if not touched:
        return 0
    note = state_dir() / session
    stamp = fingerprint(dirty)
    try:
        if note.read_text(encoding="utf-8").strip() == stamp:
            return 0
    except OSError:
        pass
    note.write_text(stamp, encoding="utf-8")
    others = [name for name in dirty if name not in touched]
    listed = ", ".join(touched[:12]) + (" and %d more" % (len(touched) - 12) if len(touched) > 12 else "")
    reason = (
        "MarionetteNH (" + str(REPO) + ") has uncommitted changes in files this session edited: " + listed + ". "
        "Every session runs the release built from master, so work left uncommitted never reaches them and goes"
        " stale. If this work is done and checked, commit it on master now, without waiting to be asked: as the"
        " user, no Claude attribution, fixes folded into the commit they belong to, never pushed. Check git status"
        " first and commit only your own files. If it's still in progress, leave it and say so in your reply."
        " This won't stop you again until the changes are different.")
    if others:
        reason += (" Also dirty but not written by this session's edit tools, so another session's or changed by a"
                   " command: " + ", ".join(others[:12]) + ". Commit those only if they're yours.")
    print(json.dumps({"decision": "block", "reason": reason}))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as e:  # A broken check must never stop a session
        print("commit_check: " + repr(e), file=sys.stderr)
        sys.exit(0)
