## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/{resource-folders,app-shell-rail,dashboard-folders}/spec.md
(uncommitted in the worktree; HEAD 595f6804e064a347b4f156887bf319a86d96b84d = origin/main). The owner's scope rulings
(`one-run-all`, `full-side-lists`) are settled; I judged soundness within them.

### What I verified (with evidence)

Design claims checked against the code. All of them hold:
- **Latest migration V157**: `git ls-tree origin/main backend/src/main/resources/db/migration/` ends with
  `V157__panel_group_kind.sql`. V158 is free.
- **V134 shape**: two tables, composite FK `(folder_id, owner_id)`, FORCE RLS, USING + WITH CHECK owner policies,
  as described. V134 has **no GRANT**. App-role access comes from V38's `ALTER DEFAULT PRIVILEGES`
  (`V38__rls_privileged_grants.sql:26`).
- **Id types**: `data_sources.id TEXT` (V4), `pipelines.id TEXT` (V22), `connectors.id UUID` (V93). Correct.
- **Only pipelines are grantable**: `requireAccess("pipeline"|"dashboard")` are the only grant checks. `data_sources`
  has the owner-only `data_sources_owner` policy (V35:43), `connectors` has `connectors_owner` (V93:34), and pipelines
  have the grant-aware `pipelines_select` (V39:79). Correct.
- **No drag to move on dashboards**: there is no `draggable`/`onDragStart` under `features/dashboards/ui`; drag exists
  only in `tabs/ui/useTabDrag.ts`, the pipeline spine and the panel grid. Moving is through the `ActionsMenu` in
  `DashboardListRow.tsx:12,145`. Correct, and the planner was right to reject the driver's claim.
- **Context lists**: `ContextListBody.tsx` renders `ScheduledContextList kind="sources"|"pipelines"`, and nothing for
  `other` (which includes connectors). Line counts match: ConnectorsPage 377, SourceListTable 225,
  PipelineListTable 264, ScheduledContextList 205.
- **Route prefixes**: `pathPrefix("data-sources")` (DataSourceRoutes:111, DataSourcePreviewRoutes:49),
  `pathPrefix("pipelines")` (several routers), `pathPrefix("connectors")` (ConnectorEntityRoutes:38). Mounting
  `/:id/folder` under them is a real collision risk, and D3 plus task 1.5 cover it.
- **D1 schema soundness**: `UNIQUE (id, owner_id, kind)` lets the 3-column FK reference it. The kind-matches-column
  CHECK plus that FK enforce the kind at the schema level. Item FKs with `ON DELETE CASCADE` remove a grantee's filing
  when the owner deletes the item, because Postgres RI actions bypass RLS (V134 relies on the same thing for shared
  dashboards). The design is sound.
- **Spec delta headers**: "Context list content follows the section" (app-shell-rail:71) and "Folders in the
  dashboards context list" (dashboard-folders:54) exist in the base specs. No other spec refers to the Recent or
  Scheduled groups.
- **Sign-out reset hooks exist**: `shared/session/signOutReset.slices.test.ts` and
  `sessionModuleStateAllowlistApp.ts` both reference `dashboardFolders`, so D6's "add to the sign-out reset and the
  session allowlist tests" is concrete.
- **AC coverage**: AC1 → D1/D3, tasks 1.2-1.5 and the e2e tasks 3.3/4.3/5.2. AC2 → the FK cascade on folder delete
  and the spec scenario. AC3 → D4, the RLS spec and the grantee e2e in 3.3. AC4 → D5 and tasks 1.3/1.6. AC5 → D7,
  tasks 2.2 and 3.1. Every AC maps to at least one task.

Found defects:
- `specs/dashboard-folders/spec.md` (delta) adds the scenario "Another user on the same browser gets their own state —
  … renders expanded at 248px". That scenario is from `openspec/specs/app-shell-rail/spec.md:67` (context-list
  width). It is not in the base dashboard-folders requirement and has nothing to do with folders. On archive it
  would put an unrelated, duplicated requirement into dashboard-folders.
