#!/usr/bin/env python3
"""HEL-1926 D4: per-shard JUnit suite-time sums vs the LPT weights in backend/project/test-suite-weights.tsv.

Usage: shard-packing.py WEIGHTS_TSV JUNIT_ROOT RUN_ID [RUN_ID ...]
JUNIT_ROOT/<run>/<shard>/ holds the extracted backend-junit-reports-shard-N artifact. Each artifact also carries STALE
reports restored from earlier runs, so a report counts only when its testsuite `timestamp` falls inside that leg's
"Compile and test" step window (from the jobs API); FRESH_OUT=dir also copies the fresh reports to dir/<run>/<shard>. measured = sum(time) + 1.0 s/suite (the weights' flat setup term);
predicted = sum of the tsv weight of the suites that ran in that leg (unlisted suite = tsv median).
"""
import glob
import json
import os
import statistics
import subprocess
import sys
import xml.etree.ElementTree as ET
from datetime import datetime

tsv, root = sys.argv[1], sys.argv[2]
w = {}
for line in open(tsv):
    if line.startswith("#") or "\t" not in line:
        continue
    n, s = line.rstrip("\n").split("\t")
    w[n] = float(s)
med = statistics.median(w.values())
repo = subprocess.check_output(["gh", "repo", "view", "--json", "nameWithOwner", "-q", ".nameWithOwner"]).decode().strip()
P = lambda s: datetime.strptime(s.replace("Z", ""), "%Y-%m-%dT%H:%M:%S")
for rid in sys.argv[3:]:
    jobs = json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/actions/runs/{rid}/jobs?per_page=100"]))["jobs"]
    rows = []
    for j in sorted((j for j in jobs if j["name"].startswith("backend (")), key=lambda j: j["name"]):
        shard = j["name"][len("backend ("):-1]
        st = next(s for s in j["steps"] if s["name"] == "Compile and test")
        t0, t1 = P(st["started_at"]), P(st["completed_at"])
        n = meas = pred = 0.0
        fresh_dir = os.environ.get("FRESH_OUT")
        for f in glob.glob(os.path.join(root, rid, shard, "**", "*.xml"), recursive=True):
            ts = ET.parse(f).getroot()
            ts = ts if ts.tag == "testsuite" else next(ts.iter("testsuite"))
            when = P(ts.get("timestamp")[:19])
            if not (t0 <= when <= t1) and abs((when - t0).total_seconds()) > 2 and abs((when - t1).total_seconds()) > 2:
                continue
            n += 1
            if fresh_dir:
                os.makedirs(os.path.join(fresh_dir, rid, shard), exist_ok=True)
                with open(os.path.join(fresh_dir, rid, shard, os.path.basename(f)), "wb") as out:
                    out.write(open(f, "rb").read())
            meas += float(ts.get("time", "0")) + 1.0
            pred += w.get(ts.get("name"), med)
        step = int((t1 - t0).total_seconds())
        rows.append((shard, int(n), meas, pred, step))
    mm = [r[2] for r in rows]
    pp = [r[3] for r in rows]
    print(f"run {rid}")
    for shard, n, meas, pred, step in rows:
        print(f"  shard {shard}: suites={n:3d} measured={meas:7.1f}s predicted={pred:7.1f}s step_wall={step}s")
    sp = lambda v: (max(v) - min(v)) / (sum(v) / len(v)) * 100
    print(f"  spread (max-min)/mean: measured={sp(mm):.1f}% predicted={sp(pp):.1f}%")
