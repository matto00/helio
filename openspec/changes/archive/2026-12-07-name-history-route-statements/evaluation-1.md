## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 115e9c74ca8132d41331f2ae6605c54d10adebbb against base 378def496153542a25ef8f91f6746a770fc0b550 (resolved live by
`resolve-review-base.sh`). main has moved on by 07c921cb0 (HEL-2000); `git merge-tree` against main is clean.

### Phase 1: Spec Review — FAIL

- AC1 (cap derived from named statements): mostly met. `AuthenticatedBound = AuthenticatedStatements.size` and
  `PublicBound = PublicStatements.size`. No bare number is left, and labels come from the executed SQL text
  (`StatementLabel.of`, recorded per pool). **But two of the ten public entries name the wrong read** (see CR1).
  This ticket exists to say what each statement is, so a wrong name is a real defect in what it delivers.
- AC2 (few vs many unchanged): met. Against the base, `s shouldBe l` is unchanged in both route tests, as are the
  `> 0` pool checks and the `<= Bound` checks. The label checks are added beside them. The 3-point and 150-point
  observed lists are each checked exactly.
- AC3 (an unnamed statement turns the spec red and names it): met. I reproduced it myself with a different and
  stronger mutation than the executor's (details below).
- Tasks: all marked done. Task 2.4 says the spec should fail "naming it as missing". The executor's evidence instead
  shows the dropped entry failing as "unexpected", and the missing path was proven only in the unit spec. I closed
  that gap with a real-route mutation (below), so it does not block.
- Scope: test-only, as planned. The diff touches only `backend/src/test/**` and the change dir, and none of the
  files HEL-2000 or HEL-2011 edit. `DashboardListStatementCountSpec` and `PipelineContextAnalyzeQueryCountSpec`
  have an empty diff against the base. The two-arg `CountingDataSource.wrap(ds, counter)` still only counts (it
  passes `log = None`).
- Inventory (D6): present at `.concertino/runs/HEL-2003/evidence/statement-cap-inventory.md`. It lists
  `PipelineContextAnalyzeQueryCountSpec:82` and the `ProvenanceServiceSpec` caps for follow-up, and converts none.
- CONSTRAINTS in workflow-state.md: `[]`, so there is nothing to check.

### Phase 2: Code Review — PASS (one finding sits under Phase 1 / CR1)

Gates, run fresh by me:
- `cd backend && nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false "testOnly OutputHistoryQueryCountSpec
  StatementLabelSpec DashboardListStatementCountSpec PipelineContextAnalyzeQueryCountSpec"`, with fully qualified
  names and DATABASE_URL/DB_USER exported for the lane DB. Result: `Suites: completed 4`,
  `Tests: succeeded 23, failed 0` (3 + 2 + 2 + 16), `[hel1468-guard] ScalaTest summary: failed=0 aborted=0`, exit 0.
  Both project-path lines name this worktree. The run compiled test sources, so it was not a cache replay, and the
  non-zero counts prove the tests executed (MISTAKES.md check). I did not run full `testFull`: the change is
  test-only, touching four test files, and the brief asked for the four specs.
- Databases: all four specs use zonky `EmbeddedPostgres` (`OutputHistoryApiHarness.scala:69`,
  `TwoUserRlsApiFixture.scala:125`, and `ContextAnalyzeApiFixture` extends the latter). The shared `helio` DB is
  never touched.
- `node scripts/check-scala-quality.mjs`: clean, with no warning for any changed file. `check-openspec-hygiene.mjs`:
  clean.
- File sizes: CountingDataSource 61, StatementLabel 78, StatementLabelSpec 94, OutputHistoryQueryCountSpec 191
  lines. There are no inline fully qualified names, no TODO/FIXME and no unused imports.

