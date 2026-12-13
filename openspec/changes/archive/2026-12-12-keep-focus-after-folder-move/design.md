## Context

See proposal.md for why. Current state (main 611952caa, verified by reading the tree):

- `shared/folders/MovePicker.tsx` renders a `role="group"` of option buttons plus Cancel. It manages no focus, and it
  does not handle Escape.
- Six surfaces render it, each holding its own `movingId` state and unmounting the picker on pick or cancel:
  1. dashboards context list: `DashboardList.tsx` / `DashboardListRow.tsx`, opened from the row's `ActionsMenu`
     ("<name> actions" button, menu item "Move to…"); pick goes through `useDashboardListState.handleMove`;
  2. sources context list and 3. pipelines context list: `app/shell/ResourceContextList.tsx`, opened from the row's
     `ActionsMenu`;
  4. sources overview table (`SourceListTable.tsx`) and 5. pipelines overview table (`PipelineListTable.tsx`): a
     "Move to" button (`aria-label="Move <name>"`) in the actions cell; 6. connectors overview table
     (`ConnectorRow.tsx` / `ConnectorsPage.tsx`): an `ActionsMenu` item. All three tables render the picker through
     `features/folders/ui/FolderedTableBodies.tsx`, inside HEL-2078's `.folder-table__pin` row.
  The ticket says five surfaces; the tree has six. The phone sheet (`MobileShell`) does not render `MovePicker`, so it
  is not a surface here (the executor confirms this in 1.1).
- `ActionsMenu.handleItemClick` is `close(); item.onClick();` and `usePortalPopover.close` is only
  `setIsOpen(false)`: focus is returned to the trigger only on Escape and on a Shift+Tab focus-out from the panel. So
  after Enter on a "Move to…" menu item, the focused menu item is removed in the same commit that mounts the picker,
  and focus is on `body` when `MovePicker` mounts (four surfaces: connectors, both side lists, dashboards). From the
  table "Move to" button focus stays on the button. (Skeptic design round 1 verified this from the tree; the executor
  re-observes it in 1.1.) `ActionsMenu` already accepts `triggerAttributes?: Record<\`data-${string}\`, string>`
  (used by `PanelCardHeader`).
- A move re-renders the row inside another folder group (`<tbody>` or `<ul>`), so React mounts a new row: the opener
  node that was focused is gone. Moves are optimistic in the slices; both `useResourceFolders.move` and
  `useDashboardListState.handleMove` catch a failure, roll back the slice, set the inline error and **resolve** (they
  never reject), so the promise alone cannot tell success from failure.
- Folder headers reach `FolderHeader` by three paths: the tables render it directly (`FolderedTableBodies`), the
  resource side lists through `FolderGroup` (which spreads `FolderHeaderProps`), and the dashboards list through
  `DashboardFolderGroup` (a closed prop list that does not forward header props).
- Only a collapsed destination folder hides a moved item: the tables have no filter; a side-list filter still matches
  the unchanged name and a filtered-out folder group re-appears once it holds the match; dashboards `isOutsideFilter`
  pins the active row; `useFolderReveal` reveals a collapsed folder when the open item moves into it; Unfiled cannot
  collapse.
- On the sources and pipelines pages at 1280 px the same item can appear twice at once: in the side list and in the
  overview table.

## Goals / Non-Goals

**Goals:** focus never lands on the page body after pick, Cancel or Escape on any of the six surfaces; one mechanism in
the shared picker; keyboard-only, red-first tests per surface.

