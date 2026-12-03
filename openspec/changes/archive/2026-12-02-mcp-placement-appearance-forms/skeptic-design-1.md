## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD aa05383c4e199e9897f770e60bce6a84a6a831d1 (planning artifacts untracked in the change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/mcp-placement-appearance-forms/HEL-1312`.

### What I verified (with evidence)

- **Batch endpoint accepts per-item appearance (D1 premise): TRUE.** `PanelProtocol.scala:117-122`
  `CreatePanelBatchItem(..., appearance: Option[PanelAppearancePayload])`; `PanelBatchWrites.scala:85-92` copies
  `item.appearance` into each `CreatePanelRequest`, so it gets the same handling as a single create. Current MCP
  `panels.ts:114-127` sends no appearance; `placementsHandlers.ts:42-45` forwards only `{outputId, title}`.
- **`withCompleteChartAppearance` is the wrong normalization for an Output placement (D1): DEFECT.**
  `panels.ts:20-38` `DEFAULT_CHART_APPEARANCE` includes `chartType: "line"`, and `:43-52` overlays the caller's
  partial `chart` onto it. For an Output placement, the panel's own `appearance.chart.chartType` takes precedence
  over the Output's `config.chartType` (`frontend/src/features/panels/ui/resolvePanelChartType.ts:14`; also stated in
  `place_outputs`'s own description, `placements.ts:48-51`). The backend's PATCH path does not set it: per
  `ChartAppearance.scala:23-25`, `applyPatch` merges a chartless panel's chart patch over
  `Default.copy(chartType = None)` "so a patch never invents it". So today's two-call path
  (`place_outputs` + `update_panel_appearance({chart:{legend:...}})`) keeps the Output's chart type. D1's one-call
  path would store `chartType: "line"` and silently replace a bar or area Output with a line chart. D1 compares
  against the content-panel create path, but the path this change replaces is the PATCH one, and the two do not
  match. The Risks bullet notices that the normalizations could differ but leaves it to "a handler test pins the
  body", and that test would pin the defect.
- **Form creation via `create_content_panel` (D2 shape): sound.** `POST /api/panels` decodes `FormPanelConfig`
  (`FormPanel.scala:234-262`), runs `validateConfig` (`:328-366`), then `rejectMissingDataSource` and
  `rejectInconsistentForm` (`PanelCreateBuilder.scala:93-114`, `FormBindingValidator.scala:21-64`). No new route is
  needed.
- **D2's "invalid config returns 400" premise: FALSE for one of the cases it names.** Unknown or foreign
  `config.dataSourceId` returns **404** "Data source not found" on `POST /api/panels`
  (`FormBindingValidator.scala:30-32,51`). The existing route test pins this:
  `FormPanelRoundTripSpec.scala:128-130` `status shouldBe StatusCodes.NotFound` (the 404 is deliberate so a caller
  cannot probe for existence; only the proposal path maps it to 400, `:378-389`). D2 says "If the backend returns
  a non-400 ... that is a backend defect: escalate", and task 3.1 expects 400 for "foreign/unknown dataSourceId".
  As planned, the executor would escalate deliberate behavior as a defect, or be pushed toward a backend change
  that HEL-883's AC forbids. "Missing `fields`" also looks like it will not be a 400: absent `fields` decodes to
  `Vector.empty` (`FormPanel.scala:252-254`), `validateConfig` does not reject an empty list, and
  `FormSchemaConsistency.check` (`:19-36`) passes it.
- **Form docs sourced from `tools/proposal.ts` would misdirect agents (D2): DEFECT.** `proposal.ts:154-157` says to
  bind a form with the TOP-LEVEL `dataSourceId` and "NEVER put the binding in `config.dataSourceId`". `POST /api/panels`
  has no top-level `dataSourceId` (`CreatePanelRequest`, `PanelProtocol.scala:79-85`); the binding must be
  `config.dataSourceId` (`FormPanel.scala:247-251`; `FormPanelRoundTripSpec.scala:25-27`). D2 says to take the docs
  from that text, or to point to `propose_dashboard`'s form docs if they do not fit. Either way an agent would get
  instructions that make every form create fail with 400 "dataSourceId is required".
