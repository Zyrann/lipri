#!/usr/bin/env python
"""
Reads SmartBuilder movement traces (smartbuilder/logs/trace-*.csv, see MoveTrace.java) and measures how smooth the AIM and the WALKING
were. Nothing here is a guess: every number comes from the rows the game wrote.

Rows (first column): F = render frame, T = tick (what vanilla acts on), P = right after the tick, S = movement packet sent, E = event.

AIM (from the frames):
  * turn segments: runs of ticks in which the view changes; for the frames inside them:
      - frozen frames: the camera did not move at all (a 20 Hz stepper freezes most frames)
      - biggest per-frame jump and the 95th percentile of the per-frame step
      - top-20% share: how much of the turn was done by the 20% biggest frames (a smooth turn: about 25%; a stepper: about 100%)
      - reversals: the camera changed direction inside a turn (wobble); wobble_max = the biggest swing back after such a change
  * interpolation: how often the entity's previous yaw equals its yaw while the view turns (Minecraft's frame interpolation has
    nothing to interpolate then), and how far the camera is from lerp(partial, previous yaw, yaw)

WALKING (from the ticks, per walk leg = ROUTE event .. LEG-END event):
  * key flips (forward / back / left / right / sprint / sneak changing state) per second and per leg
  * twitching: forward then back within 5 ticks, left then right within 5 ticks, a key pressed again within 5 ticks of being let go
  * mid-leg stops: forward NOT held or the speed dropping below half while cruising
  * heading flips: yaw turning left-right-left while cruising
  * waypoint changes per second (and backwards picks), server position corrections, slow / late ticks

Usage:  python tools/analyze_trace.py <trace.csv ...>            print the report
        python tools/analyze_trace.py --verbose <files>           also list the individual findings
        python tools/analyze_trace.py --json out.json <files>     also store the numbers (of all files together)
        python tools/analyze_trace.py --compare before.json after.json
"""
import bisect
import csv
import json
import math
import sys
from collections import defaultdict

IDLE_PHASES = {"-", "settle", "route", ""}
WALKING_PHASES = {"CRUISE", "POSITION", "JUMP", "DROP"}
LEGACY_SWAY = bool(__import__("os").environ.get("SB_LEGACY_SWAY"))  # the first version of the sway metric: also counts the first ticks of a leg
TAP_SPEED = 0.02  # blocks per tick: a key pressed below this speed is a correction tap that starts from rest
KEYS = "FBLRJPN"


def wrap(d):
    return (d + 180.0) % 360.0 - 180.0


def num(v, default=None):
    if v is None or v == "":
        return default
    try:
        return float(v)
    except ValueError:
        return default


class Trace:
    def __init__(self, path):
        self.path = path
        self.frames, self.ticks, self.posts, self.sent, self.events, self.packets = [], [], [], [], [], []
        with open(path, encoding="utf-8", errors="replace", newline="") as f:
            for r in csv.DictReader(f):
                r["t"] = num(r["t_ms"], 0.0)
                r["n"] = int(num(r["tick"], -1))
                {"F": self.frames, "T": self.ticks, "P": self.posts, "S": self.sent, "E": self.events, "K": self.packets}.get(r["kind"], []).append(r)
        for r in self.frames:
            r["cam_yaw"], r["cam_pitch"] = num(r["cam_yaw"], 0.0), num(r["cam_pitch"], 0.0)
            r["partial"] = num(r["partial"], 0.0)
            r["frame_ms"] = num(r["frame_ms"], 0.0)
            r["yaw"], r["prev_yaw"] = num(r["yaw"], 0.0), num(r["prev_yaw"], 0.0)
        for r in self.ticks:
            for c in ("x", "y", "z", "vx", "vy", "vz", "yaw", "pitch", "dt_ms", "our_ms", "cpu_ms", "wx", "wz", "carrot_x", "carrot_z", "tyaw"):
                r[c] = num(r.get(c))
            r["wp"] = int(num(r["wp"], -1))
            r["corr"] = int(num(r["corr"], 0))
            r["speed"] = math.hypot(r["vx"] or 0, r["vz"] or 0)
        for r in self.sent:
            r["yaw"], r["pitch"] = num(r["yaw"]), num(r["pitch"])


# ---------------------------------------------------------------------------------------------------------------- aim


def unwrap(series):
    out, prev, off = [], None, 0.0
    for v in series:
        if prev is not None:
            d = v - prev
            if d > 180:
                off -= 360
            elif d < -180:
                off += 360
        out.append(v + off)
        prev = v
    return out


def percentile(xs, p):
    if not xs:
        return 0.0
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(round(p / 100.0 * (len(xs) - 1))))]


