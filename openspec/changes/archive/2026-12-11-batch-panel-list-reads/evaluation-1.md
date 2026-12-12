## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 81c20005dc39445638a639ec970b6d0941aafe70 against the live base a599a03f36cdb33d48123d53dce8887e3db6c7c9
(origin/main). Commits: a5877b824 (baseline: goldens, golden spec, 24-panel count seed, red evidence) then 81c20005d
(the resolver change). Backend-only diff, so the frontend gates and Phase 3 do not apply.

### Phase 1: Spec Review — PASS

- AC1 (fixed statement count, failable): PASS. `PanelListStatementCountSpec` pins priv=8 for 12 panels AND for 24 panels,
  and asserts the two are equal. My run printed `12 output panels: app=0 priv=8` and `24 output panels: app=0 priv=8`.
  Base was 34 / 58 (evidence-1-4). It can still fail: my own mutation (see Phase 2) turned it red.
- AC2 (access unchanged on an RLS-enforcing harness): PASS. `PanelListGoldenSpec` runs on `TwoUserRlsApiFixture`. Its first
  test asserts from `pg_roles` that `helio_app_test` is rolbypassrls=false and rolsuper=false, and that `helio_privileged` is
  rolbypassrls=true. It passed in my run. Callers covered:
  - owner A
  - creator and `editor` grantee B. B's body also covers the non-creator editor view, on A's panels
  - `viewer` grantee C
  - share token
  - anonymous on a private dashboard (404) and on a public one (200)
  - a signed-in stranger on a private dashboard and on a public one (both 404)
  - the revoked creator (HEL-1863, 404), with B's three Outputs `removed` for the owner, the viewer and the share caller
- AC3 (byte-identical bodies): PASS, independently verified. I checked out the baseline commit a5877b824 in a throwaway
  detached worktree. Its resolver is identical to origin/main's (`git diff --quiet a599a03f3 a5877b824 -- backend/src/main`).
  `PanelListGoldenSpec` passed there (8/8). It also passes at HEAD, and the goldens did not change between the two commits.
  The base resolver and the batched resolver therefore produce the same status and bytes for all 15 caller/world
  combinations.
- How the goldens compare: the comparison is a raw string comparison with no normalisation. `fetch` returns
  `responseAs[String]` (the raw entity), and `assertGolden` compares `s"$status\n$body"` against `Files.readString` with
  `shouldBe`.
- Non-vacuity checks in the spec: dataAsOf is non-null for two pipelines with different `last_run_at` values, and null for a
  live Output whose pipeline never ran. A dropdown is orphaned (`ghost`) and another is not (`team`). outputKind is checked
  per kind and is absent on the text panel. `dashboardBackground.canvas` is present.
- Missing goldens: a missing golden is written and then fails the last test, so it cannot pass silently.
- Deviation 1: no unbound Output panel can be seeded. Verified: V94 adds
  `CHECK (kind IS DISTINCT FROM 'output' OR output_id IS NOT NULL)` and no later migration names the constraint. The design
  D6 requirement is unsatisfiable. The `outputId = None` branches are kept and are unreachable from stored data.
- Deviation 2: the dropdown residual measured 0. Verified in `OutputControlsValidator.controlEligible`.
  `seedPipelineWithOutput` stores an Output with an empty schema, so `output.schema.find` gives `None` and the code rejects
  before it reads anything.
  - A dropdown on a column that IS in the schema makes one `eqInEligibleColumn` read per control. The golden world has two
    such controls (`team-ctl` on PnTableB and on PnOwnA), but no spec counts them.
  - That read sits outside the AC (the AC covers Output and pipeline reads), is listed as a Non-goal, and this PR does not
    change it. The executor says it was not measured, which is accurate.
- Task items all checked and match the diff. No scope creep. No API, schema or route change. No migration.
- CONSTRAINTS in workflow-state.md: empty list, nothing to honor.

### Phase 2: Code Review — PASS

Gates I ran myself in WORKTREE_PATH (every sbt run used `nice -n 19 sbt -J-Xmx3g`, with DATABASE_URL/DB_USER for the lane DB
exported in the same command):

