## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 6240a6653fe36b89fd2c6c1997906a909c322ebd. The planning artifacts are uncommitted in the worktree. I
re-checked each of round 1's four change requests against ground truth.

### What I verified (with evidence)

- **CR1 (D6 premise and red-first): resolved, and I probed it end to end.** In scratch
  (`.concertino/scratch/HEL-1936/skeptic2/`, main checkout), I ran `localedef -i de_DE -f UTF-8 <dir>/de_DE.UTF-8` and it
  exited 0, so the case will not SKIP on this machine. Under `LOCPATH=<dir> LC_ALL=de_DE.UTF-8`, `$EPOCHREALTIME` prints
  `1796491515,471814`, and `${EPOCHREALTIME//[!0-9]/}` gives all 16 digits.
  - I ran copies of the unchanged `scripts/ci-prune-sbt-cas.sh` and of the D6-fixed version, 3 times each, against a tiny
    CAS/out fixture. A `PATH` shim made `du` sleep 1.2 s first. `size()` calls `du` by bare name (script line 42), so
    the shim takes effect.
  - Old script: `size_before=203ms`, `204ms`, `-796ms` (exit 0 every time). Fixed script: `size_before=1203ms`, `1204ms`,
    `1204ms`.
  - The old script can only produce values in (-1000, 1000), so the assertion `>= 1000` is red on the old script and
    green on the fix every time. D6 also states the defect correctly now: silent wrong values, exit 0.
  - CI coverage: if the runner lacks the locale, the case prints an explicit SKIP, and the PR must state from the CI log
    whether it ran or skipped. That is acceptable.
- **CR2 (setup term): resolved.** D5a decides to carry `max(1.0, measured setup)` forward through a committed
  `test-suite-setup.tsv` and a `--setup` generator flag, with a red-first generator test.
  - Ground truth: `gen-test-suite-weights.py` (56 lines) adds a flat `+ 1.0` in `mean_weights` and writes a one-line
    header, so the flag is a small, feasible change.
  - The tsv header lines 3-8 name waves 4b-4f (31+23+28+33+29 rows).
  - The source evidence exists and records each suite's setup value, e.g.
    `archive/2026-12-03-split-infrastructure-test-files/evidence/ci-weights-refresh.txt` ("JUnit 0.180 s + setup 1.8 s").
    Further `ci-weights-refresh.txt` files are in `2026-12-03-split-services-test-files` and
    `2026-12-04-split-patchsets-workspace-test-files`.
  - D5a says where the refresh rule is documented after regeneration: the generator writes it into the header.
- **CR3 (partition pass criteria): resolved.** D5b adds three criteria:
  - (a) a no-regression comparison of the before and after partitions under the same weights;
  - (b) a predicted heaviest makespan plus a re-derived compile term of <= 480 s, with stop-and-report on a miss;
  - (c) task 5.2, now an explicit PASS CONDITION.

  The 480 s budget and its model are real: `archive/2026-11-22-regenerate-backend-suite-weights/design.md:59-67` (HEL-1758
  wall-time model, 4 groups from `groupWithinShard`, LPT onto 2 slots; "predicted heaviest-leg test wall time + 161 s
  compile term <= 480 s"). `TestShards.scala:64,104` defines `lpt` / `groupWithinShard`, and `ci.yml:244-245` sets
  `HEL924_TEST_GROUP_CONCURRENCY: 2` / `HEL924_TEST_GROUP_COUNT: 4`. The spec scenario at
  `openspec/specs/backend-ci-test-execution/spec.md:104-108` is now covered.
- **CR4 (D3 figures): resolved.** D3 now states 82 / 124 / 106 / 91 s, which match round 1's recomputation. It also
  explains why shard 1's 124 s gap cannot set the floor: the step bound allows about 747 s, so at most about 125 s over
  622 s. The threshold is self-consistent: 720 - 622 = 98 s (13.6 %), and 630 s is the exact 90 s / 12.5 % boundary.
- **Round-1 non-blocking notes: all taken up.**
  - D4 now uses about +33 s (753 / 890 / 917 s) and adds a sample of PR-run pre-steps.
  - D7 chains onto `check:ci-sbt-guard` / `:selftest` (`package.json:23-24`). These run only at `ci.yml:70-71`, and
    `.husky/pre-commit:14` runs only `check:ci-complete-needs`, so the hook is not touched.
  - D11 adds the flake-entry statement.
  - Shard 0's median is now 398.5.
- **D4 edit list is still complete.** The live 660 s references are still only `ci.yml:228,329,330,336,349`. The selftest
  leg is `ci.yml:325` (`if: matrix.shard == 3`) and the backend matrix is `ci.yml:237`. The e2e matrix at `ci.yml:656` is
  a separate job, and D7 says "backend job".
- **D5 inputs exist.** HEAD's own main run 47510283000 has `completed success`, so at least one run with HEAD's suite set
  is available.

### Verdict: CONFIRM

### Non-blocking notes

1. D6 says the locale temp dir is "the OS temp dir the selftest already uses (outside the repo)". That is wrong: the
   selftest makes its fixtures with `mkdtempSync(join(root, "backend", "target", "prune-selftest-"))`
   (`scripts/ci-prune-sbt-cas.selftest.mjs:33`), which is inside the repo and gitignored. Either location works. The
   executor should pick one on purpose and remove it either way.
2. D3's last sentence says "the step bound caps the deadline at 750 s", but everywhere else the design says about 747 s.
   Harmless.
3. D5b(b) "that leg's predicted makespan": use the partition the input run actually executed (the groups from that
   commit's tsv), priced with the regenerated weights. The after partition is the wrong one here, because the residual
   is meant to isolate compile and fixed overhead for the suites that leg really ran.
4. D5a: the archived evidence names suites by relative name (e.g. `alerts.AlertEventRepositorySpec`), while the tsv
   uses fully qualified names. Because the generator ignores setup rows for unknown suites, a wrongly mapped name would
   silently fall back to 1.0. Have the regeneration evidence report how many setup rows were applied against how many
   are in the setup file, and require the two to be equal.
