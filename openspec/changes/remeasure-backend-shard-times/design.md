## Context

See proposal.md (Why). State at 6240a6653:

- `.github/workflows/ci.yml` backend job: `timeout-minutes: 16` (960 s), matrix `shard: [0, 1, 2, 3]`, the
  "Selftest sbt hang diagnostics (last leg)" step on `if: matrix.shard == 3`, and "Compile and test" with
  `timeout-minutes: 13` (780 s) running `scripts/ci-sbt.sh --deadline 660`. Comments at the job header (~:228) and the
  step (~:329-337) state the 660 s figure and the bound arithmetic. `ci.yml` is already 962 lines (over the ~400 limit,
  pre-existing); this change must not grow it.
- Planning read (orchestrator, 44 completed main runs after 0bccee9cf, run 46806264035 .. 47510283000, extracted with
  `openspec/changes/archive/2026-12-01-bound-backend-shard0-job-time/evidence/extract-backend-timings.py`, raw output
  in the main checkout's `.concertino/scratch/HEL-1936/main-timings-raw.txt`): test step per shard, attempt-1
  executions plus 3 attempt-2 re-executions (runs 47268595666 / 47073482806 / 47023137883, each after an attempt-1 leg
  failure at 393-460 s, i.e. a test failure, not a deadline hit):
  shard 0 n=46 min 304 median 398.5 p90 529 max 611; shard 1 n=45 max 622; shard 2 n=44 max 614; shard 3 n=44 max 592.
  Worst pre-steps 106 s (shard 3, selftest included), worst post-steps 31 s. No main leg hit the deadline in the sample.
- The weights file has been row-refreshed per split wave rather than regenerated; the ticket notes 6 missing and 1
  stale row at HEL-1926 time, and the waves since may have changed that.

## Goals / Non-Goals

**Goals:** a committed, reproducible measurement answering the AC; a deadline with a stated, measured headroom that
fits the existing step and job bounds; current weights; each reviewer note handled or deliberately left.

**Non-Goals:** no leg-count change (owner's ~4-leg cap), no change to `timeout-minutes` of the job or step, no
`HEL924_TEST_GROUP_*` change, no test code change, no workflow runs triggered on main, no change to any e2e or
frontend job.

## Decisions

D1 Measurement (evidence, committed first). Re-run the extraction script, unmodified, over every COMPLETED main
`ci.yml` push run created after 0bccee9cf's own run (46797986177), at execution time (newer runs join the sample;
list them). Counting: one row per distinct execution, deduped by (run, job name, started_at, completed_at), exactly as
the script does; a rerun attempt's re-executed leg is a separate execution and IS counted (a re-run leg ran on a real
runner and its duration is real); a carried-over record is not. Also report attempt-1-only figures so the rerun
choice is visible. Per shard: n, min, median, p90, max of the test step, worst pre and post, and the run of each max.
Also list the most recent 10 runs separately (the current suite set). Write
`evidence/main-timings.txt` (raw script output) and `evidence/measurement-summary.txt` (the tables, a header naming
the runs, the counting rule and the exact commands). Summary tables may be computed by a scratch helper that stays in
the main checkout's `.concertino/scratch/HEL-1936/`; the committed evidence states the computation.

D2 Shard-0 main-only prune and save. From the job logs (`gh api repos/<repo>/actions/jobs/<id>/logs`, read-only) of
shard 0 on at least 5 sampled main runs where the "Prune sbt CAS before save (main only)" step ran (it is skipped on
an exact compile-cache hit; say how many ran), record the step durations of the prune and both save steps and the
prune's own `seconds=` / `phases_ms` summary line. Expectation from the ticket: a few seconds. Into
`evidence/measurement-summary.txt`.

D3 Verdict and threshold. "Real headroom" means the worst measured test step is at least 90 s AND at least 12.5 %
below the deadline. Rationale: the floor protects against a run slower than the worst one observed, not against the
p90-to-worst spread. The sample's tail is runner-speed driven (the worst runs are slow on every leg at once); the
worst observed exceeds each shard's p90 by 82 / 124 / 106 / 91 s (shards 0-3), so a margin of the same order as one
further tail step is needed. Shard 1's 124 s gap does not set the floor because the step bound physically caps the
deadline near 747 s (780 s minus the ~33 s capture/stop path, D4), i.e. at most ~125 s over 622 s, with no spare for
capture timing; 90 s is the largest round floor that still leaves ~27 s of spare under the step bound. At 660 s the
worst (622 s) leaves 38 s (5.8 %): no headroom.
Therefore the known-flake entry is NOT removed. If the execution-time re-measurement changes the worst case, recompute
and state it; if the worst case at execution time exceeds 630 s, stop and report (720 s would then miss the 90 s
floor and the step bound caps the deadline near 747 s).