- The overview tables have no row-actions menu. `PipelineListTable.tsx:223-247` and `SourceListTable.tsx:~198`
  render inline `Share` and `Delete` buttons, and only when `showActions` is true (`canShare || onRequestDelete`,
  line 115). Dashboards use `ActionsMenu`. D8 says "Row actions gain 'Move to'". That can mean a third inline button
  or a new `ActionsMenu` that replaces the inline buttons. The second option conflicts with the existing app-shell-rail
  requirements "Delete lives on the overview rows" and "The overview row Delete confirm stays put under a
  double-click". It also leaves open whether a pipeline viewer grantee, who can file a shared pipeline (resource-folders
  spec) and today may get no actions cell, gets a Move to control at all.
- All three overview tables are `SortableTable`s with a default `updatedAt desc` sort (PipelineListTable:93-152,
  ConnectorsPage:198). D8 groups rows into one `<tbody>` per folder but does not say how column sorting works with
  grouping: sort inside each folder, or flatten groups while sorting. Two competent implementers would build
  different things, and the final gate would have no acceptance signal.
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala` keeps an explicit allowlist
  (`dashboard_folders`/`dashboard_folder_assignments` at lines 121-123), and its completeness test (lines 297-320)
  fails when an RLS table is not listed. Neither design.md nor tasks.md mentions adding the two new tables. The
  failure would surface late, at the full gate.

### Verdict: REFUTE

All four revisions are small artifact edits. The architecture (D1-D7, D9, D10) is sound, and I verified its
ground-truth claims.

### Change Requests

1. **Remove the stray scenario** "Another user on the same browser gets their own state" from
   `specs/dashboard-folders/spec.md`. The MODIFIED requirement should hold the base text (with drag added) and the
   base scenarios "Collapse persists across reloads" and "The open dashboard's folder can be collapsed", plus the new
   "Move a dashboard by drag" scenario.
2. **Make D8's "Move to" control concrete** for the overview tables: an inline button next to Share and Delete, or an
   `ActionsMenu`. If it is a menu, state how the existing double-click Delete-confirm requirement is preserved and add
   its tests to the task. State that the actions cell, with Move to, renders for every row the caller can file,
   including a viewer grantee's shared pipeline row. Add that case to task 3.1's tests.
3. **State how sorting combines with folder grouping** (D8 and the resource-folders spec requirement for the overview
   pages). For example: "groups stay in folder order (creation time) followed by Unfiled; the column sort orders the
   rows inside each group". Add a unit test for it to tasks 3.1, 4.1 and 5.1.
4. **Add the two new tables to `RlsPolicyGuardSpec`'s `rlsTables` allowlist**: name it in D2 and in task 1.2 or 1.3.
   While editing D2, replace the hedge "match whatever V134 granted" with the fact: V134 has no explicit GRANT, and
   V38's default privileges cover tables created by the migrating role. V158 follows V134 and adds no GRANT unless
   task 1.1 finds otherwise.

### Non-blocking notes

- The client fetches sources with the server's default page (`Page.Default` limit 200, `pagination.scala`). A user
  with more than 200 sources will not see all of them in the "full" context list. This limitation predates this
  change, but the new context-list wording promises "every source", so a one-line note in design Risks would be honest.
- D7 drag: reuse the existing HTML5 drag pattern (`features/dashboards/tabs/ui/useTabDrag.ts`,
  `pipelines/ui/spine/SpineStepRow.tsx`) rather than writing a third one.
- At 390 px the overview tables scroll horizontally inside `SortableTable`. Check at the final gate that a full-span
  folder header row stays readable and usable there.
- `DataSourcePreviewRoutes` applies the source-fetch rate limiter inside `pathPrefix("data-sources")`. The route spec
  for `PUT /api/data-sources/:id/folder` should confirm a folder move is not charged to `SOURCE_FETCH_RATE_LIMIT_PER_WINDOW`.
