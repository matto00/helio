#!/usr/bin/env python3
"""HEL-2210 D4: predicted per-leg totals (sum of the weights TestShards packs by) over the suite set of <suites-file>
(the new weights file's names), with the OLD weights file (unknown suites weigh the median, as in TestShards.lpt)
and the NEW weights file. Usage: predicted-legs.py <old.tsv> <new.tsv>"""
import sys


def load(p):
    w = {}
    for l in open(p):
        l = l.strip()
        if l and not l.startswith("#"):
            a = l.split("\t")
            if len(a) == 2:
                w[a[0]] = float(a[1])
    return w


def lpt(names, w, bins):
    v = sorted(w.values())
    med = v[len(v) // 2]
    wt = lambda n: w.get(n, med)
    loads = [0.0] * bins
    for n in sorted(set(names), key=lambda n: (-wt(n), n)):
        t = min(range(bins), key=lambda i: (loads[i], i))
        loads[t] += wt(n)
    return loads


old, new = load(sys.argv[1]), load(sys.argv[2])
names = list(new)
for label, w in (("old weights", old), ("new weights", new)):
    loads = lpt(names, w, 4)
    print(f"{label}: legs (weight units, s) = {', '.join(f'{x:.0f}' for x in loads)}; max-min = {max(loads)-min(loads):.0f}")
# the old packing's loads re-measured under the NEW weights (what the old split would really weigh)
v = sorted(old.values()); med = v[len(v) // 2]
loads = [0.0] * 4
bins = [[] for _ in range(4)]
ow = lambda n: old.get(n, med)
for n in sorted(set(names), key=lambda n: (-ow(n), n)):
    t = min(range(4), key=lambda i: (loads[i], i))
    loads[t] += ow(n)
    bins[t].append(n)
print("old packing, measured with the new weights: " + ", ".join(f"{sum(new[n] for n in b):.0f}" for b in bins))
