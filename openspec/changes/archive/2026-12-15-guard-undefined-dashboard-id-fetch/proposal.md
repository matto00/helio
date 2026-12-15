## Why

`GET /api/dashboards/undefined/panels` was seen once, with no recorded steps. It was not reproduced on about 25
navigation paths and its cause is unknown. Every dashboard-scoped path is an unguarded template literal, so any caller
holding a missing id sends a bad request. The owner chose to ship the guard alone (2026-12-15), waiving "find the path"
and "a test drives that path".

## What Changes

- One shared builder for `/api/dashboards/:id...` request paths that refuses a missing id (`undefined`, `null`, empty, or
  the strings `"undefined"`/`"null"`) before the network. Every dashboard-scoped service call uses it.
- The panel-list fetch is skipped, and reported on the console, for a missing id.
- A missing id is never stored as the selected dashboard, so the app shows its existing "no dashboard" state instead of
  a skeleton that never ends.
- A lint selector, with guard-check cases and a mutation proof, reports a raw `/api/dashboards/${...}` template.

## Capabilities

### New Capabilities

- `dashboard-scoped-request-guard`: the web client's dashboard-scoped calls never go out without a real dashboard id.

### Modified Capabilities

(none)

## Impact

- Frontend services, the panels thunk, `dashboardsSlice`, `eslint.config.cjs`, and the two `check-api-url-guard` scripts
  (a pre-commit gate-chain change). No API, schema or backend change.

## Non-goals

- Claiming the original request is explained or fixed.
- HEL-2144 (URL keeps the previous id on dashboard switch).