- **D3 principle (extend `update_dashboard`): sound.** `UpdateDashboardRequest` (`DashboardProtocol.scala:83-89`)
  has `name`/`appearance` as plain optional fields with no precondition. `layout` alone carries
  `expectedLayoutVersion` (`DashboardServiceValidation.scala:116-119`). The backend already accepts
  appearance-only (`:114`, "name, appearance, or layout is required").
- **Readback and UI parity claims: TRUE.** `getDashboard` (`helioApi/dashboards.ts:55-86`) spreads the list record;
  `DashboardResponse.appearance: {background, gridBackground}` (`apiTypes/dashboards.ts:41`). The frontend writes the
  same field: `dashboardService.ts:43-50` `PATCH /api/dashboards/:id {appearance}`, dispatched from
  `DashboardAppearanceEditor.tsx:195`.
- **Dashboard appearance PATCH semantics, which D3 defers to the executor: they REPLACE the whole object.**
  `normalizeAppearance` (`DashboardServiceValidation.scala:135-139`) maps an omitted key through
  `normalizeText(None, Default...)`, and both defaults are `"transparent"` (`RequestValidation.scala:37-38,50-54`).
  So `{appearance:{gridBackground:"#111"}}` resets `background` to `transparent`. The UI always sends both keys
  (`DashboardAppearanceEditor`), so it never hits this. D3's planned schema `z.object({background?, gridBackground?})`
  would let an agent clear one key while setting the other, and "state it in the description" is the only
  mitigation planned. Because the schema shape depends on this outcome, it is a design decision, and it is already
  knowable from the code.
- **Cap-test citation: WRONG.** `stepTypeDocs.test.ts:30` is `PREFIX_LIMIT = 2048`, and `:160` measures only
  `STEP_TYPES_PREFIX` for step-writing tools. No test checks that `place_outputs`, `create_content_panel` or
  `update_dashboard` descriptions stay at or under 4096. The existing guard `scheduleTools.test.ts:214-222` asserts
  that `update_dashboard` does NOT accept appearance. It must be inverted, not merely kept green, and the plan does
  not say so.
- **D4 enumeration scope:** bounded by `ApiRoutes` composition, method-stated, and matches HEL-883's "walk every
  backend route field" (read via Linear). Acceptable; see the non-blocking note on excluded groups.
- **Spec deltas:** both MODIFIED blocks copy the full existing requirement text and every existing scenario
  (checked against `openspec/specs/mcp-edit-in-place-tools/spec.md` and `openspec/specs/mcp-output-tools/spec.md`).
  The `mcp-output-tools` invalid-form scenario hard-codes "status 400", which inherits the 404 defect above.
- **Tasks are red-first:** 1.1/1.2 red, then 2.x, with mutations in 3.4. Correct in structure.
- **File sizes:** placements.ts 104, placementsHandlers.ts 95, panels.ts 158, dashboards.ts 253, writeEdits.ts 262,
  scheduleTools.ts 117. There is room to grow.

### Verdict: REFUTE

### Change Requests

1. **D1 / task 2.1: do not normalize `place_outputs` appearance with `withCompleteChartAppearance` as is.** It
   injects `chartType: "line"` (`panels.ts:37`), which overrides the Output's `config.chartType`
   (`resolvePanelChartType.ts:14`). The backend's own PATCH merge deliberately avoids this
   (`ChartAppearance.scala:23-25`). Specify a placement normalization that completes the required
   `ChartAppearance` fields but never sets `chartType` unless the caller supplied it. State the target equivalence:
   the same stored appearance as `place_outputs` followed by `update_panel_appearance` with the same object. Add a
   red test: placing an Output whose `config.chartType` is `bar` with `appearance: {chart: {legend: {...}}}` sends a
   batch item with no `chart.chartType`. Also add a real-backend check in section 3 that the created panel's stored
   chart has no `chartType`. Update the Risks bullet so it no longer says the handler test resolves the risk.
