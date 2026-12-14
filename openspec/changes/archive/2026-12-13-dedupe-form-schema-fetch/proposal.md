## Why

A dashboard load requests each form panel's declared schema twice (reported: 4 `GET /api/data-sources/:id/schema` for
a dashboard with 2 forms). Every request counts against the per-user `/api` budget of 120 per 60 s, and HEL-2109's
intermittent e2e failure came from that budget running out. The duplicate is pure waste: the second response is the
same as the first.

## What Changes

- Root-cause the second request (probe: it is React.StrictMode's dev-build remount; production already makes one
  request per form), for the form's owner (`/api/data-sources/:id/schema`) and a non-owner editor
  (`/api/panels/:id/form-schema`). By owner ruling (`dedupe-dev-double`) the dev-build double is fixed too, because
  that build spends the e2e request budget.
- Share one in-flight schema request per key across overlapping mounts, so each form's schema is requested at most
  once per dashboard load in every build. A new request happens only when its inputs change (the bound source, the
  panel, the viewer's ownership), on the panel's Retry action, or on a new dashboard load.
- Add a dev-build request-count test that is red on current code and green after, on a dashboard with 2 forms, and
  re-measure the production build once (must stay at 1 per form).
- No change to what a form renders, its loading/error/retry states, counter forms, or the deleted-source error.

## Capabilities

### New Capabilities

### Modified Capabilities
- `form-panel-rendering`: the schema-loading requirement gains an "at most once per dashboard load" bound.

## Non-goals

- Caching schemas across dashboard loads or across tabs, or live-updating a form when another tab edits the schema.
- Reducing any other dashboard-load request (panel list, rows, status polling).
- Backend changes: both routes are unchanged.

## Impact

- `frontend/src/features/panels/ui/form/` (and whatever component the probe names as the second caller).
- A new jest and/or e2e request-count test. No API, schema or migration change.
