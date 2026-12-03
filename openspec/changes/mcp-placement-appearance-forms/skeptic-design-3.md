## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD aa05383c4e199e9897f770e60bce6a84a6a831d1. The planning artifacts are untracked in the change dir.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/mcp-placement-appearance-forms/HEL-1312`.
I read the lane constraints. I started no servers and read no .env file.

### Round-2 change requests: are they addressed?

- **R2-CR1 (placement helper base and overlay depth): ADDRESSED, and the cited code bears it out.**
  - D1 now names the base as the backend's `ChartAppearance.Default.copy(chartType = None)` and states that
    `axisLabels.x/y.label = ""`. I confirmed `ChartAppearance.scala:27-41`, where x and y are
    `ChartAxisLabel(show = true, label = Some(""))` with an F-095 comment.
  - D1 forbids `DEFAULT_CHART_APPEARANCE` minus `chartType`. I confirmed that `panels.ts:33-35` has the `"X Axis"`/`"Y Axis"` labels.
  - D1 states the shallow top-level overlay. That matches `ChartAppearance.applyPatch` (`ChartAppearance.scala:165-171`):
    each provided field replaces the stored value wholesale, and the Patch scaladoc at `:65-66` says there is no inner merge.
  - Task 1.1's red test now asserts no `chartType` and `axisLabels` x/y label `""`.
  - Task 3.1b compares the WHOLE stored chart object across the two paths.
- **The equivalence target holds on the backend.**
  - A placed panel with no appearance gets `PanelAppearance.Default`, which has no chart.
  - The PATCH path merges a chart patch over `existing.chart.getOrElse(ChartAppearance.Default.copy(chartType = None))`
    (`PanelAppearance.scala:84`). That path is reached via `PanelServiceHelpers` `applyPatchJson`.
  - The create path stores `p.chart` verbatim (`PanelServiceHelpers.normalizeAppearancePayload`). Non-chart keys
    absent on create normalize to the same defaults the PATCH path keeps.
  - So base plus shallow overlay on create equals place-then-patch for every non-null caller input.
  - `update_panel_appearance` in MCP passes its appearance through raw (`panels.ts:89-96`), so today's two-call path
    really does store the backend default and never the MCP one.
- **R2-CR2 (proposal wording): ADDRESSED.** proposal.md:11-12 now reads "400 for an invalid config, 404 for an
  unknown or unowned source". That is consistent with D2 and with both spec scenarios.

### Round-1 change requests: still addressed

- **CR1 (no invented chartType):** D1, the spec scenario "Placement appearance never invents a chart type", and tasks
  1.1 and 3.1b all cover it. `resolvePanelChartType.ts:14` confirms that a panel's own chartType wins.
- **CR2 (statuses):**
  - The D2 table matches the code. `FormPanel.scala:360` gives 400 "dataSourceId is required". `:362-364` gives the
    writeMode 400.
  - Missing `fields` is `Vector.empty` (`:250-256`). It is recorded, not asserted.
  - The spec has separate 400 and 404 scenarios.
- **CR3 (form docs from the POST wire):** these citations are correct:
  - `FormPanelConfig.AllowedKeys` is `dataSourceId`/`fields`/`submit` (`FormPanel.scala:218`).
  - `FormFieldSpec.AllowedKeys`/`ValidControls` are at `:37-41`.
  - `FormSubmitSpec.AllowedKeys` are at `:153`.

  The design forbids `proposal.ts`'s text, and a drift test is planned.
- **CR4 (dashboard partial semantics):** option (a) is decided and argued. The strict object requires both keys. The
  spec states it and has a reject scenario.
- **CR5 (cap test / guard inversion):** task 1.2 names `scheduleTools.test.ts:214-222`. I confirmed that this is the
  negative "does not advertise appearance or layout" test, and that it still keeps the layout half. There is an
  explicit ≤4096 assertion for each of the three descriptions.

### Independent review

- **AC trace:**
  - AC1 (place_outputs appearance, handler test): 1.1, 2.1, 3.1b.
  - AC2 (form plus typed error): 1.1, 2.2, 3.1.
  - AC3 (descriptions): 1.2, 2.2, 2.3, 2.4.
  - HEL-883 set and read back: 2.3, 3.2.
  - HEL-883 UI parity: 3.3.
  - HEL-883 no backend change: proposal and design, with the STOP-and-escalate rule.
  - HEL-883 enumeration: D4 and 4.1, persisted to evidence, with deferred items going to a follow-up triage escalation.
  - HEL-883 drift guard: 1.2.
  - Driver additions: the 4096 cap is 1.2/2.4, red-first plus mutations is 1.x/3.4, and file size is 5.1.
  - Every AC maps to a task.
- **No placeholders.** I found no TODO, TBD or deferred decision that blocks implementation.
- **Callers of the changed signatures:**
  - `updateDashboard(dashboardId, name)` is called only from `scheduleTools.ts:116` and `helioApi.test.ts:109`.
  - `updateDashboardHandler` is called from `writeEdits.ts:168` and `scheduleTools.handlers.test.ts:183`.
  - These are all inside the "and their tests" Impact scope.
- **File growth headroom:** placements.ts 104, placementsHandlers.ts 95, panels.ts 158, dashboards.ts 253,
  writeEdits.ts 262, scheduleTools.ts 117, scheduleTools.test.ts 228. That is ample room.
- **Spec deltas:** both MODIFIED requirements keep the prior scenarios and add the new ones consistently with D1-D3.

### Verdict: CONFIRM

### Non-blocking notes

1. **Stale prose outside the descriptions.** No task names these, and the executor should fix them in this PR:
   - `docs/agent-native.md:171`: the capability row reads "`POST /api/panels` (text/markdown/image/divider — no data
     binding)". This becomes false once forms, which are source-bound, are allowed.
   - `docs/agent-native.md` capability table: it has no dashboard-update/appearance row.
   - `helio-mcp/src/tools/writeEdits.ts:61` comment: it says create_content_panel is text/markdown/image/divider only.
   - `placements.ts:78` description sentence: "Create ONE panel with no data binding — text/markdown/image/divider
     only". D2 mentions the title, but this sentence must also change. Consider adding a drift assertion that the
     description no longer says "no data binding".
2. **Explicit-null inputs on the placement helper.** On PATCH, a `chart` key set to `null` resets that field to the
   default, or to `None` for `chartType`. On create, the strict `jsonFormat` rejects a null `legend`/`tooltip`/
   `axisLabels`/`seriesColors` with a 400. If the helper drops null-valued chart keys before the overlay, the result is
   exact place-then-patch equivalence, because the base already holds the defaults and has no chartType. Alternatively,
   leave it and accept a 400 for nulls. Either is acceptable, but decide it deliberately rather than by accident.
3. `helioApi.test.ts:109` uses the positional `updateDashboard("dash-1", "New Name")`. It needs updating with the
   signature change to an input object.
