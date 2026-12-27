## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)
- Reviewed at HEAD 19936da84d28a37415ca90b67a0a80dc6b58e832; artifacts are uncommitted in the change directory.
- Prior reports: `prior-reports.sh` printed `READY count=2`; I read both in full.
- Backend numbers: re-ran `evidence/scripts/judge.py` on the raw data with the current weight table. Output identical to
  `backend-judge.txt`. All four table rows, the 8-run and 27-run measured counts and the budget figures match it. From the
  `win-*.tsv` files directly: 35 runs, median slowest step 659 s, maximum 790 s, 2 over 700 s, as the "measured" row says.
- "Open pull requests" is now complete. Run 51988566645 is HEL-2271's branch, attempt 2, and its sha is the head of PR #1596;
  its five groups hold 1489 reports. New backend test files per PR from GitHub: 13 (HEL-595), 6 (HEL-2272), 11 (HEL-542),
  15 (HEL-2271), 14 (HEL-606), plus 14 for HEL-2257 in the judge's output: 73, the design's count. For the five open PRs the
  measured sha is the current PR head.
- `judge.py` weighs a suite the way `gen-test-suite-weights.py` does (mean + max(1.0, setup)). Its packing and its 75th
  percentile follow `TestShards.lpt` and D3's rank rule. Table: median 1.43, 75th percentile 3.03, as D3 says.
- e2e and leg-count figures: compared with `e2e-tables.txt` and `sim-5-backend.txt`; all match (six specs, 94 s, 1675 / 1676 /
  1690, 1492 / 1519 / 1563 / 1586 / 1569, 3428 / 3980, 15 slower, 4 faster), and the 1508 / 1494 premise is in `events.jsonl`.
- D4: `js-yaml` is a root dev dependency; `reports.mjs` uses the constants as parameter defaults, so a function is a clean
  replacement; the current selftest already checks `max-parallel`.
- Leg-count literals: searched tracked files. Every place that repeats the current e2e count is covered by D4 or task 3.4.
- Spec deltas keep every scenario of the live requirements; `openspec validate --strict` passes.

### Stated selection criterion
"even groups in measured seconds, a safe guess for new tests, one place to change the leg count."

### Prior change requests
- skeptic-design-1.md #1: "design.md Context, "Backend": the table and the two conclusions under it are not supported."
  - 1a "is one reading of an estimate that moves by up to 100 s per group with the averaging choice and had not converged"
    — RESOLVED. The fit is withdrawn by name; plain means of held-out runs replace it.
  - 1b "Put the measured counts first and either calibrate the model until it reproduces them or drop the odds, for the
    fresh five-group and six-group rows too" — RESOLVED. Measured counts lead; the other rows are marked "replayed".
  - 1c "judge a split on the same numbers it was packed with, and it is not the table that will ship" — RESOLVED. The
    eight-run table is judged on 27 other runs.
  - 1d "Restate ... to match. ... Correct the numbers already given to the driver, and task 2.3's file" — RESOLVED in the
    artifacts ("a new table gains about 10 s"; task 2.3 reruns `judge.py`). The message to the driver is not visible to me.
- skeptic-design-1.md #2: "design.md D7: compare 17 legs with 14, and say that the basis of the owner's choice changed."
  — RESOLVED. D7 has both comparisons, the old premise and the uncounted benefit.
- skeptic-design-1.md #3: "D5, tasks 3.x and 5.1, e2e delta: dropping commit 2 would lose the spec for code in commit 1."
  - Spec placement — RESOLVED (D5; the delta reads 14 legs plus the one-source rule).
  - README wording — RESOLVED (D5, last sentence).
- skeptic-design-1.md #4: "backend-ci-test-execution delta, scenario "the heaviest leg has headroom"." — RESOLVED. The
  budget is stated in the design; the delta carries the pending-measurement note.
- skeptic-design-2.md #1: "design.md Context (table rows 3 and 4, "What follows", "Headroom budget"), D3 and Risks: the
  "open pull requests landed" figures leave out HEL-2271 (PR #1596)."
  - 1a "Add that run to the "landed" set ..., rerun, and correct the table, the ... sentences, the budget paragraph and the
    figures for the driver. Name the pull requests the "landed" rows cover." — RESOLVED. 73 suites, 490 s (10%), mean 6.7 s,
    five groups 711 / 854 / 20 of 35, six groups 595 / 716 / 1 of 35, reproduced by my rerun; the six tickets are named.
    The denominator correction is in the script too.
  - 1b "Five groups would then miss the change's own budget. Say what happens in that case" — RESOLVED. "if the budget is
    missed the change is not pushed: it is reported and waits for the owner's choice of layout."

### Criterion drift
Unchanged: the same sentence as in rounds 1 and 2.

### Verdict: CONFIRM

Sound to implement for tonight's scope (local commits, no push).

### Non-blocking notes
- The rule "regenerate and rerun the judge right before the push; do not push if the budget is missed" is only in design.md.
  tasks.md has no item or standing constraint for it. Add it as a constraint, since the push happens in a later session.
- The planned state is one that the design itself predicts will miss its budget once the pull requests land. The handoff
  should lead with that: five groups give 854 s against the 840 s limit in the worst replayed run, six give 716 s.
- HEL-2257 has merged (9a5696e64), so "open" is out of date for one of the six. This tree does not contain it.
- The six-group rows give the sixth group each run's median step, so their maximum is slightly optimistic.
