## Skeptic Report — design gate (round 4, skeptic-design-4.md)

I reviewed these cold: ticket.md, proposal.md, design.md, tasks.md, specs/{resource-folders,app-shell-rail,dashboard-folders}/spec.md,
and the round-3 report (read as a claim). I checked them against the worktree. HEAD is
595f6804e064a347b4f156887bf319a86d96b84d, which equals origin/main after a fresh `git fetch`. The change dir is untracked
and holds only planning artifacts. The owner's scope rulings (`one-run-all`, `full-side-lists`) are settled.

### What I verified (with evidence)

- **Round-3 CR 1 is fixed.**
  - D9 now gives each `ResourceContextList` row an `ActionsMenu` with one item, "Move to…", which opens the shared picker.
  - The rows are draggable onto a folder header or Unfiled through the shared drag layer.
  - There is no Delete there, so "Delete lives on the overview rows" stays true. The reveal-once rule applies through
    the shared component, and collapse is the same server value the overview page uses.
  - Tasks 3.2 and 4.2 now list the unit tests: keyboard Move to from a side-list row, drag onto a folder, and collapse
    shared with the overview page.
  - e2e 3.3 includes "one move from the side list".
- **Round-3 notes are fixed.**
  - D8 now says sources have Delete only.
  - D1 now has `owner_id ... REFERENCES users(id) ON DELETE CASCADE` and spells out the partial-index upsert, or
    delete plus insert in one transaction.
  - Task 2.4 updates `shared/README.md`.
- **Migration number.** The numeric sort of origin/main migrations ends at `V157__panel_group_kind.sql`, so V158 is free.
  C19 re-checks it before merge.
- **Frontend claims.**
  - No `draggable` or `onDragStart` under `features/dashboards/ui` except a public-viewer layout test. So it is true
    that dashboards have no drag.
  - `ScheduledContextList` is used only by `app/shell/ContextListBody.tsx` and its own test.
  - `ConnectorsPage.tsx:17,290` uses `ActionsMenu`.
  - File sizes: ConnectorsPage 377, SourceListTable 225, PipelineListTable 264.
  - `PipelineListTable.tsx`: `showActions` at :115, Share gated on `canShare && isOwner` at :225, Delete on
    `onRequestDelete` at :235, and `colSpan={showActions ? 7 : 6}` at :253. These match D8's colSpan item.
  - `useTabDrag.ts` and `SpineStepRow.tsx` exist.
  - The folder create state lives in `DashboardListSections.tsx`, which is the "create form" D7 extracts.
- **Backend claims.**
  - `RlsPolicyGuardSpec` (rlsTables) and `ExistenceNotLeakedRows` exist.
  - The only `"folder"` path matcher is `DashboardFolderRoutes.scala:56`, so the three new `/:id/folder` paths add no
    duplicate matcher. Route-ordering collisions are covered by the per-kind route spec in task 1.5.
  - The sign-out allowlist (`sessionModuleStateAllowlistApp.ts:23`, `signOutReset.slices.test.ts:113`) carries
    dashboardFolders, so D6's "add to the sign-out reset and the session allowlist tests" has a precedent to follow.
- **Spec deltas.**
  - The app-shell-rail MODIFIED header matches the base requirement at line 71. It deliberately drops "SHALL NOT list
    every item" and the Recent/Scheduled scenarios, as the owner's `full-side-lists` ruling requires.
  - The dashboard-folders MODIFIED header matches base line 54. It keeps both base scenarios and adds drag.
- **AC trace.**
  - AC1 (create, move, persistence across devices): server storage, the CRUD and move requirements, and e2e 3.3, 4.3
    and 5.2.
  - AC2 (delete unfiles): the FK `ON DELETE CASCADE` on the folder side only, the "Deleting a folder unfiles" scenario,
    and e2e.
  - AC3 (grantee access): D4, the RLS join for revoked grants, the grantee scenarios and `ResourceFolderRlsSpec`
    (NOBYPASSRLS).
  - AC4 (schemas, seam, RLS): D5, task 1.6, D2 and `RlsPolicyGuardSpec`.
  - AC5 (drag and keyboard): D7 and D9, the overview and side-list tests.
  - Every AC maps to at least one task with a verification signal.
- **Soundness of D1.** Postgres referential-integrity actions bypass row security. So a pipeline owner's delete
  cascades a grantee's filing even under FORCE RLS, the same as the V134 dashboards precedent. The composite FK
  `(folder_id, owner_id, kind)` has the needed `UNIQUE (id, owner_id, kind)` target. No placeholders, TBDs or deferred
  blocking decisions were found.

### Verdict: CONFIRM

### Non-blocking notes

- The base app-shell-rail requirement "Delete lives on the overview rows" (line 98) opens with "after the full lists
  leave the sidebar". That premise is false once this change ships. Its normative content still holds, so consider a
  MODIFIED delta, or a wording fix at archive time, that drops the clause.
- The side-list Move to and drag are normative only by reference: app-shell-rail says "the same folder controls as the
  dashboards list", and that list's delta now includes keyboard move and drag. A scenario in the app-shell-rail delta
  ("move a pipeline from its context-list row by keyboard") would make it explicit. D9 and tasks 3.2 and 4.2 already pin it.
- tasks.md orders 2.4 before 2.3. This is cosmetic.
