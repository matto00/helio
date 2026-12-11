# Round-trips: every `DashboardAppearance` construction site (HEL-2029, tasks 2.1 / 4.6)

Enumerated by grep over the tree at implementation time, not copied from design.md D2. Each site is kept (carries
`canvas`) or has a stated reason it need not.

## Backend (`DashboardAppearance(` / `DashboardAppearancePayload(`)

| Site | Kept or why |
| --- | --- |
| `domain/model/DashboardModels.scala` (case class + `Default`) | Kept: `canvas: Option[DashboardCanvas] = None`; `Default` has none (a new dashboard is the default kind). |
| `services/dashboards/DashboardServiceValidation.scala` (`normalizeAppearance`, `validateSnapshotPayload`) | Kept: decodes `canvas` strictly (400 naming the field, no clamp), lowercases hex; replace semantics (absent clears). |
| `api/protocols/dashboards/DashboardProtocol.scala` (`dashboardAppearanceFormat`, payload, response, `PublicDashboardBackground`) | Kept: lenient read of a stored value (bad canvas reads absent), omits the key when absent, never `null`. |
| `infrastructure/persistence/dashboards/DashboardSnapshotRepository.scala` (export, import) | Kept: export writes `canvas` through `DashboardCanvas.encode`; import uses `decodeLenient`, but a request body with a bad canvas is rejected earlier by `validateSnapshotPayload`. |
| `services/patchsets/PatchSetUndoInverse.scala` | Kept: the inverse payload passes `response.appearance.canvas`. |
| `services/patchsets/PatchSetApplyRollback.scala` (+ `fullDashboardInverse`) | Kept: the inverse passes `prior.appearance.canvas`. |
| `api/routes/dashboards/PublicPanelListResolver.scala` | Kept: builds `dashboardBackground` field by field (colour, grid colour, canvas); no appearance object is forwarded wholesale. |
| Duplicate (`POST /api/dashboards/:id/duplicate`) | Kept: copies the stored appearance record, so the canvas is copied (spec: `ApiRoutesDashboardCanvasSpec`). |
| Conflict check / fingerprint (`DashboardCanvasPathsSpec`) | Kept: both compare the whole case class, so `canvas` participates. |

No migration: `appearance` is a JSON text column and `canvas` is an optional key.

## Frontend

| Site | Kept or why |
| --- | --- |
| `features/dashboards/types/dashboard.ts` (`DashboardAppearance.canvas?`, `DashboardBackground`) | Kept. |
| `features/dashboards/services/publicDashboardBackground.ts` (parser) | Kept: unknown shape reads as the default background, never throws. |
| `features/dashboards/services/publicDashboardService.ts` | Kept: parses `dashboardBackground`; optional on the type so older mocks stay valid, the viewer defaults it. |
| `DashboardAppearanceEditor.tsx` (draft, preview, save) | Kept: one `draftAppearance` memo feeds preview and PATCH; only the Color kind carries colours, only a canvas kind carries `canvas` (omitted, never null). |
| `DashboardAppearanceEditor` cancel / reset | Kept: `resetDraftAppearance` re-derives kind, gradient and texture from the saved appearance. |
| `PanelList.tsx` `effectiveDashboardAppearance` (preview or saved) | Kept: the value passes whole into `useDashboardCanvasStyle`. |
| `App.tsx` shell | Kept: same hook, same appearance. |
| `PublicDashboardViewerPage.tsx` | Kept: `backgroundToAppearance(background)`. |
| `theme/appearance.ts` (`defaultDashboardAppearance`) | No canvas by design (the default kind). |
| `theme/theme.ts` presets (`DASHBOARD_APPEARANCE_PRESETS`) | Flat colour presets only; gradient presets are a separate list. |
| Test factories with literal appearances | Unchanged: `canvas` is optional, so no literal needed it. |
