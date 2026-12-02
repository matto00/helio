#!/usr/bin/env python3
"""Build a CI-shaped sbt cache + compile output for ci-prune-sbt-cas.sh timing/equivalence runs.

Usage: make-prune-fixture.py DIR [LINKS]   (DIR must not exist; LINKS default 25000)
Shape (CI run 46668978642 PR shard 0): cas 1599 blobs of which 1562 are linked, ac 19488 entries, ~10 naming a
dropped blob. Links are absolute, relative, chained (link -> link -> blob), non-CAS, and a link to a `sha256-<hex>-<n>`
named file OUTSIDE v2/cas (must never be kept). Deterministic (seeded).
"""
import json
import os
import random
import sys

d = sys.argv[1]
n_links = int(sys.argv[2]) if len(sys.argv) > 2 else 25000
rnd = random.Random(1926)
cas = os.path.join(d, "sbt", "v2", "cas")
ac = os.path.join(d, "sbt", "v2", "ac")
out = os.path.join(d, "out")
os.makedirs(cas)
os.makedirs(ac)
os.makedirs(os.path.join(d, "sbt", "v2", "proc"))
os.makedirs(os.path.join(d, "elsewhere"))
blobs = []
for i in range(1599):
    h = "%064x" % rnd.getrandbits(256)
    size = rnd.randint(1, 5000)
    name = f"sha256-{h}-{size}"
    with open(os.path.join(cas, name), "wb") as f:
        f.write(b"x" * (size % 64 + 1))
    blobs.append(name)
linked, dropped = blobs[:1562], blobs[1562:]
for i in range(n_links):
    sub = os.path.join(out, "jvm", f"mod{i % 40}", f"t{i % 7}")
    os.makedirs(sub, exist_ok=True)
    p = os.path.join(sub, f"l{i}")
    tgt = os.path.join(cas, linked[i % len(linked)])
    kind = i % 10
    if kind == 0:
        os.symlink(os.path.relpath(tgt, sub), p)  # relative
    elif kind == 1:
        mid = p + "-hop"
        os.symlink(tgt, mid)  # chained: l -> hop -> blob
        os.symlink(mid, p)
    elif kind == 2:
        other = os.path.join(d, "elsewhere", f"f{i}.txt")
        open(other, "w").write("not cas")
        os.symlink(other, p)  # non-CAS
    else:
        os.symlink(tgt, p)
# a link to a sha256-named file that is NOT in v2/cas
fake = os.path.join(d, "elsewhere", "sha256-" + "f" * 64 + "-7")
open(fake, "w").write("outside")
os.makedirs(os.path.join(out, "zz"), exist_ok=True)
os.symlink(fake, os.path.join(out, "zz", "outside-cas"))
def ref(n):
    h, s = n[len("sha256-"):].rsplit("-", 1)
    return f"sha256-{h}/{s}"
for i in range(19488):
    names = rnd.sample(linked, rnd.randint(0, 3))
    if i < 10:
        names.append(rnd.choice(dropped))
    body = {"outputFiles": [f"${{OUT}}/value/f{j}.json>{ref(n)}" for j, n in enumerate(names)],
            "origin": "disk", "exitCode": 0, "contents": [], "isExecutable": []}
    with open(os.path.join(ac, "sha256-%064x-%d" % (rnd.getrandbits(256), rnd.randint(1, 99))), "w") as f:
        json.dump(body, f)
print(f"fixture {d}: cas={len(blobs)} ac=19488 links~{n_links}")
