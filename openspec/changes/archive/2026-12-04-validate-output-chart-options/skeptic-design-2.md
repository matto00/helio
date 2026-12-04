## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD badce8831758f2b9211bdd6365061102d317ba0b. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/reject-unknown-chart-options/HEL-1951`.
- **Premise:** `backend/.../services/pipelines/OutputConfigValidation.scala:100` chains `validateBinCount`. `:148-154` judges only `chartOptions.histogram.binCount`, and the doc comment says "`chartOptions` stays otherwise free-form". The file is 268 lines, as design D2a states.

#### Round-1 change requests, checked against the tree

1. **CR1 (did-you-mean): addressed.**
   - D4 and the spec now use a case-insensitive shared prefix of at least 5 characters OR an edit distance of at most 2.
   - D4 states that `stacked` -> `stacking` is caught by the prefix `stack` (Levenshtein is 3).
   - I checked the per-entry keys:
     - line: smooth, showPoints, areaFill
     - bar: orientation, stacking, barGapPct
     - pie: donutHolePct, showPercentLabels
     - scatter: sizeField, colorField
     - No two keys in one entry share a 5-character prefix, so the claim holds.
   - The spec has the scenario "A near-miss key gets a suggestion".
2. **CR2 (binCount message): addressed.**
   - D2 gives binCount the D4 shape, naming `chartOptions.histogram.binCount`.
   - The only server-message assertion is `OutputHeatmapHistogramSpec.scala:74` `include("binCount")`, which still matches.
   - The frontend's "whole number from 2 to 100" (`OutputEditorSheet.heatmapHistogram.test.tsx:233`) is the client's own `BIN_COUNT_ERROR` (`HistogramBinCountField.tsx:11`), not the server's message, so it is unaffected.
   - The spec has a matching scenario.
3. **CR3 (null for unknown keys): addressed.**
   - D1 and the spec both cover the two cases: a null on a never-stored unknown path is rejected, and a null on a stored path is accepted as a clear.
   - This mirrors `tolerated` (`OutputConfigValidation.scala:118-122`: `value == JsNull || existing == value`).
   - The spec scenario "Null for an unknown key" covers both cases.
4. **CR4 (OutputRoutesSpec contract change): addressed.**
   - `api/routes/pipelines/OutputRoutesSpec.scala:514-525` does store `chartOptions {"a":"1"}` and PATCH `{"b":"2"}` expecting 200.
   - D2a names this as an intended contract change, with valid replacement keys that still prove shallow replacement. Task 2.4 requires a red run first.
   - The file is under `api/routes/pipelines`, which is outside HEL-1976's split list.
5. **CR5 (three exempt restore paths): addressed.** Each path is confirmed in the tree:
   - `PatchSetApplyRollback.scala:186` (`RestorePriorStored`)
   - `DraftDiff.scala:334` (`RestorePriorStored` when `allowExplicitIds`)
   - `PatchSetUndoRestorers.scala:171-178` (raw `insertInternal`, with its own "deliberately NOT run through OutputConfigValidation" comment)

   The design Context and the spec's last paragraph name all three with the reason. Task 1.1 re-verifies them.
6. **CR6 (non-tautological seam): addressed.**
   - D6 requires the real controls driven by user events, then compares the config captured from `buildOutputConfig`. It also adds an enums fixture checked on both sides.
   - Standing constraint [C1] in tasks.md binds it.
   - Feasibility check:
     - `OutputKindConfigCard.tsx:107-143` keeps one per-type `chartOptionsState` map across chart-type switches, so a test can set every type's options by switching chartType.
     - `ChartDisplayFields.tsx:145/166/219/243` renders each type's controls.

#### Fresh review

