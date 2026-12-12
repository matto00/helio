## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD b0c27d808a9b9bc9c9bf3a0cd4d913011420e20f (change dir untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **D1 is sound in Chromium (measured).** I wrote a standalone probe with no ports and no servers
  (`/home/matt/Development/helio/.concertino/scratch/HEL-2078/skeptic-d1-probe.cjs`, Playwright chromium loaded from the main
  checkout, `setContent`). It models an `overflow-x: auto; min-width: 0` wrapper, a `width: 100%` table (auto and fixed
  layout, `min-width: 880px` like `ConnectorsPage.css:42`), and a `<td colspan>` holding a flex header with a `flex: 1`
  toggle and a 28px menu that has a 44px `::after`. Results:
  - 390px without the rule: the menu sits at x 856–884 against a wrapper of x 16–374, so it is off-screen (the defect
    reproduces).
  - 390px with `container-type: inline-size` on the wrapper and `position: sticky; left: 0; width: calc(100cqi - 24px)` on
    the inner div: the menu is at 334–362 at scrollLeft 0 and at 322–350 at the maximum scroll (522). It stays inside the
    wrapper and the td width is unchanged (880).
  - 1280px with and without the rule: menu, td and table rects are identical (1224–1252, 1248, 1248).
  - The header moves 12px left once the table is scrolled (334 → 322). That 12px is the cell padding. See the
    non-blocking notes.
- **ActionsMenu is portalled** (`shared/chrome/ActionsMenu.tsx:150` `createPortal`, `position: "fixed"`), so the
  wrapper's containment and clipping cannot trap its popover.
- **Desktop side lists (D4/D5 parity).** `app/shell/ResourceContextList.tsx` and
  `features/dashboards/ui/useDashboardListView.ts` both group like this: the folders in state order, then an empty
  folder shown when no filter is applied (with count 0), then Unfiled, shown only when it has items or a drag is in
  progress. Both use `useFolderReveal` (`onToggle` → `endReveal` + save). A filing whose folder no longer exists counts
  as unfiled (`folderOf` in both). D5's "empty folders show count 0" matches.