def frame_time_metrics(durations):
    """1% low = reciprocal of the mean slowest ceil(1% * frames) durations."""
    valid = sorted(ms for ms in durations if ms > 0 and math.isfinite(ms))
    slowest = valid[-max(1, math.ceil(len(valid) * .01)):]
    return {
        "frame_ms_p50": round(percentile(valid, 50), 2),
        "frame_ms_p99": round(percentile(valid, 99), 2),
        "frame_ms_max": round(max(valid, default=0.0), 1),
        "frame_1pct_low_fps": round(1000 * len(slowest) / sum(slowest), 2) if slowest else 0.0,
    }


def aim_metrics(tr):
    fr = tr.frames
    if len(fr) < 3 or not tr.ticks:
        return {"frames": len(fr)}
    m = {}
    cam_y = unwrap([f["cam_yaw"] for f in fr])
    cam_p = [f["cam_pitch"] for f in fr]
    ft = [f["t"] for f in fr]
    ticks = tr.ticks
    # turning tick intervals: [T_n.t, T_{n+1}.t) where the tick's view differs from the next tick's
    turning = []
    for a, b in zip(ticks, ticks[1:]):
        ya, yb, pa, pb = a["yaw"], b["yaw"], a["pitch"], b["pitch"]
        if ya is None or yb is None:
            continue
        if abs(wrap(yb - ya)) > 0.25 or abs((pb or 0) - (pa or 0)) > 0.25:
            turning.append((a["t"], b["t"]))
    m["frames"] = len(fr)
    m["ticks"] = len(ticks)
    steps_y = [0.0] + [cam_y[i] - cam_y[i - 1] for i in range(1, len(fr))]
    steps_p = [0.0] + [cam_p[i] - cam_p[i - 1] for i in range(1, len(fr))]
    steps = [math.hypot(a, b) for a, b in zip(steps_y, steps_p)]
    m["camera_yaw_travel_deg"] = round(sum(map(abs, steps_y)), 1)
    segs = []
    for t0, t1 in turning:
        if segs and abs(t0 - segs[-1][1]) < 1.0:
            segs[-1][1] = t1
        else:
            segs.append([t0, t1])
    m["turn_segments"] = len(segs)
    frozen = total = reversals = 0
    turn_steps, top20 = [], []
    wobble_max = 0.0
    for t0, t1 in segs:
        i0 = bisect.bisect_left(ft, t0)
        i1 = bisect.bisect_left(ft, t1)
        idx = list(range(max(1, i0), i1))
        if len(idx) < 3:
            continue
        s = [steps[i] for i in idx]
        total += len(s)
        frozen += sum(1 for v in s if v < 0.002)
        turn_steps += s
        srt = sorted(s, reverse=True)
        k = max(1, int(round(len(srt) * 0.2)))
        if sum(srt) > 1.0:
            top20.append(sum(srt[:k]) / sum(srt))
        for series in (steps_y, steps_p):
            last_sign = 0
            swing = 0.0  # how far the camera has travelled the other way since the last change of direction
            for i in idx:
                v = series[i]
                if abs(v) < 0.02:
                    continue
                sg = 1 if v > 0 else -1
                if last_sign and sg != last_sign:
                    # the direction changed: a swing back began (wobble); the previous swing (if any) ends with its size
                    reversals += 1
                    wobble_max = max(wobble_max, swing)
                    swing = 0.0
                if reversals:
                    swing += abs(v)
                last_sign = sg
            wobble_max = max(wobble_max, min(swing, 3.0) if swing and reversals else 0.0)
    m["turn_frames"] = total
    m["frozen_frames"] = frozen
    m["frozen_pct"] = round(100.0 * frozen / total, 1) if total else 0.0
    m["step_max_deg"] = round(max(turn_steps), 2) if turn_steps else 0.0
    m["step_p95_deg"] = round(percentile(turn_steps, 95), 2)
    m["top20_share_pct"] = round(100.0 * sum(top20) / len(top20), 1) if top20 else 0.0
    m["reversals"] = reversals
    m["wobble_max_deg"] = round(wobble_max, 2)
    m.update(frame_time_metrics(f["frame_ms"] for f in fr))
    m["frames_over_40ms"] = sum(1 for f in fr if f["frame_ms"] > 40)
    eq = same = 0
    dev = 0.0
    for t0, t1 in segs:
        for i in range(bisect.bisect_left(ft, t0), min(bisect.bisect_left(ft, t1), len(fr))):
            f = fr[i]
            same += 1
            if abs(wrap(f["yaw"] - f["prev_yaw"])) < 1e-3:
                eq += 1
            want = f["prev_yaw"] + wrap(f["yaw"] - f["prev_yaw"]) * f["partial"]
            dev = max(dev, abs(wrap(f["cam_yaw"] - want)))
    m["frames_prev_eq_yaw_pct"] = round(100.0 * eq / same, 1) if same else 0.0
    m["cam_vs_lerp_max_deg"] = round(dev, 3)
    # longest run of frames in a row without any camera motion inside a turn
    longest = run = 0
    for t0, t1 in segs:
        for i in range(max(1, bisect.bisect_left(ft, t0)), bisect.bisect_left(ft, t1)):
            if steps[i] < 0.002:
                run += 1
                longest = max(longest, run)
            else:
                run = 0
        run = 0
    m["max_frozen_run_frames"] = longest
    # the camera against the entity's own yaw (mouse-style updates keep them equal: no interpolation gap)
    m["cam_vs_entity_yaw_max_deg"] = round(max((abs(wrap(f["cam_yaw"] - f["yaw"])) for f in fr), default=0.0), 3)
    # frame-to-frame jitter: a frame whose yaw step goes the OTHER way than both its neighbours' steps (a real flip of the camera, not a
    # turn that changes direction slowly); the steps must be visible (over 0.05 degrees)
    jitter = 0
    for i in range(2, len(fr) - 1):
        a, b, c2 = steps_y[i - 1], steps_y[i], steps_y[i + 1]
        if abs(a) > 0.05 and abs(b) > 0.05 and abs(c2) > 0.05 and a * b < 0 and b * c2 < 0:
            jitter += 1
    m["frame_jitter_flips"] = jitter
    jerk = [abs(steps_y[i] - steps_y[i - 1]) for i in range(2, len(fr)) if steps[i] > 0.002 or steps[i - 1] > 0.002]
    m["frame_jerk_p95_deg"] = round(percentile(jerk, 95), 3)
    return m