**Non-Goals:** picker placement or sizing at 390 px and the picker naming the item (HEL-2097); a live-region
announcement of the move (the focused control's name already says where focus is); drag-and-drop focus; auto-expanding
a collapsed destination folder (that would change server-persisted collapse state the user chose).

## Decisions

**D1. Where focus goes after a pick (the AC's "explain the choice").** In order:
1. The moved item's opener in its new place (the "Move <name>" button or "<name> actions" button of the re-rendered
   row). This is "the moved item in its new folder", and it is the same control the user just used, so pressing it
   again re-opens the picker: a user who picked the wrong folder corrects it in two keystrokes. The item's name link /
   button was considered and rejected: on the side lists activating it navigates away, and it is not the control the
   user was on.
2. When the item is not shown in its new place, the destination folder's header toggle. The only way a moved item is
   hidden is a collapsed destination folder (the item's name is unchanged, so a side-list filter that matched it still
   matches it; Unfiled cannot collapse). In that case the original opener no longer exists at all (its row unmounted),
   so the ticket's literal fallback, "the control that opened the picker", cannot be honoured. The destination header
   is the nearest control that still exists, and its accessible name (the folder name and its collapsed state)
   tells a screen-reader user where the item went. This is a deliberate, stated deviation from the ticket's wording.
3. When the move fails and the row is restored to its original place: that row's opener (which is "the control that
   opened the picker", re-resolved because the optimistic move may have remounted it). The existing inline error stays.
4. Last resort, if none of the above is found within the retry window (D3): the surface's list root, made
   programmatically focusable (`tabIndex={-1}`), so focus is at least inside the list, never on `body`.

**D2. Finding controls after a remount: markers, not node references.** The picker cannot keep a reference to the
opener node, because the move unmounts it. Each surface adds three data attributes, and nothing else:
- `data-move-scope` on its list root (the side-list `<section>`, the table element), so a lookup never crosses into the
  other surface showing the same item (Context, last bullet);
- `data-move-opener="<itemId>"` on the opener (through `ActionsMenu`'s existing `triggerAttributes` for menu openers,
  as an attribute on the table "Move to" buttons);
- `data-move-folder="<folderId>"` on each folder header toggle: a new optional prop on `FolderHeader`, which reaches it
  on all three header paths (directly in `FolderedTableBodies`, through `FolderGroup`'s spread, and through an explicit
  new prop on `DashboardFolderGroup`, which must forward it).
`MovePicker` gains a required `itemId` prop. On mount it records its own scope (`closest("[data-move-scope]")`). It does
**not** capture `document.activeElement` as the opener (on the menu surfaces that is `body`): the opener is always
resolved by `[data-move-opener="<itemId>"]` inside the recorded scope, at the moment it is needed. All focus logic
lives in one new module
`shared/folders/moveFocus.ts` (pure DOM helpers, jest-tested) called only by `MovePicker`. No surface has its own
focus code; the markers are the only per-surface edit, which keeps "one fix in the shared picker".

**D3. Timing.** `onPick` may return a promise (widened to `void | Promise<void>`; the side lists and tables pass the
one from `move`, dashboards the one from `handleMove`). Because both resolve on failure too (Context), the picker never
tries to learn the outcome from the promise; it reads the DOM. On pick, the picker calls `onPick`, then schedules the
D1 resolution on animation frames. Each frame runs the whole D1 chain (opener in its current place, else destination
header, else list root), so a collapsed destination resolves on the first frame without waiting out step 1; frames
repeat (up to 10) only while nothing better than the list root is found, which covers the optimistic re-render and
`useFolderReveal`. Since the moved item's opener is looked up by its id wherever it currently is, D1 steps 1 and 3
are the same lookup: after a rollback the opener is found in the item's original place.
When the promise settles (success or the swallowed failure), the picker re-runs the full D1 chain **only if** focus is
still on the element the picker itself placed it on, or on `body`; this corrects a failed move into a collapsed folder
(focus was on the destination header, the item is back in its old place, so the opener is found there) and never takes
focus from a user who has moved on. Scheduling uses `requestAnimationFrame` and the promise callback, so it survives the
picker's own unmount (no state, no effect cleanup; a pending frame that finds the scope disconnected stops).

**D4. Open, Cancel and Escape.** On mount the picker focuses its first enabled option (the current folder's option is
disabled). Without this, on the four menu surfaces focus is on `body` when the picker appears (Context), so a keyboard
user would have to tab from the top of the page to reach it, and Escape on the group could never fire. Escape on the
group (`onKeyDown`) calls `onCancel` and stops propagation, so it does not also close an enclosing popover or dialog.
Cancel and Escape then focus the opener resolved by marker in the scope (the row has not moved, so it is the same
control the user opened the picker from); if it is somehow absent, the list root (D1 step 4). Focusing uses the
default `focus()` scroll so the option is brought into view; if this fights HEL-2078's pinned-picker placement (its
390 px tests go red), switch to `focus({ preventScroll: true })` and record why.

**D5. Naming does not change.** The group's `aria-label`, the options' and Cancel's names, the openers' names and the
folder headers' names are unchanged; the new attributes are `data-*` only. The tests assert the accessible name of the
focused element after each step, so a naming regression goes red. The dashboards picker's generic "Move to" label is
HEL-2097's concern and is left alone (noted for that ticket).

