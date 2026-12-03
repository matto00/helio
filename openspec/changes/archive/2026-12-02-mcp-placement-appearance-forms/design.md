## Context

See proposal.md for why. Current tree (after HEL-1945's split):
- `helio-mcp/src/tools/placements.ts` (104 lines) registers `place_outputs` (item schema `:58-66`, no `appearance`) and
  `create_content_panel` (`:94` type enum without `form`, `:96` `appearance`). Logic in `placementsHandlers.ts`.
- `helio-mcp/src/helioApi/panels.ts`: `placeOutputs` (`:114`) sends `{title, type:"output", config:{outputId}}` per
  item to `POST /api/panels/batch`; `createContentPanel` (`:136`) posts `POST /api/panels` and normalizes `appearance`
  through `withCompleteChartAppearance` (`:43`).
- Backend `PanelProtocol.scala`: `CreatePanelBatchItem` already carries `appearance: Option[PanelAppearancePayload]`;
  `CreatePanelRequest` too. Form creation runs `PanelCreateBuilder`'s form checks (`rejectInconsistentForm`,
  `PanelBindingChecks` dataSourceId existence/ownership).
- `update_dashboard` (`tools/writeEdits.ts:159`, description `UPDATE_DASHBOARD_DESCRIPTION` in `scheduleTools.ts:70`)
  PATCHes `{name}` only via `helioApi/dashboards.ts:99`. `UpdateDashboardRequest` (`DashboardProtocol.scala:83`) has
  `name`, `appearance: DashboardAppearancePayload(background, gridBackground)`, `layout`, `expectedLayoutVersion`.
- `getDashboard` (`helioApi/dashboards.ts:55`) returns the list record (which carries `appearance`) plus panels.
- Forms are already creatable over MCP only as part of a whole dashboard (`propose_dashboard`/`apply_proposal`/
  `replace_dashboard_contents`, `formProposalSeam.test.ts`, HEL-1148).

## Goals / Non-Goals

Goals: the three tool changes in proposal.md, one source of truth (the backend PATCH field the UI uses), a recorded
surface enumeration. Non-goals: any backend route change (if one proves necessary, STOP and escalate), new MCP-side
validation duplicating backend rules, fixing the enumeration's other gaps.

## Decisions

**D1 place_outputs appearance rides the batch request, never inventing a chart type.** Each item's optional
`appearance` (`z.record`, same keys as `update_panel_appearance`: background/color/transparency/chart) is passed
through `placeOutputsHandler` to `api.placeOutputs`, which adds it to that item only when present. Normalization: a
NEW placement helper whose completion base equals the backend's `ChartAppearance.Default.copy(chartType = None)`
(`ChartAppearance.scala:27-41`, including `axisLabels.x/y.label = ""`), NOT `panels.ts`'s `DEFAULT_CHART_APPEARANCE`
minus `chartType` (its `"X Axis"`/`"Y Axis"` labels, `panels.ts:33-35`, would render as literal axis titles). The
caller's chart keys overlay that base shallowly: top-level `seriesColors`/`legend`/`tooltip`/`axisLabels`/`chartType`
replace wholesale, matching `ChartAppearance.applyPatch`. It NEVER sets `chart.chartType` unless the caller supplied it;
a non-chart appearance (no `chart` key) is sent as given. `withCompleteChartAppearance` is NOT
reused: its default carries `chartType: "line"` (`panels.ts:37`), and a panel's own `appearance.chart.chartType` wins
over the Output's `config.chartType` (`frontend/.../resolvePanelChartType.ts:14`), so it would silently turn a bar
Output into a line chart. Target equivalence: the stored appearance equals what `place_outputs` followed by
`update_panel_appearance` with the same object stores today (the backend PATCH merge never invents `chartType`,
`ChartAppearance.scala:23-25`). Executor verifies the helper's required-field set against the backend decode, and the
equivalence on the real backend (task 3.1b). The appearance adds no request; sized items still get the existing
follow-up `auto_layout_dashboard` call (`placementsHandlers.ts:54-79`), so descriptions never say "one request"
overall. (Content panels keep their existing `withCompleteChartAppearance` behavior; harmless, as they render no chart.) Alternative (create then patch per panel) rejected: the N+1 the ticket removes, and not atomic.

