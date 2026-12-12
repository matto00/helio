## Context

After HEL-2081, `PublicPanelListResolver.panelList` (the one read path of `GET /api/dashboards/:id/panels` for every
caller: owner, grantees, share token, anonymous public) makes 8 statements plus, per dropdown control whose column is in
the Output's schema with a Structured-category type, one `NodeSnapshotRepository.distinctValueCountCapped` read
(`OutputControlsValidator.isOrphaned` -> `controlEligible` -> `resolveOperators` ->
`OutputFilterCapability.eqInEligibleColumn`). That read is `ctx.withSystemContext` (privileged pool, system context),
`SELECT count(*) FROM (SELECT 1 FROM node_snapshots WHERE pipeline_id = ? <nodeFilterFragment> AND (data ->> ?) IS NOT
NULL GROUP BY (data ->> ?) LIMIT 51) t`, and the result feeds `cardinalityEligible(count)` (<= 50).

Write-time validation (`OutputControlsValidator.reject`) uses the same `controlEligible`; it is not in scope.

## Goals / Non-Goals

**Goals:** every dropdown cardinality read of one panel-list request in ONE statement (zero when none is needed);
identical bodies for every caller; same pool and same database context as the per-control read.

**Non-Goals:** batching write-time validation; changing the cap, admission, the HEL-1863 standing predicate, or any
response field; indexing `data ->> column`.

## Decisions

**D1. One batch read, keyed by (node, column).** New repository method (new file, e.g.
`NodeSnapshotCardinalityOps.scala` or a trait mixed into `NodeSnapshotRepository`, which is 346 lines and must not pass
~400): `distinctValueCountsCapped(keys: Vector[CardinalityKey], capPlusOne: Int): Future[Map[CardinalityKey, Int]]` where
`CardinalityKey(pipelineId, nodeStepId: Option[String], explicitRootId: Option[String], column)`. Keys are de-duplicated
before the query. Empty key set: no statement, empty map. One statement, run through `ctx.withSystemContext` exactly like
`distinctValueCountCapped` (same pool, same system context). Shape: a key list (bound parameters only: either `unnest` of
bound arrays `WITH ORDINALITY`, or a `VALUES` list built from bound parameters) joined `LATERAL` to the SAME per-key
subquery `distinctValueCountCapped` runs, with the node predicate expressed per key with the identical three-case meaning
of `nodeFilterFragment` (step id set: `node_step_id = k.step`; else root id set: `node_step_id IS NULL AND root_id =
k.root`; else `node_step_id IS NULL`). Column names and ids are always bound, never interpolated into SQL text (HEL-1188
D6). The executor states which shape it used and why, and proves the three node cases each return the same count as
`distinctValueCountCapped` (a repository spec comparing both methods on seeded rows for each case, including a node with
no rows -> 0, a column with nulls only -> 0, and a column over the cap -> 51).

**D2. One eligibility decision, two count sources.** `OutputControlsValidator` keeps `controlEligible` as the single
decision point; the eq/in input becomes a parameter (a count lookup) instead of being hard-wired to the DB read. The
write path (`reject`) keeps today's per-control read (unchanged behaviour). A new read-time entry point (e.g.
`cardinalityKeysFor(output, controls)` + `isOrphanedWith(output, control, counts)`) uses the SAME
`OutputFilterCapability` predicates: which column/type needs a count (`Structured` category, column present in schema)
and `cardinalityEligible(count)`. The "which key does this control need" function is the one used both to build the batch
and to look it up, so a missing key is unreachable; if one is missing anyway, fail the page (like a failed read), never
silently classify. The `nodeSnapshotRepo == null` degrade (dropdown treated eligible, no read) is preserved.

**D3. Resolver flow.** In `panelList`, after `readBatches`, collect the keys of every dropdown control of every LIVE
bound panel whose Output resolved (removed panels and unresolved Outputs contribute none, as today they get no orphan
computation), issue ONE batch read, then compute `orphanedControlIds` per panel purely from the map. Statement count:
8 when no key, 9 otherwise, whatever the number of dropdowns or panels.

**D4. Pool and context.** The batch runs on the privileged pool in system context: the same pool and context as the
per-control read it replaces. Safety argument unchanged: the caller was admitted for this dashboard, keys come only from
that dashboard's live panels' Outputs (already standing-filtered), and only a count crosses into the response, as a
boolean `orphanedControlIds` membership, identical for every caller. A grantee, share-token viewer or anonymous caller
gets exactly the orphan set they get today (proved by goldens, D5). No new data reaches any caller.

