## Standing Constraints

- [C1] Backend CI jobs only: no product code, no test file (Sql* specs included), no e2e matrix, no limit or fork change.
- [C2] Pass line: every backend leg's "Compile and test" step in this change's own CI run is under 720 s; at or over it,
  stop the delivery and report the numbers.

## 1. Weights and before-profile (D2)

### Backend
- [x] 1.1 Commit `evidence/before-profile.txt` for the five named runs, plus, for run 51824757211, the per-phase timings, the
  20 slowest suites and the per-leg suite and test counts (HEL-2210's `profile-run.sh`, adapted: leg list from the run, logs
  through `gh api`, never a token on a command line), and the fetch, plan and profile scripts
- [x] 1.2 Regenerate `backend/project/test-suite-weights.tsv` from the five named runs, add the 27 rows for suites not on
  main under a second `#` line, and record the exact commands in `evidence/regeneration.md`
- [x] 1.3 Add HEL-2264's five suites to `plan.py`; record the planned weight and seconds per leg for four and five legs, with
  HEL-604 and HEL-2264 counted in

## 2. Five legs (D1, D3)

### Tests
- [x] 2.1 Red first: extend the guard's selftest (`max-parallel` differs; absent is allowed; five-leg anchors and expected
  messages) and save the red output as `evidence/red-leg-guard.txt`

### Backend
- [x] 2.2 `ci.yml` backend job: `shard: [0, 1, 2, 3, 4]`, `max-parallel: 5`, the selftest step on leg 4, and the comments
  (leg count, owner decision, the measured numbers); outside that job only the e2e job's comment that adds up
  "backend 4 + e2e 14 = 18" (the e2e matrix itself is not touched)
- [x] 2.3 Extend `scripts/check-ci-backend-selftest-leg.mjs` (D3); selftest green
- [x] 2.4 Update the leg count in `MISTAKES.md` ("4-leg matrix", the same sum, "~1/4 of the suites") and in
  `backend/project/extract-fresh-junit.py`

## 3. Proof (D4)

### Tests
- [x] 3.1 Exact-once check shown failing (dropped suite, duplicated suite) through the real build, then reverted; output in
  `evidence/red-exactly-once.txt`
- [x] 3.2 The five legs' suite lists cover every discovered suite exactly once, with the discovered count printed next to the
  legs' total (1,447 on d398d6561); output in `evidence/green-five-legs.txt`
- [x] 3.3 Run `check:ci-sbt-guard`, its selftest, `check:ci-complete-needs` and its selftest, and the generator's tests

## 4. This change's own CI run (Delivery, by the orchestrator, after the PR is open)

Done during Delivery, before the merge, so it is not part of the executor's work; the result is committed as
`evidence/after-profile.txt` in the (then archived) change directory: the five legs' step seconds against C2's 720 s line,
per-phase timings, the 20 slowest suites, per-leg suite and test counts reconciled with the before counts, and each
discovered suite found on exactly one leg. The reading of five main runs after the merge is reported as a follow-up.
