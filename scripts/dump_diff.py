#!/usr/bin/env python3
"""Compares two marionette dumps (tooltips, recipes, ores or config) row by row, matching rows on their key.

    python scripts/dump_diff.py old.jsonl new.jsonl
    python scripts/dump_diff.py old.jsonl new.jsonl --json --limit 50

Exit code 0 means identical, 1 means they differ, 2 means a file could not be read.
"""
import argparse
import json
import sys


def load(path):
    rows = {}
    with open(path, encoding="utf-8") as handle:
        for number, line in enumerate(handle, 1):
            line = line.strip()
            if not line:
                continue
            row = json.loads(line)
            key = row.get("key")
            if key is None:
                raise ValueError(f"{path}:{number} has no key, is it a marionette dump?")
            if key in rows:
                raise ValueError(f"{path}:{number} repeats key {key}")
            rows[key] = row
    return rows


def changed_fields(old, new):
    fields = {}
    for name in sorted(set(old) | set(new)):
        if name != "key" and old.get(name) != new.get(name):
            fields[name] = {"old": old.get(name), "new": new.get(name)}
    return fields


def diff(old, new):
    added = sorted(set(new) - set(old))
    removed = sorted(set(old) - set(new))
    changed = {}
    for key in sorted(set(old) & set(new)):
        if old[key] != new[key]:
            changed[key] = changed_fields(old[key], new[key])
    return added, removed, changed


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("old")
    parser.add_argument("new")
    parser.add_argument("--limit", type=int, default=100, help="most rows to show per section, 0 for no limit")
    parser.add_argument("--json", action="store_true", help="print one JSON object instead of text")
    args = parser.parse_args()
    try:
        old, new = load(args.old), load(args.new)
    except (OSError, ValueError) as error:
        print(error, file=sys.stderr)
        return 2
    added, removed, changed = diff(old, new)
    limit = args.limit or None
    if args.json:
        print(json.dumps({
            "oldRows": len(old),
            "newRows": len(new),
            "addedCount": len(added),
            "removedCount": len(removed),
            "changedCount": len(changed),
            "added": added[:limit],
            "removed": removed[:limit],
            "changed": dict(list(changed.items())[:limit]),
        }, ensure_ascii=True))
    else:
        print(f"{len(old)} rows -> {len(new)} rows: {len(added)} added, {len(removed)} removed, {len(changed)} changed")
        for title, keys in (("added", added), ("removed", removed)):
            if keys:
                print(f"\n{title}:")
                for key in keys[:limit]:
                    print(f"  {key}")
                if limit and len(keys) > limit:
                    print(f"  ... {len(keys) - limit} more")
        if changed:
            print("\nchanged:")
            for key, fields in list(changed.items())[:limit]:
                print(f"  {key}")
                for name, values in fields.items():
                    print(f"    {name}: {json.dumps(values['old'], ensure_ascii=True)} -> {json.dumps(values['new'], ensure_ascii=True)}")
            if limit and len(changed) > limit:
                print(f"  ... {len(changed) - limit} more")
    return 1 if added or removed or changed else 0


if __name__ == "__main__":
    sys.exit(main())
