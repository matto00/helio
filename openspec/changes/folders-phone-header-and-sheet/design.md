## Context

See proposal.md (Why). The overview tables (`features/folders/ui/FolderedTableBodies.tsx`) render each folder header
as `<tr class="folder-table__header-row"><td colSpan>` holding `shared/folders/FolderHeader.tsx`. The tables sit in an
`overflow-x: auto` wrapper (`SourceListTable.css:98`, `PipelineListTable.css:28`, `ConnectorsPage.css:77`), so at
390 px the header cell is as wide as the whole table and its trailing `ActionsMenu` lands off-screen (design skeptic
measured the menu at x 856–884 against a wrapper ending at 374). The dashboards list and the sources/pipelines context
lists are side lists: `app/App.tsx:103-104` mounts them only when the rail shows, which it never does at phone width.
The phone sheet (`shared/chrome/MobileNavSheet.tsx`, 339 lines; its CSS 397 lines) takes a flat `items` array from
`shared/chrome/usePickerSelection.ts` via `app/MobileShell.tsx`, which is mounted at every width (`App.tsx:217`).
Pickers: dashboards, sources, pipelines, chat (`sections.ts` `PickerId`); connectors have none. Folder data: dashboards
from `dashboardFoldersSlice` (V134, fetched today by `useDashboardListState`), sources/pipelines from
`resourceFoldersSlice` (`useResourceFolders(kind)` fetches on mount). Reveal: `shared/folders/useFolderReveal.ts`
(reveals once per change of its (active item, folder) key, never at mount). `ActionsMenu` is portalled with fixed
positioning (`ActionsMenu.tsx:150`), so a scroll wrapper cannot clip its popover.

## Goals / Non-Goals

**Goals:** folder header reachable and steady at 390 px on the three overview tables; 44px touch floor on header
controls under a coarse pointer; sheet grouped by the caller's folders like the side list; dashboards' folders on a phone
via the sheet; 1280 px fine-pointer rendering and request set unchanged.

**Non-Goals:** folder management in the sheet; HEL-2079; HEL-2097; any backend change; mounting a side list on phones.

## Decisions

