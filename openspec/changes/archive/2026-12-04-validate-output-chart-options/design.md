## Context

See proposal.md (Why). `OutputConfigValidation.validate` (backend/.../services/pipelines/OutputConfigValidation.scala)
judges top-level keys per kind and, for chart Outputs, only `chartOptions.histogram.binCount` (`validateBinCount`,
"chartOptions stays otherwise free-form"). Every Output config write reaches `validate`: `OutputService.validateConfig`
(create :143, update :250), `PipelineCreatePreflight` :224 (single-call create), `PatchSetOutputResolvers` :178 and
`PatchSetPreviewPipelineProjection` :28 (patch-set create / preview), `DraftDiff` :350-351 (pipeline draft save),
`PatchSetApplyForward` :105,112 (via update/create), `PipelineCreateTransaction` :195 (writes after preflight).
Deliberately exempt, three restore paths, each restoring journaled stored state that no route body supplies:
`PatchSetApplyRollback` :186 (`RestorePriorStored`), `DraftDiff` :334 (draft-save undo, `RestorePriorStored` when
`allowExplicitIds`), `PatchSetUndoRestorers` :171-178 (raw `insertInternal` of restored bound Outputs). The executor MUST
re-verify this list (grep every caller of `validate`, `validateConfig`, and every Output insert/update in
`OutputRepository` / `PipelineDraftWrites` / `PipelineCreateTransaction`) and name any writer that bypasses it.

