#!/usr/bin/env python
"""Lines a movement trace (trace-*.csv, MoveTrace.java) up with GrimAC's per-tick debug output from the server console
(`/grim consoledebug <player>`: three lines per prediction - P: predicted movement, A: actual movement, then flags + O: offset).

usage: grim_align.py <trace.csv> <server.log> [offset-threshold=0.0005] [context-ticks=12]

What it does
  * reads the position packets the client sent (S rows) in order and turns them into the movement delta Grim sees (dx, dy, dz of two consecutive position packets);
  * reads Grim's (P, A, O) triples in order;
  * anchors by wall-clock seconds, then matches ALL THREE components of a Grim A to the next client delta within the trace's precision - a packet without a position (look / ground only) is a Grim tick
    with A = 0, a Grim tick can also be a skipped tick, so unmatched entries on either side are allowed and counted;
  * for every Grim tick whose offset O is above the threshold it prints the client tick rows around it (T / P / S / K rows with keys, state, velocity), the packets that went
    out in that tick (K rows) and Grim's P / A / O of the previous and this tick.
Nothing is guessed: a Grim tick that cannot be matched to a client packet is printed as such.
"""
import csv
import datetime
import re
import sys

ANSI = re.compile(r'\x1b\[[0-9;]*m')


def read_grim(path):
    ticks = []  # (lineno, P, A, O, flags)
    p = a = None
    with open(path, encoding='utf-8', errors='replace') as fh:
        for no, line in enumerate(fh, 1):
            line = ANSI.sub('', line).rstrip('\n')
            # console output and Paper's latest.log have different thread prefixes.
            m = re.match(r'\[(\d\d:\d\d:\d\d)\](?: \[[^\]]+/INFO\]| INFO)?\s*:\s*(.*)$', line)
            if not m:
                m = re.match(r'\[(\d\d:\d\d:\d\d) INFO\]: (.*)$', line)
            if not m:
                continue
            stamp, body = m.groups()
            if body.startswith('P: '):
                try:
                    p = tuple(float(x) for x in body[3:].split())
                except ValueError:
                    p = None
            elif body.startswith('A: '):
                try:
                    a = tuple(float(x) for x in body[3:].split())
                except ValueError:
                    a = None
            elif ' O: ' in body or body.startswith('O: '):
                flags, _, o = body.partition('O: ')
                try:
                    off = float(o.strip())
                except ValueError:
                    continue
                if a is not None:
                    ticks.append({'line': no, 'time': stamp, 'P': p, 'A': a, 'O': off, 'flags': flags.strip()})
                p = a = None
    return ticks


def read_trace(path):
    rows = []
    with open(path, encoding='utf-8', newline='') as fh:
        rd = csv.reader(fh)
        head = next(rd)
        col = {n: i for i, n in enumerate(head)}
        for row in rd:
            if not row or row[0] == 'F':
                continue
            rows.append(row)
    return rows, col


def packets(rows, col):
    # client position packets in order: index of the row, and the delta to the previous position packet
    last = None
    client = []  # (row index, dx, dy, dz, has_pos)
    for i, r in enumerate(rows):
        if r[0] != 'S':
            continue
        x, y, z = r[col['x']], r[col['y']], r[col['z']]
        if x != '' and y != '' and z != '':
            cur = (float(x), float(y), float(z))
            if last is not None:
                client.append((i, cur[0] - last[0], cur[1] - last[1], cur[2] - last[2], True))
            else:
                # Its delta depends on a packet before the trace started: unknown, never zero.
                client.append((i, 0.0, 0.0, 0.0, None))
            last = cur
        else:
            client.append((i, 0.0, 0.0, 0.0, False))
    return client


