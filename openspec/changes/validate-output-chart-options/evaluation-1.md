## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `83cc4112259cca3ca34b0e34f7f05482708bb674` against live-resolved base `badce8831758f2b9211bdd6365061102d317ba0b`
(commits 88f9e4d8f red-first, 83cc41122 implementation). Raw gate output is in the main checkout's
`.concertino/scratch/HEL-1951/eval1-*.txt`.

### Phase 1: Spec Review — FAIL

All four ACs are met in the code:
- Unknown or wrongly typed chartOptions keys get a 4xx naming the key path. Live probe on the lane backend at HEAD:
  `POST /api/pipelines/:id/outputs` with `chartOptions.bar.stacked:"SENTINEL-EVAL-77"` returned 400
  `Invalid chartOptions: chartOptions.bar.stacked is not a bar option (bar options: orientation, stacking, barGapPct), did you mean stacking?`
  A PATCH with a bad enum, a wrong type and the key `"has space"` returned 400 naming all three paths, with
  `<unknown key>` standing in for the unsafe key.
- No request value is echoed (the sentinel was absent from every response).
- Stored Outputs still load and render (see Phase 3).
- Red first with mutations (see Phase 2).

Write-path coverage: I grepped every caller of `OutputConfigValidation.validate`/`validateConfig` and every Output
insert/update myself. That list matches design.md Context and evidence-writers.txt. Every client-reachable path goes
through `validate` (OutputService create :143 / update :250, PipelineCreatePreflight :224, PatchSetOutputResolvers :178,
PatchSetPreviewPipelineProjection :28, DraftDiff :350-351). Only the three documented restore paths skip it
(PatchSetApplyRollback :186, DraftDiff :334 with allowExplicitIds, PatchSetUndoRestorers :176 raw `insertInternal`).
No pipeline/Output duplicate path exists, and first-run templates write no chartOptions.

Allowed set: it matches the frontend `ChartTypeOptionsMap` and the editor writers. No key is written but never read.

Contract changes in existing tests are genuine, not fixtures bent to pass:
- `OutputRoutesSpec` :514-527 still proves a shallow replace, now with valid entries.
- `OutputConfigValidationSpec` drops the `"x"` placeholder for chartOptions, because chartOptions is now shape-checked.
- `V117DeadOutputConfigKeysMigrationSpec` :256-260. The hel904 real-dump charts carry `chartOptions: {"legend": true}`.
  They are now refused as a NEW write (empty stored). They still pass round-trip `valid(kind, cfg, cfg)` at :261.
- I verified stored data in the shape of the V117 production data independently. A lane-DB row holding
  `legend`/`area`/`bar.stacked`/a bad `bar.stacking` value still reads (GET 200 with chartOptions unchanged, rows 200)
  and renders byte-identically.
- The frontend editor passes stored chartOptions through unchanged (`outputConfigReaders.ts:45-55`
  `sanitizeChartOptions`). An editor save of such a legacy Output therefore re-sends the stored unknown paths unchanged,
  and D3 tolerates them. A legacy Output stays editable.

Issue:
- **The spec delta does not match the patch-set update behaviour.** `specs/output-routes-api/spec.md`, scenario
  "Every write path validates the same way", says each path "rejects it with a 400". `POST /api/patch-sets/apply` with
  an output **update** edit answers **200** `{"edits":[],"failure":"Invalid chartOptions: chartOptions.bar.stacked ..."}`.
  I checked this live and in my shard-1 run, where the `info` line reads `patch-set update: status=200 OK`. That is the
  existing patch-set contract: an `aggregation` violation gives the same 200 + `failure`. So the code is correct and the
  written spec is wrong. design.md D4 makes the same claim ("Rejection is 400 ... same as every other config violation").
  `OutputChartOptionsWriteSurfacesSpec.scala:66-86` does not assert the status for either patch-set case, so the
  inaccuracy is untested.

### Phase 2: Code Review — FAIL

Gates, run fresh by me in WORKTREE_PATH:
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- `npm test`: exit 0. Root jest 127 suites / 1288 tests, including helio-mcp `toolDescriptionCap.test.ts`,
  `toolDescriptionDestinations.test.ts`, `server.descriptions.test.ts`, `stepTypeDocs`, `computeExpressionDescription`,
  `joinStepSeam`, `insightSurface*` and `outputsHandlers*`. Frontend 1086 suites / 11361 tests. All green.
- `npm --prefix frontend run build`: exit 0.
- `npm run check:scala-quality`: exit 0.
- Backend: `sbt -J-Xmx3g testOnly` (nice 19) in two shards covering every backend spec that mentions
  chartOptions/binCount/KeysDoc/OutputConfigValidation (20 suites).
  - Shard 1: ChartOptionsRulesSpec, OutputChartOptionsWriteSurfacesSpec, OutputChartOptionsStoredRowsSpec,
    OutputConfigValidationSpec, V117DeadOutputConfigKeysMigrationSpec, OutputHeatmapHistogramSpec,
    LegacyOutputConfigKeys(Parity)Spec, NodeCapabilitiesParitySpec, RefinementEditShapeSpec, OutputKindDriftSpec,
    ConditionalFormatsWriteSpec, InsightModelConfigWriteSpec. 116 tests passed.
  - Shard 2: OutputRoutesSpec, AssistantProposalToolSchemasSpec, DashboardProposalProtocolSpec, DurationFormatSeamSpec,
    DashboardApplyProposalConfigSpec, PanelSpec, V118LegacyMetricFormatMigrationSpec. 206 tests passed.
  - A full `sbt testFull` was not run (lane constraint C5: shards under the timeout). CI covers the rest.

