## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `57a6b3f1c402b87d2a5690c997c47f29c537b3a7` against the live-resolved base `5e6f512ac55932382be03530eadfb52dbefd4c6f` (main).
Commits: 2f3f40040 (baseline + red-first evidence), 57a6b3f1c (implementation).

### Phase 1: Spec Review — PASS
- AC1 (every re-check site calls the one function; the parity spec is removed or made a direct test): met.
  `DashboardWriteGuard.Enforced.require` (DashboardWriteGuard.scala:36-38) now calls `DashboardWriteAccess.requireAction`
  for every site. `currentAction` is the V150 `SELECT helio_dashboard_write_access(...)` mapping, unchanged. The Slick
  predicate, the `*Definer` names, `dashboardsTable`/`permTable`, and the `UUID`/`ResourcePermissionRepository` imports are
  deleted. `DashboardWriteAccessParitySpec` was renamed (git similarity 76%) to `DashboardWriteAccessSpec`, a direct
  six-state test on the superuser, privileged and app-pool connections. A grep of `backend/src` finds no
  `requireActionDefiner`, `currentActionDefiner`, `scalaPredicate` or `DashboardWriteAccessParitySpec`, apart from V150's
  header comment. That comment is stale, but leaving it was an accepted decision: V150 must not be edited.
- The nine guard call sites (`PanelPatchOps:47`, `PanelRepository:232`, `PanelMutationRepository:81/157/190`,
  `DashboardContentsOps:68`, `DashboardFieldWriteOps:65`, `DataSourceRepository:794`) are untouched. Lock order, check
  position and pool are unchanged.
- AC2 (no behaviour change; the protected specs pass unchanged): met. `git diff --stat 5e6f512ac...HEAD` lists only the
  two main files, the renamed spec and change-dir artifacts. The race specs, `ExistenceNotLeakedRoutesSpec`, every
  `*RlsSpec*`, `RaceDashboardGuard` and `DashboardGrantFixture` are byte-for-byte unedited.
  `git diff --exit-code 5e6f512ac HEAD -- backend/src/main/resources/db/migration` is clean, so V150 is unedited and there
  is no V151.
- All tasks are marked done and match the diff. There is no scope creep, and the artifacts reflect the final behaviour.
  The workflow-state constraints C1-C15 are honoured.

### Phase 2: Code Review — PASS
Gates I ran myself (backend-only change, so no frontend gates were triggered), on the lane DB env (tests use embedded PG):
- Shard 1, `sbt -J-Xmx3g testOnly` over the D4 race/guard/RLS/V150 list: 98 run, 98 succeeded, 0 failed. Per-file
  counts are identical to `after-counts.txt`: DashboardPatchFormGrantRaceSpec 33, DashboardWriteGrantRaceSpec 18,
  DashboardWriteGuardRoutesSpec 30, PanelWriterLockOrderRaceSpec 3, PatchSetGrantRecheckSpec 3,
  DashboardLayoutRepairRlsSpec 5, DashboardServiceLayoutPolicySpec 3, V150DashboardWriteAccessMigrationSpec 2,
  DashboardWriteAccessSpec 1.
- Shard 2: 140 run, 140 succeeded, 0 failed, identical per file. This includes ExistenceNotLeakedRoutesSpec 67,
  DashboardPatchFormGuardRoutesSpec 37, FormSubmitEditorRlsSpec 12, DashboardFolderRlsSpec 8,
  OutputDeleteRacesPanelCreateSpec 6, AskGranteeRlsSpec 4, and 2 each for DashboardDeleteRacesPanelDeleteSpec,
  ReplaceContentsLayoutRaceSpec and PanelPatchSingleTransactionGuardSpec.
- `npm run check:scala-quality`: clean, with 302 soft warnings, none on the changed files. Prettier is clean on the
  change docs.
- I did not re-run shard 3 (17 other RLS specs, 84 tests) or the 12-shard full suite myself. Those claims rest on the
  executor's raw outputs in `.concertino/scratch/HEL-1914/full_*.out`. My two shards reproduced the executor's counts
  exactly.

Mutation evidence: I checked the raw outputs (`m1_before/m1_after/m2/m3/m4.out`) against `mutations.txt`. They agree:
- M1 before the move: 18/18 green.
- M1 after the move: 13 failed, including 6 "refuse an editor downgraded to viewer" failures in DashboardWriteGrantRaceSpec.
- M2: 17 of 18 DashboardWriteGrantRaceSpec tests fail.
- M3: 5 failed.
- M4: 7 failed.

I did not re-apply any mutation, because that would modify code, which this role does not do.

D2 trace: can a non-UUID actor id reach a site? The executor did not record this; I traced it. Result: no reachable input.
- `AuthenticatedUser(...)` is constructed in main only in these places:
  - `UserSessionRepository:34` and `ApiTokenRepository:54/72`, which take `uid.toString` of a UUID column. This is the
    only route authentication path (`AuthDirectives.authenticate`).
  - `PipelineSchedulerService:225`, `PipelineAutoRunDebounceFirer:120`, `PipelineRunExecutor:507`,
    `PipelineStepOwnership:78`, `PipelineAnalyzeReads:34/81` and `DataSourceService:1419`, whose owner ids are mapped
    from UUID columns (`UserId(row.ownerId.toString)`).
  - `UpsertSourceStep:52`, which reaches only `UpsertTargetCheck` and never a dashboard write site.
- No `.copy(id = ...)` rewrites an actor.
- Every id reaching the guard is therefore a canonical `UUID.toString`, which `::uuid` accepts. The old eager
  `UUID.fromString` (IllegalArgumentException, which some services map to 400) and the new in-SQL 22P02 cannot diverge on
  any reachable input. No escalation is needed.
- EXECUTE privilege: the six HEL-1889 sites run inside `withSystemContext` (`helio_privileged`, the function owner). The
  unedited RLS and race specs pass as a non-superuser, which confirms it.

Checklist: CONTRIBUTING [mechanical] rules pass (no inline FQNs, imports pruned, no ticket-ref-only comments added).
DRY passes: one implementation of the rule now. Readability, modularity, type safety, error handling (the
`IllegalStateException` on an unknown answer is kept), tests, dead code and over-engineering all pass. The change is
behaviour-preserving.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The `DashboardWriteAccessRevoked` scaladoc (DashboardWriteAccess.scala:22) still describes "a privileged (RLS-bypassing)
  dashboard write". The HEL-1898 sites also raise it from app-pool writes. This wording predates this ticket and is
  optional to touch.
- `count.sh`'s per-file "passed" column also counts failed lines. The `Tests: succeeded/failed` totals are authoritative,
  as `mutations.txt` already notes.
