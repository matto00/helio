# HEL-2031: Move "Ask about this dashboard" into the panel menu as "Ask about this panel"

## Description

The dashboard toolbar has three ways to ask an agent something: "Ask about this dashboard", a general conversation button, and "Refine with AI". That is too many. The owner wants the ask to be about one panel and to live where the panel's other actions are.

### What changes

* The dashboard-level "Ask about this dashboard" entry becomes "Ask about this panel", an item in each panel's ⋮ menu.
* The ask sends that panel's context: its Output, and the question scoped to that panel. Today the ask is built around the whole board. The ask route and prompt need to carry one panel and its Output, not the board's Output list.
* The answer keeps the existing ask presentation: citations, the ungrounded and truncated errors, and pin as insight where allowed.

## Acceptance criteria

- [ ] Every Output panel's ⋮ menu has "Ask about this panel", and the dashboard toolbar no longer shows "Ask about this dashboard".
- [ ] An ask from a panel grounds its answer on that panel's Output. A test shows that the tool loop's scope is the one Output, and that an id outside it gets an error result.
- [ ] Grantee and tier rules stay as they are for the dashboard ask (owner or grantee only, free tier 403, beta weight charged once).
- [ ] The seam fixtures (`shared-test-fixtures/ask/`) and the ask e2e specs are updated, and they pass.

## Agent notes

The existing routes are `POST /api/dashboards/:id/ask` and `POST /api/outputs/:id/ask` (HEL-1745), and the web client is `features/ask`. The Output route may already be most of what a panel ask needs. Check before adding a route.

Sibling ticket (HEL-2032, NOT this run): consolidating the other two entry points (removing the general conversation button, and restyling "Refine with AI").

## Driver constraints (binding for this run)

- Touch only the ask entry point in the toolbar (HEL-2032 owns the conversation button and "Refine with AI").
- Non-Output panels (markdown, image, form, and `group` if HEL-2028 lands first) get no "Ask about this panel" item. Merge main before the final gate.
- Prove it in the running app in both themes, desktop and 390 px, red-first.
- Avoid SourceDetailPanel and warning CSS (HEL-2010).
