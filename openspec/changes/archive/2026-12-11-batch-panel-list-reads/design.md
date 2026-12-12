## Context

`PublicPanelListResolver.panelList` (188 lines) is the one panel-read path for every caller of
`GET /api/dashboards/:id/panels` (owner, grantees, share token, anonymous public). Admission happens upstream in
`PublicDashboardRoutes` (`authorizeResourceWithSharing`); the resolver then runs:

1. `panelRepo.findAllByDashboardId` (app pool, `accessAlreadyGranted = true`).
2. `outputRepo.liveOutputKinds` (HEL-1863/HEL-2048 standing statement, privileged pool, one statement).
3. Per live Output panel: `resolveDataAsOf` (`outputRepo.findByIdInternal` + `pipelineRepo.findByIdInternal`) and, for
   a panel with controls, `resolveOrphanedControlIds` (a second `outputRepo.findByIdInternal`, then per control
   `OutputControlsValidator.isOrphaned`, which for a `dropdown` makes one cardinality read).
4. `storedLayoutFor` (`dashboardRepo.findByIdInternal`, privileged, one statement).

The spec's seed (12 panels, dropdown on i % 3 == 0, so 4 dropdowns) suggested 34 = 1 + 12 + 12 + 4 + 1 + 4. MEASURED
(evidence-1-1, by SQL text on main a599a03f3): 34 = 4 (admission, panel count, panel page) + 1 (standing) + 12 `outputs(row)` +
12 `pipelines(row)` (`dataAsOf`) + 4 `outputs(row)` (panels with controls) + 1 (dashboard layout row). The 4 extra were the
controls panels' second Output read, not dropdown cardinality reads (the seed's Outputs have an empty schema).

Both batch reads already exist: `OutputRepository.findByIdsInternal(ids: Vector[String])` and
`PipelineLookupOps.findByIdsInternal(ids: Vector[PipelineId])`, privileged (`withSystemContext`) `id IN (...)` reads
added by HEL-1786 for the panel-status route.

## Goals / Non-Goals

**Goals:** Output and pipeline reads in a fixed number of statements; identical bodies and access for every caller.

**Non-Goals:** batching dropdown cardinality reads; changing admission, the standing predicate, or any field.

## Decisions