# ------------------------------------------------------------------------------------------------------------- walking


def builder_tick_metrics(ticks):
    """BuildSession.tickInner's measured thread CPU and wall time, separately.

    This excludes rendering, background planning, and trace serialization;
    unsupported or absent CPU samples must not masquerade as zero CPU cost.
    """
    metrics = {}
    for kind, column in (("cpu", "cpu_ms"), ("wall", "our_ms")):
        values = [num(tick.get(column)) for tick in ticks]
        values = [value for value in values if value is not None and value >= 0 and math.isfinite(value)]
        prefix = "builder_tick_" + kind
        metrics[prefix + "_samples"] = len(values)
        metrics[prefix + "_coverage_pct"] = round(100 * len(values) / len(ticks), 2) if ticks else 0
        metrics[prefix + "_total_ms"] = round(sum(values), 2) if values else None
        metrics[prefix + "_mean_ms"] = round(sum(values) / len(values), 3) if values else None
        metrics[prefix + "_p99_ms"] = round(percentile(values, 99), 2) if values else None
        metrics[prefix + "_max_ms"] = round(max(values), 2) if values else None
    return metrics


def walking_metrics(tr):
    ticks, events = tr.ticks, tr.events
    if not ticks:
        return {"ticks": 0}
    m = {}
    legs, cur = [], None
    for e in events:
        note = e["note"]
        if note.startswith("ROUTE"):
            if cur is not None:
                cur[1] = e["n"] - 1
                legs.append(cur)
            cur = [e["n"], None, ("exact planned point" in note) or ("centre in the column" in note)]
        elif note.startswith("LEG-END") and cur is not None:
            cur[1] = e["n"]
            legs.append(cur)
            cur = None
    if cur is not None:
        cur[1] = ticks[-1]["n"]
        legs.append(cur)
    m["legs"] = len(legs)
    m["exact_point_legs"] = sum(1 for l in legs if l[2])
    exact_ranges = [(l[0], l[1]) for l in legs if l[2]]

    def in_exact(n):
        return any(a <= n <= b for a, b in exact_ranges)
    walk = [t for t in ticks if t["phase"] not in IDLE_PHASES]
    m["walk_ticks"] = len(walk)
    m["walk_seconds"] = round(len(walk) / 20.0, 1)
    horizontal_distance = path_distance = 0.0
    for a, b in zip(ticks, ticks[1:]):
        if (a["phase"] in IDLE_PHASES or b["phase"] in IDLE_PHASES
                or b["n"] != a["n"] + 1 or a["corr"] != b["corr"]
                or any(t[axis] is None for t in (a, b) for axis in ("x", "y", "z"))):
            continue
        horizontal_distance += math.hypot(b["x"] - a["x"], b["z"] - a["z"])
        path_distance += math.dist((a["x"], a["y"], a["z"]), (b["x"], b["y"], b["z"]))
    m["walk_horizontal_distance_blocks"] = round(horizontal_distance, 1)
    m["walk_3d_distance_blocks"] = round(path_distance, 1)

    def flips_between(a, b, keys="FBLRPN"):
        return sum(1 for k in keys if (a["keys"][KEYS.index(k)] != "-") != (b["keys"][KEYS.index(k)] != "-"))

    consec = defaultdict(list)
    consec_exact = defaultdict(list)
    consec_ref = [consec]
    total_flips = exact_flips = 0
    for a, b in zip(ticks, ticks[1:]):
        if (a["phase"] in IDLE_PHASES and b["phase"] in IDLE_PHASES) or b["n"] != a["n"] + 1:
            continue
        ex = in_exact(b["n"])
        for k in "FBLRPN":
            ik = KEYS.index(k)
            if (a["keys"][ik] != "-") != (b["keys"][ik] != "-"):
                (consec_exact if ex else consec)[k].append((b["n"], b["keys"][ik] != "-"))
        fl = flips_between(a, b)
        total_flips += fl
        if ex:
            exact_flips += fl
    m["key_flips"] = total_flips
    m["key_flips_in_exact_point_legs"] = exact_flips
    m["key_flips_per_sec"] = round(total_flips / max(1.0, len(walk) / 20.0), 2)
    m["sneak_flips"] = len(consec["N"])
    m["sprint_flips"] = len(consec["P"])

    def opposite(ka, kb):
        pa = [t for t, on in consec_ref[0][ka] if on]
        pb = [t for t, on in consec_ref[0][kb] if on]
        return sum(1 for ta in pa if any(0 < ta - tb <= 5 for tb in pb)) + sum(1 for tb in pb if any(0 < tb - ta <= 5 for ta in pa))

    fb, lr = opposite("F", "B"), opposite("L", "R")
    onoff = 0
    at_rest = 0
    speed_at = {t["n"]: t["speed"] for t in ticks}
    for k in "FBLR":
        ev = consec[k]
        for i in range(1, len(ev)):
            if ev[i][1] and not ev[i - 1][1] and 0 < ev[i][0] - ev[i - 1][0] <= 5:
                # a key pressed again within 5 ticks of being let go: a twitch if the player is still MOVING; after he came to rest
                # (a stop, then the jump or one correction) it is not
                if speed_at.get(ev[i][0], 0.0) > 0.02:
                    onoff += 1
                else:
                    at_rest += 1
    m["repress_after_stop_5t"] = at_rest
    m["twitch_forward_back_5t"] = fb
    m["twitch_left_right_5t"] = lr
    m["twitch_key_on_off_on_5t"] = onoff
    m["twitch_total_5t"] = fb + lr + onoff
    # the same counted inside the walks to an EXACT planned point (fine corrections of a few taps that a click needs): reported apart
    consec_ref[0] = consec_exact
    efb, elr = opposite("F", "B"), opposite("L", "R")
    eon = 0
    for k in "FBLR":
        ev = consec_exact[k]
        for i in range(1, len(ev)):
            if ev[i][1] and not ev[i - 1][1] and 0 < ev[i][0] - ev[i - 1][0] <= 5:
                eon += 1
    consec_ref[0] = consec
    m["exact_point_twitch_5t"] = efb + elr + eon
    so = 0
    for k in "NP":
        ev = consec[k]
        for i in range(1, len(ev)):
            if ev[i][1] != ev[i - 1][1] and 0 < ev[i][0] - ev[i - 1][0] <= 5:
                so += 1
    m["sneak_sprint_toggle_5t"] = so

    by_n = {t["n"]: t for t in ticks}
    per_leg = []
    for (n0, n1, _exact) in legs:
        f = 0
        for n in range(n0 + 1, (n1 or n0) + 1):
            a, b = by_n.get(n - 1), by_n.get(n)
            if a and b:
                f += flips_between(a, b)
        per_leg.append(f)
    m["key_flips_per_leg"] = round(sum(per_leg) / len(per_leg), 1) if per_leg else 0.0

    findings, flips_list = [], []
    cruise = stops = strafing = slow = heading = wp_changes = wp_back = 0
    prev = None
    turn_hist = []
    held = False  # forward has been held in this run of CRUISE ticks
    for i, t in enumerate(ticks):
        if t["phase"] != "CRUISE":
            prev = t
            turn_hist = []
            held = False
            continue
        cruise += 1
        if t["keys"][0] != "-":
            held = True
        if prev is not None and prev["phase"] == "CRUISE" and t["n"] == prev["n"] + 1:
            # a stop = forward let go in the middle of a walk (after it was held) while the player is moving; the turning on the spot at
            # the start of a leg (nothing pressed yet, no speed) is not a stop
            if t["keys"][0] == "-" and held and prev["speed"] > 0.05:
                # forward let go in the middle of a walk: a STOP only if he really slows down; walking sideways for a few ticks
                # (A / D only, at full speed, while the view turns into a corner) is steering, counted apart
                if t["speed"] < 0.5 * prev["speed"]:
                    stops += 1
                    findings.append("tick %d: forward let go while CRUISE and the speed fell (%.3f)" % (t["n"], t["speed"]))
                else:
                    strafing += 1
            recent = [q["speed"] for q in ticks[max(0, i - 6):i] if q["phase"] == "CRUISE"]
            if recent and max(recent) > 0.12 and t["speed"] < 0.5 * max(recent):
                slow += 1
                findings.append("tick %d: speed %.3f fell below half of %.3f" % (t["n"], t["speed"], max(recent)))
            if t["yaw"] is not None and prev["yaw"] is not None:
                d = wrap(t["yaw"] - prev["yaw"])
                if abs(d) > 0.4:
                    turn_hist.append((t["n"], 1 if d > 0 else -1))
                    turn_hist = [h for h in turn_hist if t["n"] - h[0] <= 8]
                    sg = [h[1] for h in turn_hist]
                    if len(sg) >= 3 and sg[-1] == sg[-3] and sg[-2] != sg[-1]:
                        heading += 1
                        flips_list.append("tick %d: turned %s" % (t["n"], "-".join("L" if s > 0 else "R" for s in sg[-3:])))
            if t["wp"] >= 0 and prev["wp"] >= 0 and t["wp"] != prev["wp"]:
                wp_changes += 1
                if t["wp"] < prev["wp"]:
                    wp_back += 1
        prev = t
    m["cruise_ticks"] = cruise
    m["midleg_stops"] = stops
    m["midleg_forward_released_moving"] = strafing
    m["midleg_slowdowns"] = slow
    m["heading_flips_lrl"] = heading
    m["waypoint_changes"] = wp_changes
    m["waypoint_changes_backwards"] = wp_back
    m["waypoint_changes_per_sec"] = round(wp_changes / max(1.0, cruise / 20.0), 2)
    ph = defaultdict(int)
    for t in walk:
        ph[t["phase"]] += 1
    m["phase_ticks"] = dict(ph)
    yd = [wrap(b["yaw"] - a["yaw"]) for a, b in zip(ticks, ticks[1:])
          if a["phase"] == "CRUISE" and b["phase"] == "CRUISE" and b["n"] == a["n"] + 1 and a["yaw"] is not None and b["yaw"] is not None]
    m["cruise_yaw_step_rms_deg"] = round(math.sqrt(sum(v * v for v in yd) / len(yd)), 2) if yd else 0.0
    m["cruise_yaw_step_max_deg"] = round(max((abs(v) for v in yd), default=0.0), 2)
    m["server_corrections"] = max(t["corr"] for t in ticks) - min(t["corr"] for t in ticks)
    m["correction_events"] = sum(1 for e in events if "SERVER CORRECTION" in e["note"])
    m["slow_ticks_over_12ms"] = sum(1 for t in ticks if (t["our_ms"] or 0) > 12)
    m["late_ticks_over_80ms"] = sum(1 for t in ticks if (t["dt_ms"] or 0) > 80)
    m["jumps"] = sum(1 for e in events if e["note"].startswith("JUMP "))
    m["ticks_total"] = len(ticks)
    m.update(builder_tick_metrics(ticks))
    m["_findings"] = findings[:60] + flips_list[:30]
    return m