**D6. Tests.**
- Jest (`MovePicker.test.tsx`, `moveFocus.test.ts`): focus on open; picker mounted while focus is on `body` (the menu
  case) and Cancel and Escape still land on the marked opener; pick to a visible target; pick into a collapsed folder
  (header); failed move modelled on the real contract (the `onPick` promise **resolves**, and the test re-renders the
  row back in its original place, as the slice rollback does) for both an expanded and a collapsed destination, ending
  on the opener in the original place; settle does not steal focus the user moved elsewhere; scope isolation (two
  scopes with the same item id); last-resort root. Red first against main.
- Playwright, keyboard only (no `click`, no `hover`; `press`/`keyboard`, and `focus()` on the starting control only).
  Every spec locates controls by role and accessible name, never by the new `data-move-*` attributes, so the pre-fix
  red run fails on where focus is, not on a missing marker. Per surface at 1280 px: pick to an expanded folder → focus
  on the moved item's opener in that folder; Escape → opener; Cancel (Tab to it, Enter) → opener. Pick into a collapsed
  folder on each of the three header paths: one table (`FolderHeader` direct), one resource side list (`FolderGroup`)
  and the dashboards list (`DashboardFolderGroup`). Failed move (`page.route` fails the folder-assignment `PUT`) on one
  table and one side list: focus on the original opener by accessible name, and the inline error is shown. At 390 px:
  the three table surfaces (pick and Escape), plus the HEL-2078 390 px specs re-run green. Each assertion checks
  `document.activeElement`'s accessible name and that it is not `body`. Spec files grouped so each stays under ~400
  lines and fast (new specs default to the median shard weight).
- D1 step 4's `tabIndex={-1}` root must not show a focus outline that breaks DESIGN.md in either theme (suppress it for
  programmatic focus only if it does).
- Red evidence: the new specs and jest tests run against the pre-fix commit and fail on focus being `body`; committed
  as `.txt` before implementation. Mutations: (a) drop the post-pick resolution → pick tests red; (b) drop the
  `data-move-scope` scoping → the scope-isolation jest test red; (c) drop the Escape handler → Escape tests red;
  (d) drop the collapsed-folder fallback → the header test red; (e) drop the settle re-resolution → the failed move
  into a collapsed folder (jest) red; (f) drop the `DashboardFolderGroup` forwarding → the dashboards collapsed-folder
  e2e red.

## Risks / Trade-offs

- [Focusing on open scrolls the page] → default scroll keeps the option in view; HEL-2078's 390 px tests are the
  guard; fall back to `preventScroll` per D4.
- [rAF retries in jsdom] → jest uses fake timers / `requestAnimationFrame` mocks; the e2e is the real proof.
- [A surface forgets a marker in future] → D1 step 4 keeps focus inside the list; the per-surface e2e catches it.
- [Two items with the same name] → lookups are by id, never by name.

## Migration Plan

Frontend only; no data, API or schema change. Rollback is reverting the commit.

## As shipped (amendments to D2, D3, D6)

- **D2, scope:** only the side-list and dashboards `<section>`s carry `data-move-scope`. The three tables are scoped by
  their enclosing `<table>` (`scopeOf` falls back to `closest("table")`), because `FolderedTableBodies` renders bare
  `<tbody>`s and has no table element to mark; no table sits inside a marked list. `DashboardFolderGroup` passes
  `moveFolderId={folder.id}` to its `FolderHeader` itself (it already has `folder`); it gained no new prop.
- **D3, settle:** the re-run after the move's promise settles waits one animation frame, so the rollback of a failed
  move has rendered before the chain runs again (running it in the promise callback saw the pre-rollback DOM; found by
  the jest failed-move test).
- **D6, outline:** the last-resort list root gets `tabindex="-1"` only; no inline `outline: none`. It shows the normal
  `:focus-visible` ring (DESIGN.md: focus must stay visible). No evidence the ring breaks either theme, so no CSS rule.
- **D6, keyboard-only e2e:** `focus()` is used only on the starting control (the opener). Options and Cancel are
  reached with Tab from the picker's auto-focused first option (`tabTo`), then Enter.
- **D6, mutations:** (g) drops the after-pick list-root fallback (jest); mutation (a) is also run against the table
  e2e "a pick leaves focus" at 1280 and 390 px. See `mutations.txt`.
