## Why

When a dashboard's panel list request fails, the desktop meta row still reads "0 panels". The panel area shows the
error banner, but the meta row states a made-up fact that reads as "this dashboard is empty". The meta row spec already
says a fact the client cannot determine is omitted, never shown with a made-up value; the failed list breaks that.

## What Changes

- When the panel list for the selected dashboard has failed to load, the meta row omits the panel count fact. The
  error banner in the panel area stays the one place the failure is reported (DESIGN.md section 7: never swallow a
  failed fetch; the banner already does not).
- Only the count is affected. For the owner the refresh and source facts are already absent in that state (they derive
  from the panels). For an editor or viewer they come from the separate panel-status route; when that route answered,
  they are real facts and keep rendering. "View only" and the save state keep rendering as today.
- A successfully loaded empty dashboard still reads "0 panels". The loading state is unchanged.

## Capabilities

### New Capabilities

### Modified Capabilities

- `dashboard-meta-row`: the panel count is omitted when the dashboard's panel list failed to load.

## Impact

- `frontend/src/app/dashboardMeta/DashboardMetaRow.tsx`, `DashboardMetaFacts.tsx` (and their tests).
- No backend, schema or API change.

## Non-goals

- The loading state, which today also renders "0 panels" from the same empty-panels path: kept as is (driver brief);
  listed as a follow-up candidate.
- The phone refreshed line: it renders no panel count.
- Any change to the panel-list error banner itself (HEL-2103).
