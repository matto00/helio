## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: f9f7820eb9aa34421a9b98f811dc3ac34905c5d3. Review base (resolved live): ebfdefda9a6bd10fc083a7db6588796d21268cbd.
Commits: caf46d510 (goldens on the unchanged resolver) -> 8f76b20b6 (red pins + red stub) -> f9f7820eb (implementation).

### Phase 1: Spec Review — FAIL

Verified as claimed:
- AC1 (constant statements): one batched read per request, none when no key is needed. My run of PanelListStatementCountSpec
  measured priv=9 for 12/4, 24/4 and 24/8 dropdowns, and app=0. The 8-statement empty-schema seeds are unchanged.
- AC2 (4 and 8 pinned equal at 9): the red run was committed (8f76b20b6, evidence-red-1-count.txt, 12 vs 16) before the
  implementation commit. The 8 dropdowns sit on 8 distinct Outputs and pipelines, so dedup cannot hide a regression. Mutation
  M1 (per-control read restored) turned it red at 13/17.
- AC3 (byte-identical bodies): `git diff ebfdefda9...HEAD` touches no file under `hel2081-panel-list-golden/`, and does not
  touch PanelListGoldenSpec or PanelListGoldenWorld. The 15 new goldens were added in caf46d510. caf46d510 has no main-code
  change, and later commits never change those goldens. The new world covers: eligible, over-cap (51), the exactly-50
  boundary, NULL-only, non-Structured, absent column, dedup within a panel and across panels, step/root nodes, and a node with
  no rows. It covers these for owner, creator-editor, viewer, share token, anonymous, stranger and revoked-creator. Both golden
  specs pass on head.
- AC4, pool and context: `distinctValueCountsCapped` runs through `ctx.withSystemContext`, the same as
  `distinctValueCountCapped`. All values are bound: four `text[]` arrays plus the LIMIT. A hostile column name is covered in
  NodeSnapshotCardinalityBatchSpec.
- C1 (standing constraint): PanelListCardinalityKeysSpec asserts the actual keys through a recording NodeSnapshotRepository
  subclass, not by searching SQL text. Honoured.
- D9: the correction is an appended blockquote headed "Correction (2026-12-12, HEL-2091)". The diff of the archived file is
  additions only, and the 38/62 figure is labelled as derived by arithmetic.
- Task checkboxes match the diff. There is no scope creep.

Issue (spec divergence, D1 + Risks):
- Design D1 requires the LATERAL subquery to be "the SAME per-key subquery `distinctValueCountCapped` runs". The Risks section
  states "total work is the same". The implemented subquery folds the three node cases into one `CASE` expression. That stops
  the planner from using the partial node indexes `idx_node_snapshots_keyed_unique` (WHERE node_step_id IS NOT NULL) and
  `idx_node_snapshots_root_unique` (WHERE node_step_id IS NULL). Each key therefore reads every row of its PIPELINE through
  `idx_node_snapshots_pipeline_id` and filters the node out afterwards. The executor's own evidence-explain.txt §4 says the
  plan changed, but its padding gives each key pipeline at most two nodes, which hides the cost.
- I reproduced this in a TEMP table in helio_hel2091 (nothing persisted). The script is
  /home/matt/Development/helio/.concertino/scratch/HEL-2091/eval1/explain-node.sql. Setup: one pipeline with a root node and
  10 step nodes, 10,000 rows each.
  - The old per-key read scanned 10,000 rows through the keyed partial index: 125 buffers, 2.4 ms.
  - The new batch, for that same one key, did an Index Scan on pipeline_id: 110,000 rows read, "Rows Removed by Filter:
    100000", 995 buffers, 10.7 ms.
  - The cost per key now grows with the number of materialized nodes in the pipeline. A dashboard with dropdowns on several
    Outputs of one large pipeline does N times the heap work it did before. The ticket's "no Seq Scan" AC holds literally, but
    the design's "same work" claim does not. CLAUDE.md also says "Optimize for performance by default".

### Phase 2: Code Review — FAIL

Gates, run fresh by me (backend only; there is no frontend diff):
- `nice -n 19 sbt -J-Xmx3g testOnly`, shard 1: PanelListStatementCountSpec, PanelListCardinalityGoldenSpec,
  PanelListGoldenSpec, PanelListCardinalityKeysSpec, NodeSnapshotCardinalityBatchSpec. 5 suites, 24 tests, 0 failed.
