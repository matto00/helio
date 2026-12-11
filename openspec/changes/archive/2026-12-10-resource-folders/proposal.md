## Why

Dashboards can be filed into per-user folders (HEL-1574); sources, pipelines and connectors cannot, so a user with many
of them has no way to organise them. The owner wants all three organised the same way (HEL-2035), in one run
(owner ruling 2026-12-10, answering the sizing escalation: `one-run-all`, `full-side-lists`).

## What Changes

- One generic per-user folder store for sources, pipelines and connectors (one table pair with a resource kind,
  FORCE row-level security), with per-kind routes: `GET/POST /api/{source,pipeline,connector}-folders`,
  `PATCH/DELETE /api/{kind}-folders/:id`, and `PUT /api/{data-sources,pipelines,connectors}/:id/folder`.
- Deleting a folder unfiles its items; deleting an item drops its filing. A grantee never sees the owner's folders;
  a shared pipeline appears unfiled for them until they file it in a folder of their own.
- The Data Sources, Data Pipelines and Connectors overview pages group their rows by folder, with create, inline
  rename, delete, collapse/expand (saved on the server), drag to move and a keyboard "Move to" action.
- **Changed sidebar:** the Sources and Pipelines context lists become full, filterable, foldered lists like the
  dashboards list (replacing the Recent and Scheduled groups; a scheduled item keeps its next run on its row).
  Connectors still has no context list.
- The dashboard folder UI is extracted into shared components so every folder list looks and behaves the same;
  dashboards gain drag to move as a result (the ticket's "including drag to move" names an interaction dashboards
  did not have).

## Capabilities

### New Capabilities
- `resource-folders`: per-user folders for sources, pipelines and connectors: API, access, RLS, list-page and
  context-list UI.

### Modified Capabilities
- `app-shell-rail`: the Sources and Pipelines context lists show every item, grouped by folder.
- `dashboard-folders`: dashboards can also be moved by drag.

## Non-goals

- No connectors context list (owner ruling). No nested folders, no folder sharing, no manual ordering inside folders.
- Dashboard folder storage and routes are unchanged (no data migration of `dashboard_folders`).
- helio-mcp tools for folders.

## Impact

- Backend: migration V158 (re-checked against origin/main before merge), new service/repository/routes/protocol.
- Schemas: new `schemas/folders/`; a seam fixture set `shared-test-fixtures/resource-folders/`.
- Frontend: new folders slice and shared folder components; SourcesPage, PipelinesPage, ConnectorsPage, their list
  tables, `ScheduledContextList` (replaced for sources/pipelines), DashboardList refactor.