- **Write-path funnel.** I grepped every `validate`/`validateConfig`/`insertInternal*`/`updateOwned` caller in `backend/src/main`.
  - Validated paths:
    - `OutputService:143,250`
    - `PipelineCreatePreflight:224` (feeds `PipelineCreateTransaction:195`)
    - `PatchSetOutputResolvers:178`
    - `PatchSetPreviewPipelineProjection:28`
    - `DraftDiff:350-351`
  - Unvalidated paths: the three restore paths above.
  - Other hits:
    - `PipelineRunBackfill` and `PipelineRunSucceededWrites` write schema only.
    - `DashboardSnapshotImport` only reads Outputs.
  - No backend main code writes `chartOptions`. The only hits are `LegacyOutputConfigKeys` (kind gating) and comments.
  - No route-reachable bypass found.
- **Allowed set.** D1 matches `ChartTypeOptionsMap` in `frontend/src/features/panels/types/panelChart.ts:62-107` exactly.
  - The e2e, scripts and shared-fixture writers use only D1 keys: bar.stacking, bar.orientation, histogram.binCount, line.showPoints, pie.donutHolePct.
  - The backend test writers are either D1-valid (`DashboardProposalProtocolSpec:183` line.smooth; that is panel config anyway), use pure helpers (`LegacyOutputConfigKeysSpec`, `NodeCapabilitiesParitySpec`), or are the CR4 test.
- **Contracts.** Only the three named schemas document Output config `chartOptions`. Today they are bare `"type":"object"`, e.g. `create-output-request.schema.json:138`.
  - `panel.schema.json` and `dashboard-proposal.schema.json` only mention `chartOptions` in historical prose.
  - KeysDoc consumers (`RefinementEditShapeSpec:387,391`, `OutputConfigValidationSpec:177-184`) use include-style assertions, and D5 replaces the binCount sentence in place.
  - `server.descriptions.test.ts:109` only requires add_output to contain the substring `chartOptions`.
- **Internal consistency.** Proposal, design, tasks and spec agree on:
  - the D1 table
  - D3 path tolerance and the shallow-merge drop
  - the D4 message shape, the identifier-echo rule and the 10-problem cap
  - the exempt list

  I found no TODO/TBD placeholders. Every AC maps to a task:
  - AC1 (reject, naming the key path): tasks 2.1, 2.2, 4.1, 4.2
  - AC2 (no value echoed): tasks 4.1, 4.6
  - AC3 (stored Outputs keep working): tasks 4.3, 4.5, 4.7
  - AC4 (red first with mutations): tasks 1.2, 1.3, 4.6

### Verdict: CONFIRM

All six round-1 change requests are fixed in the artifacts and hold against the live tree. The design is specific enough to implement without guessing.

### Non-blocking notes

- **Did-you-mean ties and wording.**
  - An unknown entry such as `lie` is within edit distance 1 of both `line` and `pie`.
  - A misplaced `line.showPercentLabels` shares the prefix `showp` with `showPoints`.
  - Neither is harmful. Pick one deterministic tie-break, for example reusing `nearest`'s ordering (sorted by distance, then alphabetically).
  - The spec's "a known key of the same entry" should also cover the entry-name suggestion for an unknown entry, as D4 states it.
- **A compile failure is a weak red.** Task 1.3's rules spec will be red only by compilation failure until `ChartOptionsRules` exists. The meaningful red is the route spec (2xx today), plus the task 1.2 probe. Make sure that one is committed as the red evidence.
- **Task 3.3 omits `enums.json`.** It lists only `editor-full.json`; `enums.json` is introduced in D6 and task 4.4. Create both together.
- **Schema typing vs server tolerance.** D5's typed `properties` (enums, ranges) will disagree with the server for a stored, tolerated out-of-contract value that is re-sent unchanged. The design already plans a description sentence saying a stored key may be re-sent unchanged; make sure it covers values as well as keys.
- **helio-mcp placement.** Per HEL-1959, the full key doc is owned by add_output, and other tools point at it. Put the chartOptions sentence in `OUTPUT_CONFIG_KEYS_DOC` (which replaces the binCount clause at `outputsDocs.ts:41`). Do not add it twice. Measure the 4096 headroom before writing it.
