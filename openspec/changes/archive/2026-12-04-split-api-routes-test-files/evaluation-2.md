## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed head: 25c0fb5cdc81424d044a9905719d93a221984dfb. Review base resolved live: eb0f0225ec95991830faf51b9c32dbb5d165d5bc. The cycle-1
verbatim proof, affected-set re-run and guard runs (evaluation-1.md) were done on ba71cf199. `git diff ba71cf199..25c0fb5cd` touches no
Scala test body and no support or helper code. Its only Scala changes are three comment lines (AuthDirectivesSpec.scala:22,
CookieConfigSpec.scala:15, PanelAppearanceMergeSpec.scala:17); the rest is the weights file, evidence, files-modified.md and tasks.md.
So the cycle-1 proof carries over to this head unchanged.

### Phase 1: Spec Review — PASS

Cycle-1 change requests:
1. C10 record (`evidence/c4-fresh-db-record.txt`): fixed. It now names all three classes that begin with non-cleaning tests:
   ApiRoutesSpec ("return health status"), ApiRoutesImportRoundTripSpec (the two import-rejection tests, first `cleanDb()` at the
   third test) and ApiRoutesProtectedAndRegisterSpec. For each it states the empty-`users` fresh-DB state and why the assertions do not
   depend on it. This matches my cycle-1 measurement (tests before the first leading clean, per new class).
2. Pointers: fixed. They now read `ApiRoutesAppearancePatchSpec` (PanelAppearanceMergeSpec), `ApiRoutesLoginOwnershipSpec`
   (CookieConfigSpec) and `ApiRoutesLoginOwnershipSpec`/`ApiTokenAuthSpec` (AuthDirectivesSpec). Each target holds the tests the comment
   means (verified in cycle 1).
3. Count: fixed. `git diff --name-status eb0f0225e...HEAD` gives exactly 14 modified files outside the fourteen specs: 13 under
   backend/src/test and 1 under backend/src/main, PipelineStepConfigCodec.scala, comment only. name-references.txt states 14 (13+1).
   Every one of the 14 is listed in files-modified.md.

Task 4.1, recomputed independently per C5 (`eval/ciweights_eval.py`):
- Data: `gh run download 47349786402` (head ba71cf199, attempt 1, conclusion success), the four `backend-junit-reports-shard-N`
  artifacts, downloaded into my own empty directory (deleted after recording). Job windows come from `gh run view --json jobs`.
- Freshness: a report counts only if its suite `timestamp` lies inside its own shard job's start..completion window.
  - 3,633 report files: 966 fresh and 2,667 outside the window.
  - The 966 fresh reports cover 966 suites. No suite has two fresh reports, and each of the 33 touched suites has exactly one.
- Rows: for all 33 rows, fresh JUnit `time` + max(1.0, per-class setup from per-class-setup-times.txt) equals the committed value
  (tolerance 0.0015). There are 0 mismatches, and the shards and timestamps match ci-weights-refresh.txt.
- Diff scope: exactly 33 suite rows changed. The header comment names the run and the formula.
- Full-name check: the fresh reports hold 11,727 testcases (11,719 distinct). Their full-name multiset equals the committed
  `baseline-full-names.txt` exactly, as the evidence claims.
- Leg times at that run, "Compile and test" step: backend (0) 513 s, (1) 512 s, (2) 370 s, (3) 395 s. All are at or under 560 s.
  The final head's leg times are tasks 4.2/4.3 (orchestrator, at delivery). They are open as planned and not a finding.

Issues: none.

### Phase 2: Code Review — PASS

- `npm run check:scala-quality`: clean on this head. It contains the scalatest-name rule (`org.scalatest.` in FQN_PREFIXES).
- Every touched Scala file is at or under 400 lines.
- Nothing else changed in code since the cycle-1 proof. The cycle-1 results stand on this head:
  - the 599/599 affected run with identical (name, outcome) multisets;
  - `check:test-temp-dir-hygiene`;
  - the five guard specs.

Issues: none.

### Phase 3: UI Review — N/A

This change touches backend tests only.

### Overall: PASS

### Non-blocking Suggestions

- Legs 0 and 1 sit at 512-513 s, with 47-48 s of headroom to the 560 s signal. Watch the final head's run (task 4.2). Report any leg
  over 560 s at the final gate, as planned; do not re-partition by hand.
- DashboardPanelAclGrantsSpec's EXPLAIN index-scan pair is still planner-sensitive on its now-smaller table (noted in cycle 1). It
  passed in CI run 47349786402.