# ------------------------------------------------------------------------------------------ Task B: speeds, overshoot, sway, taps

FRAME_60 = 1000.0 / 60.0


def frame_speeds(tr, window_ms=16.0):
    """Angular speed (degrees per SECOND, yaw and pitch together) of the camera at every frame, over a window of at least window_ms so that
    a very short frame does not turn the rounding of the camera into a spike. Returns [(t_ms, deg_per_s)]."""
    fr = tr.frames
    if len(fr) < 3:
        return []
    cy = unwrap([f["cam_yaw"] for f in fr])
    cp = [f["cam_pitch"] for f in fr]
    ft = [f["t"] for f in fr]
    out = []
    j = 0
    for i in range(1, len(fr)):
        # the oldest frame at least window_ms before this one
        while j + 1 < i and ft[i] - ft[j + 1] >= window_ms:
            j += 1
        dt = ft[i] - ft[j]
        if dt < window_ms * 0.5 or dt > 250:
            continue
        step = math.hypot(cy[i] - cy[j], cp[i] - cp[j])
        out.append((ft[i], step / (dt / 1000.0)))
    return out


def jump_at_60fps(tr):
    """The biggest change of the camera between two frames that are 1/60 s apart (what a 60 fps screen would show as one step)."""
    fr = tr.frames
    if len(fr) < 3:
        return 0.0
    cy = unwrap([f["cam_yaw"] for f in fr])
    cp = [f["cam_pitch"] for f in fr]
    ft = [f["t"] for f in fr]
    best = 0.0
    j = 0
    for i in range(len(fr)):
        while j < len(fr) - 1 and ft[j] < ft[i] + FRAME_60:
            j += 1
        if ft[j] - ft[i] < FRAME_60 * 0.8:
            break
        step = math.hypot(cy[j] - cy[i], cp[j] - cp[i]) * (FRAME_60 / (ft[j] - ft[i]))
        best = max(best, step)
    return best


