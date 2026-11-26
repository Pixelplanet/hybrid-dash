#!/usr/bin/env python3
"""Builds core/src/main/resources/replays/corolla_2022_drive.jsonl from the captured
MY2022 full-PID drive raw hex log so the app can replay real car responses offline.

Run: python tools/build_replay.py
"""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PROFILE_PATH = ROOT / "core" / "src" / "main" / "resources" / "profiles" / "corolla_2022_20l.json"
RAW_LOG_PATH = ROOT / "reference" / "captures" / "log-20261126-191131.raw.jsonl"
OUT_PATH = ROOT / "core" / "src" / "main" / "resources" / "replays" / "corolla_2022_drive.jsonl"


def main() -> None:
    profile = json.loads(PROFILE_PATH.read_text(encoding="utf-8"))
    profile_keys: set[str] = set()
    enabled_keys: set[str] = set()
    for cmd in profile["commands"]:
        svc, pid = next(iter(cmd["cmd"].items()))
        key = f"{cmd['hdr']}.{svc}{pid}"
        profile_keys.add(key)
        if cmd.get("enabled", True):
            enabled_keys.add(key)

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    seen_keys: set[str] = set()
    out_lines: list[str] = []
    first_t: float | None = None
    last_t = 0.0

    with open(RAW_LOG_PATH, encoding="utf-8") as fh:
        for raw_line in fh:
            raw_line = raw_line.strip()
            if not raw_line:
                continue
            entry = json.loads(raw_line)
            t = float(entry["t"])
            if first_t is None:
                first_t = t
            t_rel = round(t - first_t, 3)
            last_t = t_rel
            filtered = {k: v for k, v in entry.get("d", {}).items() if k in profile_keys}
            if filtered:
                seen_keys.update(filtered.keys())
                out_lines.append(json.dumps({"t": t_rel, "d": filtered}, separators=(",", ":")))

    OUT_PATH.write_text("\n".join(out_lines) + "\n", encoding="utf-8")
    missing_enabled = sorted(enabled_keys - seen_keys)
    size_kb = OUT_PATH.stat().st_size / 1024.0
    print(
        f"wrote {OUT_PATH.name}: {len(out_lines)} frames, {last_t:.1f}s duration, "
        f"{len(seen_keys)}/{len(profile_keys)} profile commands covered, {size_kb:.1f} KB"
    )
    if missing_enabled:
        print(f"WARNING missing enabled profile commands: {missing_enabled}")


if __name__ == "__main__":
    main()