| Specs                                                                                                                                                                                                                                                                                                                                                | Result          |
| ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------- |
| 14 related specs: PanelListGolden, PanelListStatementCount, PanelListOutputKind, PanelListUndecodableKind, PanelOutputAccessSeam, PanelOutputStandingRoutes, ShareTokenPublicAccess, PublicDashboardRoutes, DashboardPanelAcl, DashboardBackgroundSeam, PublicRouteOwnerIdLeak(+Api), PublicPathRlsSmoke, ApiRoutesPanelContentAndRetired | 107/107 passed  |
| `com.helio.api.routes.dashboards.*`                                                                                                                                                                                                                                                                                                                  | 309/309 passed  |
| `com.helio.api.routes.panels.*` and `com.helio.services.panels.*`                                                                                                                                                                                                                                                                                    | 499/499 passed  |
| AskAccessStanding, OutputFilteredMetricRoutes, OutputHistory{Payload,}PublicRoutes, OutputHistoryQueryCount, PublicProvenanceRoutes, RlsPolicyGuard                                                                                                                                                                                                 | 182/182 passed  |

Other checks:
- `npm run check:scala-quality`: clean (only pre-existing soft warnings in other files).
- `npm run check:openspec`: clean.
- `npm run format:check`: clean.
- No compiler warnings on the changed files.
- Not run: the full `sbt testFull` (about 1,100 spec files, too much for the 600 s per-run constraint). I ran the shards above
  instead: every package that reaches `PublicPanelListResolver`/`PublicDashboardRoutes`. All test sources compiled. CI runs
  the full suite.

Mutations I ran myself. They ran in a throwaway detached worktree in the lane scratch dir, never in WORKTREE_PATH, and that
worktree has been removed.
- Executor's mutation 2, reproduced: dropping the liveness filter (`case op: OutputPanel => op`) turns exactly one test red:
  `removed id 00000000-0000-0000-0000-000000000021 appears in a statement` (PanelListGoldenSpec:106). Both counts stayed 8,
  which matches the executor's claim that only the id-set assertion catches this mutation.
- My own variant of mutation 1: a per-panel PIPELINE read (`Future.traverse(...)(pipelineRepo.findByIdInternal)`) instead of
  the executor's per-panel Output read. It turns both count tests red: `19 was not equal to 8` and `31 was not equal to 8`.

Code:
- `readBatches` reads the Output ids of live bound panels with one `OutputRepository.findByIdsInternal`, then their distinct
  pipeline ids with one `PipelineLookupOps.findByIdsInternal`.
  - Both run on the privileged pool (`withSystemContext`), the same pool as the `findByIdInternal` reads they replace.
  - Both skip the statement when their id set is empty.
  - Slick inlines `inSet` as `IN (...)` literals, which is what makes the id-set assertion's SQL-text check valid. This is
    confirmed by the live-id half of that assertion passing.
- Every `None` branch is preserved. Without a pipeline repo, the Output batch is limited to panels with controls, which
  matches the old read set. A failed batch read fails the page, as a failed per-panel read did before. `Future.sequence`
  keeps panel order.
- Files are within budget: resolver 199 lines, PanelListGoldenWorld 156, PanelListGoldenSpec 132, count spec 138.
- Imports: no inline fully-qualified names, no unused imports.
- EXPLAIN evidence (accepted on the record, not re-run): `outputs_pkey` / `pipelines_pkey` index scans with 50 ids on
  20,000-row padded tables. The SQL is the inlined `IN` shape, the same shape the statement log shows.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed.

### Overall: PASS

### Non-blocking Suggestions

- `PublicPanelListResolver.scala:53-57`: the scaladoc of `resolveOrphanedControlIds` still says "mirroring
  `resolveDataAsOf`'s own per-panel async-resolve pattern". That stopped being true here: `resolveDataAsOf` is now a pure,
  synchronous lookup. The comment at `:105-108` ("same async-resolve-then-merge shape") is stale for the same reason.
  Reword both to describe the map-based lookup.
- `PublicPanelListResolver.scala:73-77`: CONTRIBUTING's ACL triad asks every `findByIdInternal`-flavour call site to say why
  bypassing the ACL is safe. The new `readBatches` comment says which ids are read, but not that the caller was already
  admitted for this dashboard by `authorizeResourceWithSharing`. `storedLayoutFor` states that reason (`:181-183`); one
  clause here would match it. The call sites this replaces had no such comment either.
- `evidence-3-4-pool-and-residual.md`: the line "In the production wiring (`TwoUserRlsApiFixture`, ...)" names a test
  fixture as production wiring. The pool claims themselves are correct: both batches use `withSystemContext`.
- design.md D5/D6 still contain the pre-measurement inference ("+ one per dropdown control", "an unbound Output panel").
  The measured values and the V94 deviation are recorded only in tasks.md and the evidence files. A one-line note in
  design.md would keep the planning artifacts consistent with what was built.
- Optional: no spec counts the per-dropdown cardinality read on a column that is in the schema. A count-spec seed whose
  Output schema includes `team` would pin the residual at its true value (one per such control) instead of 0.
