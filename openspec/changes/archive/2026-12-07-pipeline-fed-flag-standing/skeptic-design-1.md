## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD b4a3078c8666154c50134919db716203d273638a (planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Context claims (design "Context") hold.** `DashboardRepository.pipelineFedDashboardIds` (DashboardRepository.scala:77-89)
  is a Slick query over `panels` only (`kind = 'output'`, `outputId.isDefined`, `dashboardId inSet`, distinct) under
  `withUserContext`; it never joins `outputs`. `OutputStanding.Predicate` / `OutputStandingOps.liveOutputIds`
  (OutputStandingOps.scala:18-53) are as described: plain-text predicate over aliases `o`/`pl`/`d`, run in system context.
  `PublicPanelListResolver.panelList` (lines ~79-120) marks a bound OutputPanel `removed` iff its id is not in
  `liveOutputIds`. The service call site is DashboardService.scala:86-95.
- **(1) Panel-set parity, D2.** The panel-list route calls `findAllByDashboardId(..., accessAlreadyGranted = true)`, which
  runs in `withSystemContext` with the access predicate short-circuited to true (PanelRepository.scala:96-111): every
  panel of the dashboard. The old flag query ran in user context, but `panels_select` is
  `USING (helio_can_access_dashboard(dashboard_id))` (V36:146-148; the function is SECURITY DEFINER, re-owned to
  helio_privileged in V40), so an owner or any named grantee already saw every panel of an admitted dashboard. Old and
  new statements therefore see the same panel set for owner and named grantee; the only behavioural change is the
  predicate. D2's safety argument (input = ids the caller's own list query admitted; output = subset; no row content)
  is the same argument `DashboardChangesRepository.changes` already relies on.
- **(2) Reuse.** The splice is the right reuse and has a precedent the design does not cite:
  `DashboardChangesRepository.dataQuery` (lines 40-50) already runs a page-wide
  `panels JOIN outputs JOIN pipelines JOIN dashboards ... p.dashboard_id = ANY($ids) AND p.kind = 'output' AND
  #${OutputStanding.Predicate}` in system context. That also settles D1's open type question: the same text-array
  binding against `panels.dashboard_id` works today. `OutputStandingOps` already imports `SqlTextArrays.setTextArray`.
- **(3) AC3 measurement, D3.** Concrete enough: `DbContext.withUserContext` = `setUserVar` (`SELECT set_config(...)`)
  + action in a transaction (DbContext.scala:38-51); `withSystemContext` = action only (line 63-64). So the expected
  outcome is predictable: the flag goes from 2 statements (set_config + select) to 1, page-size independent. The plan
  says to count set_config like for like and to state the numbers. No existing statement-counter precedent in
  src/test (grep for `JdbcBackend.statement` / statement counters: none), so a ListAppender on Slick's statement
  logger is a new but small tool; acceptable.
- **(4) Removed-only case is constructible under the real predicate.** `DashboardPipelineFedFlagSpec` seeds through
  `privilegedDb` with raw SQL (`seedPanel`), and `OutputHistoryFixtures.seedPipelineWithOutput(userB)` sets
  `outputs.owner_id = userB` on userB's pipeline. A panel on userA's dashboard bound to it, with no editor grant for
  userB on the dashboard, fails the first conjunct (`o.owner_id = d.owner_id` false, no editor grant) → removed.
  Predicate-drop mutation will turn case (a) red. 
- **User-context mutation IS constructible** (D5 leaves this hedged): DashboardSharedListRoutesSpec.scala:164-174
  (HEL-1773 fact (3)) proves that on the NOBYPASSRLS `helio_app_test` pool a dashboard-only viewer or editor grantee
  sees 0 rows of the bound Output. Under user context the new JOIN to `outputs` therefore drops every row for a
  grantee, so a grantee listing a dashboard with a LIVE Output would get `false`. Only a live-for-grantee case detects
  it; D5's (a)/(b) are removed-only (`false` either way) and (c) as worded can use the owner's own Output (visible in
  user context), so none of D5's listed cases goes red under that mutation.
- **(5) RLS.** The list query stays on the app pool (unchanged). The new statement runs on the privileged pool by
  design, as `liveOutputIds` and `DashboardChangesRepository` do; the fixture is `TwoUserRlsApiFixture` (NOBYPASSRLS
  `helio_app_test`, TwoUserRlsApiFixture.scala:138-146), so route-level tests exercise the real pool split.
- **Hidden second caller.** grep: `pipelineFedDashboardIds` is also called directly by
  DashboardSharedListRoutesSpec.scala:159-163 (HEL-1773 RLS fact (2), asserting a viewer sees `Set(dash)`). D1 says
  "its only caller is this service; grep to confirm" but plans nothing for this test; deleting the method breaks its
  compile, and the easy "fix" (deleting the block) silently removes the only existing grantee-flag assertion.
- Spec delta: the MODIFIED requirement header matches openspec/specs/mobile-dashboard-meta-line/spec.md:64 exactly;
  the added scenarios are consistent with D1. Schema description at schemas/dashboards/dashboard.schema.json:35-38
  states the old rule, so D4 is needed. File sizes: OutputStandingOps 53, DashboardService 319,
  DashboardPipelineFedFlagSpec 85, DashboardSharedListRoutesSpec 201 lines; no file-length risk.
- No placeholders/TBDs; every AC is covered by a task (AC1: 1.1-1.2, AC2: 3.1, AC3: 2.1-2.2); no scope drift.

### Verdict: REFUTE

Small, targeted revisions; the design's core (D1 splice, D2 system context, D3 counting) is sound.

### Change Requests

1. **Add a live-for-named-grantee case and bind the user-context mutation to it** (design.md D5, tasks.md 3.1/3.3,
   spec delta). Add case (e): userA's dashboard with an output panel bound to userA's own Output on userA's pipeline
   (live), shared to userB as a named `viewer` (and optionally userC `editor`); `GET /api/dashboards?include=shared` as
   userB → `hasPipelineFedPanels: true`. Today this is `true` (panels_select is grant-aware); a user-context
   implementation of the new statement would make it `false` for every grantee (DashboardSharedListRoutesSpec.scala:164-174
   proves grantees see 0 `outputs` rows). Replace D5's "if such a case is constructible; otherwise state why not" with:
   the system-to-user-context mutation MUST go red on case (e). Add the matching scenario to the spec delta
   ("A named grantee lists a dashboard whose Output is live → `true`").
2. **Plan the second caller of the deleted method** (design.md D1, tasks.md 1.2). State that
   DashboardSharedListRoutesSpec.scala:159-163 calls `DashboardRepository.pipelineFedDashboardIds` directly, and that it
   is migrated to the new `OutputRepository` method (assertion `Set(dash)` kept; its comment "panels_select is
   grant-aware" rewritten, since the statement no longer runs under the caller's RLS), not deleted. Correct the
   "only caller is this service" claim.

### Non-blocking notes

- Cite `DashboardChangesRepository.dataQuery` as the precedent in D1; it is the same join/predicate shape, already in
  system context with the same safety argument, and answers D1's column-type question.
- D3: expected result is 2 → 1 flag statements (set_config dropped by system context); record the whole-request
  totals, not only the flag's.
- `p.output_id IS NOT NULL` is redundant with the inner join to `outputs`; harmless, keep for readability if wanted.
- Pre-existing, not this ticket: the server reads `panels.output_id` while the client's `feedingOutputIds` reads
  `config.outputId`; they are kept in sync by the write paths (HEL-909) so no action here.