**D1. Three-step batch after the standing statement.** From `liveKinds` (the standing result), collect the distinct
Output ids of live bound panels only. Read them with ONE `outputRepo.findByIdsInternal`, then the distinct
`output.node.pipelineId`s with ONE `pipelineRepo.findByIdsInternal`. A removed panel's Output id never enters either
read (keeps HEL-1863's "nothing about that Output is read"). Skip each batch when its id set is empty, and skip the
pipeline batch when `pipelineRepoOpt` is `None` (as today: `dataAsOf` is `None` then). Output batch id set, precisely:
the live bound panels' Output ids when a pipeline repo is wired; otherwise only those of live bound panels that have
controls (matching today's per-panel read set exactly; production always wires the pipeline repo).
Alternative rejected: one JOIN statement returning output+pipeline columns: needs a new repository method and row
decoding duplicated from both repos; two existing, tested reads are cheaper to trust.

**D2. Per-panel logic becomes pure over the maps.** `resolveDataAsOf` and `resolveOrphanedControlIds` take the
resolved `Map[String, Output]` / `Map[String, Pipeline]` instead of reading. Every `None` branch is preserved: an Output
live in the standing statement but absent from the batch (deleted in between) gives `dataAsOf = None` and
`Set.empty` orphans, as the per-panel `findByIdInternal` returning `None` did. `isOrphaned` is still called per control,
unchanged.

**D3. Pool.** Both batch reads run on the privileged pool (system context), the same pool as the reads they replace.
Justification unchanged from `findByIdInternal`: the caller was admitted for this dashboard, and the ids are that
dashboard's panels' bound Outputs already filtered by the standing predicate. A share-token or anonymous caller has no
user for RLS to key on. No new privileged read surface: same rows, same columns, fewer statements.

**D4. Error behaviour.** Today a failed per-panel read fails the page (`Future.sequence`). A failed batch read fails
the page too. No new catch.

**D5. Statement count.** New priv count = standing + Output batch + pipeline batch + dashboard row + one per dropdown
control (residual, Non-goal). The spec pins the measured value for the 12-panel seed AND a second seed with more Output
panels (e.g. 24) and the SAME number of dropdown controls, which must give the identical count: that is the "fixed
whatever the number of panels" proof. The app-pool count stays pinned. The class comment records base and head counts.
MEASURED: base 34 (12 panels) and 58 (24 panels); head 8 and 8 (admission 2, panel count and page 2, standing, Outputs batch,
pipelines batch, dashboard row). Residual: exactly one cardinality read per dropdown on a column present in the Output's
schema, measured 8 + 4 = 12 at both 12 and 24 panels with 4 dropdowns (zero when the column is absent from the schema).

**D6. Golden bodies, captured before the code change.** A new spec seeds a deterministic dashboard (fixed UUIDs and
timestamps, a `canvas` background, a pipeline with a fixed `last_run_at`, a live panel per kind, a panel with a
dropdown on an orphaned column, a removed panel, a revoked-creator panel per HEL-1863, a non-Output panel) on the
NOBYPASSRLS harness (`PanelOutputStandingFixture` / its role setup; the executor verifies it really runs as a
NOBYPASSRLS role and says so). It calls the route as owner, creator, viewer grantee, editor grantee, share token,
anonymous (public dashboard) and stranger (private dashboard), and compares each status + exact body string with a
committed golden file under `backend/src/test/resources/hel2081-panel-list-golden/`. The goldens are generated by
running this spec on the unchanged resolver and committed BEFORE the resolver change (red-first evidence: the spec
fails when a golden byte is altered). If any body field is non-deterministic, fix the seed, never normalise the body.
The seed MUST make the batched path observable in the bodies: at least one live panel with a non-null `dataAsOf`
(its pipeline has a fixed `last_run_at`), at least one live panel with a non-empty `orphanedControlIds`. (An unbound Output
panel, `output_id` NULL, was asked for here but cannot be seeded: migration V94's `panels_output_kind_requires_output_id`
forbids `kind = 'output'` with a NULL `output_id`, so the resolver's `None` branches are unreachable from stored data.) A stranger is a fourth fixed-id user (or a user with no grant on a private dashboard).
Keep the spec under ~400 lines (split seed helpers into a test-support file if needed).

**D7. Failability.** Every mutation must be killed by a NAMED spec; "no spec catches it" is a design failure.
- Mutation 1: reintroduce a per-panel `findByIdInternal` in the resolver: count spec red (both seeds differ).
- Mutation 2: drop the liveness filter from the batch id set (reads a removed panel's Output). Count and bodies stay the
  same, so add an id-set assertion: the seed includes a standing-removed panel, and a spec asserts neither batch read's
  id set contains that panel's Output id nor its pipeline id, from the `StatementLog` SQL text if Slick's `inSet`
  inlines the ids, else from a recording `OutputRepository`/`PipelineRepository` subclass (the override pattern
  `PanelListUndecodableKindSpec` uses). Mutation 2 red against that assertion.
- Mutation 3: a resolver-behaviour mutation the golden spec must catch: look up the pipeline map with the wrong key
  (every `dataAsOf` becomes `None`), and separately pass `Set.empty` for orphans. Both golden spec red.
- Mutation 4: flip one byte in a golden file: golden spec red (proves the comparator compares).
Each run recorded as `.txt` and committed.

**D8. EXPLAIN.** EXPLAIN the SQL text the batch actually emits (taken from the `StatementLog`, since Slick's `inSet`
emits `IN (...)` literals, not `= ANY($1)`). Capture `EXPLAIN (ANALYZE, BUFFERS)` of both batch statements with ~50 ids against tables padded to
a realistic size (e.g. 10k+ outputs and pipelines in the lane DB, ANALYZEd). Expect index scans on the primary keys; on a
tiny table a seq scan is the planner's correct choice and is not evidence, so the padding is required. Evidence in the
change dir.

## Risks / Trade-offs

- `IN (...)` list size is bounded by the page limit of `findAllByDashboardId`; no unbounded list.
- Sequential dependency (outputs then pipelines) replaces concurrent per-panel futures: latency is 2 round trips
  instead of N concurrent ones; fewer pool connections held.

## Planner Notes

- Self-approved: no new repository method; reuse HEL-1786 batch reads.
- Self-approved: dropdown cardinality reads left per control (Non-goal), raised as a follow-up triage if measured
  significant.
- Fix-in-PR: no file this PR touches may grow past ~400 lines; split any that would.
