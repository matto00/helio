#!/usr/bin/env python3
"""HEL-1926 D4: would regenerated weights balance the shards? Hold-out check with TestShards.lpt re-implemented.

Usage: shard-regen-eval.py WEIGHTS_TSV FRESH_ROOT RUN_ID RUN_ID RUN_ID
FRESH_ROOT/<run>/<shard>/TEST-*.xml = fresh reports (shard-packing.py FRESH_OUT). For each run R: weights = mean of the
OTHER runs' (suite time + 1.0), LPT into 4 bins, then the bin loads under R's own measured times are compared with the
current tsv's LPT assignment under the same times. Load = sum(suite time + 1.0).
"""
import glob
import os
import statistics
import sys
import xml.etree.ElementTree as ET

tsv, root, runs = sys.argv[1], sys.argv[2], sys.argv[3:]
cur = {l.split("\t")[0]: float(l.split("\t")[1]) for l in open(tsv) if not l.startswith("#") and "\t" in l}
times = {}
for r in runs:
    d = times.setdefault(r, {})
    for f in glob.glob(os.path.join(root, r, "*", "*.xml")):
        t = ET.parse(f).getroot()
        t = t if t.tag == "testsuite" else next(t.iter("testsuite"))
        d[t.get("name")] = float(t.get("time", "0")) + 1.0
names = sorted(set().union(*[set(d) for d in times.values()]))

def lpt(w, bins=4):
    med = sorted(w.values())[len(w) // 2]
    f = lambda n: w.get(n, med)
    loads, out = [0.0] * bins, [[] for _ in range(bins)]
    for n in sorted(names, key=lambda n: (-f(n), n)):
        i = min(range(bins), key=lambda i: (loads[i], i))
        loads[i] += f(n)
        out[i].append(n)
    return out

def load(assign, r):
    return [sum(times[r].get(n, 0.0) for n in a) for a in assign]

sp = lambda v: (max(v) - min(v)) / (sum(v) / len(v)) * 100
base = lpt(cur)
for r in runs:
    others = [o for o in runs if o != r]
    w = {n: sum(times[o][n] for o in others if n in times[o]) / sum(1 for o in others if n in times[o]) for n in names if any(n in times[o] for o in others)}
    new = lpt(w)
    b, nw = load(base, r), load(new, r)
    print(f"held-out run {r} (weights from {' '.join(others)})")
    print(f"  current tsv LPT : loads={[round(x) for x in b]} spread={sp(b):.1f}% max={max(b):.0f}s")
    print(f"  regenerated LPT : loads={[round(x) for x in nw]} spread={sp(nw):.1f}% max={max(nw):.0f}s")
