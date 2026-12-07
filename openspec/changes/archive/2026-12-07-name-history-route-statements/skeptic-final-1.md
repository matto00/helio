## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 9e2fa3edc42ac6aeb1760e77d98fc839926c3b06; base resolved live with resolve-review-base.sh = 7f47823eb (origin/main).
Test-only backend change: OutputHistoryQueryCountSpec, CountingDataSource (recording overload), new StatementLabel + StatementLabelSpec.

### What I verified (with evidence)
- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/derive-history-statement-cap/HEL-2003`.
- Fresh run (`nice -n 19 sbt -J-Xmx3g`, lane DB) of OutputHistoryQueryCountSpec, StatementLabelSpec,
  DashboardListStatementCountSpec and PipelineContextAnalyzeQueryCountSpec: `Suites: completed 4, aborted 0`,
  `Tests: succeeded 23, failed 0`. Every test name printed and the project path is this worktree, so the run was not a cache replay.
  Observed: authenticated app=4 priv=3 at both 3 and 150 points; public priv=10 at both sizes. The printed label sequences match the lists exactly.
- AC1 (cap derived from named statements): `AuthenticatedBound = AuthenticatedStatements.size` (7), `PublicBound = PublicStatements.size` (10).
  The labels come from the executed SQL text through `StatementLabel.of` (kind + table + projection, per pool), and the exact multiset check compares them both ways.
  I checked each comment against source: the dashboard owner resolver is `dashboardRepo.findByIdInternal` (OutputHistoryApiHarness.scala:106) via
  `AclDirective.authorizeResourceWithSharing`. For the anonymous caller, `hasPublicViewerGrant` is the `resource_permissions(exists)` read.
  `PublicPanelOutputResolver.resolvePanelOutput` runs `findAllByDashboardId` (`panels(count)` and `panels(row)`), then `isLive`
  (the `SELECT o.id FROM outputs o JOIN pipelines ...` read in OutputStandingOps.scala:43, `outputs(id)`), then `findByIdInternal` (`outputs(row)`).
  `PublicPanelHistoryResolver` runs `findConfigsByIdsInternal` (`outputs(id,config)`). The list is not padded: each entry is a real executed statement.
- AC2 (few vs many unchanged): `s shouldBe l` is kept in both few-vs-many tests, the `<= Bound` checks remain, and the points seeded (3/150) are unchanged.
  The exact-list check is added beside them; nothing was removed or weakened.
- AC3 (mutation names the unexpected statement), proven by my own real-route mutation, different from the evaluator's:
  `PublicPanelHistoryResolver.resolveHistory` was given an extra `outputRepo.findAlertRuleDefinitionsInternal(...)` read (applied with an exact sed, not committed).
  Result: `public: ... priv=11`, `*** FAILED ***`, `unexpected statement priv:select alert_rules(row) (SQL: select "target_output_id", "id", ... from "alert_rules" ...)`, `Tests: succeeded 2, failed 1`.
  I reverted it with `git checkout --`. `git status` then showed only the untracked evaluation reports, and HEAD was unchanged.
  The evaluator's earlier duplicate-label mutation shows the multiset also catches a second copy of a statement already in the list.
- Sibling guarantees: DashboardListStatementCountSpec and PipelineContextAnalyzeQueryCountSpec are not in the diff, and both still pass.
  The two-argument `CountingDataSource.wrap` passes `log = None`, so the count-only path is unchanged.
- Flake risk of exact equality: the run already required `s shouldBe l` (two separate measurements, exactly equal) before this change.
  The new exact list adds no timing dependence. The `min` read deterministically runs on the 3/150-point seeds (both runs print it), and the
  baseline-found test uses a sub-multiset check (`exact = false`), which is correct because it legitimately skips the `min`.
- Quality: `node scripts/check-scala-quality.mjs` exits 0 with no warning on the changed files (they are 61, 78 and 94 lines).
  The prepareCall gap is documented, and there are no inline FQNs.
- Inventory (`.concertino/runs/HEL-2003/evidence/statement-cap-inventory.md`): it lists PipelineContextAnalyzeQueryCountSpec's `<= 16` as the one
  same-mechanism candidate, plus ProvenanceServiceSpec's transaction-count caps, and gives reasons for each exclusion. It satisfies the driver note.

### Verdict: CONFIRM

### Non-blocking notes
- `CountingDataSource` computes `preparedSql` from the first String argument of any proxied call. That is harmless today: only `prepareStatement` consumes it.
- The `dashboards(row)` comment line in OutputHistoryQueryCountSpec is long (about 170 characters); wrapping it would read better.
- The `<= *Bound` checks are now implied by the exact multiset check; they are redundant but harmless.