Labels checked against production code:
- Authenticated: two `set_config` statements come from the RLS context (`DbContext`), one per app-pool
  transaction. Then `outputs(row)` (findById), `outputs(config)` (findConfigById), and from
  `OutputHistoryService.forOutput` / `resolveBaseline`: `output_snapshot_history(row)` x2 (listRecent and
  nearest-at-or-before) and `(min)` (earliest). All correct.
- Public:
  - `dashboards(row)` and `resource_permissions(exists)`: `AclDirective.authorizeResourceWithSharing`
    (`PublicDashboardRoutes.scala:167`). Correct.
  - `outputs(id)`: `OutputStandingOps.scala:43` via `isLive` (HEL-1863). Correct.
  - `outputs(row)`: `findByIdInternal`. Correct.
  - `outputs(id,config)`: `findConfigsByIdsInternal` (`PublicPanelHistoryResolver.scala:34`). Correct.
  - The history reads: same as the authenticated route. Correct.
  - `panels(count)` and `panels(row)`: misnamed in comments, see CR1.

Other checks:
- Readability, DRY and design: there is one shared proxy (D1), not a second mechanism, and the multiset diff is
  small and pure. The unit spec uses real Slick-shaped SQL.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change.

### Independent mutation evidence (temporary, reverted; `git status` clean afterwards)

1. **Extra unnamed read.** Mutation: in `PublicPanelHistoryResolver.resolveHistory`, an
   `outputRepo.findAlertRuleDefinitionsInternal(...)` read before the config read. This label is new to the route,
   unlike the executor's mutation, which duplicated an existing label.
   - Result: the public test failed with `unexpected statement priv:select alert_rules(row) (SQL: select
     "target_output_id", "id", "metric", ... from "alert_rules" where ...)`.
   - Counts were priv=11 at both 3 and 150 points. `s shouldBe l` alone would not have caught this.
   - Tests: succeeded 2, failed 1. Exit 1.
2. **A read that stops running (the missing path, on the real route).** Mutation: replace
   `findConfigsByIdsInternal` with `Future.successful(Map.empty)`.
   - Result: the test failed with `missing expected statement priv:select outputs(id,config) (it no longer runs)`,
     plus `missing ... output_snapshot_history(row)` and `missing ... output_snapshot_history(min)`.
   - Counts were priv=7 at both sizes. The old `<= 10` would have passed silently.
   - Exit 1.
   - This closes the gap where the missing path was proven only in `StatementLabelSpec`.

### Overall: FAIL

### Change Requests

1. In `backend/src/test/scala/com/helio/api/routes/pipelines/OutputHistoryQueryCountSpec.scala`, the comments on
   the `"priv:select panels(count)"` and `"priv:select panels(row)"` entries of `PublicStatements` are wrong.
   - Both statements come from one call: `PanelRepository.findAllByDashboardId(..., accessAlreadyGranted = true)`,
     made by `PublicPanelOutputResolver.resolvePanelOutput` (`PanelRepository.scala:102-110`). `countAction` is the
     paged total (`accessFiltered.length`). `sliceAction` reads the whole page of the dashboard's panels.
   - Neither is a "panel access gate", and there is no "panel findById".
   - Change them to something like:
     - `// panel list total (findAllByDashboardId countAction, via resolvePanelOutput)`
     - `// panel list page (findAllByDashboardId sliceAction; the panel is picked from it in memory)`
   - Also check that the `"priv:select dashboards(row)"` comment ("dashboard findById") names the actual
     AclDirective/registry lookup that issues it, and correct it if it does not.

### Non-blocking Suggestions

- The scaladoc of `assertStatements` ("The statements the LAST `measure` observed") no longer matches its
  signature: it takes `observed` explicitly. Reword it.
- The `(s._1 + s._2) should be <= *Bound` lines are now implied by the exact multiset check. Keeping them is
  harmless.
- `evidence/mutation-drop-entry.txt` shows the "unexpected" path, not "missing". If you touch the evidence, you
  could cite this report's real-route missing-path run.
