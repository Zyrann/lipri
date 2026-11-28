"""Audit explicit final aim corrections in a fresh movement trace."""
import argparse
import csv
import json


def analyze(rows):
    limit = None
    pending = maximum = corrections = clicks = corrected_clicks = cancelled = 0
    attempt = None
    failures = []
    for row in rows:
        kind, note = row.get("kind", ""), row.get("note", "")
        if kind == "E" and note.startswith("AIM_CORRECTION_LIMIT "):
            limit = int(note.rsplit(" ", 1)[1])
        elif kind == "E" and note.startswith("AIM_FINAL_CORRECTION "):
            key = note.split(": ", 1)[0]
            if key != attempt:
                cancelled += pending > 0
                pending = 0
                attempt = key
            pending += 1
            corrections += 1
            maximum = max(maximum, pending)
            # Count actual trace events, independently of the action's own
            # correction counter printed at the end of each message.
            if pending > 1:
                failures.append({"tick": row.get("tick"), "attempt": key, "corrections": pending})
        elif kind == "K" and note.startswith("PlayerInteractBlockC2SPacket"):
            clicks += 1
            corrected_clicks += pending > 0
            pending = 0
            attempt = None
        elif kind == "T" and note.startswith("replanning"):
            cancelled += pending > 0
            pending = 0
            attempt = None
    return {"guard_limit": limit, "final_corrections": corrections, "block_interactions": clicks,
            "corrected_interactions": corrected_clicks, "cancelled_corrected_attempts": cancelled,
            "max_corrections_in_attempt": maximum, "over_limit_attempts": failures,
            "final_corrections_per_100_block_interactions": round(100 * corrections / clicks, 3) if clicks else None}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace")
    args = parser.parse_args()
    with open(args.trace, newline="", encoding="utf-8-sig") as stream:
        result = analyze(csv.DictReader(stream))
    print(json.dumps(result, indent=2))
    return int(result["guard_limit"] != 1 or not result["block_interactions"] or bool(result["over_limit_attempts"]))


if __name__ == "__main__":
    raise SystemExit(main())
