## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: 611952caa8d5c34f363613e59bb21d1f56771cde (change dir untracked; artifacts read from the worktree).
I re-derived every premise from the tree. I did not take the design's or round 1's word for any of them.

### What I verified (with evidence)

- **Six surfaces, three render sites.** Non-test `MovePicker` renders exist only at `features/folders/ui/FolderedTableBodies.tsx:67`
  (the sources, pipelines and connectors tables), `app/shell/ResourceContextList.tsx:174` (the sources and pipelines
  side lists) and `features/dashboards/ui/DashboardListRow.tsx:176` (dashboards). The side lists and dashboards render
  only through `ContextListBody` → `App.tsx:156`, inside the desktop `ContextList`. The phone sheet has no render site.
- **The ActionsMenu premise is corrected and true.** `ActionsMenu.handleItemClick` (`shared/chrome/ActionsMenu.tsx:114-117`)
  is `close(); item.onClick();`. `usePortalPopover.close` (`hooks/usePortalPopover.ts:286-288`) is only
  `setIsOpen(false)`. So on the menu surfaces, focus is on `body` when the picker mounts. `triggerAttributes` exists
  (`ActionsMenu.tsx:63`, spread at `:207`). D2 no longer captures `activeElement`. It resolves the opener by marker
  inside the recorded scope. Round 1 CR1 is resolved.
- **The move contract matches D3.** `moveResourceToFolder` (`resourceFoldersSlice.ts:186-201`) applies the move
  optimistically and synchronously (`assignmentSet`), rolls back, then throws. `useResourceFolders.move` (`:70-83`)
  catches the throw and resolves. `useDashboardListState.handleMove` (`:85-93`) does the same: a `pending` reducer,
  then `.unwrap()` inside try/catch. Settle re-runs the D1 chain when focus is on the element the picker placed, or on
  `body`. That covers a failed move into a collapsed folder. D6's jest case models a promise that resolves plus a
  rollback re-render. Round 1 CR2 is resolved.
- **Header plumbing: three paths.** `FolderedTableBodies` renders `FolderHeader` directly. `FolderGroup` spreads the
  `FolderHeaderProps` rest into `FolderHeader` (`FolderGroup.tsx:6,31`). `DashboardFolderGroup` has a closed prop list
  (read in full), so it needs the explicit forward that the proposal Impact, D2 and task 3.3 now plan. D6 requires a
  collapsed-destination e2e on every path, and mutation (f) guards the dashboards forward. Round 1 CR3 is resolved.
- **Failed-move e2e.** D6 adds a `page.route` failure on one table and one side list, asserted by accessible name plus
  the inline error. Every spec locates controls by role and name, never by `data-move-*`, so the red run fails on
  focus. Round 1 CR4 is resolved.
- **The picker unmounts before the move settles.** All three sites call `setMovingId(null)` in `onPick` (tables
  `FolderedTableBodies.tsx:72`, side list `ResourceContextList.tsx:179`, dashboards via `handleMove:86`). D3's
  "survives the picker's own unmount, no state or effect cleanup" is therefore a hard requirement, and the design
  handles it with rAF and a promise callback held in a closure. The scope element (`<table>`, `<section>`) stays
  connected, and every picker sits inside its surface's root (the table's pin row, the side list's `<li>` in
  `<section className="dashboard-list">`, the dashboard row).
- **Openers exist when Cancel or Escape fire.** The table "Move to" button (`SourceListTable.tsx:215-221`) and the
  ActionsMenu triggers (`ConnectorRow.tsx:135`, `ResourceContextList.tsx:157`, `DashboardListRow.tsx:149`) stay mounted
  while the picker is open. The dashboards actions CSS keeps the trigger focusable (`DashboardList.controls.css:253-261`
  explicitly avoids `display: none`).
- **Only a collapsed folder hides a moved item.** Re-checked: the side-list filter is by name
  (`ResourceContextList.tsx:126-128`). Tables have no filter. Unfiled has no disclosure.
- **AC trace.** AC1: the D1 order, with the collapsed-folder deviation explained in D1.2, as the AC requires. AC2: D4,
  plus the Cancel and Escape e2e on every surface. AC3: one module (`moveFocus.ts`) called only by `MovePicker`, data
  markers only per surface, keyboard-only red-first e2e per surface at 1280 px, and the three tables at 390 px. Out of
  scope, as the ticket says: HEL-2097 placement and naming. HEL-2078's specs are re-run in 4.2, and its pinned
  placement is untouched (focus and `data-*` changes only, with a `preventScroll` fallback named in D4).
- **Hygiene.** No TODO or TBD in any artifact. Both capabilities exist in `openspec/specs/`. Every touched file is
  well under 400 lines (the largest, `DashboardList.tsx`, is 327).

### Verdict: CONFIRM

The design is internally consistent, every premise holds against the tree, and all four round-1 change requests are
addressed in the artifacts.

### Non-blocking notes

- **Escape and global listeners.** `useLayoutEditEscape` (a document keydown listener, `features/layout/hooks/useLayoutEditEscape.ts:39-44`)
  and `OverlayProvider` (a window keydown listener) also react to Escape. React's `stopPropagation` from the root
  listener stops the native bubble, so D4 holds. The repo's convention for "handled" is `defaultPrevented`
  (`useLayoutEditEscape.ts:39`), so call `preventDefault()` too. Consider one e2e Escape on the dashboards list while
  layout edit mode is on, asserting the mode is still active.
- **Settle timing.** The rollback renders through react-redux's sync-lane microtask, queued before the hook's promise
  resolves, so a single settle pass should see the rolled-back DOM. If the failed-move e2e is flaky, let the settle
  re-resolution reuse the same short rAF retry as the pick path rather than adding a sleep.
- **Red-first for `moveFocus.test.ts`.** Against main this test fails on a missing module, not on focus. That is
  acceptable for a unit of a new helper. Record it as such in the red `.txt`, and let `MovePicker.test.tsx` and the e2e
  carry the "focus on `body`" red, so 1.2's "every new focus assertion fails with focus on `body`" is not overclaimed.
- HEL-2097 note: the dashboards picker's generic "Move to" group label (no `label` passed at `DashboardListRow.tsx:176`)
  is still there. Task 4.4 records it.
