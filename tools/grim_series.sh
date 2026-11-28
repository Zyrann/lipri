#!/usr/bin/env bash
# Runs the Bone Bottem scenario on the Grim test server N times in a row and keeps, per run, the game output, the movement trace and the
# server console lines of that run (with Grim's per-tick debug output P / A / O when -Pgrimdebug=true). Used for the Stage 8 Part 1 item 1
# target: 0 Grim flags in 10 consecutive Bone Bottem server runs.
#
#   usage:  tools/grim_series.sh <label> <runs> [settle-seconds] [only-pattern] [extra gradle args...]
#   e.g.:   tools/grim_series.sh a 10 180
#
# The server must already be running (see the notes in testserver/README.md: start it first and let it settle; cold-start flags do not count).
# Results: build/grim-<label>-<n>.out (game), .server.log (server console of that run), .trace.csv (copy of the movement trace) and one line per
# run in build/grim-<label>-summary.txt. Never run anything else heavy on the machine while it goes (Grim's Timer checks react to stalls).
set -u
label="${1:?label}"; runs="${2:?runs}"; settle="${3:-180}"; only="${4:-bone+bottem}"
shift 4 2>/dev/null || shift $# 2>/dev/null
extra=("$@")
root="/d/Tools/lipriv2"
cd "$root" || exit 1
summary="build/grim-$label-summary.txt"
echo "series $label started $(date '+%F %T'), $runs run(s), settle ${settle}s, only=$only" >> "$summary"
sleep "$settle"
for n in $(seq 1 "$runs"); do
  start=$(stat -c %s testserver/console.log)
  out="build/grim-$label-$n.out"
  ./gradlew.bat runServertest "-Ponly=$only" -Pgrimdebug=true "${extra[@]}" --console=plain > "$out" 2>&1
  code=$?
  tail -c +"$((start + 1))" testserver/console.log > "build/grim-$label-$n.server.log"
  # alerts only (Grim's own debug lines carry P:/A:/O: and no 'failed')
  flags=$(grep -a " failed " "build/grim-$label-$n.server.log" | grep -ac "Grim")
  sim=$(grep -a " failed Simulation" "build/grim-$label-$n.server.log" | grep -ac "Grim")
  trace=$(ls -t run-servertest/smartbuilder/logs/trace-*.csv 2>/dev/null | head -1)
  [ -n "$trace" ] && cp "$trace" "build/grim-$label-$n.trace.csv"
  result=$(grep -a "SERVERTEST RESULT" run-servertest/smartbuilder/servertest-result.txt 2>/dev/null | head -1)
  echo "run $n: exit $code, flags $flags (Simulation $sim), $result, $(date '+%F %T')" >> "$summary"
  sleep 20
done
echo "series $label finished $(date '+%F %T')" >> "$summary"
