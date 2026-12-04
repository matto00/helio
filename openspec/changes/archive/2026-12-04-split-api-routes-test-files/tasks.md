## Standing Constraints

- [C1] Before every recorded test run, move all `backend/target/**/test-reports` dirs aside (recorded); cross-check each run's XML counts against ScalaTest's own summary in the captured log, re-run on mismatch
- [C2] Verbatim proof is per test (body by full test name), plus a line multiset for non-test code per original file; every difference explained; script-generated files are named and independently re-proved by the evaluator
- [C3] Every new DB-backed class owns a fresh EmbeddedPostgres and its full original setup (via a shared support trait, never copied); no class depends on suite order or shares a DB; `HelioRouteTest` classes keep it and add no new implicit `ExecutionContext`/`Materializer`; any implicit-ambiguity fix is behaviour-preserving and named
- [C4] DB-row order rule per test in every DB-backed original: a test that does not itself establish the DB state it reads stays in the class of every earlier test whose writes it can observe, in original order, unless shown independent; the executor commits a per-new-class record
- [C5] Refreshed weight per touched row = that CI run's fresh JUnit time (freshness judged per shard artifact against its own attempt window, exactly one fresh report per suite) + max(1.0, measured per-class beforeAll setup); every backend CI leg's "Compile and test" step <= 560 s or reported with numbers and raised at the final gate (no hand re-partitioning); the evaluator recomputes every row before the final gate
- [C6] Before/after comparison also covers the multiset of (full name, outcome: succeeded/failed/canceled/ignored)
- [C7] Test titles and subjects byte-identical; no assertion, fixture value, timeout or production-code change; a defect or order dependence found becomes a follow-up triage escalation, never an inline fix
- [C9] If the C4 keep-together rule would force a dependent run of tests into one class over ~400 lines, escalate (ESCALATION to the orchestrator); never pick a side between the DB-order rule and the line limit
- [C10] The C4 record states, for every new class whose first tests run no cleaning helper (e.g. ApiRoutesSpec classes starting with non-cleaning tests), what DB state those tests now see on a fresh DB (e.g. an empty `users` table without the fixed users 99/98) and why their assertions do not depend on it
- [C8] PR-body numbers and head-dependent evidence files are re-derived from the final head after the last commit; the parent cleanup epic's id is never written anywhere

## 1. Backend: baseline (before any file moves)

- [x] 1.1 Re-measure line counts of every Scala file under `backend/src/test/scala/com/helio/api/` (root package, `http`, `protocols/**`, `routes/{auth,dashboards,mcp,panels,patchsets}`) over 400 lines at the base; commit `evidence/line-counts-before.txt` (list any file not in `ticket.md`)
- [x] 1.2 Measure the largest test body / nested block per original (D4), confirm which originals start no database (D2), and record each DB-backed original's cleaning helper and the tests that do not start with it (D3); record
- [x] 1.3 Run the affected set (fourteen suites) with `testOnly` per C1; record per-suite counts, sorted full test names, (name, outcome), and per-class wall/setup time (D6 input)
- [x] 1.4 Run full `sbt testFull` in exact-partition shards (each shard well under 600 s) per C1; record per-shard and total counts, sorted full test names and (name, outcome)
- [x] 1.5 Commit the baseline records (with the summary cross-checks and procedure) as `.txt` under `evidence/` before any split commit

## 2. Backend: splits (design D1-D4)

- [x] 2.1 Split the pure files: `DataSourceProtocolSpec`, `AssistantProposalToolSchemasSpec`, `PipelineStepConfigCodecSpec`
- [x] 2.2 Split the ~420-line DB files: `McpRefreshFamilyRoutesSpec`, `PatchSetStaleCheckRoutesSpec`, `MfaApiRoutesSpec`
- [x] 2.3 Split `ApiTokenAuthSpec`, `ExistenceNotLeakedRoutesSpec`, `DashboardPanelAclSpec`, `PublicDashboardRoutesSpec`
- [x] 2.4 Split `GoogleOAuthRoutesSpec`, `FormSubmitRoutesSpec`
- [x] 2.5 Split `AuditMutationInstrumentationSpec`
- [x] 2.6 Split `ApiRoutesSpec` (grouping recorded with line ranges)
- [x] 2.7 Commit the per-new-class DB-state record (C4) and any implicit-ambiguity deviations (C3)
- [x] 2.8 Shared lifecycle/helpers in support files (D2); no helper duplicated across files
- [x] 2.9 Update name-pinned references found by a whole-repo `git grep -w` (D7); commit the hit list and the list of files touched outside `backend/src/test`
- [x] 2.10 Update `backend/project/test-suite-weights.tsv` for removed and new suite names (D6, first pass)

## 3. Tests: proof (design D5)

- [x] 3.1 Re-run the affected set per C1; commit the empty full-name and (name, outcome) multiset diffs and the redistribution table
- [x] 3.2 Re-run full `sbt testFull` in the same shard count per C1; commit totals equal to baseline
- [x] 3.3 Commit the per-test body check and per-file non-test line check (C2), every difference explained
- [x] 3.4 Commit `evidence/line-counts-after.txt`: every touched or new file at or under 400 lines
- [x] 3.5 `check:scala-quality`, scalatest-name guard, `check:test-temp-dir-hygiene`, the source-scanning guard specs (D5.4), summary guard and pre-commit hook green

## 4. CI and delivery evidence (design D6, D8)

- [x] 4.1 After the PR's (draft) CI is green: refresh EVERY touched weights row from that run (C5); commit `evidence/ci-weights-refresh.txt` with per-row JUnit value, report timestamp, shard/attempt and setup term
- [x] 4.2 Record the four backend legs' "Compile and test" times from the final head's run against 660 s / 560 s, and the HEL-1936 note
- [x] 4.3 Re-derive every PR-body number and head-dependent evidence file from the final head (C8) (orchestrator at Delivery: leg times recorded in the PR body from the final head's CI run after the archive commit; line counts and pointer-edit file count re-derived from that head)