**D5. Byte-identical bodies, proved before the change.** The HEL-2081 goldens under
`backend/src/test/resources/hel2081-panel-list-golden/` are NOT edited. Before any resolver change, the executor
verifies which dropdown outcomes they already cover (the `team-ctl` false / `ghost-ctl` true case) and ADDS a golden
seed (new golden files, new directory or new prefix; spec kept under ~400 lines, split into a support file if needed) on
the same NOBYPASSRLS harness covering: an eligible present-column dropdown (<= 50 distinct), an ineligible one (> 50
distinct -> orphaned), a dropdown on a present non-Structured column, two dropdowns on the same Output and column (dedup),
dropdowns on Outputs of a step node, a root node and a no-step/no-root node, a present column with no snapshot rows, and
for every caller of the HEL-2081 matrix (owner, creator/editor, viewer grantee, share token, anonymous public, stranger).
The golden world truncates `node_snapshots` during setup (`PanelListGoldenWorld`): the new seed's snapshot rows (incl. the
> 50 distinct case) are inserted after that truncate. Shape note for D1: Slick's `sql` interpolator has no array
`SetParameter` by default; a bound `VALUES` list needs explicit casts for NULL step/root ids (e.g. `CAST(? AS text)`).
Goldens generated on the unchanged resolver and committed with a green run transcript before the code change.

**D6. Statement count pin.** `PanelListStatementCountSpec` gains seeds with 4 and 8 present-column dropdowns (on
DISTINCT columns or Outputs so dedup cannot make 8 look like 4; the executor states how). Red first: on the current code
the 4/8 counts differ (12 vs 16): record the red run as .txt and commit it before the change. After: both pinned at the
measured value (expected 9) and asserted equal; the existing 12/24-panel present-column test is updated to the new
measured value (that pin changing is the point of the ticket, not a golden). Class comment records base and head counts.

**D7. Mutations, each red against a named spec, recorded as .txt:**
1. Restore the per-control read in the resolver (call `isOrphaned` per control): count spec red.
2. Drop dedup or the node predicate's root/no-step case in the batch SQL: repository equivalence spec red.
3. Use a wrong cap (e.g. `capPlusOne` = 50) or invert `cardinalityEligible` use in the read-time path: golden spec red.
4. Liveness of the batch keys. (a) Keys are derived ONLY from Outputs in `readBatches`' returned map, so liveness is
   inherited structurally from HEL-2081's standing filter. (b) The mutation puts a removed panel's key into the
   cardinality batch while the Outputs and pipelines batches stay unchanged (e.g. build keys from `paged.items`, looking a
   removed panel's Output up by an extra read, or otherwise bypassing `isRemoved`). (c) The assertion inspects the batch's
   ACTUAL keys, through a recording `NodeSnapshotRepository` subclass (the override pattern `PanelListUndecodableKindSpec`
   uses) or bound-parameter capture added to the test DataSource; never `texts.exists(_.contains(id))`, because the batch
   binds every id and the SQL text never contains them. If no such mutation can be isolated, the executor says so in
   evidence and argues the structural guarantee instead.
5. Non-mutation context: the cardinality key set seen by the recording subclass contains exactly the expected keys of
   the seed's live present-column dropdowns (deduped).

**D8. EXPLAIN.** `EXPLAIN (ANALYZE, BUFFERS)` of the exact SQL the batch emits: the statement text is taken from
`StatementLog` (which holds text with `?` placeholders only), and the bound values are the seeded keys, substituted into
that logged text in placeholder order. The evidence records the logged text, the key list, and the substituted statement
that was EXPLAINed, so the plan is shown to be of the emitted SQL and not a hand-written look-alike. With >= 8 keys against a `node_snapshots` padded to a realistic size (e.g. 200k+ rows across many pipelines,
ANALYZEd) in the lane DB. Expect index scans on `node_snapshots` (`idx_node_snapshots_pipeline_id` or a unique node
index), no `Seq Scan on node_snapshots`. Plan recorded in the change dir; padding rows removed afterwards by exact
pipeline ids (lane-private DB).

**D9. Archived evidence correction.** Append, directly after the stale paragraph in
`openspec/changes/archive/2026-12-11-batch-panel-list-reads/evidence-3-4-pool-and-residual.md`, a note headed
`Correction (2026-12-12, HEL-2091)` stating: the residual WAS measured (12/12 at 12/24 panels with 4 present-column
dropdowns, the pin added in HEL-2081's follow-up cycle), the pre-HEL-2081 figure 38/62 (base 34/58 plus 4: derived by
arithmetic unless the executor re-measures it, and labelled accordingly), and that HEL-2091 batches it to the new
measured count. The original text is not altered. If the OpenSpec hygiene hook refuses edits to an archived change, park
and report; do not work around it.

## Risks / Trade-offs

- One statement means the per-key aggregations run sequentially inside Postgres instead of concurrently on pool
  connections; total work is the same, one connection is held instead of N.
- Key count is bounded by the panel page limit times controls per panel; no unbounded list.

## Planner Notes

- Self-approved: new repository method (needed; no existing batch count read).
- Fix-in-PR: no file this PR creates or grows may pass ~400 lines.
