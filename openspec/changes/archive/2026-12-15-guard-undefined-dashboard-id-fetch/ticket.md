# HEL-2135: The web client requests /api/dashboards/undefined/panels during navigation

## Description

During HEL-2053's final check, the browser console showed one `GET /api/dashboards/undefined/panels` 404 while
navigating. Something requests a dashboard's panels before it has a dashboard id.

## Acceptance criteria

* Find which navigation path fires the request and why the id is undefined at that moment. Record the steps.
* The panel fetch does not run until a real dashboard id exists.
* A test drives that path and asserts no request to `/api/dashboards/undefined/...` is made (red on current code).

## Driver brief (scope additions, verified by Planning)

* Widen beyond the literal repro: every caller that builds a `/api/dashboards/${id}/...` URL (panels, panel-status,
  export, layout, history, ask, rows, insight, provenance, share-tokens, folder, form-schema, output-meta,
  filter-capabilities, distinct-values) is checked for the same undefined/null id. A shared guard plus a static
  check is preferred over a one-site patch; the sweep is listed in design.md.
* If the request cannot be reproduced after a real effort (several navigation paths, cold and warm loads, phone and
  desktop), escalate with what was tried. No speculative fix without a red test.
* The test asserts no request to `/api/dashboards/undefined/` nor `/api/dashboards/null/`; red on current code,
  committed raw.

## Owner ruling (2026-12-15, escalation.answered: ship-guard-only-with-jest-red-and-lint-mutation)

* The bug was NOT reproduced and its cause is unknown. AC1 (find the path) is WAIVED by the owner.
* AC3 (a test drives that path) is WAIVED by the owner. Jest tests of the guard, red first, stand in for it.
* AC2 stands, limited to the guarded call sites: no such request can leave the client through them.
* Do not claim the original bug is fixed. A refused id must surface as a development error or a handled state, never as
  a panel list that loads forever.
