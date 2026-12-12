## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD a599a03f36cdb33d48123d53dce8887e3db6c7c9 (planning artifacts uncommitted in the worktree; no code change yet).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=... branch=task/batch-panel-list-reads/HEL-2081`.
- Read ticket.md, proposal.md, design.md, tasks.md, workflow-state.md and the lane constraints file.
- Live resolver (`backend/src/main/scala/com/helio/api/routes/dashboards/PublicPanelListResolver.scala`, 188 lines):
  the design's description is accurate. `resolveDataAsOf` (l.42-55) does `outputRepo.findByIdInternal` then
  `pipelineRepo.findByIdInternal`; `resolveOrphanedControlIds` (l.62-79) does a second `findByIdInternal` for a panel
  with controls, then `isOrphaned` per control; removed panels short-circuit (l.120); `liveOutputKinds` is the one
  standing statement (l.102); `storedLayoutFor` is one dashboard read (l.173).
- The batch reads exist and decode identically: `OutputRepository.findByIdsInternal` (l.146-148) uses the same
  `rowToDomain` and `withSystemContext` as `findByIdInternal` (l.140-141); `PipelineLookupOps.findByIdsInternal`
  (l.47-51) uses the same `rowToPipeline` and `withSystemContext` as `findByIdInternal` (l.40-43). Both short-circuit on
  an empty id list. So D3 (same privileged pool, same rows, same columns) and D2 (same decoded values, so `dataAsOf` and
  orphan decisions are computed from identical domain objects) hold. A missing id is simply absent, matching the
  per-panel `None` branch.
- Access: admission is upstream (`PublicDashboardRoutes` -> `authorizeResourceWithSharing`); the resolver changes no
  admission input and `ownerView` (l.132) depends only on `access`/`userOpt`/`panel.ownerId`, untouched by batching.
  Response order comes from `paged.items`, so order is preserved.
- Failure semantics: `rowToDomain` throws on an unknown kind (l.44-46). Today any per-panel throw fails the page via
  `Future.sequence`; a batch throw fails the page equally. Production wiring (`ApiRoutesTree.scala:141`) always passes
  `Option(pipelineRepo)`, so every live bound panel is already read today; the batch reads the same id set.
  `PanelListUndecodableKindSpec` overrides only `liveOutputKinds`, so it is unaffected.
- Removed panels: `panels.output_id REFERENCES outputs(id) ON DELETE CASCADE` (V94:344), so "removed" can only mean
  standing-removed (creator lost the dashboard or pipeline editor grant), which the design's seed covers.
- 34 attribution: the count spec (`PanelListStatementCountSpec.scala`) seeds 12 panels, a dropdown on `i % 3 == 0` (4),
  and reports app=0 priv=34. 1+12+12+4+1+4 = 34 is arithmetically plausible, but whether the 4 dropdowns actually reach a
  cardinality read depends on whether `seedPipelineWithOutput`'s schema contains `team` (`controlEligible` returns early
  without a DB read when the column is absent, `OutputControlsValidator.scala:100-101`), and app=0 means panels/ACL
  reads are not where the design assumes. The design correctly marks this as inference and makes attribution by SQL text
  mandatory (task 1.1). Accepted.
- Dropdown residual vs AC: the AC says "reads Outputs and pipelines in a fixed number of statements". The residual
  read is `OutputFilterCapability.eqInEligibleColumn` (node snapshots), reached only for `dropdown` controls whose column
  exists; it is neither an Output nor a pipeline read. The 24-panel / same-dropdown-count second seed is a sound proof of
  the AC as written, provided the residual is stated and raised as follow-up triage, which the design does.
- NOBYPASSRLS harness: `TwoUserRlsApiFixture` creates `helio_app_test ... NOBYPASSRLS` (l.139) and runs the app pool as
  it (l.156); users A/B/C have fixed UUIDs (l.73-75), so owner-view bodies can be deterministic. The fixture's own seed
  helpers use `UUID.randomUUID()` and `now()`, so D6's "fixed UUIDs and timestamps, fix the seed, never normalise" is
  the right rule and is implementable with spec-local seeding. Only three users exist; a stranger needs either a fourth
  user or a second dashboard on which one of A/B/C has no grant (executor's choice; not blocking).

### Verdict: REFUTE

Two required revisions, both to D7 (mutations). Everything else is sound.

### Change Requests

1. **Mutation 2 has no spec that can catch it, and D7 allows that outcome.** Dropping the `liveKinds` filter from the
   batch id set still issues exactly one Output statement and one pipeline statement (count unchanged), and a removed
   panel's body is built without the read maps (l.120, l.136-138), so the golden bodies are unchanged too. No existing
   spec asserts HEL-1863's "nothing about that Output is read". D7's "or show which spec catches it" therefore resolves
   to "none". Revise D7/tasks to add an assertion that kills it: e.g. in the count spec (or golden spec) seed one
   standing-removed panel and assert, from the `StatementLog` SQL text (if Slick's `inSet` inlines the ids) or from a
   recording `OutputRepository`/`PipelineRepository` subclass (the override pattern `PanelListUndecodableKindSpec`
   already uses), that neither batch read's id set contains the removed panel's Output id or its pipeline id. Record
   mutation 2 red against that assertion.
2. **Mutation 3 (flip a golden byte) only proves the comparator compares; it does not prove the golden spec exercises
   the batched path.** Add a resolver-behaviour mutation that the golden spec must catch: e.g. look up the pipeline map
   with the wrong key (every `dataAsOf` becomes `None`), or pass `Set.empty` for orphans. This also requires the golden
   seed to contain at least one live panel with a non-null `dataAsOf` and one with a non-empty `orphanedControlIds`
   (state both explicitly in D6; today D6 implies them but does not require them to be observable in the body).

### Non-blocking notes

- D1's gate "Read the Output batch only when some live panel needs it (a pipeline repo is wired, or the panel has
  controls)" is ambiguous about per-id filtering when `pipelineRepoOpt` is `None` (test-only wiring). Prefer the precise
  rule: ids = live bound panels when a pipeline repo is wired, else live bound panels that have controls. Behaviourally
  identical in production.
- D8: EXPLAIN the SQL text the batch actually emits (take it from the `StatementLog`), since Slick's `inSet` shape
  (`IN (...)` literals) differs from a hand-written `= ANY($1)`.
- Consider an unbound Output panel (`output_id` NULL) in the golden seed; it takes the `outputId = None` branches.
- Mind the ~400-line rule for the new golden spec; the access matrix plus seed can grow quickly.
