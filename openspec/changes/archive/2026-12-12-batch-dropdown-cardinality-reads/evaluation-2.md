## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: cf3d1bd777de402549e5929db42f392c4b2afc31. Review base (resolved live): ebfdefda9a6bd10fc083a7db6588796d21268cbd.
Cycle-2 delta: f9f7820eb..cf3d1bd77, one commit.

### Phase 1: Spec Review — PASS

Issues: none.

- Evaluation-1 CR1 is resolved. The CASE node predicate is replaced by three `UNION ALL` branches, each gated on the key's
  nullness. Each branch uses the plain predicate of one `nodeFilterFragment` case:
  - step: `pipeline_id = k.pid AND node_step_id = k.step`
  - root: `... node_step_id IS NULL AND root_id = k.root`
  - neither: `... node_step_id IS NULL`

  All values are still bound and the statement text is still constant. `NodeSnapshotCardinalityBatchSpec` is unchanged and
  still green. It covers all three node cases, root A vs root B in one pipeline, no rows, nulls only, over the cap, and a
  hostile column name.
- I verified the plan independently. I EXPLAINed the exact committed SQL on a TEMP table in helio_hel2091 (nothing persisted).
  - Setup: one pipeline with a root and 10 step nodes of 10,000 rows each, plus 100,000 padding rows. Script:
    /home/matt/Development/helio/.concertino/scratch/HEL-2091/eval1/explain-cycle2.sql.
  - Step key: an Index Scan on the keyed partial index, reading 10,000 rows (its own node only).
  - Root key: an Index Scan on the root partial index, reading 10,000 rows.
  - Neither-case key: also reads 10,000 rows, through the root partial index.
  - Each branch sits behind its One-Time Filter. There is no "Rows Removed by Filter" line and no Seq Scan.
  - Each key returned the expected count of 5.
  - In cycle 1, the same shape read 110,000 rows and removed 100,000 for one key. The design's "same work per key" now holds.
- D8 (CR2): the EXPLAIN evidence was re-recorded on a key pipeline with several nodes (a root plus 6 steps). It shows the
  partial-index Index Conds and no removal by the node predicate. The cycle-1 plan and its parity paragraph are withdrawn in
  writing, not silently replaced.
- CR3: M2 was re-recorded against the new SQL. Dropping `s.root_id = k.root` from the root branch fails the equivalence test.
  That follows from the spec's root A (3) / root B (1) keys, which become indistinguishable without the predicate. The
  scaladoc now describes the `UNION ALL` shape.
- D9: the archived file still has only additions over the base. The original text is intact; cycle 2 changed only the
  HEL-2091 note's own wording ("HEL-2081's follow-up cycle").
- Everything verified in cycle 1 still holds. The HEL-2081 goldens are untouched. The new goldens are unchanged since
  caf46d510. The 4/8-dropdown pins are equal at 9. The batch runs in system context on the privileged pool. C1 is honoured.

### Phase 2: Code Review — PASS

Gates, run fresh by me on cf3d1bd77 (`nice -n 19 sbt -J-Xmx3g`, lane DB):

- Shard 1: PanelListStatementCountSpec, PanelListCardinalityGoldenSpec, PanelListGoldenSpec, PanelListCardinalityKeysSpec
  and NodeSnapshotCardinalityBatchSpec. 5 suites, 24 tests, 0 failed. Measured priv=9 for 12/4, 24/4 and 24/8 dropdowns,
  app=0.
- Shard 2: PanelListOutputKindSpec, PanelListUndecodableKindSpec, PanelOutputAccessSeamSpec, PanelOutputStandingRoutesSpec,
  PublicDashboardRoutesSpec, ShareTokenPublicAccessSpec, OutputFilterCapabilitySpec, OutputControlEligibilitySpec,
  ProposalControlsSpec, OutputControlsValidatorWiringSpec, OutputRoutesCapabilitiesSpec, OutputRoutesSortFilterSpec,
  OutputRepositoryRequiredSpec and `com.helio.api.routes.panels.*`. 34 suites, 340 tests, 0 failed.
- `check:scala-quality` is clean and `check:openspec` is clean.
- I did not run the full `sbt testFull`, because of the lane's 600 s shard constraint (C5). CI runs it.

Code checks:
- `NodeSnapshotCardinalityOps.scala` is 67 lines.
- The `PanelListStatementCountSpec.scala:95` spacing nit is fixed.
- No new issues.

### Phase 3: UI Review — N/A

There is no change under `frontend/**`, `schemas/**`, `openspec/specs/**` or ApiRoutes.

### Overall: PASS

### Non-blocking Suggestions

- For the "neither" case (step and root both NULL), the root partial index is used with only its `pipeline_id` prefix. That
  matches the old read, and the case cannot be stored anyway (CHECK constraint, V98). No action needed.
