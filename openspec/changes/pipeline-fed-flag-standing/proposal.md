## Why

HEL-1863 marks an Output panel `outputAccess: "removed"` when its Output's creator lost edit standing on the dashboard or
the pipeline, and the client's `feedingOutputIds` skips such panels. The dashboard list's `hasPipelineFedPanels`
(HEL-1646) still counts them. On a dashboard whose Output panels are all removed, the phone skeleton reserves the
refreshed-line slot from the list flag and collapses it once panels load: a small layout shift.

## What Changes

- `hasPipelineFedPanels` on `GET /api/dashboards` counts only Output panels whose bound Output is live on that
  dashboard, decided by the same standing predicate HEL-1863 introduced (`OutputStanding.Predicate`, reused, not
  copied).
- The flag stays one statement for the whole page (it replaces the existing per-page statement, it does not add one).
  Statements per list request are measured before and after.
- The single-dashboard `liveOutputIds` and every HEL-1863 read path are unchanged.

## Non-goals

- No client change: the client already decides from loaded panels; only the server's pre-load hint changes.
- No query-count cap machinery (HEL-2003).
- No change to what "live" means, to `outputAccess`, or to any other route.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `mobile-dashboard-meta-line`: the "Dashboard list carries a pipeline-fed flag" requirement counts only panels whose
  Output is live under the HEL-1863 standing predicate.

## Impact

- Backend: `DashboardService.findAllWithPipelineFedFlag`, the page-wide flag query (moved beside
  `OutputStandingOps.liveOutputIds` so it shares the predicate), and its tests.
- Schema: the `hasPipelineFedPanels` description in the dashboard JSON Schema, if it states the old rule.
- No migration, no API shape change.