Readers (the allowed set's source), all in frontend: type `ChartTypeOptionsMap`
(frontend/src/features/panels/types/panelChart.ts:63-107); `applyChartTypeOptions` (frontend/src/utils/chartTypeOptions.ts
line/bar/pie); scatter `sizeField`/`colorField` (buildChartOption.ts:143, useChartClickHandler.ts:90,
usePanelCardInspect.ts:48); histogram `binCount` (ChartRenderer.tsx:93); bar `orientation`/`stacking` also in
chartOverlayOption.ts:86-87, referenceMarksOption.ts:85-89, chartTimePlan.ts:131, history/chartOverlay.ts:72. No backend
code reads `chartOptions`. Writer: the editor `ChartDisplayFields.tsx` (booleans; barGapPct range 0-100; donutHolePct
range 0-90; scatter fields `value || undefined`).

## Goals / Non-Goals

**Goals:** one declarative rules table on the backend, applied once inside `validate` so every write path inherits it;
messages naming paths; tolerance for stored values; contract docs (schemas, KeysDoc, MCP descriptions) in step.

**Non-Goals:** see proposal.md Non-goals. No change to how stored configs are read or rendered.

## Decisions

**D1 Allowed set = the reader set, typed as the frontend type declares.** line {smooth, showPoints, areaFill: boolean};
bar {orientation: vertical|horizontal, stacking: none|stacked|normalized, barGapPct: number 0-100}; pie {donutHolePct:
number 0-90, showPercentLabels: boolean}; scatter {sizeField, colorField: string}; histogram {binCount: whole 2-100}.
`heatmap` has no options, so a `heatmap` entry is unknown. Every key here is both read and written by the product; no
key is written-but-unread. Ranges follow the editor's own sliders; numbers need not be whole (the readers interpolate
`${n}%`, so a fractional value renders) except `binCount` (existing rule). `null` for a KNOWN entry or option means
absent (matches binCount's existing "or null"). `null` for an UNKNOWN entry or option is accepted only as a clear of a
path that is stored (mirrors the top-level `tolerated` rule, which accepts null clearing a stored unknown key); a null
for a never-stored unknown path is rejected like any unknown key. Alternative rejected: a whole-number rule for the percents (would reject a value the
renderer handles, with no reader motivating it). `bar.stacked` is a typo of `stacking`, not a missing feature: no
escalation needed.

**D2 A new `ChartOptionsRules` object** (backend/.../domain/panels/, beside `ChartTypes`/`ChartReferenceMarks`) holds the
table and `validate(written: JsObject, stored: JsObject): Either[String, Unit]`. `OutputConfigValidation.validate` calls
it in place of `validateBinCount` (for chart Outputs only, since `chartOptions` is a chart-only key). `binCount` moves into
the table and takes the D4 shape (`Invalid chartOptions: chartOptions.histogram.binCount must be a whole number from 2
to 100 (or null)`): it still contains `binCount` (the only existing assertion, `OutputHeatmapHistogramSpec.scala:74`,
is `include("binCount")`) and now names the path as the AC requires.

**D2a Intended contract change in an existing test.** `api/routes/pipelines/OutputRoutesSpec.scala:514-525` stores
`chartOptions: {"a": "1"}` and PATCHes `{"b": "2"}` expecting 200 (a shallow-replace proof using free-form keys). Under
this change `chartOptions.b` is an unknown entry, so the test is rewritten to valid keys (stored
`{"line": {"smooth": true}}`, patched `{"bar": {"stacking": "stacked"}}`) and still proves shallow replacement. This is a
stated contract change, not a fixture edited to pass. The file is outside HEL-1976's split list.
`OutputConfigValidation.scala` is 268 lines; the new logic lives in its own file so neither crosses ~400 lines.

**D3 Path-level tolerance.** Walk the written `chartOptions`; at each path, if the stored config holds an equal JSON
value at the same path, accept that subtree unjudged; otherwise judge it. This extends the top-level tolerance rule and
binCount's per-path rule, and makes the editor's whole-object round trip of a legacy Output succeed. Because config merge
is shallow (`mergeConfig`), a PATCH that sends `chartOptions` without a stored unknown key drops it; that is accepted.
Alternative rejected: tolerate any stored chart-type subtree wholesale (would let a write change a stored bad value).

**D4 Message shape (HEL-1766 / HEL-1924 / HEL-1937).** `Invalid chartOptions: <path> <problem>`, problems from our
vocabulary: `is not a chartOptions entry (entries: line, bar, pie, scatter, histogram)`, `is not a <type> option
(<type> options: ...)` plus `did you mean <known>?` when a known key of the same entry (or a known entry name, for an
unknown entry) shares a case-insensitive prefix of at least 5 characters with the unknown key or is within edit
distance 2 of it (`stacked` -> `stacking` by the shared prefix `stack`; edit distance is 3, so the prefix rule is what
catches it; no two real keys of one entry share a 5-character prefix, so real keys never mis-suggest each other),
`must be one of a, b, c (or null)`, `must be a boolean (or null)`, `must be a number from 0 to 100 (or null)`,
`must be a string (or null)`, `must be an object (or null)`. An unknown key segment is echoed only when it matches
`[A-Za-z][A-Za-z0-9_]{0,31}`; otherwise the segment prints as `<unknown key>`. No value is ever echoed. Problems
are sorted by path and joined with `; `; at most 10 are listed, then `and N more` (message size never grows with the
caller's key count). Rejection is 400
(`ServiceError.BadRequest`), same as every other config violation. The one exception is the shape every patch-set edit failure already has: `POST /api/patch-sets/apply` with an output UPDATE edit answers 200 with `edits: []` and a `failure` naming the path, nothing written (an output create edit is a 400).

**D5 Contracts.** In the three Output request schemas, `chartOptions` becomes `["object","null"]` with typed
`properties` per entry and per option. `additionalProperties` stays unset, documented the same way as the top-level
config (a stored key may be re-sent unchanged). A backend seam test reads the three schema files and asserts their
`chartOptions` entry/option names and enums equal `ChartOptionsRules`. `KeysDoc` gets one sentence generated from
`ChartOptionsRules` (replacing the binCount-only sentence). helio-mcp `outputsDocs.ts` gets the same shape in one short
sentence; every tool description stays under the 4096 cap (`toolDescriptionCap.test.ts`) and HEL-1959's moved-guidance
tests stay green.

**D6 Seam with the frontend.** A shared fixture `shared-test-fixtures/chart-options/editor-full.json` holds a
`chartOptions` with every option set as the editor writes it. The frontend half must not be an identity: a jest test
renders the real editor, sets every option through the real controls with user events (`ChartDisplayFields` toggles,
selects and sliders, `HistogramBinCountField`, the scatter field pickers), captures the config the editor saves
(`buildOutputConfig`), and compares its `chartOptions` to the fixture. It also asserts the editor's `orientation` and
`stacking` select option values equal the fixture/rules enums (read from a second fixture
`shared-test-fixtures/chart-options/enums.json` that the backend also checks against `ChartOptionsRules`), so a new
editor option fails the seam rather than the server. A backend test asserts `editor-full.json` passes a real create
route and `enums.json` equals the rules.

## Risks / Trade-offs

- [A writer elsewhere (e2e spec, shared fixture, assistant prompt example, MCP test) sends a key outside D1] -> task
  1.1 greps every `chartOptions` writer before implementation; a key outside D1 found there is escalated, not
  silently allowed or silently rejected.
- [Stored prod Outputs hold bad keys] -> D3 tolerance; reads never validate; proved by a lane-DB row written directly.
- [Agents relying on the old free-form acceptance] -> intended: that is the bug.

## Migration Plan

None: no data migration, no flag. Rollback is a revert.

## Planner Notes

- Design gate round 2 notes adopted: did-you-mean ties break by distance then alphabetical (as `nearest` does); the
  meaningful red is the route spec (2xx today) plus the live probe, not a compile failure; the schema description says a
  stored key OR value may be re-sent unchanged; the helio-mcp sentence goes once into `OUTPUT_CONFIG_KEYS_DOC`
  (replacing the binCount clause, `outputsDocs.ts:41`), after measuring 4096 headroom.

- Self-approved: D1 ranges from editor sliders; D3 path tolerance; D4 identifier-echo rule (mirrors HEL-1766's
  short-printable-token rule for operators). The existing top-level unknown-key message echoes raw keys; changing it is
  out of scope.
- Spec 4e lane (HEL-1976) is splitting api/routes/... backend specs: add NEW spec files rather than editing those.