def align(rows, col, client, grim):
    # Server debug starts before the build trace, and can continue after it. Anchor by wall clock
    # before comparing deltas; a bounded search from packet zero could never recover from that gap.
    # Older traces rounded positions to 3 decimals (difference error <= .001); newer ones use 9.
    precision = min((len(r[col['x']].partition('.')[2]) for r in rows
                     if r[0] == 'S' and r[col['x']]), default=3)
    tolerance = 10 ** -precision + 1e-8
    ci = 0
    matched = {}
    for gi, g in enumerate(grim):
        a = g['A']
        found = -1
        for k in range(ci, len(client)):
            _, dx, dy, dz, has = client[k]
            row = rows[client[k][0]]
            epoch = row[col['epoch_ms']] if 'epoch_ms' in col else ''
            if epoch:
                clock = datetime.datetime.fromtimestamp(int(epoch) / 1000)
                seconds = clock.hour * 3600 + clock.minute * 60 + clock.second + clock.microsecond / 1e6
                h, m, s = map(int, g['time'].split(':'))
                delta_time = (seconds - (h * 3600 + m * 60 + s) + 43200) % 86400 - 43200
                if delta_time < -1.5:
                    continue
                if delta_time > 2.5:
                    break
            elif k >= ci + 6:
                break
            if has is not None and all(abs(v - w) <= tolerance for v, w in zip((dx, dy, dz), a)):
                found = k
                break
        if found >= 0:
            matched[gi] = found
            ci = found + 1
    return matched


def main():
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    trace, server = sys.argv[1], sys.argv[2]
    thr = float(sys.argv[3]) if len(sys.argv) > 3 else 0.0005
    ctx = int(sys.argv[4]) if len(sys.argv) > 4 else 12
    rows, col = read_trace(trace)
    grim = read_grim(server)
    client = packets(rows, col)
    matched = align(rows, col, client, grim)
    print('client movement packets: %d, Grim predictions: %d' % (len(client), len(grim)))
    print('Grim ticks with offset > %g: %d' % (thr, sum(g['O'] > thr for g in grim)))
    print('matched: %d, unmatched Grim ticks: %d' % (len(matched), len(grim) - len(matched)))
    shown = 0
    for gi, g in enumerate(grim):
        if g['O'] <= thr:
            continue
        shown += 1
        print('\n==== Grim tick #%d (server log line %d)  O=%.6f  flags=%s' % (gi, g['line'], g['O'], g['flags']))
        for back in range(ctx, -1, -1):
            j = gi - back
            if j < 0:
                continue
            q = grim[j]
            k = matched.get(j)
            where = ''
            if k is not None:
                r = rows[client[k][0]]
                where = ' <- client tick %s S(%s) t=%s' % (r[col['tick']], r[col['note']], r[col['t_ms']])
            print('  G%+d P=%s A=%s O=%.6f%s%s' % (-back, ' '.join('%.5f' % v for v in (q['P'] or ())), ' '.join('%.5f' % v for v in q['A']), q['O'], where, '  ' + q['flags'] if q['flags'] else ''))
        k = matched.get(gi)
        if k is not None:
            ri = client[k][0]
            # client rows from 14 rows before the first matched packet of this window to 6 after
            k0 = matched.get(max(0, gi - ctx), k)
            lo = max(0, client[k0][0] - 8)
            hi = min(len(rows), ri + 8)
            print('  --- client rows')
            for r in rows[lo:hi]:
                kind = r[0]
                if kind == 'T':
                    print('   T %s keys=%s st=[%s] pos=%s,%s,%s vel=%s,%s,%s g=%s yaw=%s | %s' % (r[col['tick']], r[col['keys']], r[col['state']], r[col['x']], r[col['y']], r[col['z']], r[col['vx']], r[col['vy']], r[col['vz']], r[col['ground']], r[col['yaw']], r[col['note']][:60]))
                elif kind == 'P':
                    print('   P %s pos=%s,%s,%s vel=%s,%s,%s g=%s st=[%s]' % (r[col['tick']], r[col['x']], r[col['y']], r[col['z']], r[col['vx']], r[col['vy']], r[col['vz']], r[col['ground']], r[col['state']]))
                    if 'block_collisions' in col:
                        print('     input=(%s,%s) pose=%s body=[%s] collisions=[%s]' % tuple(r[col[n]] for n in
                              ('input_forward', 'input_sideways', 'pose', 'body_box', 'block_collisions')))
                elif kind == 'S':
                    print('   S %s %s pos=%s,%s,%s yaw=%s pitch=%s g=%s' % (r[col['tick']], r[col['note']], r[col['x']], r[col['y']], r[col['z']], r[col['yaw']], r[col['pitch']], r[col['ground']]))
                elif kind == 'K':
                    print('   K %s %s' % (r[col['tick']], r[col['note']]))
                elif kind == 'E':
                    print('   E %s %s' % (r[col['tick']], r[col['note']][:100]))
        else:
            print('  (this Grim tick could not be matched to a client packet)')
        if shown >= 40:
            print('... (first 40 shown)')
            break


if __name__ == '__main__':
    main()
