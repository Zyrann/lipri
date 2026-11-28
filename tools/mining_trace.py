"""Check actual rendered crack progression and mining frame stalls in a MoveTrace CSV."""
import argparse
import csv
import json


def analyze(rows):
    episodes = []
    current = None
    longest = 0.0
    slow_frames = 0
    frames = 0
    mining_swings = 0
    premature_swings = []

    for row in rows:
        note = row.get("note", "")
        if row.get("kind") == "K" and note.startswith("HandSwingC2SPacket"):
            if "BreakAction/" in note or "BreakWorldAction/" in note:
                mining_swings += 1
                if "BreakAction/MINE" not in note and "BreakWorldAction/MINE" not in note:
                    premature_swings.append({"tick": row.get("tick"), "note": note})
        if row.get("kind") != "F":
            continue
        raw = row.get("crack_stage", "")
        stage = int(float(raw)) if raw else -1
        target = row.get("crack_target", "")
        if stage < 0 or not target:
            current = None
            continue
        if stage > 9:
            raise ValueError(f"Invalid rendered crack stage {stage}")
        elapsed = float(row.get("frame_ms") or 0)
        frames += 1
        longest = max(longest, elapsed)
        slow_frames += elapsed > 100
        if current is None or current["target"] != target:
            current = {"target": target, "stages": []}
            episodes.append(current)
        if not current["stages"] or current["stages"][-1] != stage:
            current["stages"].append(stage)

    failures = []
    for number, episode in enumerate(episodes, 1):
        stages = episode["stages"]
        if stages[0] != 0 or stages[-1] != 9 or stages != sorted(stages):
            failures.append({"episode": number, **episode})
    return {
        "episodes": len(episodes),
        "mining_swings": mining_swings,
        "premature_swings": premature_swings,
        "mining_frames": frames,
        "longest_mining_frame_ms": longest,
        "mining_frames_over_100_ms": slow_frames,
        "progression_failures": failures,
        "all_ten_stages": sum(e["stages"] == list(range(10)) for e in episodes),
        "break_stages": episodes,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace")
    args = parser.parse_args()
    with open(args.trace, newline="", encoding="utf-8-sig") as stream:
        rows = csv.DictReader(stream)
        required = {"kind", "frame_ms", "crack_stage", "crack_target"}
        if not required.issubset(rows.fieldnames or []):
            parser.error("This trace does not include actual rendered crack stages.")
        result = analyze(rows)
    print(json.dumps(result, indent=2))
    # No mining evidence must not pass as a successful animation check.
    return 1 if not result["episodes"] or result["progression_failures"] or result["premature_swings"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
