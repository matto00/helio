## Why

HEL-1889 re-checks an editor's dashboard grant inside the six panel and contents writes that run on the RLS-bypassing connection. Three editor-reachable dashboard writes still check the grant only in an earlier, separate admission step:

- `PATCH /api/dashboards/:id` and its `POST /api/dashboards/:id/update` alias (`DashboardService.update` → `DashboardWrites.applyUpdate` → `DashboardFieldWriteOps.writeFields`, run in the DASHBOARD OWNER's database context, with up to three layout compare-and-set attempts);
- `POST /api/dashboards/:id/auto-layout` (`AutoLayoutService.autoLayout` → the same `writeFields`);
- `POST /api/panels/:id/submit` (`PanelService.submitForm` → `DataSourceService.appendFormRow`, run in the FORM OWNER's database context under the dataset's `FOR UPDATE` lock, with HEL-1175's submit-key replay), including the file-attached submit.

An editor whose grant is revoked, or downgraded to viewer, after admission but before the write still writes.

## What Changes

- A new SQL function `helio_dashboard_write_access(dashboard_id, user_id)` (migration V150, `SECURITY DEFINER`, owned by `helio_privileged`, row security off) returns the same six-way answer as HEL-1889's `DashboardWriteAccess.currentAction`. These writes run in another user's RLS context, where a plain read of `resource_permissions` cannot see a third user's grant, so the re-check must not depend on RLS visibility.
- `DashboardWriteGuard` gains three sites (`DashboardPatch`, `AutoLayout`, `FormSubmit`) that check through that function, inside the write's own transaction.
- `writeFields` runs the guard as the first statement of every attempt's transaction, so every CAS retry re-checks.
- The form append runs the guard right after `lockSource` (the dataset `FOR UPDATE`), before the schema read and before the submit-key replay lookup.
- A refused write changes nothing and answers what the route's admission answers once the change has landed (`403` view-only for a viewer, the route's existing `404` otherwise). Owner and unchanged-editor behaviour is unchanged.
- Race tests (revoke, downgrade, public dashboard) per path, lock probe for form submit, a CAS-retry re-check test, an RLS-harness test for an editor-owned form, a function/predicate parity test, GUARD tests and mutations.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `dashboard-editor-grant-recheck`: adds the dashboard field writes (PATCH, `/update`, auto-layout) and form submit to the writes that re-check the grant inside the write.

## Impact

- Backend only: `DashboardFieldWriteOps`, `DashboardWrites`, `AutoLayoutService`, `DashboardService` (threading the caller into `applyUpdate` only), `DataSourceRepository`, `DataSourceService.appendFormRow`, `PanelService.submitForm`/`PanelFormFileSubmission` (dashboard id threading only), `DashboardWriteGuard`, `DashboardWriteAccess`, `Main.scala` wiring.
- One migration: `V150__dashboard_write_access_fn.sql` (function only, no table change, no data change).
- No API contract or schema change. No frontend change. Race-only answer changes (including a form submit racing a dashboard delete) are listed in design.md D-6 and the PR.
