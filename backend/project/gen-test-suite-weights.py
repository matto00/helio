#!/usr/bin/env python3
"""HEL-1287 / HEL-1758 / HEL-1936: regenerate project/test-suite-weights.tsv from CI JUnit artifacts.

Usage: gen-test-suite-weights.py [--setup <setup.tsv>] <run-label>=<dir-with-TEST-*.xml> [<run-label>=<dir> ...] > project/test-suite-weights.tsv
  <run-label> is the CI run id (any string). Repeat a label for each shard dir of the same run: a run's dirs are unioned
  first (a suite that appears twice inside one run keeps the last one read), then each suite's weight is the MEAN of its
  per-run time over the runs it appears in, plus its setup term. JUnit `time` excludes beforeAll/afterAll, so the setup
  term is max(1.0, setup) where `setup` is the suite's locally measured per-class beforeAll time from the optional
  --setup file (`SuiteName<TAB>seconds`, project/test-suite-setup.tsv); a suite with no row there, and every suite when
  --setup is absent, gets the flat 1.0 s (the measured ~1 s/suite average of EmbeddedPostgres/JVM setup, 420 s over 416
  suites in run 37352303257). A setup row for a suite not present in the runs is ignored; the count of rows applied
  against rows in the file is printed on stderr so a wrongly mapped name (silently falling back to 1.0) is visible.
The header is written by this script from what it actually read: the run labels, the run count, the setup rule and file, and a
"mean of N runs" claim only when N >= 2. Feed it only reports a leg really produced (see extract-fresh-junit.py: shard
artifacts also hold stale reports restored from earlier runs).
"""
import sys, glob, os
import xml.etree.ElementTree as ET


def read_runs(args):
    runs = {}  # label -> {suite: seconds}
    for arg in args:
        if "=" not in arg:
            sys.exit(f"gen-test-suite-weights: expected <run-label>=<dir>, got '{arg}'")
        label, d = arg.split("=", 1)
        suites = runs.setdefault(label, {})
        for f in sorted(glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True)):
            root = ET.parse(f).getroot()
            for ts in [root] if root.tag == "testsuite" else root.iter("testsuite"):
                suites[ts.get("name")] = float(ts.get("time", "0"))
    return runs


def read_setup(path):
    setup = {}
    for line in open(path):
        if line.startswith("#") or "\t" not in line:
            continue
        name, secs = line.rstrip("\n").split("\t")[:2]
        setup[name.strip()] = float(secs)
    return setup


def mean_weights(runs, setup=None):
    setup = setup or {}
    per_suite = {}
    for suites in runs.values():
        for name, t in suites.items():
            per_suite.setdefault(name, []).append(t)
    return {name: sum(ts) / len(ts) + max(1.0, setup.get(name, 1.0)) for name, ts in per_suite.items()}


def header(runs, setup_path=None, setup_rows=0):
    n = len(runs)
    labels = " ".join(runs)
    how = f"mean of {n} runs" if n >= 2 else "1 run, no averaging"
    rule = (
        f"+ max(1.0, setup) s/suite, setup from {os.path.basename(setup_path)} ({setup_rows} rows; absent suite = 1.0)"
        if setup_path
        else "+1.0 s/suite setup"
    )
    return (
        f"# SuiteName<TAB>seconds (regenerated from CI JUnit artifacts by gen-test-suite-weights.py; "
        f"{how}: {labels}; {rule}). "
        f"A suite added later gets its row from a run that includes it: fresh JUnit time + max(1.0, measured setup)."
    )


if __name__ == "__main__":
    argv = sys.argv[1:]
    setup_path = None
    if "--setup" in argv:
        i = argv.index("--setup")
        if i + 1 >= len(argv):
            sys.exit("gen-test-suite-weights: --setup needs a file")
        setup_path = argv[i + 1]
        argv = argv[:i] + argv[i + 2 :]
    if not argv:
        sys.exit(__doc__)
    runs = read_runs(argv)
    setup = read_setup(setup_path) if setup_path else {}
    weights = mean_weights(runs, setup)
    if setup_path:
        applied = sum(1 for n in setup if n in weights)
        print(f"gen-test-suite-weights: setup rows applied: {applied} of {len(setup)}", file=sys.stderr)
    print(header(runs, setup_path, len(setup)))
    for name in sorted(weights):
        print(f"{name}\t{weights[name]:.3f}")