def turn_segments(tr):
    """Runs of ticks in which the view changes: [(t0_ms, t1_ms)] (a gap of under one second between two runs joins them)."""
    turning = []
    for a, b in zip(tr.ticks, tr.ticks[1:]):
        ya, yb, pa, pb = a["yaw"], b["yaw"], a["pitch"], b["pitch"]
        if ya is None or yb is None:
            continue
        if abs(wrap(yb - ya)) > 0.25 or abs((pb or 0) - (pa or 0)) > 0.25:
            turning.append((a["t"], b["t"]))
    segs = []
    for t0, t1 in turning:
        if segs and abs(t0 - segs[-1][1]) < 1.0:
            segs[-1][1] = t1
        else:
            segs.append([t0, t1])
    return segs


def motion_segments(tr, rest_deg_s=6.0, gap_ms=50.0):
    """Rest-to-rest motions of the camera: [(i0, i1)] frame indices (runs of frames that move faster than rest_deg_s; a rest shorter than
    gap_ms does not split a motion)."""
    fr = tr.frames
    if len(fr) < 3:
        return []
    cy = unwrap([f["cam_yaw"] for f in fr])
    cp = [f["cam_pitch"] for f in fr]
    ft = [f["t"] for f in fr]
    moving = [False] * len(fr)
    for i in range(1, len(fr)):
        dt = max(1e-3, (ft[i] - ft[i - 1]) / 1000.0)
        moving[i] = math.hypot(cy[i] - cy[i - 1], cp[i] - cp[i - 1]) / dt > rest_deg_s
    segs, start, last = [], None, None
    for i in range(1, len(fr)):
        if moving[i]:
            if start is None:
                start = i - 1
            elif ft[i] - ft[last] > gap_ms:
                segs.append((start, last))
                start = i - 1
            last = i
    if start is not None:
        segs.append((start, last))
    return segs


