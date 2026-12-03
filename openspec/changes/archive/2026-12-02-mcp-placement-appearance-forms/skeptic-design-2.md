## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD aa05383c4e199e9897f770e60bce6a84a6a831d1 (the planning artifacts are untracked in the change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/mcp-placement-appearance-forms/HEL-1312`.
Lane constraints read. No servers were started and no .env file was read.

### Round-1 change requests: are they addressed?

- **CR1 (no invented chartType): mostly addressed, with one new defect below.** D1 now forbids
  `withCompleteChartAppearance`, sets the target equivalence to place-then-`update_panel_appearance`, and adds a red
  test (task 1.1) plus a real-backend check (task 3.1b). I confirmed the premise again: `PanelAppearance.Default`
  (`PanelAppearance.scala:11-15`) has no chart, and the PATCH merge uses `ChartAppearance.Default.copy(chartType = None)`
  as its base (`PanelAppearance.scala:84`).
- **CR2 (statuses): addressed against the code.** Missing `config.dataSourceId` → 400 (`FormPanel.scala:360`,
  "dataSourceId is required"). Bad control → 400 (`:337-338`). Undeclared field → 400 (`FormSchemaConsistency` via
  `FormBindingValidator` `BadRequest`). Non-dataset source → 400 (`FormBindingValidator.scala`, "form panels must be
  bound to a dataset source"). Unknown or unowned source → 404 ("Data source not found"). Missing `fields` → empty
  list (`FormPanel.scala:252-254`), recorded rather than asserted. The spec now has separate 400 and 404 scenarios.
- **CR3 (form docs from the POST wire): addressed.** D2 sources the docs from `FormPanelConfig.AllowedKeys`
  (`FormPanel.scala:218`, `dataSourceId`/`fields`/`submit`) and `FormFieldSpec.AllowedKeys`/`ValidControls`
  (`:37-41`). It explicitly forbids reusing `proposal.ts`'s top-level-`dataSourceId` text, and adds a drift test.
- **CR4 (dashboard partial semantics): addressed. Option (a) was chosen, with reasons.** I confirmed the replace
  semantics in `DashboardServiceValidation.scala:135-139` and that both `normalizeDashboard*Background` calls use
  `normalizeText(..., "transparent")` (`RequestValidation.scala:37-38,50-54`). The spec requirement states it, and
  there is a reject scenario.
- **CR5 (cap test and guard inversion): addressed.** Task 1.2 names `scheduleTools.test.ts:214-222`, which I
  confirmed is the negative appearance/layout guard. It also adds a ≤4096 assertion for each of the three
  descriptions.

### New review

- **D1's completion defaults are unspecified, and the only defaults in helio-mcp are wrong for the stated
  equivalence: DEFECT.** The create-side `PanelAppearancePayload.chart` is a strict `ChartAppearance`
  (`PanelProtocol.scala:15-20`, `jsonFormat4`). The create path stores `p.chart` verbatim
  (`PanelServiceHelpers.scala:55-64`). So whatever base the new helper fills in is exactly what gets stored. The
  PATCH path that D1 claims equivalence with merges over the backend's `ChartAppearance.Default`, whose axis labels
  are `Some("")` (`ChartAppearance.scala:34-39`, the F-095 "no placeholder axis title" fix). The only chart defaults
  in helio-mcp are `DEFAULT_CHART_APPEARANCE` (`helio-mcp/src/helioApi/panels.ts:20-38`), whose axis labels are
  `"X Axis"` / `"Y Axis"` (`:33-35`). The most natural implementation of "complete the required fields but drop
  chartType" is `{...DEFAULT_CHART_APPEARANCE minus chartType, ...chart}`. That would store `"X Axis"`/`"Y Axis"`,
  and the frontend renders them as axis names (`frontend/src/utils/chartAppearance.ts:222,230`,
  `name: chart.axisLabels.x.label || undefined`). The result: every chart placed with a chart appearance would show
  literal placeholder axis titles. That is an F-095 regression, and it diverges from place-then-patch, which stores
  `""`. Task 1.1's red test pins only "no chartType", so it would not catch this. Task 3.1b would catch it only if
  the executor compares the whole stored chart. The design also leaves open whether the helper overlays the
  caller's chart shallowly (the PATCH path replaces `legend`/`tooltip`/`axisLabels` wholesale and requires each to
  be complete, `ChartAppearance.scala:110-155`). A shallow overlay matches that, but the design should say so.
- **proposal.md is stale relative to D2: minor contradiction.** proposal.md "What Changes" still says "an invalid
  form config surfaces the backend's 400 as a typed tool error", but D2 and the spec now make an unknown or unowned
  source a 404.
- D3 extend-vs-new-tool principle: sound and recorded (version precondition on `layout` only,
  `DashboardServiceValidation.scala:116-119`).
- D4: excluded groups are now named, each with a reason. The method is stated. Acceptable.
- Tasks: red-first (1.x committed red before 2.x), mutations in 3.4, real-backend checks in 3.1/3.1b/3.2/3.3,
  enumeration in 4.1. Every AC maps to a task: AC1 → 1.1/2.1/3.1b; AC2 → 2.2/3.1; AC3 → 1.2/2.4; HEL-883 ACs →
  2.3/3.2/3.3/4.1/1.2.

### Verdict: REFUTE

### Change Requests

1. **D1 / task 2.1 / task 1.1: specify the placement helper's completion base and overlay depth.** The base MUST
   equal the backend's `ChartAppearance.Default.copy(chartType = None)`
   (`backend/.../domain/model/ChartAppearance.scala:27-41`), including `axisLabels.x/y.label = ""`. It MUST NOT be
   `panels.ts`'s `DEFAULT_CHART_APPEARANCE` minus `chartType`, whose `"X Axis"`/`"Y Axis"` labels (`panels.ts:33-35`)
   would render as literal axis titles (`frontend/src/utils/chartAppearance.ts:222,230`) and break the stated
   place-then-patch equivalence. State that the caller's chart keys overlay the base shallowly (top-level
   `seriesColors`/`legend`/`tooltip`/`axisLabels`/`chartType` replace wholesale, matching `ChartAppearance.applyPatch`).
   Extend task 1.1's red test: a placement with `appearance: {chart: {legend: {...}}}` sends a chart whose
   `axisLabels` labels are `""` and that has no `chartType`. Task 3.1b compares the WHOLE stored `chart` object of
   the two paths, not only `chartType`.
2. **proposal.md "What Changes": align the form error wording with D2.** Say the tool surfaces the backend's
   status: 400 for an invalid config, 404 for an unknown or unowned source.

### Non-blocking notes

- When task 1.2 rewrites `scheduleTools.test.ts:214-222` into the positive guard, keep its still-true half: the
  description must not advertise `layout` as accepted (the spec says "SHALL NOT accept `layout`").
- The form docs could name `submit`'s closed keys (`writeMode`, `label`, `resetOnSuccess`; `FormPanel.scala:153`),
  and note that `writeMode` must be the default (`:362-364`), so agents do not trip the 400.
- The `create_content_panel` form path also goes through `withCompleteChartAppearance` if a caller passes a chart
  appearance on a form. That is harmless (forms render no chart), but it is the existing content-panel behavior,
  not new.
