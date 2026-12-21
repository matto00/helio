## Why

A dashboard pick is sometimes undone: the user picks B, the view switches to B and at once switches back to A, and nothing further happens. The product is at fault, not the test. `DashboardRoute` writes the routed id into the selection from a passive effect. A pick that lands after the route has rendered but before that effect has run is overwritten by the older route id.

## What Changes

- `DashboardRoute` selects the routed dashboard in the same step in which the route renders (a layout effect), so no click or key press can land between the two.
- A deterministic jest test performs a pick at exactly that moment, for each picker shape, and fails on today's code.
- No visible behaviour changes otherwise. HEL-2185's rules stay as they are.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `frontend-dashboard-selection-flow`: adds the requirement that a pick is never undone by the route it replaces.

## Impact

- `frontend/src/features/dashboards/ui/DashboardRoute.tsx` (one effect and its comment), plus a new jest file.
- No API, schema, migration or dependency change.

## Non-goals

- Changing how pickers write the selection, or the rules in `useRouteFollowsSelection` and `useBareRouteRedirect`.
- Changing timeouts or retries in `hel2079-move-focus-lists.spec.ts`.
