"""Compare two selftest / servertest result files scenario by scenario (the build-statistics lines).

    python tools/compare_runs.py docs/migration-baseline/selftest-result-before.txt run-selftest/smartbuilder/selftest-result.txt

For every build scenario it prints, before and after: blocks placed, steps, re-plans, building ticks, ticks per placed block and the total seconds (the "total"
includes planning, which is real time: it differs from run to run with the machine's load; the TICKS are the game's own clock and are what the walking, aiming and
clicking cost). It also lists the PASS / FAIL counts and the scenarios that exist in only one of the files. Exit code 0 always: it is a report, not a gate.
"""
import re
import sys

LINE = re.compile(
    r"^\s+(?P<name>.+?) \[CAREFUL\]: (?P<blocks>\d+) blocks, (?P<placed>\d+) placed, .*?, (?P<retries>\d+) retries, (?P<replans>\d+) re-plans, (?P<steps>\d+) steps, "
    r"(?P<ticks>\d+) building ticks = (?P<tpb>[\d.]+) ticks per placed block.*?total (?P<total>[\d.]+) s")


def read(path):
    rows, passed, failed = {}, 0, 0
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            if line.startswith("PASS"):
                passed += 1
            elif line.startswith("FAIL"):
                failed += 1
            m = LINE.match(line.rstrip("\n"))
            if m:
                rows[m.group("name")] = {k: float(m.group(k)) for k in ("blocks", "placed", "retries", "replans", "steps", "ticks", "tpb", "total")}
    return rows, passed, failed


def pct(a, b):
    return "   n/a" if a == 0 else "%+5.1f%%" % (100.0 * (b - a) / a)


def main():
    if len(sys.argv) != 3:
        print(__doc__)
        return
    before, bp, bf = read(sys.argv[1])
    after, ap, af = read(sys.argv[2])
    print("checks: before %d PASS / %d FAIL, after %d PASS / %d FAIL" % (bp, bf, ap, af))
    print("%-70s %9s %9s %7s | %7s %7s | %8s %8s %7s" % ("scenario", "ticks.b", "ticks.a", "diff", "steps.b", "steps.a", "total.b", "total.a", "diff"))
    tb = ta = 0.0
    for name in sorted(set(before) & set(after)):
        b, a = before[name], after[name]
        tb += b["ticks"]
        ta += a["ticks"]
        print("%-70s %9d %9d %7s | %7d %7d | %7.1fs %7.1fs %7s" % (name[:70], b["ticks"], a["ticks"], pct(b["ticks"], a["ticks"]), b["steps"], a["steps"], b["total"], a["total"], pct(b["total"], a["total"])))
    print("%-70s %9d %9d %7s" % ("ALL SCENARIOS IN BOTH", tb, ta, pct(tb, ta)))
    for name in sorted(set(before) - set(after)):
        print("only before: " + name)
    for name in sorted(set(after) - set(before)):
        print("only after:  " + name)


if __name__ == "__main__":
    main()
