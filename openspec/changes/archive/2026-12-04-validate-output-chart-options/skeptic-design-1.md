## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD badce8831758f2b9211bdd6365061102d317ba0b (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` → `READY ambient=/home/matt/Development/helio branch=bug/reject-unknown-chart-options/HEL-1951`.
- **Premise (bug exists):** `OutputConfigValidation.scala:142-154`. Only `chartOptions.histogram.binCount` is judged. The comment at :148 says "`chartOptions` stays otherwise free-form". Confirmed.
- **D1 allowed set = reader/writer set (point 1):**
  - The type `ChartTypeOptionsMap` and the per-type interfaces (`frontend/src/features/panels/types/panelChart.ts:62-107`) match D1 exactly: line {smooth, showPoints, areaFill}; bar {orientation vertical|horizontal, stacking none|stacked|normalized, barGapPct}; pie {donutHolePct, showPercentLabels}; scatter {sizeField, colorField}; histogram {binCount}.
  - Readers: `utils/chartTypeOptions.ts` (line/bar/pie). Writer: `features/panels/ui/editors/ChartDisplayFields.tsx`.
    - Booleans at :150-237.
    - The bar slider is min 0 / max 100 (:207-211) and the pie slider min 0 / max 90 (:225-229), both `Number(...)`.
    - The scatter fields use `value || undefined` (:255, :273).
    - The orientation and stacking selects are type-guarded (:61-67).
  - `buildOutputConfig.ts:172,300` sends the whole `chartOptionsState`. That state is seeded by `outputConfigReaders.ts:45-56` (`sanitizeChartOptions`), which passes stored unknown keys through and only drops an invalid stored binCount. So D3 (path tolerance) really is needed for the editor's round trip. The design is right on that.
  - No backend reader of `chartOptions`: grep of `backend/src/main` finds only `LegacyOutputConfigKeys` (kind gating) and comments.
  - Other writers (grep across e2e, helio-mcp, `shared-test-fixtures`, schemas, scripts, backend tests). Every e2e/fixture writer uses only D1 keys:
    - e2e: `hel1305:120` bar.stacking, `hel1311`/`hel1512`/`hel1444` histogram.binCount, `hel1517:167` line.showPoints
    - scripts/landing-captures fixtures: line, bar, pie keys
    - helio-mcp: nothing outside `outputsDocs.ts:30,41`
  - **Exception:** the existing backend test `OutputRoutesSpec.scala:514-525` writes free-form `chartOptions` (see CR4).
  - `NodeCapabilitiesParitySpec:42` and the frontend `nodeCapabilitiesParity.json` use `chartOptions {x, y}`, but only through the pure `mergeConfig`, not the validator, so they are unaffected.
- **Write paths funnelled through `validate` (point 2).** Grepped every caller of `validate`, `validateConfig` and `insertInternal*`:
  - `OutputService:143` (create) and `:250` (update; also patch-set apply forward via `PatchSetApplyForward:105,112`)
  - `PipelineCreatePreflight:224` (single-call create, dry run, `PipelineProposalService`)
  - `PatchSetOutputResolvers:178`
  - `PatchSetPreviewPipelineProjection:28`
  - `DraftDiff:350-351`
  - `PipelineCreateTransaction:195`, which writes after preflight

  The unjudged restore paths are three, not one (see CR5):
  - `PatchSetApplyRollback:186` (`RestorePriorStored`)
  - `DraftDiff:334`: draft-save undo, which uses `RestorePriorStored` when `allowExplicitIds` is set
  - `PatchSetUndoRestorers:171-178`: a raw `insertInternal` of restored bound Outputs, deliberately unvalidated per its comment

  I found no route-reachable bypass. First-run, persona templates and dashboard snapshot import write no Output config with `chartOptions`.
- **D3/D4 against the AC and HEL-1766/1924/1937 (point 3):**
  - `FilterConfigProblems.scala` (HEL-1766) names paths from our own vocabulary and echoes a token only when it is short and printable.
  - HEL-1937 (Linear, Backlog) classifies a bounded caller-supplied identifier used as a locator as safe, and a free value as unsafe.
  - D4 echoes a key segment only if it matches `[A-Za-z][A-Za-z0-9_]{0,31}`, and never a value. That is consistent with both tickets, and it is what the AC's "naming the key path" requires.
  - Defects found: the did-you-mean example is wrong (CR1); binCount keeps a message without the path (CR2); null handling for unknown keys is unspecified (CR3).
- **Edit distance:** computed Levenshtein("stacked", "stacking") = 3 (also 3 reversed). D4's "within edit distance 2 (`stacked` -> `stacking`)" is false.
- **Existing binCount assertions:** `OutputHeatmapHistogramSpec.scala:74` asserts only `include("binCount")`. No test, frontend or helio-mcp code matches the literal "binCount must be" text, so the message can adopt the D4 shape freely.
- **Contracts:** all three schema files type `chartOptions` as `"type": "object"` today (e.g. `create-output-request.schema.json:138`). D5 widening to `["object","null"]` matches the server, which accepts a top-level null today. The schema-drift check (`scripts/check-schema-drift.mjs`) checks case classes and parity, not codegen, so typed properties carry no generated-type fallout.
- **KeysDoc consumers:**
  - `AssistantProposalToolSchemas:314,478` and `RefinementEditShape:268` embed it.
  - `AssistantProposalToolSchemasSpec` asserts `include(KeysDoc)`.
  - `DurationFormatSeamSpec:70` asserts that KeysDoc ends with the duration sentence. The new chartOptions sentence must stay before `OutputFormatVocabulary.Doc` (it does if it replaces the binCount sentence in place).