**D1. Pin the table header to the scroll viewport with sticky positioning and container units.** The table scroll
wrapper gets `container-type: inline-size`; the header cell's padding moves onto a new inner wrapper that is
`position: sticky; left: 0; box-sizing: border-box; width: 100cqi`, so the header spans exactly the wrapper's visible
width and does not shift when the table scrolls (moving the padding removes the 12px drift `left: 0` plus cell padding
showed in the skeptic's probe). The `<td colSpan>` and per-folder `<tbody>` drop target stay, so drag-and-drop and the
HEL-2035 structure are untouched. The rename input, delete confirm and `InlineError` render inside `FolderHeader`, i.e.
inside the pinned wrapper, so they are pinned too. The Unfiled header (`<h3 class="dashboard-list__folder-static-title">`
in the same `folder-table__header-cell` class) gets the same inner wrapper, or it would lose its padding at 1280 px. The
folder-level `actionError` row (`FolderedTableBodies.tsx:116-122`, a failed collapse) gets the same pinned wrapper so its
text stays in view. The remaining extra rows (MovePicker, a per-item error) are not changed:
the MovePicker's placement belongs to HEL-2097; the executor reports any visible effect on it. Alternatives rejected:
headers outside the table (breaks the drop wash and table structure); a ResizeObserver pixel width (more code, render
lag, untestable in jsdom). Skeptic probe: at 1280 px the menu/cell/table rects are identical with and without the rule.
`container-type: inline-size` zeroes a box's intrinsic inline size, so the executor checks at 390 px and 1280 px that
none of the three wrappers sits in a shrink-to-fit context (all three must keep their pre-change width). The rule ships
unscoped only if 1280 px before/after screenshots in both themes match; otherwise it is scoped to `(max-width: 768px)`.

**D2. Dashboards: at phone width the folders live in the sheet.** No dashboards folder list exists at 390 px (the side
list is not mounted; `/dashboards` renders `PanelList`), so there is no off-screen dashboards folder menu to fix. The
ticket's "dashboards" case is satisfied by D4 (the dashboards sheet shows folders with a reachable, 44px disclosure) and
by D3 on the side list for coarse-pointer tablets. Mounting a side list on phones is rejected: it would duplicate the
sheet, the one phone overlay the mobile-dashboard-sheet spec allows. Folder rename/delete on a phone stays out of scope
(Non-goals) for dashboards as for the other kinds' sheets; the overview tables remain where sources/pipelines/connectors
folders are managed on a phone.

**D3. Touch floor via the existing mechanisms.** The disclosure button and the `ActionsMenu` trigger in `FolderHeader`
meet 44x44 under `(pointer: coarse)` using DESIGN.md §3 (`.tap-expand-44` or `min-height: 44px` on the full-width toggle),
respecting the expander tiling rule. `ActionsMenu.css:107` already has a `(max-width: 768px), (pointer: coarse)` rule:
measure its computed target before adding anything. Verified at 390 px (overview tables) and at 1024 px with a coarse
pointer (dashboards and sources/pipelines side lists); fine-pointer 1280 px is unchanged.

**D4. Sheet grouping: new optional prop, new hook, data only for the current picker at phone width.**
`MobileNavSheetProps` gains an optional `folders` model (ordered folders with id, name, saved `collapsed`, item ids;
unfiled ids; `activeFolderId`; `onToggle(folderId, collapsed)`; an optional error message). Precedence in
`MobileNavSheet`: no items → the existing `EmptyState` branch, even if the caller has folders; items and a model with at
least one folder → the grouped branch in a new `shared/chrome/MobileNavSheetFolderList.tsx` (styles in
`MobileNavSheetFolders.css`); otherwise today's flat list with unchanged DOM. Today's item row (the `--active` class,
`aria-pressed`, the active dot, the subtitle such as "Shared", `onSelect` then `onClose`, and the `secondaryAction`
button such as dashboards' "Share") is extracted unchanged into `shared/chrome/MobileNavSheetRow.tsx` and used by both
branches, so nothing is duplicated and `MobileNavSheet.tsx` shrinks. The grouped branch renders the `footerAction` row
once, after all groups, exactly where the flat branch renders it. Jest covers Share, the footer row and `EmptyState`
under a grouped model; mutation: drop `secondaryAction` from the grouped branch, a named test must go red. A new hook
`shared/chrome/usePickerFolders.ts(pickerId, items)` is called by `MobileShell` beside
`usePickerSelection` (which is not grown). It reads both slices with selectors only (no `useResourceFolders` call, so
rules of hooks are satisfied without a conditional call) and dispatches exactly one fetch in an effect, gated on
`useIsPhoneShell()` and on the picker kind: `fetchDashboardFolders()` for dashboards, `fetchResourceFolders("source"|
"pipeline")` for sources/pipelines, nothing for chat/other. So desktop routes request nothing new (locked by a jest test
on dispatched thunks that mocks `matchMedia` and asserts BOTH the phone case (one fetch of the right kind) and the desktop
case (none), so the desktop assertion cannot pass vacuously in jsdom, plus an e2e request capture at 1280 px). The unresolved-filing rule (filing to a missing folder counts
as unfiled) is reimplemented from the same slice state as `useResourceFolders.folderOf` and the dashboards equivalent,
and tested. Toggling dispatches the same saving thunk the side list uses (`setResourceFolderCollapsed`, the dashboard
folder collapse update) and reads its rejection to show an `InlineError` in the sheet, matching the side list.

**D5. Reveal on every open, scoped to the open session (option (a) of skeptic-design-2 CR1).** `MobileNavSheet` returns
`null` while closed (`MobileNavSheet.tsx:146`), so `MobileNavSheetFolderList` mounts on each open and unmounts on close.
The reveal state lives in that component, not in the hook and not in `useFolderReveal` (whose set survives key changes
and never reveals at mount): a `useState` initializer seeds `revealedFolderIds` with the active item's folder when it is
saved collapsed, and React's adjust-state-while-rendering pattern, keyed on the resolved active folder id, adds it if the
folder data arrives after the sheet opened. Each open therefore starts from a fresh set holding at most the active item's
folder. A tap during the session flips what is shown, saves the new state and removes the folder from the set. Saved
state is never written by the reveal. The model therefore carries each folder's saved `collapsed` plus the
`activeFolderId`, not a precomputed `expanded`. Jest locks the A→B sequence (open on A in collapsed F, pick B in
collapsed G, reopen: F collapsed, G expanded) and the late-arriving-folders case.

**D6. The sheet folder header is disclosure-only.** A dedicated `<button aria-expanded>` with chevron, name and mono
count, `min-height: 44px`, sheet tokens; not `FolderHeader` (rename/delete are forbidden in the sheet). It does not use
`.mobile-nav-sheet__item`, so the open-focus effect (`MobileNavSheet.tsx:78-81`) still lands on an item. Tapping it does
not close the sheet or navigate. Empty folders show count 0; Unfiled shows only when it has items (side-list parity).

**D7. Grantee correctness by construction.** Grouping uses only the caller's folder state, which the API scopes per user
(HEL-2035/2077); a shared pipeline filed only by its owner is unfiled for the grantee. A dashboard grantee cannot file a
shared dashboard, so it stays Unfiled. Locked by jest and an e2e scenario.

**D8. File lengths.** New styles go in `MobileNavSheetFolders.css` with its own CSS lock test; new jest tests go in new
files, since `MobileNavSheet.test.tsx` (303) and `MobileNavSheet.createAction.test.tsx` (339) have no room.
`MobileNavSheet.tsx` loses its row markup to `MobileNavSheetRow.tsx` and gains only the delegation branch, so it shrinks.

## Fold-in decisions (owner answers to escalation HEL-2078-1797067274279-fc86a3, 2026-12-12)

**D9. Pin the MovePicker row on the overview tables (fold-in 1).** The MovePicker's table row in
`FolderedTableBodies.tsx` (the `folder-table__extra-row` that renders `MovePicker` for the moving item) wraps its content
in the same `.folder-table__pin` used by the folder header and error rows, so at 390px the picker spans exactly the
scroll container's visible width at its current scroll position. This is the one placement change the owner approved
for this PR; it reverses the regression recorded in skeptic-final-1.md (sources actions ~500px to the right, picker at
x ≤ −110). Nothing else about the picker changes: no reordering, no focus change (HEL-2079), no portal/popover move, no
change to the side-list pickers (HEL-2097 keeps every other placement question). Exact markup, mirroring the folder
error row (`FolderedTableBodies.tsx:119-127`): the picker row's cell switches from `folder-table__extra-cell` to
`folder-table__header-cell` (padding reset) and its content wraps in `folder-table__pin folder-table__pin--extra`, so
the pin carries the inset and no extra top padding. On `/sources` the old cell padding came from `.source-list-table td`
(`SourceListTable.css:40-45`, which out-ranks `.folder-table__extra-cell`: `var(--density-row-pad-y) var(--space-2)`),
so `.folder-table__pin--extra` takes padding `var(--folder-pin-extra-pad-top, 0) var(--folder-pin-pad-x, var(--space-3))
var(--folder-pin-extra-pad-bottom, var(--space-2))`, and `.source-list-table__scroll` sets both extra-pad variables to
`var(--density-row-pad-y)` next to its existing `--folder-pin-pad-*`. Pipelines and connectors keep the defaults and
stay byte-identical. This also restores the `/sources` folder-level error row, which the original scope shifted the same
way (the PR notes it). Check: at 1280px with a fine pointer, the `/sources` picker's bounding box (top, height) is equal
before and after, in Comfortable and Compact density. Mutation: drop the sources variables; a named check goes red. The
item-level move-error row (`FolderedTableBodies.tsx:79-85`) gets the same markup, so a failed move from the now on-screen
picker shows its error on screen. Expected effect, stated honestly: the shared wrapper also moves the `/pipelines` and
`/connectors` table pickers from off-screen (skeptic-final-1.md) to on screen at 390px. All three table pickers are on
screen but still not next to their trigger, and the side-list pickers are untouched. That is HEL-2097's new baseline,
and the executor reports it for the orchestrator to note on HEL-2097. A new e2e test of the sources row actions at 390px
(both themes, coarse pointer) scrolls to a row's actions, opens Move to, asserts every option and the cancel control are
inside the viewport and the scroller and ≥44px (D11), and files the source. The red run is recorded against the
post-merge, pre-fix commit (task 4.1), and its SHA is cited. Mutation: drop the wrapper from the MovePicker row; the new
test must go red.

**D11. Touch floor for the pinned table picker only.** Today `.dashboard-list__move-option` and the picker's Cancel are
about 24px tall (`DashboardList.folders.css:184-192`, `DashboardList.rows.css:94-95`). Under
`@media (max-width: 768px), (pointer: coarse)`, scoped to `.folder-table__pin` (the overview-table picker only), each
option and Cancel gets `min-height: 44px` and `min-width: 44px` (a 44x44 target, so a short name such as "Q1" also
clears it): painted boxes, which avoid the expander-tiling calculation for a wrapping row (DESIGN.md §3 "Expander tiling"
applies to expanders, not to painted boxes). The CSS comment records why painted boxes are used despite §3's preference
for an `::after` expander on buttons: a wrapping chip row would need the 16px tiling gap, and the folder-confirm buttons
in this change set the same precedent. The 4.2 fixture includes a short-named folder ("Q1") whose option must measure
≥44px wide and tall at 390px; the D11 mutation turns that assertion red. Side-list and dashboards-list pickers are
not touched. Their size under a coarse pointer is left to HEL-2097, which owns the side-list pickers, so this PR does not
change a surface that ticket is about to rework. At 1280px with a fine pointer nothing changes (media gate). Mutation:
remove the rule; the ≥44px assertion in the new test and a CSS lock go red.

**D10. Load the pipelines list on a direct deep link (fold-in 2, covers HEL-2095).** Root cause, to be confirmed by probe
before any fix (systematic-debugging law): `fetchPipelines` is dispatched only by `PipelinesPage`, the desktop
`ResourceContextList` (when the collection is `idle`), the command palette, onboarding and the Output picker. On a phone
deep link to `/pipelines/:id` none of them mounts, so `state.pipelines.items` stays empty and `usePickerSelection` feeds
an empty list to the sheet. The desktop half of HEL-2095 is NOT assumed: the executor reproduces a cold deep link at
1280px in a fresh page first and records what the side list shows. If it reproduces, the probe names the reason (e.g. a
status that is not `idle`) and the fix covers it; if it does not, the evidence says so and a desktop deep-link test is
added as a guard (labelled a guard, not red). Fix: a new sibling hook `shared/chrome/usePickerCollectionLoad.ts`
(its own jest file, not added to `usePickerFolders`, whose purpose is folders), called from `MobileShell`, dispatches the
CURRENT picker's collection fetch
(`fetchPipelines` for pipelines; `fetchSources` for sources if the same probe shows the sources sheet has the same bug)
when that collection's status is `idle`, gated on the picker kind. It is not gated on phone width only if the desktop
probe shows the desktop list needs it too; otherwise it shares the phone gate. A loaded collection is never refetched
(status check), so no duplicate request. Red first: a Playwright test opens `/pipelines/<id>` in a fresh page at 390px,
opens the sheet and asserts the owned and shared pipelines are listed (fails on HEAD); the matching desktop test at
1280px. Jest locks the dispatch for idle vs loaded and for each picker kind. Mutation: remove the dispatch; the 390px
test must go red. The PR says whether HEL-2095 is fully covered (desktop + 390px + shared pipelines + red first).
Known limit: gating on `idle` gives no automatic retry after a failed list load (the sheet then shows its empty state
until another surface refetches); the PR states it if the probe shows it is reachable.

## Risks / Trade-offs

- [`container-type` changes the wrapper's sizing] → inline-size only; D1's width checks and 1280 px screenshot diff.
- [Sticky inside `overflow-x: auto` with a `colSpan` cell] → measured in the running app in Chromium at both scroll ends.
- [Sheet folder data arrives after the sheet opens] → flat list until it loads, then grouped; D5's own
  adjust-while-rendering step reveals the active folder when it arrives (do not reach for `useFolderReveal`).
- [Tapping a reveal-only folder saves an unchanged `collapsed: true`] → side-list parity, accepted; tests expect it.

## Planner Notes (design gate round 3 notes, adopted)

- D1 reuses the existing pin pattern in the sources table (`source-list-table__extra-cell > *`, sticky plus `100cqw`;
  two of the three wrappers already carry `container-type`), sharing it rather than inventing a parallel rule.
- e2e touch-floor assertions at 390 px emulate a coarse pointer (`hasTouch`/`isMobile`).
- Regression: re-run `hel1668-phone-sheet` (a failure there is a finding) and the HEL-2035/HEL-2077 folder e2e specs.
- [Sheet height grows with headers] → the sheet already scrolls; collapse keeps it short.

## Planner Notes

Self-approved: no new dependency, no API change, no architectural change. Connectors get no sheet change because they
have no picker section (`PickerId`).
