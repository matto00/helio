## Skeptic Report — design gate (round 3, skeptic-design-3.md)

I reviewed these cold: ticket.md, proposal.md, design.md, tasks.md and specs/{resource-folders,app-shell-rail,dashboard-folders}/spec.md.
They are uncommitted in the worktree. HEAD is 595f6804e064a347b4f156887bf319a86d96b84d, which equals origin/main. The owner's scope
rulings (`one-run-all`, `full-side-lists`) are settled, so I judged soundness within them.

### What I verified (with evidence)

- **Round-2 CR 1 is fixed.** D8 now says ConnectorsPage already has an `ActionsMenu` (`ConnectorsPage.tsx:17,290`).
  It puts connectors' "Move to" in that menu, opening the shared picker, which follows the `DashboardListRow.tsx:145,172`
  precedent. Task 5.1 names that choice and includes a keyboard test. The new spec scenario "Move a connector from its
  actions menu with the keyboard" matches.
- **Round-2 CR 2 is fixed with option (a).** A viewer grantee's row offers Move to, and Share and Delete stay as they
  are today. That matches the code: Share is gated on `isOwner` at `PipelineListTable.tsx:225` and Delete on
  `onRequestDelete` at :235. The unmodified base requirement "Delete lives on the overview rows" is no longer
  contradicted. The round-2 note about `colSpan` (:253) is now a design item.
- **Migration number.** I ran `git fetch origin main`. The numeric sort of origin/main migrations ends at V157, so V158 is free.
- **V134 pattern.** I read V134 in full. It has two FORCE-RLS tables, USING + WITH CHECK owner policies on
  `current_setting('app.current_user_id')::uuid`, a composite FK and no GRANT. V38 uses `ALTER DEFAULT PRIVILEGES`
  (lines 26, 29). D1 and D2 copy this faithfully.
- **Id types.** `data_sources.id TEXT` (V4), `pipelines.id TEXT` (V22) and `connectors.id UUID` (V93) all match D1.
- **Access model.** `data_sources` has an owner-only RLS policy (V35:43) and `connectors` has one too (V93:34). No
  later policy changes either. `pipelines_select` uses `helio_can_access_pipeline(id)` (V39:79), so D4's "join items
  under RLS" really does hide a filing of a pipeline whose grant was revoked. `ResourceTypeRegistry` registers
  `data-source` and `pipeline` but not connectors (`ApiRoutesCoreWiring.scala:120-123`). So for connectors, D4's "the
  owner check their existing routes use" means a lookup under RLS, which is buildable. Task 1.1 re-verifies this.
- **Route prefixes exist where D3 assumes.** `DataSourceRoutes.scala:111` and `DataSourcePreviewRoutes.scala:49`
  (where the limiter lives, a risk already covered) use `data-sources`. `PipelineRoutes.scala:26` uses `pipelines` and
  `ConnectorEntityRoutes.scala:38` uses `connectors`. The dashboard precedent is `DashboardFolderRoutes.scala:56`.
- **Referenced files exist.** I found DashboardFolderService, DashboardFolderRlsSpec, AskSeamSpec,
  ExistenceNotLeakedRows, RlsPolicyGuardSpec `rlsTables`, ApiRoutesTree and ApiRoutesCoreWiring, plus useTabDrag.ts
  and SpineStepRow.tsx. The sign-out allowlist (`shared/session/sessionModuleStateAllowlistApp.ts`,
  `signOutReset.slices.test.ts`) already lists dashboardFolders. The page limit of 200 is at `pagination.scala:11`.
  File sizes match the design (ConnectorsPage 377, list tables 225/264).
- **Delta headers match the base specs.** "Context list content follows the section" (app-shell-rail:71) and "Folders
  in the dashboards context list" (dashboard-folders:54). The app-shell-rail delta now names "the pipeline running
  then" again (the round-2 note).

### Defect found

- **Side-list move interactions are not planned.** The ticket says folders work "the same … on the list pages and in
  the side lists". An AC says "Interactions match dashboard folders, including drag to move and keyboard access". In
  the dashboards side list, a row moves through its `ActionsMenu` "Move to…" item (`DashboardList.tsx:149`) and, after
  this change, also by drag. The app-shell-rail delta says only "the same folder controls as the dashboards list".
  D9's own list for `ResourceContextList` is "filter, folders, Unfiled, add action, 'View all' rule", with no row
  actions, no Move to and no drag. Tasks 3.2 and 4.2 say only "verify by unit tests". Today's `ScheduledContextList`
  rows have no actions menu. So an implementer can build these lists two ways: folders as display-only groups, or rows
  with Move to and drag. No test or e2e step would tell them apart: e2e 3.3 and 4.3 exercise only the overview tables.
  The plan also does not say which row actions a side-list row gets. Only Move to? Delete? Base "Delete lives on the
  overview rows" assumed the full lists had left the sidebar. It also does not say whether the dashboards "reveal a
  collapsed folder once when arriving at its open item" rule applies here.

### Verdict: REFUTE

This is one small revision to the artifacts. The architecture (D1-D8, D10), RLS, access, wire shape and AC coverage
for the overview pages are sound and verified.

### Change Requests

1. **Specify and task the side-list row interactions.**
   - Update D9 so a `ResourceContextList` row carries its move controls: a row `ActionsMenu` (or equivalent) with
     "Move to…" that opens the shared picker, and drag onto a folder header or Unfiled through the shared drag layer.
   - State which other row actions it gets. Recommended: Move to only, with no Delete, so "Delete lives on the
     overview rows" stays true unmodified.
   - State whether the dashboards reveal-once rule for a collapsed folder holding the open item applies. Recommended:
     yes, through the shared component.
   - Add to tasks 3.2 and 4.2 the matching unit tests: keyboard Move to from a side-list row, drag onto a folder, and
     collapse shared with the overview page.
   - Add one side-list move, by keyboard or drag, to e2e 3.3.

### Non-blocking notes

- D8 says "pipeline and source tables: an inline 'Move to' button beside the existing inline Share and Delete
  buttons". `SourceListTable` has no Share (sources are not shareable), so for sources the button goes beside Delete
  only.
- D1 omits `REFERENCES users(id) ON DELETE CASCADE` on both `owner_id` columns and gives the assignments table no
  primary key, where V134 has both. Copy V134's user FK. With partial unique indexes instead of a PK, a "replace the
  previous filing" upsert needs `ON CONFLICT (owner_id, <col>) WHERE <col> IS NOT NULL`, or a delete then insert in one
  transaction.
- `shared/README.md` lists only `chrome/` and `ui/`. `motion/` and `session/` already exist beyond those, so
  `shared/folders/` is fine, but update the README line.
