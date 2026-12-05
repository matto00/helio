## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 5bee3b67f48c39620db1b36ec90a5ed1eff9af26 against base 6240a6653fe36b89fd2c6c1997906a909c322ebd
(resolved live with `resolve-review-base.sh`). Commits 8f50cc97c (evidence and red tests), a89d9f735 (fixes),
5bee3b67f (weights). Evaluator scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1936/eval1/`.

### Phase 1: Spec Review — PASS
- AC1 (measure about 10+ main runs after 0bccee9cf, distinct executions): done. I listed main `ci.yml` push runs again
  (`gh run list`, read-only). The ids after 46797986177 are exactly the 45 run ids in `evidence/main-timings.txt`
  (diff empty), so no newer run is missing. I re-derived every figure in `measurement-summary.txt` /
  `summary-tables.txt` from `main-timings.txt` with my own parser: 183 executions over 45 runs. Per shard, all
  executions, n/min/median/p90/max: 0 = 47/304/400/543.0/611, 1 = 46/278/397/495.0/622, 2 = 45/274/402/517.6/614,
  3 = 45/277/424/504.6/607. The attempt-1-only table also matches, as do worst pre 106 (shard 3) / post 31, the 3
  attempt-2 re-executions, and 0 legs >= 630 s. Every figure matched.
- AC2/AC3 (remove the flake entry if there is headroom, else rebalance or raise the deadline and say why it is safe): D3
  verdict "no headroom at 660 s" (38 s, 5.8 %). The deadline goes to 720 s. The stop-path arithmetic checks out against
  `scripts/ci-sbt.sh` / `scripts/lib/ci-sbt-diag.sh`: 25 s capture budget (hard ceiling plus less than 1 s), 5 s
  TERM-to-KILL grace, `sleep 1`, 0.2 s poll. That gives about 753 s, under the 780 s step bound. Worst pre 106 + 780 +
  post 31 = 917 s, under the 960 s job bound. The shards were also rebalanced (D5). The flake entry is kept and D11's
  statement is planned for the PR.
- AC4 (measurements in the PR): this is a delivery-time step. tasks.md 5.2 is honestly left unchecked.
- D2 prune/save timings (1-3 s prune, 3-11 s save) are recorded with the prune log lines.
- Tasks 1.1-5.1 match the diff. No scope creep. `openspec validate --strict` passes and `check:openspec` is clean.
- Red-first ordering (C12) holds. Commit 1 holds the red runs, the before plan, and the new tests. The old script at
  8f50cc97c still has `${EPOCHREALTIME/./}`.
- C16: `ci.yml` is 962 lines before and after. Only the `--deadline` value and comments changed. No change to
  timeout-minutes, the matrix or the groups.
- No workflow-state `CONSTRAINTS` entries (the list is `[]`). The standing constraints C1-C16 are honored in the diff.

### Phase 2: Code Review — FAIL
Gates (fresh, run by me in WORKTREE_PATH):
- `npm run check:ci-sbt-guard`: exit 0 (now chains `check:ci-backend-selftest-leg`: ok).
- `npm run check:ci-sbt-guard:selftest`: exit 0 (both selftests, 7/7 for the new one).
- `npm run selftest:ci-prune-sbt-cas`: exit 0. The comma-locale case ran here (localedef present), not SKIP.
- `python3 -I backend/project/test_gen_test_suite_weights.py`: 5 tests OK.
- `npm run lint`: exit 0. `npm run format:check`: clean.
- Partition gate: `show Test / definedTestNames` gives 1003 suites. The regenerated tsv has 1003 rows, with 0 missing
  and 0 stale (base tsv: 55 missing, 1 stale). I ran `Test / testGrouping` per shard (0-3, one sbt call each,
  `HELIO_TEST_SHARD_COUNT=4`, `HEL924_TEST_GROUP_COUNT=4`). All 4 exited 0, with TestShards' exact-partition check run
  in each call. Placed suites = 1003, distinct = 1003, and they equal the discovered set exactly. My shard 0 / shard 3
  groupings are identical to the executor's. Re-pricing them with the committed weights reproduces
  `after-shard-plan.txt` (leg 0 sum 710.1, makespan 376.4; leg 3 sum 710.1, makespan 355.1).
- Weights reproducibility: re-running the generator with `--setup` over the 3 runs' JUnit dirs reproduces the committed
  tsv byte for byte, header included. Stderr says "setup rows applied: 143 of 143". All 143 setup names are discovered
  suites. I spot-checked 9 api-routes setup values against the archived `per-class-setup-times.txt`: all match.
- `cd backend && sbt testFull` was NOT run in full, a stated deviation. The only changed backend files are
  build-data/tooling under `backend/project/`. The tsv is read only in shard mode (`HELIO_TEST_SHARD_*` set). Local
  `testFull` uses hash grouping and would exercise none of the changed lines. The shard-mode path is covered by the 4
  `testGrouping` calls above. The PR CI run (task 5.2) runs `testFull` under the new partition.

Mutation probes:
- Old prune script (`PRUNE_SCRIPT=<base copy>`): the locale case goes red (`size_before lap -585 ms`). The red is real.
- Generator: dropping `max(1.0, ...)` turns the test red (1 failure). Killed.
- Parity check: comparing against the second-to-last leg instead of the max turns the selftest red (3 failures).
  Killed.
- **Partial revert of the locale fix survives (see CR 1).** I reverted only line 28 (`lap_prev=${EPOCHREALTIME/./}`)
  and kept the fixed `lap()`. `PRUNE_SCRIPT=<that copy> node scripts/ci-prune-sbt-cas.selftest.mjs` then passes
  ("all prune-sbt-cas checks passed", exit 0). Under the comma locale the first lap evaluates `now - "S,U"` as
  `now - U`, a garbage multi-trillion value. Reproduced directly:
  `LC_ALL=de_DE.UTF-8 bash -c 'p=${EPOCHREALTIME/./}; sleep 0.3; n=${EPOCHREALTIME//[!0-9]/}; echo $(((n-p)/1000))'`
  printed `1796494205300`. `size_before` is the first lap, so it is the very lap whose baseline is `lap_prev`. The
  selftest asserts only `>= 1000`, which a value of 1.8e12 satisfies.

Issues:
1. `scripts/ci-prune-sbt-cas.selftest.mjs:228-232`: the lap assertion has no upper bound. A realistic one-line
   regression (reverting the `lap_prev` initialiser at `scripts/ci-prune-sbt-cas.sh:28`) yields a wrong `phases_ms`
   and still passes. That is exactly the "silently wrong phase time" this case exists to catch.

Other checklist items: DRY / readable / modular OK. The new check follows the `check-ci-*.mjs` style and fails loudly
on every unparseable shape. No type escape hatches. No security surface. Errors are loud (`--setup` with no file exits).
No dead code. No over-engineering. File sizes: new or touched source files are 65 / 71 / 72 / 241 / 146 lines.
`test-suite-weights.tsv` is 1004 lines, but it is generated data (one row per discovered suite, about 950 before) and
not a source file. My judgment is that the ~400-line split rule does not apply to it. Reported per the brief.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The spec delta is under the change dir
only.

### Overall: FAIL

### Change Requests
1. `scripts/ci-prune-sbt-cas.selftest.mjs` (the `comma-decimal locale: a lap across a second boundary` check, about
   lines 228-232): bound the lap from above as well as below. Assert `1000 <= lap < 5000` (the shim sleeps 1.2 s; 5000
   leaves wide slack for a slow runner) and update the check's name and detail text to match. Then prove the red with
   this mutation: revert only `scripts/ci-prune-sbt-cas.sh:28` to `lap_prev=${EPOCHREALTIME/./}`, run
   `PRUNE_SCRIPT=<mutated copy in scratch> node scripts/ci-prune-sbt-cas.selftest.mjs`, and record that red run (it
   must fail on the lap check) as `evidence/red-locale-partial-revert.txt`.

### Non-blocking Suggestions
- The supplementary PR sample has a 664 s leg (47475344955 b2, a real deadline stop) and a 645 s leg. Headroom
  against the worst PR leg at 720 s is 56 s, below D3's 90 s floor. D3 and the spec scope the threshold to main runs,
  so this is not a divergence. The PR body's D11 statement should still say plainly that the 98 s / 13.6 % figure is
  main-only and that PR legs have come within 56 s. This also strengthens the case for keeping the flake entry.
- `.github/workflows/ci.yml:330-331`: the rewritten comment lines are 121 and 131 characters. Re-wrapping them inside
  the same line count would keep the block consistent. Not a mechanical rule; prettier passes.
- D11's "merge from main before the final gate, then re-run the missing-row check" is still owed at Delivery. Any
  suite added on main after 6240a6653 needs a row.
