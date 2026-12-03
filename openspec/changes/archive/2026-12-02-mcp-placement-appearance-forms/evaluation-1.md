## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `6bfc85b9217ee1c6fa5740c0b6e238b366b73788` against live base `aa05383c4e199e9897f770e60bce6a84a6a831d1`
(resolve-review-base.sh). The diff is one commit and touches only `helio-mcp/**`, `docs/agent-native.md` and the change dir.

### Phase 1: Spec Review — PASS
Every AC was checked against fresh evidence:
- **place_outputs appearance in one call (handler test):** `placementsHandlers.test.ts:441-461` and
  `helioApi.placementsAppearance.test.ts` cover it. The executor's real-backend transcript shows the created-with-appearance
  chart EQUALS place-then-`update_panel_appearance` and stores no `chartType`
  (`verify-1312-transcript.txt`, section 3.1b).
- **Form panel via MCP, typed error:** the transcript shows 201 for a valid config, 400 for each of missing
  `dataSourceId`/undeclared field/bad control/non-dataset/bad writeMode/unknown key/field without control, and 404 for
  unknown and foreign sources. Each is `HelioApiError (status N) ... <reason>`, and only the 2 valid panels remain.
- **Executor's spec correction (`control` REQUIRED):** confirmed. `backend/.../domain/panels/FormPanel.scala:100`
  has `case None => curatedDecodeError("control is required")`.
- **Dashboard appearance set + read back via MCP:** the transcript confirms it. I reproduced it on the lane backend with a fresh
  user (`eval-ui-parity.txt`).
- **UI parity (HEL-883 AC 2), checked in a real browser this cycle.** The executor's `ui-parity.txt` was API-through-proxy
  only. On :6744 the MCP-written `{#1e3a5f, #f5e6c8}` rendered as the `--dashboard-background-override` /
  `--dashboard-grid-background-override` values. In dark these are rgba(23,38,58)/(161,151,132); in light they are
  (126,141,159)/(248,238,219). All four exactly match `frontend/src/theme/appearance.ts`'s blend math. The appearance editor
  was prefilled with the MCP values. I picked "Forest" in the UI editor and saved it, and MCP `get_dashboard` returned
  `#0d2115/#132a1e`. There is no second source of truth.
  Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1312/evidence/.concertino/scratch/HEL-1312/eval-ui-parity.txt`,
  `.../eval-ui-mcp-set-dark.png`, `.../eval-ui-mcp-set-light.png`.
- **No backend change:** the diff confirms it.
- **Enumeration:** spot-checked 9 rows and all are correct. Checked: `PATCH /api/dashboards/:id/update` (DashboardRoutes.scala:96),
  `/layout/repair` (:89), `POST /api/panels/updateBatch` (PanelRoutes.scala:68), `/api/mcp-refresh-families`
  (McpRefreshFamilyRoutes.scala:26), `/api/home-summary`, alert-rules (AlertRuleRoutes.scala:26, and no MCP caller),
  `get_output_rows` (limit/offset only, so sort/filter are correctly deferred), `update_pipeline_step` (no `enabled`, matching
  `UpdatePipelineStepRequest`'s `enabled`, so correctly deferred), and `list_source_objects` reading `/api/data-sources/:id/preview`.
  Excluded groups are named, each with a reason. The deferred list DEFER-1..17 feeds the follow-up triage.
- **Descriptions ≤4096 with assertions; no "no data binding" wording; scheduleTools guard inverted while keeping the
  layout-not-accepted half:** all confirmed (`scheduleTools.test.ts:214-234`, `placementsDescriptions.test.ts`).
- **Red run / C12:** the committed `red-run.txt` is mostly TS compile errors, because signatures and types changed. It also has
  5 genuine behavioral assertion failures (description contracts, the `form` enum). The executor's 11 mutants (M6 equivalent, M6b
  replacing it) are all runtime kills. This meets the C12 fallback: the red run is kept as .txt in the implementation commit
  because the hook refused a red-only commit. The PR body must say so.
- File sizes: nothing grows past ~400 lines. The largest touched file is `writeEdits.ts` at 266 lines; the new files are 39/73/116 lines.
- workflow-state `CONSTRAINTS: []`, so there is nothing to honor beyond the lane constraints, and those were followed.

### Phase 2: Code Review — FAIL
Gates, all run fresh by me in WORKTREE_PATH:
- `helio-mcp npm ci`: ok.
- `npm run typecheck` (helio-mcp): pass.
- `npx jest helio-mcp --maxWorkers=3`: 105 suites, 1073 tests passed.
- `npx eslint helio-mcp --max-warnings=0`: pass.
- `prettier --check` on every changed file: pass.
- There are no `frontend/**` or `backend/**` changes, so those gates are not triggered.

Issues:
1. **A mutant survives on the core HEL-1312 AC.** I deleted `appearance: z.record(z.string(), z.unknown()).optional(),` from the
   `place_outputs` ITEM schema (`helio-mcp/src/tools/placements.ts:70`). The full helio-mcp suite then stays green at
   1073/1073. In production this regression would silently drop every agent-supplied per-item appearance, because `z.object`
   strips unknown keys before the handler runs. The handler and HelioApi tests bypass the zod layer, so nothing guards the
   tool's input schema.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1312/evidence/.concertino/scratch/HEL-1312/eval-mutants-summary.txt`
   and `.../eval-mutA.txt`. The control mutant was removing `appearance` from `update_dashboard`'s schema, and typecheck kills it.

Everything else is clean:
- DRY: the placement base is deliberately separate from `withCompleteChartAppearance`, as design D1 records.
- Type safety is good. Errors go through `guarded`. There is no dead code.

### Phase 3: UI Review — N/A (by trigger)
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` files changed. The browser UI-parity check the
orchestrator requested was done under Phase 1 (HEL-883 AC 2) and passed.

### Overall: FAIL

### Change Requests
1. Add a test that goes through the registered `place_outputs` tool input schema, so the item-level `appearance` key cannot be
   dropped silently. Either:
   - drive the tool via an in-memory MCP client, the pattern in `helio-mcp/src/tools/sharedDashboards.test.ts:206`. Call
     `place_outputs` with `items: [{outputId, appearance: {chart: {legend: {...}}}}]` against a fake api and assert that
     `api.placeOutputs` received that item's `appearance`; or
   - in `placementsDescriptions.test.ts`, capture the registered `inputSchema.items` and assert that
     `items.parse([{outputId: "o", appearance: {background: "#fff"}}])[0].appearance` equals the input.

   Re-run the mutation (delete `placements.ts:70`) and confirm the new test goes red. Do the same for
   `create_content_panel`'s `type: "form"` if a tool-level call is cheap. That enum is already guarded by `typeValues`, so this
   one is optional.

### Non-blocking Suggestions
- `tasks.md` 3.3 says "confirm in the running UI", but the executor's evidence was API-through-proxy. Reword it or cite this
  evaluation's browser evidence.
- The form test fixtures `{sourceField: "a"}` (`helioApi.placementsAppearance.test.ts`) omit the now-documented REQUIRED
  `control`. They are harmless as wire-passthrough tests, but add `control: "text"` so the fixtures do not model an invalid config.
- `placementAppearance` passes `appearance.chart === null` through unchanged, and the backend would likely reject that on create.
  Either drop a null `chart` the same way null chart keys are dropped, or state the behavior in the description.
- The `update_dashboard` drift guard hardcodes the field list. Deriving it from the registered `inputSchema` keys would make it
  a true schema-vs-description guard.
- PR body: state the C12 fallback (the red run is committed with the implementation as `red-run.txt`) and summarise the enumeration.
