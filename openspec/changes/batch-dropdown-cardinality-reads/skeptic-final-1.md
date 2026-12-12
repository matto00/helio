## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 111ddb588171e135704becaeb74fa0748da5af37 (a merge of origin/main onto cf3d1bd77). Diff base was resolved live with
`resolve-review-base.sh`: 840d58e907c3734102f678c5179d5c87be8eb4c7.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed READY, and the branch is `task/batch-dropdown-cardinality-reads/HEL-2091`.
- **Diff scope** (`git diff --name-status BASE...HEAD`):
  - 5 main files: the resolver, the new `NodeSnapshotCardinalityOps.scala` (67 lines), the repository mixin line,
    `OutputControlsValidator` and `OutputFilterCapability`.
  - New tests and the new golden directory `hel2091-dropdown-cardinality-golden/`, the count spec, and the archived evidence
    note.
  - The diff touches nothing in `hel2081-panel-list-golden/`, `PanelListGoldenSpec.scala` or `PanelListGoldenWorld.scala`.
  - The new goldens are byte-unchanged since caf46d510, the baseline commit made before the code change
    (`git diff --stat caf46d510 HEAD -- backend/src/test/resources/` lists only main's unrelated assistant golden).
- **AC1, a constant number of statements**:
  - `PublicPanelListResolver.panelList` now calls `readCardinalityCounts(livePanels, outputs)` once, after `readBatches`.
  - That call makes ONE `distinctValueCountsCapped` call, and none when there are no keys (`cardinalityCounts` returns early).
  - Orphan classification then runs purely from the map through `isOrphanedWith`.
  - The SQL binds four `text[]` arrays, `unnest ... WITH ORDINALITY`, then a `LATERAL` per-key subquery. The statement text is
    the same whatever the key count.
- **Semantic equivalence with the per-control read**:
  - Original `nodeFilterFragment` cases:
    - step set: `node_step_id = step`
    - root set: `node_step_id IS NULL AND root_id = root`
    - neither: `node_step_id IS NULL`
  - These map one-for-one to the three `UNION ALL` branches, each gated on the key's nullness, so they are mutually exclusive.
  - The `IS NOT NULL` / `GROUP BY` / `LIMIT capPlusOne` shape is preserved.
  - The cap is `CardinalityCapPlusOne = MaxDropdownCardinality + 1`, the same value as before.
  - Ids and columns are bound, never interpolated.
  - Write path: `reject` still goes through `controlEligible(..., perControlCount)`, so it is unchanged.
  - Both paths share one decision point: `cardinalityKey` and `eqInVerdict`.
  - A key missing from the map fails the future and never misclassifies.
  - The old code also failed the page when a per-control read failed, so failure semantics are unchanged.
- **Same pool and context**: `distinctValueCountsCapped` runs through `ctx.withSystemContext`, the same as
  `distinctValueCountCapped` (`NodeSnapshotRepository.scala:308`). The count spec measures app=0.
- **AC2, 4 and 8 pinned equal**:
  - `PanelListStatementCountSpec` pins 4 and 8 dropdowns at 9, asserts they are equal, and asserts exactly one statement reads
    `node_snapshots`.
  - Each dropdown sits on its own pipeline and Output, so the keys cannot dedup.
  - The red run was committed before the implementation: 8f76b20b6 precedes f9f7820eb. It showed 12 vs 16
    (`evidence-red-1-count.txt`), so the test does catch per-control reads.
  - M1 (restore `isOrphaned`) is recorded red at 13/17.
- **AC3, byte-identical bodies**:
  - I re-ran the specs on HEAD 111ddb588 with the lane DB, under `nice -n 19 sbt -J-Xmx3g`. Shard 1:
    - `PanelListGoldenSpec` (HEL-2081, unedited)
    - `PanelListCardinalityGoldenSpec` (new goldens captured on the unchanged resolver)
    - `PanelListStatementCountSpec`
    - `PanelListCardinalityKeysSpec`
    - `NodeSnapshotCardinalityBatchSpec`
    - Result: 5 suites, 24 tests, 0 failed. The suites executed: the log shows Flyway migrations and the test names.
  - The new world extends the NOBYPASSRLS `PanelListGoldenWorld`.
  - Callers covered: owner, creator-editor, viewer, share token, anonymous, stranger, and a revoked creator.
  - Outcomes covered: over the cap, exactly 50, nulls only, non-Structured, no rows, step node, duplicate key, and a removed panel.
  - A shape test pins the expected orphan flags, so no golden can pass vacuously.
- **Related specs**: my shard 2 covered PanelListOutputKind, PanelListUndecodableKind, PanelOutputAccessSeam,
  ShareTokenPublicAccess, PanelServiceOutputControls, OutputFilterCapability, OutputControlEligibility, PanelOutputStandingRoutes,
  PublicDashboardRoutes, DashboardGranteePanelRoutes, SharedDashboardOutputRoutesRls, OutputControlsValidatorWiring,
  ProposalControls and OutputRoutesCapabilities. Result: 14 suites, 83 tests, 0 failed.
- **C1, key assertions read the actual keys**: `PanelListCardinalityKeysSpec` uses a `Recording extends NodeSnapshotRepository`
  that overrides both `distinctValueCountsCapped` and `distinctValueCountCapped`. It asserts the actual key set, the cap of 51,
  and zero per-control calls. It does no SQL text search.
- **Mutations**: `evidence-mutations.txt` records M1, M2, M3a, M3b and M4 red against the named specs.
  - The red count run and the red repository stub are committed artifacts.
  - Dedup was honestly not mutated (it is invisible to behaviour), with reasons given.
  - I did not re-apply the mutations myself; the role is read-only. The committed red runs and the logic of each assertion
    support them.
- **AC4, EXPLAIN**: `evidence-explain.txt` EXPLAINs the logged `StatementLog` text with its bound values substituted in
  placeholder order.
  - The table was 316k rows and ANALYZEd, with a key pipeline that has several nodes.
  - Step keys use an Index Scan on `idx_node_snapshots_keyed_unique`; root keys use one on `idx_node_snapshots_root_unique`.
  - The branch where both ids are null was never executed.
  - There is no Seq Scan on `node_snapshots` and no "Rows Removed by Filter" line.
  - The cycle-1 CASE plan is explicitly withdrawn.
- **D9 correction**:
  - The archived `evidence-3-4-pool-and-residual.md` change is additions only: an 8-line blockquote headed
    `Correction (2026-12-12, HEL-2091)`, placed directly after the stale paragraph.
  - The original text is intact.
  - The 38/62 figure is labelled as derived by arithmetic, not re-measured.
  - The 12/12 claim matches the "MEASURED (follow-up cycle)" paragraph in the same file.
- **UI**: not applicable. There is no `frontend/` change.

### Verdict: CONFIRM

### Non-blocking notes

- The PR body should state that the archived HEL-2081 evidence received an appended, dated correction, as the driver brief asks.
- `evaluation-2.md` is untracked in the worktree. The orchestrator should commit it with the delivery artifacts.
- I did not run the full `sbt testFull` (lane constraint C5). CI is the full-suite measurement.
