## Skeptic Report — design gate (round 4, skeptic-design-4.md)

### What I verified (with evidence)
- Reviewed at HEAD 36b38d843a0afbafed7b7acec1e6ce4ad10e9cae (its second parent 8c5e5b1c2 is main's tip on GitHub now); the
  revised design, proposal, tasks, ticket and backend delta are uncommitted. `prior-reports.sh` printed `READY count=3`; I read all three.
- Backend table: re-ran `judge6.py` with `base/` and `cand/`. Output identical to `backend-judge-six.txt`; all four design rows match
  it. Measured: 2 of 11 main runs over 700 s (749 s on 9a5696e64, HEL-2257; 706 s on 8c5e5b1c2) and 3 of 30 pull request runs, max 790 s.
- The earlier note that the sixth group gets each run's median step: I replaced it by the slowest runner draw of the
  run. Six groups are unchanged at 698 s (main) and 737 s (open branches landed), so the budget does not rest on it.
- "Open branches" is complete. New backend test files not on main, over all worktrees: 6 (HEL-2272), 6 (HEL-2288), 16
  (HEL-2271), 11 (HEL-542), 3 (HEL-2281) = 42, the design's count. The other open pull requests are dependency updates.
- e2e regeneration on the merged tree is feasible: with a fresh Playwright list, `weights --legs 14` over the 57 run
  directories exits 0 with 347 rows, no diagnostics, and includes hel2257, hel595 and hel606, which `plan` prints as
  defaulted today. Nearest-rank 75th percentile 95 s. Today's 17-leg plan is 1427 to 1429 s per leg.
- 52137452251: attempt 1 failed only in `e2e (13)`; its backend groups were green on attempt 1, as D1 and D2 say.
- D7's figures match `sim-5-backend.txt`, and D7 says that the simulation was not repeated with six groups.
- Six-leg edit: read the backend `strategy` block, the step condition and its comment, `check-ci-backend-selftest-leg.mjs`, its
  selftest (literals 5, 4 and the list, as D8 says) and MISTAKES.md line 211. The shard count comes from `strategy.job-total`, and
  `TestShards.select` takes any count. Tasks 6.1 to 6.3 cover every literal I found by searching tracked files.
- Backend delta: both requirements keep every live scenario. `openspec validate --strict` passes.

### Stated selection criterion
"even groups in measured seconds, a safe guess for new tests, one place to change the leg count."

### Prior change requests
- skeptic-design-1.md #1: "design.md Context, "Backend": the table and the two conclusions under it are not supported."
  - 1a "is one reading of an estimate that moves by up to 100 s per group with the averaging choice and had not converged"
    — RESOLVED. The fit is gone; the judge uses plain means of pull request runs.
  - 1b "Put the measured counts first and either calibrate the model until it reproduces them or drop the odds, for the
    fresh five-group and six-group rows too" — RESOLVED. Measured counts come before the table; the rows are named as a replay.
  - 1c "judge a split on the same numbers it was packed with, and it is not the table that will ship" — RESOLVED. Packed
    from 11 main runs, judged with seconds from 30 pull request runs.
  - 1d "Restate ... to match. ... Correct the numbers already given to the driver, and task 2.3's file" — RESOLVED in the artifacts; the
    old claim no longer appears, and task 6.5 refreshes the file. The message to the driver is not visible to me.
- skeptic-design-1.md #2: "design.md D7: compare 17 legs with 14, and say that the basis of the owner's choice changed."
  — RESOLVED. D7 has both comparisons, the old premise, the replay and the uncounted benefit.
- skeptic-design-1.md #3: "D5, tasks 3.x and 5.1, e2e delta: dropping commit 2 would lose the spec for code in commit 1."
  - Spec placement — RESOLVED. No longer applies: the layout is settled and no commit will be dropped.
  - README wording — RESOLVED (D5, last sentence).
- skeptic-design-1.md #4: "backend-ci-test-execution delta, scenario "the heaviest leg has headroom"." — RESOLVED. Budget in the
  design, pending-measurement note in the delta.
- skeptic-design-2.md #1: "design.md Context (table rows 3 and 4, "What follows", "Headroom budget"), D3 and Risks: the
  "open pull requests landed" figures leave out HEL-2271 (PR #1596)."
  - 1a "Add that run to the "landed" set ..., rerun, and correct the table ... Name the pull requests the "landed" rows
    cover." — RESOLVED. HEL-2271 is in, six tickets are named, and my count of new test files agrees.
  - 1b "Five groups would then miss the change's own budget. Say what happens in that case" — RESOLVED. The layout is now six groups,
    which meets the budget, and C7 says not to push if the rerun misses it.
- skeptic-design-3.md: CONFIRM, no change requests. Its first note (a constraint for the check before the push) is now C7.

### Criterion drift
Unchanged: the same sentence as in rounds 1 to 3. The headroom budget is also the same (5% over the mean, under 840 s). The number of
groups changed as an owner decision, not as a new criterion.

### Verdict: CONFIRM

### Non-blocking notes
- The two owner decisions of 2026-12-27 are not in `events.jsonl`: it holds one `escalation.raised` (20 or 17 legs) and no
  `escalation.answered`. No verdict here depends on them, but the run log should record them before the change is merged.
- Three figures are from before the merge of main. Context "e2e" says 344 specs and six without a row; the merged tree has 347,
  and nine lack a row in main's table. D3's backend figures (about 3.0 s, median 1.4) are 3.27 and 1.49 in the new table.
  "The 73 suites in the open pull requests" includes suites that have merged. Correct them with task 6.4.
- Task 6.4 must use a new Playwright list; the `list.json` in the scratch directory predates the merge.
- Task 6.2: when the selftest takes its numbers from the workflow, keep the expected messages built from those numbers,
  so that a guard that stops naming a value still fails it.
- `ci.yml` line 511 repeats the list in a comment ("keep in step with `shard: [0, 1, 2, 3, 4]`"). Drop the literal in 6.1.