Red and mutation evidence:
- 88f9e4d8f contains only the route spec and the evidence, with no `ChartOptionsRules.scala`.
- `evidence-red-routes.txt` shows a real runtime red: 7/7 FAILED on `201/200 was not equal to 400`, or on the body
  lacking the path. It is not a compile failure.
- The raw mutation runs in `.concertino/runs/HEL-1951/evidence/` are each red:
  - mut1 (drop `line.areaFill`): 3 failed.
  - mut2 (skip the check on DraftDiff): 2 failed.
  - mut3 (D3 off): 2 failed.
  - mut4 (echo the value): 2 failed.
  - mutfe-a (GUARD renderer throws): 3/3 failed.
  - mutfe-b (editor enum renamed): 2/8 failed.

Tests:
- The seam test drives real controls (checkboxes, comboboxes/listboxes, sliders, the bins spinbutton) through
  `OutputEditorSheet` and compares the captured PATCH body to `editor-full.json`. It is not a tautology (tasks.md [C1]
  honoured).
- The GUARD test is labelled as a guard, and its mutation is recorded.
- Stored-row survival uses rows INSERTed directly via SQL (`OutputChartOptionsStoredRowsSpec.scala:22-27`).

helio-mcp: the `outputsDocs.ts` sentence replaces the binCount clause, and the cap test is green.

Issue:
- **[mechanical] CONTRIBUTING.md:24 file-size rule.** `backend/src/test/scala/com/helio/api/routes/pipelines/OutputRoutesSpec.scala`
  was already 2159 lines at base. This PR grows it to 2161 (numstat +5 -3). The rule reads: "A change that ... grows a
  source file already over the limit [splits it] in the same PR". This file is not in HEL-1976's split list
  (that lane covers routes auth/dashboards/mcp/panels/patchsets). The growth is the two added comment lines at :514-515.

Other files: ChartOptionsRules.scala 154, OutputConfigValidation.scala 252 (shrank), V117 spec 299. The new specs are
91 / 109 / 179 lines and the frontend tests 200 / 73. All are under ~400.

### Phase 3: UI Review — PASS

- Servers were started with `start-servers.sh` and `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1951
  DB_USER=$USER` (assert-phase PASS). The live 400s above confirm the backend was serving HEAD code.
- Setup: I registered a throwaway lane user and instantiated the `streamer` template (dashboard 4942b7de…, bar chart
  Output 24e79ff5…). I set a valid `chartOptions.bar.orientation: horizontal` via PATCH and rendered the panel
  (baseline).
- I then wrote directly to the lane DB:
  `chartOptions = {"bar":{"orientation":"horizontal","stacked":true,"stacking":"stack"},"legend":{"show":true},"area":{}}`.
  After a reload:
  - GET /api/outputs/:id returned the stored chartOptions unchanged.
  - /rows returned 200.
  - The dashboard panel rendered horizontally, as before.
  - The panel canvas `toDataURL` SHA-256 was identical before and after
    (`96996d008800165d5ed0c2282c4e54c297b92eac2e0f77b23177cee2cbfe7b02`).
  - The element screenshots are byte-identical (sha256 `b7a978b9…`). Persisted refs:
    `/home/matt/Development/helio/.concertino/runs/HEL-1951/evidence/.concertino/scratch/HEL-1951/eval1-panel-before.png`
    and `.../eval1-panel-after.png`. The comparison rests on content hashes, not mtimes.
- No console errors or warnings on the dashboard load. The only console errors in the session were the 400s my own
  probe deliberately provoked.
- No production frontend source changed (only two new test files), so breakpoints, a11y and loading states are not
  affected by this diff.

### Overall: FAIL

### Change Requests
1. `backend/src/test/scala/com/helio/api/routes/pipelines/OutputRoutesSpec.scala:514-515`: do not grow this over-limit
   file. Fold the HEL-1951 note into the existing two-line comment at :512-513, or drop it (design.md D2a already records
   the contract change), so the file's line count stays at or below the base 2159. Verify with
   `git diff --numstat <base>...HEAD -- <file>`: added must be no more than removed.
2. `openspec/changes/validate-output-chart-options/specs/output-routes-api/spec.md`, scenario "Every write path
   validates the same way", and design.md D4's "Rejection is 400": state the real behaviour. Direct routes,
   single-call create, draft save and a patch-set output create answer 400. A patch-set output **update** is reported
   through the existing patch-set apply contract (200 with `edits: []` and `failure` naming the path, nothing written).
   Also pin it in `OutputChartOptionsWriteSurfacesSpec.scala:66-86`: assert `code.intValue shouldBe 400` for the
   patch-set create case. For the update case, assert the 200 + `failure` field naming `chartOptions.bar.stacked`.
   Replace the `info(...)` lines.

### Non-blocking Suggestions
- `V117DeadOutputConfigKeysMigrationSpec.scala:258`: `strayOptions` is computed with `ChartOptionsRules` itself. Also
  assert that the branch actually fires for the hel904 charts, e.g. count the stray configs and expect more than 0. A
  future fixture change then cannot silently turn the branch into dead code.
- `ChartOptionsRules.scala:116`: `Entries.find(_._1 == entry).get._2` duplicates `ByEntry`. A display-ordered
  `Map`/`VectorMap` lookup would avoid the `.get`.
- Lane DB residue: my throwaway user `a4f1163d-a12b-4d4b-8b5f-83310ec75061` (`eval-hel1951-1796394171533@helio.test`)
  and its template pipeline/dashboard remain in `helio_hel1951`. `buildUserDeleteSql` refuses the `helio.test` domain,
  and I did not hand-write a delete around that guard. The executor's `probe-hel1951-…@helio.test` user is in the same
  state. Remove both when the lane DB is dropped.
