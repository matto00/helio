## Why

Six editor-reachable panel and dashboard-contents writes check the caller's dashboard grant in a separate step before the write, then write on the RLS-bypassing connection without checking it again. A grant revoked (or downgraded to `viewer`) between that check and the write does not stop the write. HEL-1882 closed the same gap on the pipeline side. This change closes it for the writes on the RLS-bypassing connection (owner ruling on 2026-11-30: split-two).

## What Changes

- New in-transaction dashboard write-access re-check. On the privileged connection it reads whether the caller is still the dashboard owner or holds an `editor` row in `resource_permissions` on it. It runs inside each covered write's own transaction, after any lock that write already takes and before the first row is written.
- The re-check is added to these writes:
  - D1 `PATCH /api/panels/:id`. Its up-to-three separate transactions (title, appearance, config) become **one** transaction, so a refused PATCH writes nothing. The owner approved this as a race-only change.
  - D2 `DELETE /api/panels/:id`.
  - D3 `POST /api/panels/:id/duplicate`.
  - D4 `POST /api/panels/updateBatch`.
  - D5 `POST /api/panels/batch`.
  - D6 `PUT /api/dashboards/:id/contents`.
- A refused write writes nothing. It answers exactly what the route's own admission check would have answered had the revoke landed first: `403` with the view-only message for a caller now holding `viewer`, and the route's existing `404` otherwise.
- Patch-set apply, rollback and undo reach D1/D2 through `PanelService`, so they inherit the re-check. No patch-set code path writes panels directly.
- Out of scope (HEL-1898): dashboard PATCH and its `/update` alias, auto-layout (both run `writeFields` as the dashboard owner), and form submit (runs as the form owner). Single panel create is also out of scope: it already re-checks through RLS.
- No non-race behaviour changes. No API, schema or migration change (latest is still V149).

## Capabilities

### New Capabilities
- `dashboard-editor-grant-recheck`: covered panel and dashboard-contents writes re-check the caller's dashboard edit access inside their own transaction, and refuse with the route's existing answer, writing nothing.

### Modified Capabilities
<!-- none: the routes' non-race contracts are unchanged -->

## Impact

- Backend only:
  - `infrastructure/persistence/panels/PanelRepository.scala`
  - `PanelMutationRepository.scala`
  - `infrastructure/persistence/dashboards/DashboardContentsOps.scala`
  - a new `infrastructure/persistence/dashboards/DashboardWriteAccess.scala`
  - `services/panels/PanelPatchApplier.scala`, `PanelLifecycleWrites.scala`, `PanelBatchWrites.scala`, `PanelService.scala`
  - `services/dashboards/DashboardContentsService.scala`
  - wiring in `Main.scala` (the production construction of `PanelRepository`/`DashboardRepository`); the constructor parameter defaults to the enforced guard, so test fixtures stay unchanged.
- New test support: a dashboard race seam and new race/GUARD specs.
- Adds `ServiceError.Forbidden` producers, so `ExistenceNotLeakedRoutesSpec` must be run (HEL-1888).
- No frontend, schema, migration or helio-mcp change.
- No overlap with in-flight HEL-1013 or HEL-1161.