2. **D2 / task 3.1 / `mcp-output-tools` spec scenario: correct the expected statuses.** Unknown or foreign
   `config.dataSourceId` is a deliberate **404** on `POST /api/panels` (`FormBindingValidator.scala:30-32,51`,
   pinned by `FormPanelRoundTripSpec.scala:128-130`). It is not a defect, so remove the "non-400 means escalate"
   rule for it. Define "typed error" as the `HelioApiError (status <s>) for <url>: <reason>` result with the
   backend's own status: 400 for decode, `validateConfig` and schema-consistency failures; 404 for an unknown or
   unowned source. Then re-enumerate task 3.1's invalid cases from the code with the expected status for each:
   missing `dataSourceId` → 400; undeclared field → 400; bad control → 400; non-dataset source → 400; unknown or
   foreign source → 404. Drop "missing `fields`" or state that it is accepted (`FormPanel.scala:252-254`), unless
   the executor proves otherwise. Change the spec scenario's "status 400" to name the class and the backend's
   status.
3. **D2 / task 2.2: the form docs must describe the `POST /api/panels` wire, not the proposal wire.** The binding
   is `config.dataSourceId` (with `config.fields`, optional `config.submit`). The proposal text (`proposal.ts:154-157`)
   says the opposite ("NEVER put the binding in `config.dataSourceId`"), so it must be neither shared nor pointed
   to without a correction. Specify the keys from `FormPanelConfig.AllowedKeys` (`FormPanel.scala:218`) and
   `FormFieldSpec.AllowedKeys` (`:38`). Add a red drift test asserting that the `create_content_panel` description
   names `config.dataSourceId` and does not tell the agent to use a top-level `dataSourceId`.
4. **D3 / task 2.3 / task 3.2: decide the partial-appearance semantics now.** PATCH replaces the whole
   appearance object: an omitted key resets to `"transparent"` (`DashboardServiceValidation.scala:135-139`,
   `RequestValidation.scala:37-38`). Choose one option and record why:
   - (a) require both `background` and `gridBackground`, matching the UI, which always sends both; or
   - (b) keep both optional and read-merge from `get_dashboard`'s record before the PATCH (note the
     last-writer race); or
   - (c) keep both optional and state the reset loudly in the description, with a test.

   Task 3.2 then confirms the chosen behavior against the real backend instead of discovering it. Also state the
   accepted values: any string, trimmed, with blank meaning default (`normalizeText`). The spec requirement must
   say which option holds.
5. **Risks / task 2.4 / task 1.2: fix the cap-test citation and name the guard to invert.** `stepTypeDocs.test.ts:30`
   is a 2048 limit on one prefix for step-writing tools; it does not cover these three tools. Add an explicit red
   assertion that the `place_outputs`, `create_content_panel` and `update_dashboard` descriptions are each 4096
   characters or fewer. Task 1.2 must also name `scheduleTools.test.ts:214-222` (asserts `update_dashboard` does NOT
   accept appearance) as a guard to rewrite into the positive drift guard, not "keep green".

### Non-blocking notes

- D4: list the route groups excluded from the enumeration (admin/owner-tier such as `/api/admin/usage`,
  unauthenticated auth and public routes) by name, each with a one-line reason. This makes the exclusion itself
  re-derivable rather than implicit.
- The `place_outputs` description should say that per-item `appearance` is create-time and uses the same keys as
  `update_panel_appearance` (background/color/transparency/chart). Per CR1, it should also say that omitting
  `chart.chartType` keeps the Output's chart type.
- The design's statement "No follow-up PATCH: the batch stays one all-or-nothing request" is true for appearance.
  `place_outputs` already makes a follow-up `auto_layout_dashboard` call for sized items
  (`placementsHandlers.ts:54-79`), and that is unchanged; do not word the description as "one request" overall.