**D2 forms via create_content_panel.** Add `"form"` to the enum (tool, handler and `HelioApi` types). A form is a
non-Output, single, source-bound panel; `place_outputs` is Output-only, and the proposal tools create forms only as part
of a whole dashboard. `create_content_panel` already posts `POST /api/panels`, which decodes `FormPanelConfig` and runs
`validateConfig`, `rejectMissingDataSource` and `rejectInconsistentForm` (`PanelCreateBuilder.scala:93-114`), so this
needs no new route and duplicates no validation. The tool's title drops the "text/markdown/image/divider" wording.
Form docs describe the `POST /api/panels` wire, written from `FormPanelConfig.AllowedKeys` (`dataSourceId`, `fields`,
`submit`; `FormPanel.scala:218`) and `FormFieldSpec.AllowedKeys`/`ValidControls` (`:38-42`): the binding is
`config.dataSourceId` (a dataset source the caller owns); `submit`'s closed keys (`writeMode`, `label`,
`resetOnSuccess`; `FormPanel.scala:153`) are named, with `writeMode` limited to its accepted value (`:362-364`). They are NOT taken from or pointed at `tools/proposal.ts`'s
form text, whose wire is the proposal's top-level `dataSourceId` (`proposal.ts:154-157`) and would make every
`POST /api/panels` form create fail. A drift test asserts the description names `config.dataSourceId` and never tells
the agent to use a top-level `dataSourceId`.
"Typed error" = an `isError` result `HelioApiError (status <s>) for <url>: <backend reason>` via the existing `guarded`
path, carrying the backend's own status. Expected per case (from the code; executor confirms on the real backend):
missing `config.dataSourceId` → 400; field not declared in the dataset → 400; invalid control → 400; non-dataset
source → 400; unknown or unowned source → 404 (deliberate anti-probing, `FormBindingValidator.scala:30-32,51`, pinned
by `FormPanelRoundTripSpec.scala:128-130`; not a defect). Missing `fields` decodes to an empty list and is accepted
(`FormPanel.scala:252-254`); the description says so only if confirmed. If a case answers differently from this table
(e.g. a 500), escalate rather than patch around it in MCP.

**D3 dashboard appearance extends update_dashboard.** Principle: a field gets a dedicated tool when it has its own write
semantics; it shares the plain-PATCH tool when it is last-writer-wins metadata. `layout` has dedicated tools because it
carries a version precondition (`expectedLayoutVersion`, `DashboardServiceValidation.scala:116-119`), 409 conflicts and
breakpoint packing. `name` and `appearance` are unconditional PATCH fields on the same request, so they share
`update_dashboard` (as `update_panel` carries title and appearance). `update_panel_appearance` is not the precedent to
copy: it exists for the panel's nested `chart` deep-merge, which dashboard appearance (two flat strings) lacks.
Alternative (`update_dashboard_appearance`) rejected: two tools for one PATCH with identical semantics.
Partial semantics (decided, option a): the backend REPLACES the whole appearance; an omitted key resets to
`"transparent"` (`DashboardServiceValidation.scala:135-139`, `RequestValidation.scala:37-38`). So `appearance`
REQUIRES both `background` and `gridBackground` (strict `z.object`), matching the UI, which always sends both
(`DashboardAppearanceEditor.tsx`). Chosen over (b) read-merge (a list call per write plus a last-writer race on a
value the agent never saw) and (c) optional-with-warning (a silent reset an agent will hit). The description tells the
agent to read current values with `get_dashboard` when changing only one. Accepted values: any string, trimmed; blank
means the default `transparent` (`normalizeText`). `name` becomes optional non-empty; a handler rejects
neither-supplied before any request. `updateDashboard` takes an input object and sends only supplied keys.
Readback: `get_dashboard` returns the list record's `appearance` (`helioApi/dashboards.ts:55-86`,
`apiTypes/dashboards.ts:41`); a test pins it. UI parity: the frontend writes the same field
(`dashboardService.ts:43-50`, dispatched from `DashboardAppearanceEditor.tsx:195`).
Drift guard: `scheduleTools.test.ts:214-222` (asserts `update_dashboard` does NOT accept appearance) is REWRITTEN into
the positive guard: the description names exactly the schema's accepted fields (`dashboardId`, `name`, `appearance`
with `background`/`gridBackground`), the replace semantics and the return shape, and no longer says appearance is
unexposed. The stale comment at `dashboards.ts:97` is corrected.

**D4 the enumeration.** Executor writes `mcp-surface-enumeration.md` in the change dir and persists it with
`persist-evidence.sh HEL-1312` (to `.concertino/runs/HEL-1312/evidence/`). Scope: every route `ApiRoutes` composes
that an authenticated, non-admin user can call, its request-body/query fields, and whether an MCP tool exposes each
(tool name) or not. Excluded groups are listed by name with a one-line reason each (admin/owner-tier such as
`/api/admin/usage`; unauthenticated auth, OAuth and connector-completion routes; public/share-token routes; `/health`).
Each unexposed field is marked addressed (this PR) or deferred with a reason. Deferred groups feed one follow-up triage
escalation at Delivery. It states its method so it can be re-derived.

## Risks / Trade-offs

- [Placement normalization diverges from place-then-patch] → red test that a `chart` appearance without `chartType`
  is sent without one, plus a real-backend check that the stored chart has no `chartType` (task 3.1b).
- [Descriptions exceed 4096] → no existing test covers these tools (`stepTypeDocs.test.ts:30` is a 2048 prefix limit
  for step tools only); add an explicit ≤4096 assertion for each of the three descriptions.
- [Requiring both appearance keys is stricter than the backend] → it removes a silent reset; stated in description.
- [Enumeration is large] → method stated; fields grouped per route; correctness spot-checked by evaluator.
- [File growth] → `writeEdits.ts` 262, `placements.ts` 104; any file past ~400 lines is split in this PR.

## Migration Plan

None: additive tool inputs. Hosted connector needs an owner redeploy (out of scope).

## Planner Notes

- Self-approved: D1-D3 add optional inputs only; no breaking change (`update_dashboard` with only `name` behaves as
  before). No new dependency. No backend change expected (premise validation confirmed both PATCH and batch fields).