def overshoot_metrics(tr):
    """A turn to a click that goes past its end point and comes back: per rest-to-rest camera motion made while standing (no walking phase in
    it: the heading of a walk is judged by the sway numbers, and every aim curve by curve_metrics), how far past its final yaw / pitch the
    camera went."""
    fr = tr.frames
    if len(fr) < 3:
        return {"aim_motions": 0, "overshoots_over_0.5deg": 0, "overshoot_max_deg": 0.0}
    cy = unwrap([f["cam_yaw"] for f in fr])
    cp = [f["cam_pitch"] for f in fr]
    ft = [f["t"] for f in fr]
    tt = [t["t"] for t in tr.ticks]
    count, worst, motions = 0, 0.0, 0
    for i0, i1 in motion_segments(tr):
        # the phase the walker was in during this motion (most of its ticks)
        k0, k1 = bisect.bisect_left(tt, ft[i0]), bisect.bisect_right(tt, ft[i1])
        phases = [tr.ticks[k]["phase"] for k in range(max(0, k0 - 1), min(len(tr.ticks), k1 + 1))]
        if any(ph in WALKING_PHASES for ph in phases):
            continue  # a motion that includes walking: the heading of the walk is judged by the sway numbers, the aims by the curve numbers
        motions += 1
        for series in (cy, cp):
            y0, yf = series[i0], series[i1]
            if abs(yf - y0) < 3.0:
                continue  # a small correction: nothing to overshoot
            s = 1.0 if yf > y0 else -1.0
            past = max((series[i] - yf) * s for i in range(i0, i1 + 1))
            if past > 0.5:
                count += 1
                worst = max(worst, past)
    return {"aim_motions": motions, "overshoots_over_0.5deg": count, "overshoot_max_deg": round(worst, 2)}