- Shard 2: PanelListOutputKindSpec, PanelListUndecodableKindSpec, PanelOutputAccessSeamSpec, PanelOutputStandingRoutesSpec,
  PublicDashboardRoutesSpec, ShareTokenPublicAccessSpec, OutputFilterCapabilitySpec, OutputControlEligibilitySpec,
  ProposalControlsSpec, OutputControlsValidatorWiringSpec, OutputRoutesCapabilitiesSpec, OutputRoutesSortFilterSpec,
  OutputRepositoryRequiredSpec, and com.helio.api.routes.panels.*. 34 suites, 340 tests, 0 failed.
- The full `sbt testFull` was not run here: the lane's 600 s shard constraint (C5) rules it out. CI runs it.
- `npm run check:scala-quality`: clean. No changed file passes ~400 lines. NodeSnapshotRepository went from 346 to 347 lines,
  under the ~400 cap but already over the soft budget of 250, which was pre-existing. The new files are 57–139 lines.
- `npm run check:openspec`: clean.

Code checks:
- DRY and a single decision point: `OutputFilterCapability.cardinalityKey` is the one function that both builds the batch and
  is looked up later. `eqInVerdict` is shared by both paths. `controlEligible` stays the single decision point, and the write
  path still reads per control through `perControlCount`. A missing key fails the page instead of silently classifying it.
  This matches D2.
- The key set equals the old read set exactly. Every dropdown whose column is present and Structured is a key, and those are
  exactly the controls that reach `resolveOperators -> count`. The `nodeSnapshotRepo == null` degrade is preserved.
- The CASE predicate is semantically equivalent to `nodeFilterFragment`'s three cases. The repository spec proves this for
  every case, including both ids NULL, and mutation M2 (root case dropped) turned it red.
- Mutations: M1, M2, M3a/M3b and M4 are recorded with the spec that fails under each. M4 asserts actual keys through the
  recording subclass, which satisfies C1.
- Dedup is not observable by mutation. I accept that: `keys.distinct` only changes the length of a bound array, and the result
  map is keyed, so behaviour is identical with or without it. Pinning it would need parameter capture for an optimisation-only
  property. The executor states this openly instead of writing a vacuous test.
- The EXPLAIN shows no Seq Scan and is of the emitted statement: the text logged by StatementLog with the parameters
  substituted, and the logged text matches what my run printed. It also documents the plan regression described above.
- Performance: see Phase 1. This is the one blocking finding.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**`, `openspec/specs/**` or ApiRoutes change. The response shape is unchanged and proved by goldens.

### Overall: FAIL

### Change Requests

1. `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotCardinalityOps.scala:36-49`: make the
   per-key node predicate indexable, so each key reads only its node's rows, as `distinctValueCountCapped` does.
   - Replace the single `CASE` predicate with a `UNION ALL` of three branches inside the LATERAL. Gate each branch on the
     key's nullness, which Postgres turns into a One-Time Filter:
     - `k.step IS NOT NULL AND s.pipeline_id = k.pid AND s.node_step_id = k.step`
     - `k.step IS NULL AND k.root IS NOT NULL AND s.pipeline_id = k.pid AND s.node_step_id IS NULL AND s.root_id = k.root`
     - `k.step IS NULL AND k.root IS NULL AND s.pipeline_id = k.pid AND s.node_step_id IS NULL`
   - Apply `(data ->> k.col) IS NOT NULL GROUP BY ... LIMIT $capPlusOne` over that union.
   - I checked that this shape is feasible:
     /home/matt/Development/helio/.concertino/scratch/HEL-2091/eval1/explain-union.sql. Each live branch used its partial
     index (`..._node_step_id_row_index` and `..._root_id_row_index`) and the other branches were "never executed".
   - Keep all values bound and keep one constant statement text. NodeSnapshotCardinalityBatchSpec must stay green unchanged.
2. Re-record the D8 EXPLAIN in `evidence-explain.txt` on a padded table that has a MULTI-NODE key pipeline, for example one
   pipeline with a root and at least 5 step nodes of at least 2,000 rows each. It should show a step key and a root key each
   using their partial index, "Rows Removed by Filter" at or near 0 for the node predicate, and no Seq Scan on node_snapshots.
   Correct the §4 parity paragraph to match.
3. Re-run mutation M2 against the new SQL, dropping the root branch or its `root_id = k.root`, and record it red in
   `evidence-mutations.txt`. Also update the shape description in the scaladoc of `distinctValueCountsCapped` (lines 19-25).

### Non-blocking Suggestions

- In the D9 note, "the pin added in this change's follow-up cycle" reads as if it meant HEL-2091. "HEL-2081's follow-up cycle"
  would be unambiguous.
- `PanelListStatementCountSpec.scala:95`: `== 0)"""` is missing a space before the string literal.
