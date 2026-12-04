## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `457c50311659a35fcd2d7a84bd8fd36ef94b9a05` against the live-resolved base
`badce8831758f2b9211bdd6365061102d317ba0b` (`resolve-review-base.sh`, exit 0). Three commits: the red commit
(88f9e4d8f), the implementation (83cc41122) and the evaluation-1 fixes (457c50311). Raw output of every run below is in
the main checkout's `.concertino/scratch/HEL-1951/skeptic-final-*.txt`.

### What I verified (with evidence)

**AC1: an unknown or wrongly typed `chartOptions` key is a 4xx naming the key path. MET.**
- `ChartOptionsRules.scala` (new, 155 lines) holds one table: line {smooth, showPoints, areaFill}, bar {orientation,
  stacking, barGapPct 0-100}, pie {donutHolePct 0-90, showPercentLabels}, scatter {sizeField, colorField}, histogram
  {binCount whole 2-100}.
- I checked it against the frontend readers myself. `ChartTypeOptionsMap` (`panelChart.ts:63-107`) declares exactly
  these keys and types. The editor sliders in `ChartDisplayFields.tsx:207-226` use the ranges 0-100 and 0-90. No
  backend `main` code reads `chartOptions`.
- `OutputConfigValidation.validate` calls the rules in place of the old binCount-only check, so every caller inherits
  them.
- I enumerated the writers myself. The only config writers are `OutputRepository.insertInternal(Action)` and
  `updateOwned`, and there is no raw `INSERT`/`UPDATE outputs` in `main`. Their callers are:
  - `OutputService` create (:143) and update (:250)
  - `PipelineCreatePreflight` (:224, run whenever outputs are non-empty)
  - `PatchSetOutputResolvers` (:178) and `PatchSetPreviewPipelineProjection` (:28)
  - `DraftDiff` (:350-351)
  - the three documented restore paths, which use `RestorePriorStored` or the undo `insertInternal`
- No writer bypasses the rules beyond the three documented exemptions.
- `OutputChartOptionsWriteSurfacesSpec` drives the real route tree. Create, PATCH, single-call pipeline create,
  patch-set create and both draft-save cases each answer 400 naming `chartOptions.bar.stacked` and write nothing.
- The patch-set update edit keeps the existing contract: 200 with `edits: []` and a `failure` naming the path. The
  spec and design D4 now state this.

**AC2: the message echoes no free request value. MET.**
- Problems come from a fixed vocabulary, and no `JsValue` is ever interpolated.
- A key is echoed only if it matches `[A-Za-z][A-Za-z0-9_]{0,31}`; any other key prints as `<unknown key>`. At most 10
  problems are listed, then `and N more`.
- The rules spec asserts that a sentinel value never appears in the message, across six value and key positions. The
  route spec does the same through HTTP. Mutation M4 (echo the value) turned 2 tests red.

**AC3: stored Outputs holding such keys keep loading and rendering unchanged. MET.**
- `OutputChartOptionsStoredRowsSpec` inserts a row directly with SQL. On that row, GET, rows, the dashboard panel list
  and a PATCH of `annotation` all succeed, and `chartOptions` is unchanged in both the response and the DB.
- The spec also covers the three D3 PATCH cases (re-send unchanged, change the unknown key, omit it) and a null clear.
- The renderer guard `buildChartOption.unknownChartOptions.test.ts` is labelled GUARD. Mutation M5 showed it can fail.
- The evaluator's before/after panel screenshots persisted under `.concertino/runs/HEL-1951/evidence/...` have the same
  sha256 `b7a978b9…` (I recomputed it). I viewed the image: it is a rendered horizontal bar chart.
- I checked editor round-trips by reading `sanitizeChartOptions` (`outputConfigReaders.ts:45`). It only drops a bad
  stored `binCount` and passes every other key through. The editor therefore re-sends stored unknown keys unchanged,
  and D3 tolerance accepts them.

**AC4: red first, with mutations. MET.**
- Red commit 88f9e4d8f carries the route-spec red run (`evidence-red-routes.txt`) and the live probe
  (`evidence-probe-red.txt`: 201, 200 and 201 on create, PATCH and single-call create).
- `evidence-mutations.txt` records M1 to M6, covering the brief's required mutations: dropping a key from the allowed
  set (M1) and skipping the check on the draft-save path (M2).

**Contracts and the seam.**
- All three request schemas type `chartOptions` per entry and option. `ChartOptionsRulesSpec` asserts they match the
  rules table exactly, and also checks `enums.json`, `editor-full.json` and the `KeysDoc` sentence against it.
- The frontend seam test sets every option through the real controls (comboboxes, checkboxes, sliders and the bins
  spinbutton) and compares the saved PATCH body to `editor-full.json`. It does not seed from the fixture, which
  satisfies tasks.md [C1]. The backend half posts the same file to the real create route and gets 201.
- The helio-mcp `outputsDocs.ts` sentence documents the same shape.

**Gates I re-ran myself (lane DB `helio_hel1951`, sbt `-J-Xmx3g`, nice 19, jest 3 workers):**
- sbt, shard 1:
  - suites: ChartOptionsRulesSpec, OutputChartOptionsWriteSurfacesSpec, OutputChartOptionsStoredRowsSpec,
    OutputConfigValidationSpec, V117DeadOutputConfigKeysMigrationSpec
  - result: 53 passed, 0 failed
- sbt, shard 2: OutputRoutesSpec, 107 passed, 0 failed
- sbt, shard 3:
  - suites: OutputHeatmapHistogramSpec, NodeCapabilitiesParitySpec, LegacyOutputConfigKeysParitySpec,
    LegacyOutputConfigKeysSpec, DashboardApplyProposalConfigSpec
  - result: 19 passed, 0 failed
- frontend `npm ci`, then jest on the seam, guard, outputEditor, ChartDisplayFields and buildChartOption tests: 47
  suites and 755 tests passed.
- frontend typecheck exit 0. ESLint on the two new tests exit 0.
- root jest (helio-mcp, including toolDescriptionCap and HEL-1959's moved-guidance tests): 127 suites and 1288 tests
  passed. helio-mcp typecheck exit 0.
- `npm run check:schemas` is in sync. `prettier --check` on the changed schemas, fixtures and `outputsDocs.ts` passes.

**UI design judgment:** not applicable. The `frontend/**` diff is test files only, with no production UI change, so I
did not start servers.

### Verdict: CONFIRM

### Non-blocking notes
- The two persisted screenshots are byte-identical. That is consistent with an unchanged render, but it cannot by
  itself exclude the same capture being saved twice. AC3 does not depend on it: the backend stored-row spec and the
  renderer guard test establish it independently.
- `outputsDocs.ts` dropped the `(HEL-1306)` tag from the `referenceLines` sentence. This is harmless.
- Panel-level `config.chartOptions` passthrough on dashboard proposals (`DashboardProposalProtocol.scala:50` comment) is
  panel config, not Output config, and stays outside this ticket.
- `evaluation-2.md` is untracked in the worktree. The orchestrator should commit it with the delivery artifacts.