def sway_metrics(tr):
    """After a corner: does the view swing past the wanted heading and back? Uses the walker's own wanted yaw (tyaw) in CRUISE while that
    target stands still (it changed by under 2 degrees in the last 4 ticks; a target that itself reverses is crossed legitimately): the
    error changes sign with more than 3 degrees on both sides = one sway; the size is the biggest error after the first crossing."""
    flips, worst, corners = 0, 0.0, 0
    prev_sign, seen_cross, prev_n = 0, False, None
    prev_t = None
    history = []
    for t in tr.ticks:
        if t["phase"] != "CRUISE" or t["tyaw"] is None or t["yaw"] is None:
            prev_sign, seen_cross, prev_n = 0, False, None
            history = []
            continue
        if prev_n is not None and t["n"] != prev_n + 1:
            prev_sign, seen_cross = 0, False
            history = []
        history.append(t["tyaw"])
        history = history[-5:]
        if prev_t is not None and prev_n is not None and abs(wrap(t["tyaw"] - prev_t)) > 40:
            corners += 1
            prev_sign, seen_cross = 0, False
        prev_t, prev_n = t["tyaw"], t["n"]
        moving = abs(wrap(history[-1] - history[0])) >= 2.0
        if (len(history) < 5 and not LEGACY_SWAY) or (len(history) == 5 and moving):
            prev_sign, seen_cross = 0, False
            continue  # the target is moving (or has not been watched for five ticks yet: the first ticks of a leg are the turn into it)
        e = wrap(t["yaw"] - t["tyaw"])
        if abs(e) > 3.0:
            sg = 1 if e > 0 else -1
            if prev_sign and sg != prev_sign:
                flips += 1
                seen_cross = True
            prev_sign = sg
            if seen_cross:
                worst = max(worst, abs(e))
    return {"corners": corners, "sway_flips_over_3deg": flips, "sway_max_deg": round(worst, 2)}


def tap_metrics(tr):
    """Fine positioning: at every exact stop (a route that ends in POSITION), how many key presses were made AFTER forward was first
    let go (the approach ends with letting go; anything pressed after that is a correction tap)."""
    per_stop = []
    ticks = tr.ticks
    i = 0
    while i < len(ticks):
        if ticks[i]["phase"] != "POSITION":
            i += 1
            continue
        j = i
        while j < len(ticks) and ticks[j]["phase"] == "POSITION" and (j == i or ticks[j]["n"] == ticks[j - 1]["n"] + 1):
            j += 1
        seg = ticks[i:j]
        released, taps, prev_set = False, 0, frozenset()
        for t in seg:
            held = frozenset(k for k in "FBLR" if t["keys"][KEYS.index(k)] != "-")
            speed = math.hypot(t["vx"] or 0.0, t["vz"] or 0.0)
            if not released and "F" not in held and prev_set == frozenset({"F"}):
                released = True
            elif released and held and held != prev_set and speed < TAP_SPEED:
                taps += 1  # a key pressed from (nearly) standing still; a press while still moving is the approach going on
            if not released and "F" not in held and prev_set == frozenset():
                pass
            prev_set = held
        if len(seg) >= 3:
            per_stop.append(taps)
        i = j
    if not per_stop:
        return {"stops": 0}
    return {"stops": len(per_stop), "stops_with_correction": sum(1 for v in per_stop if v > 0),
            "correction_presses_max": max(per_stop), "correction_presses_mean": round(sum(per_stop) / len(per_stop), 2),
            "stops_with_more_than_1_press": sum(1 for v in per_stop if v > 1)}


