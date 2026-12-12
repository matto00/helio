## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD ebfdefda9a6bd10fc083a7db6588796d21268cbd (planning only, no code yet).

### What I verified (with evidence)

- **Baseline claims hold.** `PublicPanelListResolver.resolveOrphanedControlIds` (PublicPanelListResolver.scala ~58-71) does
  `Future.traverse(controls)(isOrphaned)`. `OutputControlsValidator.controlEligible` -> `resolveOperators` ->
  `OutputFilterCapability.eqInEligibleColumn` -> `NodeSnapshotRepository.distinctValueCountCapped` (NodeSnapshotRepository.scala
  296-308), which runs `ctx.withSystemContext` with `capPlusOne = MaxDropdownCardinality + 1 = 51` and `nodeFilterFragment`'s
  three cases (lines 194-199). That matches design.md Context and D1.
- **Count claims hold.** `PanelListStatementCountSpec` pins 8 (no dropdown read) and 12 at 12 and 24 panels with 4 present-column
  dropdowns. The class comment breaks the 8 down. "9 with any key" follows from one added statement.
- **Byte-identity risk from set ordering does not apply.** `OutputPanelConfig.responseJson` (OutputPanel.scala ~151) emits
  `orphaned` as membership in the set, in control order. The order the batch builds the set in cannot change bytes.
- **Count source split.** Only `dropdown` on a present Structured column reads. A missing column, an undecodable type, a Content
  type and the `nodeSnapshotRepo == null` degrade all decide without a read. D2 keeps all of these by reusing the same predicates.
- **A batch row for every key.** A LATERAL `count(*)` with no GROUP BY returns one row per key, 0 for no rows. So D2's
  "missing key is unreachable" holds if the shape is as described. The equivalence spec in D1 tests the no-rows case.
- **Indexes for D8.** `idx_node_snapshots_pipeline_id` (V94:298) and `idx_node_snapshots_root_unique (pipeline_id, root_id,
  row_index)` (V98:232) exist, so an index scan per key is plausible.
- **D9 premise.** In the archived `evidence-3-4-pool-and-residual.md`, lines 24-26 already say MEASURED 12/12, but line 31 still
  says "was not measured at scale". 38/62 is base 34/58 (evidence-1-4-count-red-base.txt) plus 4, derived by arithmetic, and
  D9 labels it that way. The correction is appended and dated, not a rewrite.
- **AC coverage.** AC1 is covered by D1/D3, AC2 by D6 and D7.1, AC3 by D5 (new goldens, HEL-2081 goldens untouched), AC4 by D4
  and D8. No scope drift. No contract delta is needed, since no response field changes.

### Verdict: REFUTE

Two plan defects would let evidence look like proof without being proof. Both are cheap to fix in the artifacts.

### Change Requests

1. **D7 mutation 4 can pass without testing the new batch.**
   - The test harness records SQL text only. `CountingDataSource.scala:45` takes the text from
     `prepareStatement`/`execute*`. No bound parameter is recorded.
   - HEL-2081's id-set test (`PanelListGoldenSpec`, "read nothing about a removed panel's Output") works only because
     `findByIdsInternal` uses Slick `inSet`, which puts ids into the SQL text as literals.
   - D1 requires the new batch to bind every id. So a removed pipeline id fed into the batch never shows up in any statement
     text, and a text-based assertion stays green against mutation 4.
   - Keys built from the `outputs` map returned by `readBatches` already contain only live panels. A mutation that also drops
     liveness in `readBatches` is caught by the existing text test on the Outputs batch, not by anything about the new read.

   Revise D7.4 to state all of the following:
   - (a) Keys are derived only from Outputs in `readBatches`' map, so liveness is inherited structurally.
   - (b) The mutation must put a removed panel's key into the cardinality batch while the Outputs and pipelines batches stay
     unchanged. One way: build keys from `paged.items` and look Outputs up by an extra read, or otherwise bypass `isRemoved`.
   - (c) The assertion must look at the batch's actual keys, through a recording `NodeSnapshotRepository` subclass or
     parameter capture added to the test DataSource. It must never use `texts.exists(_.contains(id))`.

   If no mutation can be isolated that way, D7.4 should say so and argue the structural guarantee instead.

2. **D8 cannot get bound values from `StatementLog`.**
   - D8 says to EXPLAIN "the exact SQL the batch emits (from `StatementLog`, with its bound values)". `StatementLog`/`Observed`
     holds SQL text only, with `?` placeholders.
   - Revise D8 to say where the values come from: the seeded keys, substituted into the logged text. Also require the plan
     evidence to record the substituted statement, so the EXPLAIN is shown to be of the emitted SQL and not a hand-written
     look-alike.

### Non-blocking notes

- D1 leaves the shape open (`unnest` of bound arrays or a bound `VALUES` list). Slick's `sql` interpolator has no array
  `SetParameter` out of the box. `VALUES` built from concatenated `SQLActionBuilder`s needs explicit casts for NULL step/root ids,
  for example `CAST(? AS text)`. The executor should record which shape it used and why, as D1 already asks.
- D5: the golden world truncates `node_snapshots` (PanelListGoldenWorld.scala:104). The new seed for the > 50 distinct case must
  insert its rows after that truncate.
- D6: two Outputs on the same node and column legitimately share one key. Make sure the 8-dropdown seed uses distinct pipelines
  or columns, as D6 already notes.
