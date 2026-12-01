## Why

The dashboard write-access rule (owner or `editor` grantee may write; viewer, public-only, no grant and deleted
dashboard may not) has two implementations: HEL-1889's Slick predicate `DashboardWriteAccess.currentAction`, used by six
panel and dashboard-contents write sites, and HEL-1898's V150 SQL function `helio_dashboard_write_access`, used by
dashboard PATCH, auto-layout and form submit. A parity spec keeps them in step. One rule should have one implementation.

## What Changes

- `DashboardWriteGuard.Enforced` routes all nine `DashboardWriteSite`s to the V150 function (via
  `DashboardWriteAccess`); the six HEL-1889 sites stop using the Slick predicate.
- The Slick predicate is deleted; `DashboardWriteAccess` keeps a single `currentAction`/`requireAction` pair backed by
  the function.
- `DashboardWriteAccessParitySpec` is turned into a direct test of the function-backed `currentAction` for the six
  states on every connection kind.
- No migration (V150 is unchanged and must never be edited), no route, response, schema or frontend change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None: no requirement changes (pure refactor; `.openspec.yaml` sets `skip_specs: true`).

## Non-goals

- Any change to refusal answers, lock order, check position or the pool any write runs on.
- Editing V150 or adding V151.
- Touching HEL-1010 / HEL-1911 files.

## Impact

- `backend/.../persistence/dashboards/DashboardWriteAccess.scala`, `DashboardWriteGuard.scala`.
- `backend/src/test/.../services/panels/DashboardWriteAccessParitySpec.scala` (rewritten or renamed).
- Race specs, `ExistenceNotLeakedRoutesSpec` and RLS specs are unedited and must stay green.
