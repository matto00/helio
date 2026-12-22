#!/usr/bin/env python3
"""HEL-2210 D4/D6: repack each sampled run's measured suite times into 4 legs (TestShards LPT) with old and new weights.
Usage: repack.py <scratch> <old-weights.tsv> <new-weights.tsv> <planning.tsv>
Prints per-run table + summary. Reads only."""
import sys, os, glob, collections
import xml.etree.ElementTree as ET

S, OLD, NEW, PLAN = sys.argv[1:5]
BOOT = 31.0
LIMIT = 720.0


def load_w(p):
    w = {}
    for l in open(p):
        l = l.strip()
        if not l or l.startswith("#"):
            continue
        a = l.split("\t")
        if len(a) == 2:
            w[a[0]] = float(a[1])
    return w


def lpt(names, w, bins):
    vals = sorted(w.values())
    med = vals[len(vals) // 2] if vals else 1.0
    wt = lambda n: w.get(n, med)
    loads = [0.0] * bins
    out = [[] for _ in range(bins)]
    for n in sorted(set(names), key=lambda n: (-wt(n), n)):
        t = min(range(bins), key=lambda i: (loads[i], i))
        loads[t] += wt(n)
        out[t].append(n)
    return out


old, new = load_w(OLD), load_w(NEW)
# planning rows: run attempt leg concl start tc pre tests step kind
rows = collections.defaultdict(dict)  # run -> leg -> (attempt,row)
for l in open(PLAN):
    if l.startswith("#") or not l.strip():
        continue
    a = l.rstrip("\n").split("\t")
    run, att, leg = a[0], int(a[1]), a[2]
    if leg not in rows[run] or att > rows[run][leg][0]:
        rows[run][leg] = (att, a)

tot = collections.Counter()
print("run\tcovered\tratio\tactual_legs_s(boot+RunCompleted)\told_pack_pred_s\tnew_pack_pred_s\tnotes")
for run in sorted(rows):
    suites = {}
    legsum = {}
    for leg in "0123":
        d = os.path.join(S, "junit", run, leg)
        s = 0.0
        for f in glob.glob(os.path.join(d, "TEST-*.xml")):
            root = ET.parse(f).getroot()
            for ts in [root] if root.tag == "testsuite" else root.iter("testsuite"):
                t = float(ts.get("time", "0"))
                suites[ts.get("name")] = t
                s += t
        legsum[leg] = s
    notes = []
    wall = {}
    for leg in "0123":
        att, a = rows[run].get(leg, (0, None))
        if a is None or not a[7]:
            notes.append(f"leg{leg}:no-Run-completed({a[9] if a else 'missing'})")
            continue
        wall[leg] = float(a[7])
    ok = [l for l in "0123" if l in wall and legsum[l] > 0]
    if len(ok) < 4:
        # ratio from the legs that did complete; the run is still repacked, flagged as partially covered
        pass
    if not ok:
        print(f"{run}\tno\t-\t-\t-\t-\t{';'.join(notes)}")
        tot["uncovered_runs"] += 1
        continue
    ratio = sum(wall[l] for l in ok) / sum(legsum[l] for l in ok)
    cov = "full" if len(ok) == 4 else "partial"
    res = {}
    for name, w in (("old", old), ("new", new)):
        packs = lpt(list(suites), w, 4)
        res[name] = [sum(suites[n] for n in p) * ratio + BOOT for p in packs]
    actual = ",".join(f"{wall[l]+BOOT:.0f}" if l in wall else "NA" for l in "0123")
    over_o = sum(1 for x in res["old"] if x > LIMIT)
    over_n = sum(1 for x in res["new"] if x > LIMIT)
    tot["old_over"] += over_o
    tot["new_over"] += over_n
    tot["runs"] += 1
    tot["legs"] += 4
    tot["max_old_x100"] = max(tot["max_old_x100"], int(max(res["old"]) * 100))
    tot["max_new_x100"] = max(tot["max_new_x100"], int(max(res["new"]) * 100))
    tot["actual_over"] += sum(1 for l in wall if wall[l] + BOOT > LIMIT)
    tot["actual_legs"] += len(wall)
    print(
        f"{run}\t{cov}\t{ratio:.3f}\t{actual}\t{','.join(f'{x:.0f}' for x in res['old'])}\t{','.join(f'{x:.0f}' for x in res['new'])}\t{';'.join(notes)}"
    )
print()
print(f"runs repacked: {tot['runs']} (uncovered: {tot['uncovered_runs']}), legs: {tot['legs']}")
print(f"legs over {LIMIT:.0f}s measured (boot+Run completed, legs with a completed run): {tot['actual_over']} of {tot['actual_legs']}")
print(f"legs over {LIMIT:.0f}s repacked with OLD weights: {tot['old_over']}; max {tot['max_old_x100']/100:.0f}s")
print(f"legs over {LIMIT:.0f}s repacked with NEW weights: {tot['new_over']}; max {tot['max_new_x100']/100:.0f}s")