D4 Deadline 660 -> 720 s. Arithmetic, all against the unchanged bounds. The real deadline-stop path is ~+33 s
(`scripts/ci-sbt.sh` / `scripts/lib/ci-sbt-diag.sh`: 25 s capture budget plus up to 1 s, up to 5 s TERM-to-KILL stop
grace, a `sleep 1` after the stop, 0.2 s polling against whole-second `SECONDS`): 720 + 33 = ~753 s < 780 s step bound
(~27 s spare). Job path on a deadline stop: worst pre 106 + 753 + worst post 31 = ~890 s < 960 s; on a step bound
stop: 106 + 780 + 31 = 917 s < 960 s. Pre-steps above are main runs; a PR leg also runs the prune canary before the test
step: sample the pre-steps of at least 5 recent PR runs' backend legs (read-only) and restate both job-path sums with
the worst PR pre-step. Headroom over the worst measured test step: 720 - 622 = 98 s (13.6 %),
meeting D3. Cost: a genuinely hung leg is stopped 60 s later. Edit only the `--deadline` value and the comment
figures that state 660 / ~690 / the arithmetic (job header and step comment), replacing lines in place so `ci.yml`'s
line count does not grow (verify with `wc -l` before and after). Grep the tree (excluding archives) for other live
references to the 660 s value (spec text, scripts, selftests) and update any that state the backend deadline. Alternatives rejected: a 5th leg (owner cap);
rebalancing alone (cannot absorb whole-run runner slowness); a larger deadline (would need step/job bound changes, out
of scope).

D5 Weights regeneration. Follow the documented procedure of `openspec/changes/archive/2026-11-22-regenerate-backend-suite-weights/design.md`
D1-D4: `backend/project/extract-fresh-junit.py` per leg with its step window, then
`python3 backend/project/gen-test-suite-weights.py <run>=<dir> ... > backend/project/test-suite-weights.tsv`.
Inputs: the most recent complete, all-green main push runs whose discovered suite set equals HEAD's (kept-report sum
per run == suites the build discovers at that run, and that set == HEAD's set). Up to 3 runs; if fewer than 3 such
runs exist, use those that do and say so (never mix in a run whose suite set differs). Artifacts are downloaded by
exact artifact id into the main checkout's scratch dir. Before and after partitions are read from the real build
(`Test / testGrouping` per shard with `HELIO_TEST_SHARD_INDEX/COUNT` and `HEL924_TEST_GROUP_COUNT=4`, sbt `-J-Xmx3g`,
`nice -n 19`, one shard per call under the Bash timeout). Report per leg sum of weights, longest/mean, before vs after,
from the same weight source; list missing and stale rows before and after (expected after: none). Evidence:
`evidence/before-shard-plan.txt` (committed before the tsv changes, C12) and `evidence/regeneration.txt` /
`evidence/after-shard-plan.txt`. After every merge from main, re-check for discovered suites with no row; a suite
added on main after regeneration gets its row by the per-wave refresh rule (fresh JUnit time + max(1.0, measured
setup)) from a run that includes it, and keep main's rows on conflict.

D5a Setup term: carry the measured per-class setup forward, reproducibly. The generator today adds a flat +1.0 s and
rewrites the header, which would discard the measured `beforeAll` setup (up to ~2.8 s) that waves 4b-4f put into
~140 rows and drop the header lines documenting that rule. Instead: (1) collect every measured per-class setup value
from the archived wave evidence (the change dirs the current tsv header names, e.g.
`archive/2026-12-03-split-infrastructure-test-files/evidence/ci-weights-refresh.txt`; find the others by grep), into a
committed `backend/project/test-suite-setup.tsv` (`SuiteName<TAB>setup seconds`, a header citing each source file),
keeping only suites that still exist; (2) give `gen-test-suite-weights.py` an optional `--setup <tsv>` argument so each
weight is mean JUnit time + max(1.0, setup) (absent suite = 1.0, unchanged behaviour without the flag), and make the
header it writes state the setup file and the rule; (3) a small test for the generator (fixture JUnit dirs in a temp
dir, red first) proving: no flag = old weights exactly; flag = max(1.0, setup) applied; a setup row for an unknown
suite is ignored. Setup evidence names suites relatively while the tsv uses fully qualified names: the regeneration
evidence must show the number of setup rows applied equals the number of rows in the setup file (a wrong mapping
would silently fall back to 1.0). Future waves add their measured setup rows to that file. Both files stay under ~400 lines.

