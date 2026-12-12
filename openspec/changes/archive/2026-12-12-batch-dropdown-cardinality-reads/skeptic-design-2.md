## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD ebfdefda9a6bd10fc083a7db6588796d21268cbd (planning only, no code yet). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Round-1 CR1 (D7.4) addressed.** design.md D7.4 now states (a) keys derive only from `readBatches`' Output map, (b) the
  mutation injects a removed panel's key while the Outputs and pipelines batches stay unchanged, and (c) the assertion reads
  the ACTUAL keys through a recording `NodeSnapshotRepository` subclass or bound-parameter capture, never SQL text search,
  with an explicit fallback to a structural argument if no mutation can be isolated. tasks.md carries it as standing
  constraint [C1] and in 3.2. Feasibility: `NodeSnapshotRepository` is a non-final `class`
  (NodeSnapshotRepository.scala:88), and `PanelListUndecodableKindSpec.scala:64` already uses the anonymous-subclass
  override pattern (on `OutputRepository.liveOutputKinds`), so a recording subclass works.
- **Round-1 CR2 (D8) addressed.** D8 now says `StatementLog` holds `?` text only, takes the bound values from the seeded keys
  substituted in placeholder order, and requires the evidence to record the logged text, key list and substituted statement.
- **Baseline re-derived from live code.** `PublicPanelListResolver.resolveOrphanedControlIds` (lines 58-71) does
  `Future.traverse(controls)(isOrphaned)` only for live panels with a resolved Output. Removed panels skip it (line ~141).
  `OutputControlsValidator.controlEligible` -> `resolveOperators` -> `OutputFilterCapability.eqInEligibleColumn`
  (OutputFilterCapability.scala:144-163) reads only for a Structured-category present column, with cap
  `MaxDropdownCardinality + 1` (51), and `cardinalityEligible(count) = count <= 50` (line 68). The `nodeSnapshotRepo == null`
  degrade is in `controlEligible`. `nodeFilterFragment` has the three cases D1 restates (NodeSnapshotRepository.scala:194-199).
  D1-D3 describe this accurately.
- **Failure semantics preserved.** Today a failed per-control read fails the `Future.traverse` and the page. D2's "missing
  key fails the page, never silently classify" matches that.
- **Count spec structure.** `PanelListStatementCountSpec` (159 lines) pins `app` and `priv` separately (lines 129-156), so the
  new 9-statement pin also proves AC4's same-pool clause (priv +1, app unchanged at 0).
- **Golden harness facts.** `PanelListGoldenWorld.scala:104` truncates `node_snapshots`. D5 now requires the new seed rows
  after that truncate. The HEL-2081 golden files exist under `backend/src/test/resources/hel2081-panel-list-golden/` and D5
  forbids editing them. D5's > 50-distinct seed is what makes D7.3 (wrong cap or inverted eligibility) able to turn red.
- **File budgets.** NodeSnapshotRepository is 346 lines, OutputControlsValidator 139, GoldenSpec 132, CountSpec 159. D1
  puts the new method in a new file or trait, and D5 allows a support-file split. Nothing is planned past ~400 lines.
- **D9 premise.** Archived `evidence-3-4-pool-and-residual.md` still contains "was not measured at scale in this change"
  after a MEASURED 12/12 paragraph. A dated, appended correction is the right shape, and D9 parks if the hygiene hook refuses.
- **AC coverage.** AC1 -> D1/D3. AC2 -> D6 + D7.1. AC3 -> D5 (new goldens; HEL-2081 goldens untouched and in 3.1). AC4 ->
  D4 (pool/context) + D8 (EXPLAIN). No uncovered AC, no scope drift, and no contract delta is needed (no response field change).

### Verdict: CONFIRM

### Non-blocking notes

- D1 leaves the SQL shape (unnest vs bound VALUES) to the executor, which must record the choice. That is an acceptable
  deferral because the equivalence spec pins behaviour across all three node cases, the no-rows case, the null-only case and
  the over-cap case.
- D7.3 is red only if the golden seed's over-cap column has at least 51 distinct non-null values. With `capPlusOne = 50` a
  column of exactly 51 values returns 50 -> eligible -> not orphaned. The executor should make sure the seed meets this.
- The D6 red claim "12 vs 16" assumes 4 and 8 distinct keys on present Structured columns, so dedup must not collapse
  them. D6 already asks the executor to state how.
