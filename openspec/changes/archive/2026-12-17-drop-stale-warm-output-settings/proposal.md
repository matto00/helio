## Why

A dashboard's warm copy (in memory and stored in the browser) holds the Output metadata of the Outputs its panels
show. Nothing invalidates that copy when an Output's settings change, so returning to the dashboard, by address or
inside the app, puts the old chart note or metric settings back, and a reload does not fix it (HEL-2172).

## What Changes

- `GET /api/dashboard-changes` reports, per bound Output, when its settings last changed (`settingsUpdatedAt`,
  from `outputs.updated_at`), alongside the existing `dataUpdatedAt`. Additive; no migration.
- The client treats a warm copy (stored or in memory) as invalid when any bound Output's settings changed after
  the copy's panel list was captured, so the dashboard loads cold and shows the saved settings. This covers a
  change made in another tab, by another person, or by an agent.
- An Output update made in this tab drops (or recaptures) the warm copies of the dashboards that show that Output,
  so the same tab never restores its own pre-edit settings.
- A dashboard whose Outputs did not change keeps opening from its warm copy.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `dashboard-change-signals`: each `outputs` entry gains `settingsUpdatedAt`; an Output settings edit advances it.
- `dashboard-tabs`: a warm copy (in memory and stored) is invalid once a bound Output's settings changed after
  capture; an own Output update in this tab drops the affected copies.

## Non-goals

- No change to how row windows are validated (`dataUpdatedAt` rules stay as they are).
- No migration and no new index: `outputs.updated_at` exists and is already read through the joined row.
- No change to `contentUpdatedAt` semantics (Home's "recently changed" keeps its meaning).
- Not touching the panels lifecycle files HEL-2171 owns (`panelsLifecycleCases.ts`, `usePanelUpdatesFlush.ts`) or
  the assistant surfaces HEL-1875 owns.

## Impact

- Backend: `DashboardChangesRepository` data query, `DashboardChange` model, `DashboardChangesProtocol`.
- Contract: `schemas/dashboards/dashboard-change-output.schema.json` (new required field).
- Frontend: `tabTypes.ts` (`DashboardChange`), `warmValidity.ts`, `warmRestore.ts`/in-memory activation path,
  `warmListeners.ts` (Output update own-write source).
