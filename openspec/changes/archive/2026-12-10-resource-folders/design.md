## Context

See proposal.md (Why). Dashboard folders (HEL-1574) are `V134__dashboard_folders.sql` (two FORCE-RLS tables, composite FK
`(folder_id, owner_id)`), `DashboardFolderRepository` (every statement in `withUserContext` plus an explicit `owner_id`
predicate; the list joins `dashboards` under RLS so a revoked grant's filing disappears), `DashboardFolderService`
(`AccessChecker.requireAccess("dashboard", ...)` before a move), `DashboardFolderRoutes`, `DashboardFolderProtocol`,
schemas `schemas/dashboards/*folder*.schema.json`, `DashboardFolderRlsSpec`, `DashboardFolderRoutesSpec`. Client:
`dashboardFoldersSlice`, `dashboardFolderService`, `DashboardFolderGroup`, `DashboardMovePicker`, `DashboardListRow`,
`DashboardListSections`, `useDashboardListState`/`useDashboardListView`. There is NO drag to move on dashboards today
(no `draggable`/`onDragStart` under `features/dashboards/ui`); moving is the row-actions "Move to" picker only.
Sharing: only pipelines are grantable (`resource_permissions.resource_type = 'pipeline'`, `PipelinePermissionService`);
sources and connectors are owner-only (verify in task 1.1 from `ResourceTypeRegistry` and the source/connector list
queries). Id types: `data_sources.id TEXT`, `pipelines.id TEXT`, `connectors.id UUID`. Context lists: `ContextListBody`
renders `ScheduledContextList` (Recent + Scheduled) for sources/pipelines and nothing for connectors; overview pages are
tables (`SourceListTable`, `PipelineListTable`, the inline table in `ConnectorsPage`). Latest migration on origin/main
at planning: V157.

## Goals / Non-Goals

**Goals:** one storage model and one route builder for three kinds; folder UI written once and used by dashboards,
the three overview pages and the two context lists; access rules proven with RLS on (NOBYPASSRLS session) and a
schema/server/client seam test. **Non-goals:** see proposal.md; also no change to dashboard folder storage or routes.

## Decisions

**D1. One generic table pair, not three copies, and not folding dashboards in.** Both `owner_id` columns are
`UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE` as in V134; the assignments table has a surrogate-free design
with one partial unique index per item column, so "replace the previous filing" is an upsert with
`ON CONFLICT (owner_id, <col>) WHERE <col> IS NOT NULL` (or delete+insert in one transaction). `resource_folders(id
UUID PK, owner_id, kind TEXT CHECK (kind IN ('source','pipeline','connector')), name, collapsed, created_at, updated_at,
UNIQUE (id, owner_id, kind))`, unique index `(owner_id, kind, lower(name))`. `resource_folder_assignments(owner_id,
kind, folder_id, data_source_id TEXT NULL REFERENCES data_sources ON DELETE CASCADE, pipeline_id TEXT NULL REFERENCES
pipelines ON DELETE CASCADE, connector_id UUID NULL REFERENCES connectors ON DELETE CASCADE)`, a CHECK that exactly the
column matching `kind` is non-null, FK `(folder_id, owner_id, kind) → resource_folders(id, owner_id, kind) ON DELETE
CASCADE` (so a folder can never hold another kind or another user's filing, at the schema level), and one unique
partial index per item column on `(owner_id, <col>)`. Why: three kinds share every rule; three typed nullable FK columns
keep real foreign keys (an item delete cascades its filings, no orphan sweep) where a polymorphic `item_id TEXT` would
not. Alternatives: three table pairs (triples migration, repository and RLS surface for identical behaviour); a single
polymorphic `item_id` (no FK, orphans on item delete). Dashboards stay on V134: migrating live filings buys nothing.

**D2. RLS.** Both tables `ENABLE` + `FORCE ROW LEVEL SECURITY`, one owner policy each with `USING` and `WITH CHECK`
on `owner_id = current_setting('app.current_user_id')::uuid`, exactly like V134. Grants: V134 has no explicit GRANT;
the app role's access comes from V38's `ALTER DEFAULT PRIVILEGES` (`V38__rls_privileged_grants.sql`), so V158 adds no
GRANT unless task 1.1 finds otherwise. Both new tables are added to `RlsPolicyGuardSpec`'s `rlsTables` allowlist
(beside `dashboard_folders`), whose completeness test fails otherwise. Proven by a `ResourceFolderRlsSpec` in a
NOBYPASSRLS session (pattern: `DashboardFolderRlsSpec`), because dev/CI connect as a superuser and BYPASSRLS masks
policies (MISTAKES.md).

**D3. Per-kind URLs, one implementation.** Routes `/api/source-folders`, `/api/pipeline-folders`,
`/api/connector-folders` (GET, POST, PATCH/DELETE `:id`) and `PUT /api/data-sources/:id/folder`,
`PUT /api/pipelines/:id/folder`, `PUT /api/connectors/:id/folder`, built by one `ResourceFolderRoutes` parameterised by
a sealed `FolderKind` ADT (`Source`, `Pipeline`, `Connector`: URL segment, DB kind, item column, access check). Why:
mirrors the dashboards shape so the client service is the same with a different base path, and the item's own path
carries the move (no `kind` query param to validate). The move route must be mounted where it does not collide with
existing `data-sources/:id/*`, `pipelines/:id/*` and `connectors/:id/*` matchers; route ordering verified by a route
spec per kind.

**D4. Access.** The move checks the item is visible to the caller under its existing rules before writing: pipelines
via `AccessChecker.requireAccess("pipeline", ...)` (owner, editor, viewer); sources and connectors via the owner check
their existing routes use. Every refusal is the same 404 body as an unknown id (existence never leaked; add rows to
`ExistenceNotLeakedRows`). The list joins each item table under the caller's RLS context so a filing of an item the
caller can no longer see (revoked pipeline grant) is not returned. A grantee's own filings are theirs alone.

**D5. Wire shape.** New `schemas/folders/`: `resource-folder.schema.json`, `resource-folder-assignment.schema.json`
(`{itemId, folderId}`), `resource-folder-list-response.schema.json`, `create-resource-folder-request.schema.json`,
`update-resource-folder-request.schema.json`, `move-resource-folder-request.schema.json`. One schema set for all kinds.
Seam: `shared-test-fixtures/resource-folders/*.json` written by the real routes in a backend spec (pattern
`AskSeamSpec`: assert the routes produce exactly the fixture) and read by the client service tests, and validated
against the schemas.

**D6. Client state.** One `resourceFoldersSlice` keyed by kind (`{source, pipeline, connector}` each `{folders,
assignments, status, error}`), thunks taking `kind`, optimistic collapse/move with rollback (copy the dashboard slice's
semantics), cleared on sign-out (add to the sign-out reset and the session allowlist tests). Dashboards keep
`dashboardFoldersSlice` unchanged.

**D7. Shared UI, extracted behaviour-preserving first.** Move `DashboardFolderGroup`, `DashboardMovePicker` and the
folder create form into `frontend/src/shared/folders/` as kind-agnostic components taking data and callbacks; the
dashboard files become thin adapters. This is its own commit with the existing dashboard tests green and unchanged.
Then add drag to move in the shared layer (HTML5 drag: row `draggable`, folder header and Unfiled header as drop
targets with a visible drop state using existing tokens), so dashboards and the new lists gain it together. Keyboard
and touch move stay on the "Move to" row action (HTML5 drag does not fire on touch; at 390 px the picker is the path).

**D8. Overview pages.** Each table renders one `<tbody>` per folder (a header row with the shared folder header
spanning all columns, then the item rows) and a final Unfiled `<tbody>`; the folder create action sits in the page
header next to the existing add action. Existing row click, delete, TLS badge and conflict rows keep working.
- **Move to control:** pipeline and source tables: an inline "Move to" button beside the existing inline buttons
  (Share and Delete on pipelines; Delete only on sources, which have no Share) (those tables have no `ActionsMenu`; adding one would disturb the "Delete lives on the overview rows"
  and double-click Delete-confirm requirements). Connectors: `ConnectorsPage` already has an `ActionsMenu` (Edit,
  Delete, Test connection when narrow) and no Share, so "Move to" is a new item in that menu that opens the shared
  move picker anchored to the row, as `DashboardListRow` does. Either way the picker lists the folders of that kind
  plus Unfiled, is named with the item ("Move Sales to folder"), and is keyboard reachable. The actions cell renders
  for EVERY row, since every listed row is fileable by the caller; existing Share/Delete visibility is unchanged.
  The lists show only the caller's own items (`PipelineRepository.listSummaries` filters `ownerId === caller`, which
  predates this change), so a grantee never has a shared pipeline as a row: they file one only through
  `PUT /api/pipelines/:id/folder`. Listing shared pipelines is a separate follow-up (cycle-1 evaluation finding).
  `PipelineListTable`'s extra-row `colSpan` and the folder header span must agree once the actions cell always shows.
- **Sorting with groups:** groups stay in folder creation order followed by Unfiled; the active column sort
  (default `updatedAt desc`) orders the rows inside each group. Sorting never flattens or reorders the groups.

**D9. Context lists.** A new `ResourceContextList` (sources, pipelines) replaces `ScheduledContextList` there: filter,
folders, Unfiled, add action, "View all" rule unchanged; rows keep the next-run meta from `/api/pipeline-schedules`.
The Recent and Scheduled groups are removed (owner `full-side-lists`); `ScheduledContextList` is deleted if unused.
Each side-list row carries an `ActionsMenu` with ONE item, "Move to…", opening the shared picker (no Delete there, so
"Delete lives on the overview rows" stays true), and is draggable onto a folder header or Unfiled through the shared
drag layer. Folder headers use the shared group (create, rename, delete, collapse), and collapse state is the same
server value the overview page uses. The dashboards reveal-once rule applies through the shared component: arriving
on an item's detail page filed in a collapsed folder reveals that folder once without saving.

**D10. Build order (owner ruling).** Backend for all three kinds (one generic unit), then the shared UI extraction,
then pipelines end to end (page, context list, e2e), then sources end to end, then connectors (page only). Each
resource's red tests are committed before its implementation.

## Risks / Trade-offs

- [Size: owner chose one run against a 8-10 round estimate] → strict build order (D10); if the budget runs out,
  escalate stating done vs remaining.
- [HEL-2033/HEL-2034 lanes edit pipeline/source UI] → avoid the pipeline detail page; merge from main before the final
  gate.
- [Files past ~400 lines: `ConnectorsPage.tsx` is 377 now, list tables 225/264] → extract folder grouping into new
  files; any file this PR creates or grows past ~400 is split in this PR.
- [Migration number race] → re-check `git ls-tree origin/main backend/src/main/resources/db/migration/` after the last
  merge from main and immediately before the auditor merges; renumber if V158 is taken.
- [The client lists sources with the server's default page (limit 200, `pagination.scala`)] → a user with more than
  200 sources sees at most 200 in the "full" lists; pre-existing limit, accepted, noted in the PR.
- [A third drag implementation] → reuse the HTML5 drag pattern of `tabs/ui/useTabDrag.ts` / `spine/SpineStepRow.tsx`.
- [`PUT /api/data-sources/:id/folder` sits inside `pathPrefix("data-sources")` near the source-fetch limiter] → the
  route spec proves a folder move is not charged to `SOURCE_FETCH_RATE_LIMIT_PER_WINDOW`.
- [Folder header rows inside horizontally scrolling tables at 390 px] → checked in the running app at 390 px.
- [Dashboard regression from the extraction] → extraction commit is behaviour-preserving with dashboard tests unchanged.

## Migration Plan

`V158__resource_folders.sql` creates two new tables only. Rollback: drop both tables; nothing else is touched.

## Planner Notes

- Self-approved: drag to move added to dashboards too (D7) — the ticket requires drag and "match dashboard folders";
  dashboards had no drag, so one shared implementation is the only way both hold.
- Self-approved: Recent/Scheduled groups removed from the sources/pipelines context lists, next run kept on rows (D9),
  implied by the owner's `full-side-lists` ruling.
- Self-approved: tasks.md groups by resource rather than the template's backend/frontend/tests split, to follow the
  owner's end-to-end-per-resource ruling.
- Driver claim "dashboard folders have drag to move" was checked and is false (see Context).