def curve_metrics(tr):
    """Every aim curve on its own (from the AIM events the executor writes when it plans a curve): how long it was planned to take, how far
    it turned, and whether the camera went past its target. A curve that is replaced by a new target before it ended is a retarget (the
    click solver changed its mind), not an overshoot."""
    ev = [e for e in tr.events if e["note"].startswith("AIM to ")]
    fr = tr.frames
    if not ev or len(fr) < 3:
        return {"aim_curves": 0}
    cy = unwrap([f["cam_yaw"] for f in fr])
    cp = [f["cam_pitch"] for f in fr]
    ft = [f["t"] for f in fr]
    over, worst, retargets, durs90, all_dur, micro = 0, 0.0, 0, [], [], 0
    for i, e in enumerate(ev):
        try:
            parts = e["note"].split()
            ty, tp, dur, y0, p0 = float(parts[2]), float(parts[3]), float(parts[5]), float(parts[8]), float(parts[9])
        except (IndexError, ValueError):
            continue
        angle = math.hypot(wrap(ty - y0), tp - p0)
        if 1e-6 < angle <= 1.0:
            micro += 1
        all_dur.append(dur)
        if 75 <= angle <= 105:
            durs90.append(dur)
        t0 = e["t"]
        t_end = t0 + dur * 1000.0
        nxt = ev[i + 1]["t"] if i + 1 < len(ev) else float("inf")
        if nxt < t_end - 30.0:
            retargets += 1
            t_end = nxt
        i0, i1 = bisect.bisect_left(ft, t0), min(bisect.bisect_right(ft, t_end + 40.0), len(fr) - 1)
        if i1 - i0 < 3 or angle < 3.0:
            continue
        # the camera's yaw relative to the start, unwrapped, against the target the curve had
        ty_u = cy[i0] + wrap(ty - cy[i0])
        past_y = max(((cy[k] - ty_u) * (1.0 if ty_u > cy[i0] else -1.0)) for k in range(i0, i1 + 1)) if abs(ty_u - cy[i0]) > 3.0 else 0.0
        past_p = max(((cp[k] - tp) * (1.0 if tp > cp[i0] else -1.0)) for k in range(i0, i1 + 1)) if abs(tp - cp[i0]) > 3.0 else 0.0
        past = max(past_y, past_p)
        if past > 0.3:
            over += 1
            worst = max(worst, past)
    m = {"aim_curves": len(ev), "aim_curve_overshoots_over_0.3deg": over, "aim_curve_overshoot_max_deg": round(worst, 2), "aim_retargets": retargets}
    clicks = sum(p["note"].startswith("PlayerInteractBlockC2SPacket") for p in tr.packets)
    m["small_aim_curves_le_1deg"] = micro
    m["block_interaction_packets"] = clicks
    m["small_aim_curves_per_100_block_interactions"] = round(100 * micro / clicks, 2) if clicks else 0.0
    if durs90:
        d = sorted(durs90)
        m["turn_90deg_planned_s_median"] = round(d[len(d) // 2], 3)
        m["turn_90deg_planned_s_range"] = "%.3f-%.3f" % (d[0], d[-1])
    if all_dur:
        m["aim_planned_s_median"] = round(sorted(all_dur)[len(all_dur) // 2], 3)
    return m


def taskb_metrics(tr):
    sp = frame_speeds(tr)
    m = {}
    turning = [v for _, v in sp if v > 15.0]
    m["turn_frames_over_15deg_s"] = len(turning)
    m["speed_max_deg_s"] = round(max(turning), 1) if turning else 0.0
    m["speed_p95_deg_s"] = round(percentile(turning, 95), 1) if turning else 0.0
    m["speed_p50_deg_s"] = round(percentile(turning, 50), 1) if turning else 0.0
    m["jump_at_60fps_max_deg"] = round(jump_at_60fps(tr), 2)
    m.update(overshoot_metrics(tr))
    m.update(curve_metrics(tr))
    m.update(sway_metrics(tr))
    m.update(tap_metrics(tr))
    for e in tr.events:
        if e["note"].startswith("PROFILE "):
            m["profile"] = e["note"].split()[1]
            break
    # times the view was moved by something else than SmartBuilder (the real mouse, a server correction): fast turning right after one is not ours
    outside = [e["t"] for e in tr.events if e["note"].startswith("OUTSIDE-MOVE")]
    m["outside_moves"] = len(outside)
    if outside:
        clean = [v for t, v in sp if v > 15.0 and not any(o - 60.0 <= t <= o + 700.0 for o in outside)]
        m["speed_max_deg_s_excluding_outside_moves"] = round(max(clean), 1) if clean else 0.0
    return m


def report(path, verbose):
    tr = Trace(path)
    a, w = aim_metrics(tr), walking_metrics(tr)
    a.update({"B_" + k: v for k, v in taskb_metrics(tr).items()})
    print("=" * 100)
    print(path)
    print("frames %d, ticks %d, events %d" % (len(tr.frames), len(tr.ticks), len(tr.events)))
    print("-- AIM")
    for k, v in a.items():
        print("  %-30s %s" % (k, v))
    print("-- WALKING")
    for k, v in w.items():
        if not k.startswith("_"):
            print("  %-30s %s" % (k, v))
    if verbose:
        for f in w.get("_findings", []):
            print("    *", f)
    return {"aim": a, "walk": {k: v for k, v in w.items() if not k.startswith("_")}}


def compare(a_path, b_path):
    a, b = json.load(open(a_path)), json.load(open(b_path))
    print("%-32s %16s %16s" % ("metric", "before", "after"))
    for sec in ("aim", "walk"):
        print("-- " + sec.upper())
        keys = list(a[sec].keys()) + [k for k in b[sec].keys() if k not in a[sec]]
        for k in keys:
            print("  %-30s %16s %16s" % (k, a[sec].get(k, ""), b[sec].get(k, "")))


def main(argv):
    if len(argv) >= 3 and argv[0] == "--compare":
        compare(argv[1], argv[2])
        return
    verbose = "--verbose" in argv
    out, files, i = None, [], 0
    while i < len(argv):
        if argv[i] == "--json":
            out = argv[i + 1]
            i += 2
            continue
        if not argv[i].startswith("--"):
            files.append(argv[i])
        i += 1
    if not files:
        print(__doc__)
        return
    first = None
    for f in files:
        res = report(f, verbose)
        first = first or res
    if out and first is not None:
        json.dump(first, open(out, "w"), indent=1)


if __name__ == "__main__":
    main(sys.argv[1:])
