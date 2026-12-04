## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `c904eb9fc9e5b5083f1e3ba2f4d56bbd8f6ef4bd`, one commit on top of `a6fda59f9`, which evaluation-1 already reviewed
and passed. The tree is clean apart from the untracked `evaluation-1.md`. Spawn-cwd guard: READY. My scripts and the downloaded
artifacts are in the main checkout's `.concertino/scratch/HEL-1975/eval2/`: `ev_weights.py`, `jobs.json`, `run.json` and `art/shard-0..3`.

### Phase 1: Spec Review — PASS
Issues:
- Task 4.1 (weights refresh, C5) is done and correct; see Phase 2.
- Task 4.2 is ticked, but its leg times come from run 47314588915, which tested `a6fda59f9`. That is the run the weights rows are
  priced from, as D6 requires, but it is not the final head. HEAD is now `c904eb9fc`, and its run 47322733804 is still in progress.
  Under D6 and D8, the leg times reported in the PR must come from the final head's run. This stays owed to the final gate
  (task 4.3, C8).
  - It is not a defect in this commit: `ci-weights-refresh.txt` labels its leg times with the run and head they came from.
  - The orchestrator or executor must either replace them with the final head's leg times, or untick 4.2 until then.

### Phase 2: Code Review — PASS
No sbt gate needed re-running: `git diff --name-only a6fda59f9 c904eb9fc` contains 0 `.scala` files. The commit touches only
`test-suite-weights.tsv` and evidence/tasks text. Cycle 1's full-suite proof at `a6fda59f9` still covers every Scala file.

**Weights: all 28 rows recomputed independently, every row checked, not a sample.**
- **Run.** Run 47314588915 is attempt 1, event `pull_request`, head `a6fda59f987af6d15968361f5c2dc74d6b3864bd`, conclusion `success`.
- **Artifacts.** I downloaded `backend-junit-reports-shard-0..3` (879 / 886 / 894 / 892 XML files).
- **Job windows.** From `gh run view --json jobs`: backend (0) job 144978249625 ran 10:17:59 to 10:27:41; (1) job 144978249780
  ran 10:17:59 to 10:25:57; (2) job 144978249729 ran 10:17:59 to 10:26:29; (3) job 144978249718 ran 10:17:59 to 10:24:57.
- **Freshness.** A report counts only if its suite `timestamp` lies inside the window of the shard job whose artifact holds it.
  Each of the 28 suites has **exactly one** fresh report.
  - The 16 original class names appear in all 4 artifacts. The other 3 copies of each lie outside every window: they are reports
    restored from earlier runs.
  - The 12 new suites appear once each.
  - No fresh report has failures or errors. Each fresh report's `tests` equals the cycle-1 local count.
- **Rows.** For all 28 rows, JUnit `time` + max(1.0, setup from `per-class-setup-times.txt`) equals the `.tsv` value to the
  third decimal.
- **Evidence file.** All 28 lines of `ci-weights-refresh.txt` match my recomputation on every field: JUnit value, report
  timestamp (the XML carries no `Z`; same instant), shard / job id, setup term, refreshed value, test count and copy count.
- **Only the 28 rows changed.** I compared the `.tsv` at HEAD with the one at `7856c18dc`. Exactly the 28 rows of the split's
  suites differ; no row was removed and no other row changed. The file gains 12 rows (887 to 899), plus one header comment line.
  That line names run 47314588915 and the formula "fresh JUnit time + max(1.0, locally measured per-class beforeAll setup)", in
  the same form as the 4a, 4b and 4c lines above it.
- **Method sentence.** It is accurate: per-shard job window, no same-day filter, and every original name is present in all four
  artifacts.
- **Leg times.** I recomputed them from the "Compile and test" step's startedAt/completedAt:
  - leg 0: 10:18:33 to 10:27:25 = 532 s
  - leg 1: 10:18:36 to 10:25:44 = 428 s
  - leg 2: 10:18:54 to 10:26:16 = 442 s
  - leg 3: 10:19:15 to 10:24:48 = 333 s

  All are at or under 560 s, and leg 0's headroom is 28 s, as stated.

**Corrections from cycle 1, all now true:**
- `split-method.txt`: it now says 6 warnings, pre-existing and relocated with their declarations. The base sites it cites
  (`PatchSetPreviewWriteParitySpec:188,211,212`, `WorkspaceSearchServiceSpec:146`, `WorkspaceTeardownServiceSpec:203`,
  `WorkspaceContextServiceSpec:233`) match `base-affected.log`. The after-split sites, including
  `WorkspaceContextServiceSupport:214`, match the executor's `compile2.log` and `compile3.log`.
- `after-proof-summary.txt`: it now states that the runs used the uncommitted tree before `2b5aab7aa`, and that the
  evaluator's re-run at `a6fda59f9` confirmed identical names. Both are true (evaluation-1).
- `weights-first-pass.txt`: it now says the rows were later refreshed and that the file records the first pass only. True.

C8: the parent cleanup epic's id still appears in no added line of this commit, nor in its message.

### Phase 3: UI Review — N/A
No trigger paths changed.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- At the final gate, take the four "Compile and test" leg times from the final head's own run: 47322733804 for `c904eb9fc`, or
  whichever run covers the head that merges. Record them in the PR and in the head-dependent evidence (D8). The weights rows stay
  priced from 47314588915, which is correct under D6.