- **Grantee scoping (D6).** `usePickerSelection.ts:147` already sets the "Shared" subtitle. Folder state comes only
  from `resourceFolders[kind]` / `dashboardFolders`, which are per-user (CLAUDE.md HEL-2035: "A grantee never sees the
  owner's folders"). Grouping by caller state is correct by construction. A dashboard grantee cannot file a shared
  dashboard (Move is owner-only, `DashboardList.tsx` menu), so it stays Unfiled. That is consistent.
- **Modified "Same sheet mechanism" requirement.** It is a faithful copy of `openspec/specs/mobile-dashboard-sheet/spec.md:73`
  with the disclosure allowance and one new scenario added. I found no conflict with "Top-anchored item picker"
  (disclosure is not in its forbidden list), with "Sheet rows meet the 44px touch-target minimum" (the ADDED requirement
  repeats 44px), or with "Initial focus lands on the list" (provided the header button does not take the
  `.mobile-nav-sheet__item` class, see notes).
- **Connectors have no picker.** `app/shell/ContextListBody.tsx` maps PickerId to dashboards, sources, pipelines, chat
  and other. Connectors falls under `other`. That confirms the design's reason for giving connectors no sheet.
- **File lengths.** `MobileNavSheet.tsx` 339, **`MobileNavSheet.css` 397**, `MobileNavSheet.createAction.test.tsx` 339,
  `MobileNavSheet.test.tsx` 303, `ConnectorsPage.css` 343, `usePickerSelection.ts` 200, `MobileShell.tsx` 71.

### Verdict: REFUTE

### Change Requests

1. **There is no dashboards folder UI at 390px. The spec and tasks require measuring one.** `app/App.tsx:103-104` sets
   `showRail = !isPhoneShell` and `showList = showRail && …`, so neither `DashboardList` nor `ResourceContextList` is
   mounted at ≤768px. `/dashboards` renders `PanelList` (`AppRoutes.tsx:119`), which has no folders. Several artifacts
   still demand a dashboards folder header at 390px: the `resource-folders` delta ("the dashboards list … SHALL lie
   inside the visible width"), its touch-floor scenario ("at 390px … on any of the four pages"), and tasks 1.1 and 3.2
   ("/dashboards" at 390). An executor will either write a test that cannot find the element or "fix" the problem by
   mounting a list. Required changes:
   - Record this as D2's finding: on a phone, the dashboards folders live in the sheet.
   - Scope the 390px reachability requirement to the Sources, Pipelines and Connectors overview pages.
   - State in design.md why the ticket AC's "dashboards" case is satisfied this way.
   - Re-place the side-list touch floor (DashboardList / ResourceContextList `FolderHeader` under `(pointer: coarse)`)
     at a concrete width above 768px with a coarse pointer (for example 1024px), or drop it.
   - Fix tasks 1.1 and 3.2 to match.
2. **The reveal semantics in the spec contradict D4.** The spec says the active item's folder "SHALL be revealed when
   the sheet opens even if it is saved collapsed". D4 reuses `useFolderReveal`, which reveals once per (active item,
   folder) key change. Its `useState(revealKey)` initial value means it never reveals at mount: it reveals only when
   the key changes later, for example when the folders arrive. Under D4, a user who collapses the folder in the sheet
   and reopens the sheet on the same item sees it collapsed, which fails the spec as written. Pick one behaviour,
   either "once per navigation, like the side list" or "on every open", and make spec, D4 and the jest test say the
   same thing. If you choose "every open", D4 must say how the reveal is keyed to `open`.
3. **The folder fetches on desktop are unspecified, and the naive reading regresses 1280px.** `MobileShell` is mounted
   at every width (`App.tsx:217`, unconditional). `useResourceFolders(kind)` dispatches its fetch in a mount effect
   (`useResourceFolders.ts:27`), and the slice condition only dedupes it. A hook that calls `useResourceFolders` for
   both `source` and `pipeline` (rules of hooks forbid a per-picker conditional call) would add
   `GET /api/source-folders` and `/api/pipeline-folders` on every desktop route, for example on /dashboards at 1280px.
   Required changes:
   - D4 must state that only the current picker's kind is loaded. On a route whose desktop side list does not already
     load that kind, nothing new is requested.
   - D4 must say how this is done given that `useResourceFolders` requires a `ResourceKind`, for example a selector-only
     read plus a fetch gated on the picker kind, or a nullable kind.
   - Add a jest or e2e lock: the set of folder requests at 1280px on /dashboards stays the same before and after.
4. **`MobileNavSheet.css` is already 397 lines.** The Risks section only plans a new component file for the `.tsx`.
   Plan the sheet folder-header styles (and their CSS lock tests) in a new stylesheet and test file, so the PR does not
   push `MobileNavSheet.css` past 400 or force an unplanned split. The new jest tests also belong in new files:
   `MobileNavSheet.test.tsx` (303) and `MobileNavSheet.createAction.test.tsx` (339) have no room.

### Non-blocking notes

- **D1 left drift.** With `left: 0` the pinned header jumps left by the cell's padding (12px measured) once the table is
  scrolled. Use a `left` equal to the cell's inline padding, or move the padding onto the pinned element, so the header
  never moves.
- **Delete confirm placement.** The delete confirm and the rename `InlineError` render inside `FolderHeader`, so they
  sit inside the header cell and are pinned with it. They are not "extra rows" as D1 says. Only the MovePicker and the
  item error are extra rows.
- **`container-type: inline-size` and shrink-to-fit parents.** It zeroes the intrinsic inline size. If any of the three
  wrappers sits in a shrink-to-fit context (a flex or grid item that is not stretched, or `fit-content`), it collapses.
  Check this at 390px, not only at 1280px.
- **Focus target.** The sheet folder header button must not use the `.mobile-nav-sheet__item` class, or the open-focus
  effect (`MobileNavSheet.tsx:78-81`) could land on a header.
- **Collapse save failure.** The slices roll back silently, while the side list shows an `InlineError`. Say what the
  sheet shows on failure.
- **Unfiled group.** The spec says the folders are "followed by an Unfiled group". The side list shows Unfiled only
  when it has items. Match that wording.
- **Task 1.3.** Name the mutation runs explicitly, as lane constraint C12 requires.