D5b Partition pass criteria (required by `backend-ci-test-execution` "the heaviest leg has headroom"). Using the
HEL-1758 wall-time model (each leg's 4 groups from `groupWithinShard`, LPT onto 2 slots, makespan): (a) compare the
before partition (main's current tsv) and the after partition (regenerated tsv) under the SAME regenerated weights;
the after heaviest-leg makespan must not exceed the before heaviest-leg makespan, else stop and report the table;
(b) budget: re-derive the compile term as the median over the input runs' legs of (measured test step minus that
leg's predicted makespan under the partition that input run actually ran, i.e. main's current tsv), state it, and require predicted after-heaviest makespan + compile term <= 480 s (HEL-1758's
budget); if missed, stop and report rather than change legs; (c) the PR's own CI run must show every backend leg's
test step inside the 720 s deadline (a pass condition, task 5.2).

D6 `$EPOCHREALTIME` locale (reviewer note 3): handle. The real defect (skeptic probe, design gate round 1): under a
comma-decimal locale `${EPOCHREALTIME/./}` keeps the comma, bash arithmetic evaluates the value as a comma expression
and keeps only the microseconds, so a lap that crosses a whole-second boundary reports a silently wrong `phases_ms`
value (e.g. -999 ms) with exit 0; it does not fail and deletes nothing either way. Fix: strip every non-digit
(`${EPOCHREALTIME//[!0-9]/}`) in both expansions. Red first, deterministic: a case in
`scripts/ci-prune-sbt-cas.selftest.mjs` that (1) builds a de_DE.UTF-8 locale hermetically with
`localedef -i de_DE -f UTF-8 <tmpdir>/de_DE.UTF-8` and runs the script with `LOCPATH=<tmpdir> LC_ALL=de_DE.UTF-8`;
(2) forces one phase across a second boundary with a `PATH` shim (e.g. a `du` wrapper that sleeps 1.2 s then execs the
real `du`); (3) asserts that phase's `phases_ms` value is >= 1000 (old script: always in (-1000, 1000)). It prints an
explicit SKIP naming the missing piece only when `localedef` or the de_DE locale source is missing, never passes
silently; the locale dir goes under the gitignored temp root the selftest already uses (`backend/target/prune-selftest-*`) and is removed. The case must be
red on this machine against the old script (commit that run as .txt). State in the PR whether the CI runner's log for
`selftest:ci-prune-sbt-cas` (`ci.yml:171`) shows the case running or skipping. The selftest file must stay under ~400
lines (split a helper module if needed).

D7 Selftest last-leg parity (reviewer note 1): handle if wireable without growing `ci.yml`. A small node check
(`scripts/check-ci-backend-selftest-leg.mjs`, node built-ins only, text parse in the style of the existing
`check-ci-*.mjs` scripts) asserts that the backend job's "Selftest sbt hang diagnostics" step condition names
`matrix.shard == <max of the backend matrix shard list>`, failing with a message naming both values; a selftest
(`*.selftest.mjs`) proves it fails on a mutated copy (leg list extended, condition changed) and passes on the real
file. Wiring (verified at the design gate): `check:ci-complete-needs` runs from `.husky/pre-commit` (avoid: hook
change), while `check:ci-sbt-guard` and `check:ci-sbt-guard:selftest` run only in CI (`ci.yml:70-71`). Chain the new
check onto `check:ci-sbt-guard` and its selftest onto `check:ci-sbt-guard:selftest` in `package.json` (both are
ci-sbt guards; no `ci.yml` growth, no hook change). Add new `check:ci-backend-selftest-leg` / `:selftest` npm entries
too so each can run alone.

D8 Weights reviewer note 2 is handled by D5.

D9 Gate-chain. If D7 touches `.husky/pre-commit` or a script it invokes, design.md gains a `## Gate-Chain
Implications Checklist` answered before Delivery (orchestrator adds it on the executor's report). Preferred: do not
touch the hook.

D10 Ordering. Commit 1: D1/D2 evidence + `before-shard-plan.txt` + the red runs (.txt) of the D6 case, the D7
selftest and the D5a generator test. Commit 2: D6 fix, D4 deadline, D7 check. Commit 3: D5a generator flag + setup
file, tsv + regeneration evidence (D5b tables).

D11 Flake-entry statement. The PR states for the driver: at 720 s the worst measured MAIN step (622 s) clears this
design's threshold (98 s / 13.6 %), but that holds for main runs only. The only observed deadline hit was a PR leg
(run 47475344955 backend (2), stopped by the 660 s deadline, real duration unknown and at least 660 s), and the worst
completed PR leg (645 s, run 47471959898 backend (3)) leaves 75 s (10.4 %) at 720 s, below the threshold: PR legs run
slower than main. 720 s is the most the unchanged 780 s step bound allows (~747 s cap). The known-flake entry is
therefore kept; a later re-measurement that could justify dropping it must include PR legs. Merge from main before the final gate; re-run D5's
missing-row check after it.

## Risks / Trade-offs

- A slower runner than any in the sample can still pass 720 s; the flake entry stays for that reason, and this change
  only buys margin. Hang detection is 60 s slower.
- Weights regenerated from few runs carry runner noise; the mean-of-runs procedure limits it.
- The PR's own CI run is one more sample (supplementary, labelled as a PR run, never merged into the main table).