### Verdict: REFUTE

The approach (one rules table inside `validate`, path tolerance, identifier-only echo) is sound, and the allowed set is exactly right. Six specific defects need fixing in the artifacts before execution. Each one would otherwise surface mid-execution as a contradiction or a silent fixture edit.

### Change Requests

1. **The did-you-mean threshold contradicts the headline example (design D4).** Levenshtein("stacked", "stacking") is 3, so with "within edit distance 2" the ticket's own case gets no hint, and task 4.1's did-you-mean test would be written against an impossible expectation. Pick one and state it in D4 and the spec:
   - a threshold of 3 for option keys (check it does not mis-suggest between the real keys, e.g. `smooth`/`showPoints`), or
   - a prefix/stem rule (shared prefix of at least 5, e.g. `stack*`), or
   - drop the example and the claim.

   Add a spec scenario for the chosen behaviour of `chartOptions.bar.stacked`.
2. **binCount message vs the D4 shape (design D2 vs D4, and the AC).** D2 keeps "binCount must be a whole number from 2 to 100 (or null)". That neither names the key path (AC 1: "naming the key path") nor fits D4's `Invalid chartOptions: <path> <problem>` and "all problems sorted by path, joined with `; `" format. The only existing assertion is `include("binCount")` (`OutputHeatmapHistogramSpec.scala:74`). Specify that binCount uses the D4 shape (`Invalid chartOptions: chartOptions.histogram.binCount must be a whole number from 2 to 100 (or null)`) and drop "existing message wording kept". Alternatively justify the exception and say how it combines with other problems in one message.
3. **Null handling for unknown keys and entries is unspecified (D1/D3/spec).** "null at any level means absent" and "Every option value may also be null" cover known options only. Two writes have no specified outcome:
   - a write of `{"bar": {"stacked": null}}` or `{"area": null}` on a fresh Output
   - a null sent to clear a stored unknown key, e.g. stored `bar.stacked: true`, written `bar.stacked: null`

   The top-level rule (`OutputConfigValidation.tolerated`, :102-106) explicitly tolerates a null that clears a stored unknown key. The schema descriptions document this ("may be ... cleared with null"). Under D3 as written, the same idiom one level down is judged and rejected. State the rule for both cases (recommended: a null for a stored key is accepted as a clear; a null for a never-stored unknown key is rejected like any unknown key). Add the matching spec scenarios and rules-spec cases.
4. **An existing test encodes the old free-form contract and is not in the plan.** `backend/src/test/scala/com/helio/api/routes/pipelines/OutputRoutesSpec.scala:514-525` inserts `chartOptions: {"a": "1"}` and PATCHes `chartOptions: {"b": "2"}`, expecting 200. Under D3 `chartOptions.b` is an unknown entry, so this test goes red. Name it in design and tasks as an intended contract change, and rewrite its payload to valid keys (e.g. stored `{"line": {"smooth": true}}`, patched `{"bar": {"stacking": "stacked"}}`). It must still prove shallow replacement. Without this, the executor's edit looks like a fixture changed to make tests pass. `OutputRoutesSpec` is under `api/routes/pipelines`, outside HEL-1976's split list, so editing it is allowed.
5. **The list of exempt paths is incomplete (design Context and the spec's last requirement paragraph).** The design says only `RestorePriorStored` on patch-set rollback skips validation, and the spec says "A patch-set rollback restoring a previously stored config is never judged." Two more restore paths write Output config unjudged:
   - draft-save undo: `DraftDiff.scala:334`, `RestorePriorStored` when `allowExplicitIds`
   - patch-set undo bound-Output restore: `PatchSetUndoRestorers.scala:171-178`, raw `outputRepo.insertInternal`

   Name all three in the design and the spec, each with the reason (it restores journaled stored state, and no route body reaches it). Have task 1.1's `evidence-writers.txt` confirm the list.
6. **The D6 seam test as written can be tautological (D6, task 4.4).** "The editor's serialization of a fully set state equals the fixture" can be satisfied by seeding `chartOptionsState` from the fixture and checking that `buildOutputConfig` passes it through, which is an identity and proves nothing. Require the frontend half to set every option through the real controls with user events, then capture the saved config and compare it to `shared-test-fixtures/chart-options/editor-full.json`:
   - `ChartDisplayFields` toggles, selects and sliders
   - `HistogramBinCountField`
   - the scatter field pickers

   Also require that the editor's select option values for `orientation` and `stacking` equal the fixture/rules enums, so a new editor option fails the seam rather than the server.

### Non-blocking notes

- D4 "all problems are reported": consider capping the listed problems (e.g. the first 10 plus "and N more") so the message size is not proportional to an attacker's key count.
- Task 4.5 (render unchanged with extra keys) cannot be red. It is a guard, so label it that way and make it fail under a mutation (e.g. have the renderer throw on an unknown key).
- Task 4.2 could also cover patch-set preview (`PatchSetPreviewPipelineProjection:28`) and a pipeline-proposal apply. Both share the validators already named, so this is optional.
- The helio-mcp `outputsDocs.ts` addition must fit the 4096 cap on both `add_output` and `update_output`. Measure the headroom before writing the sentence.
