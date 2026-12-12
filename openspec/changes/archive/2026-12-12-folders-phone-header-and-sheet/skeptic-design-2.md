## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD b0c27d808a9b9bc9c9bf3a0cd4d913011420e20f (change dir untracked). Spawn-cwd guard: READY. No servers started.

### What I verified (with evidence)

**Round-1 change requests, rechecked against the artifacts and the live code:**

- **CR1 (no dashboards folder UI at 390 px): addressed.** `App.tsx:103-104` (`showRail = !isPhoneShell`,
  `showList = showRail && ...`) confirms it. D2 now records the finding and explains how the AC's "dashboards" case is
  met (by the sheet). The resource-folders delta covers only the Sources, Pipelines and Connectors overview pages. The
  side-list touch floor moves to 1024 px with a coarse pointer. Tasks 1.1 and 3.2 are scoped to match.
- **CR2 (reveal semantics): mostly addressed.** D5 picks "every open" and keys the reveal on `open`. I read
  `useFolderReveal.ts`. Its key is `${activeItemId ?? ""}:${activeFolderId ?? ""}` and its initial `useState(revealKey)`
  means it does not reveal at mount. `MobileShell` is mounted at every width (`App.tsx:217`) and is still mounted when
  the sheet is closed, so the key does change on every open. One gap remains in the revealed-set lifetime: see CR1 below.
- **CR3 (desktop fetches): addressed.** D4 reads the slices through selectors only and makes one fetch, gated on
  `useIsPhoneShell()` and on the picker kind. The thunks it names exist: `fetchDashboardFolders` and
  `fetchResourceFolders(kind)`, both deduplicated by an `idle|failed` condition, plus `setResourceFolderCollapsed` and
  `setDashboardFolderCollapsed`. A jest lock and a 1280 px e2e request capture are planned. Note: jsdom has no
  `matchMedia`, so `useIsPhoneShell()` is false there (`useIsPhoneShell.ts`). The jest "phone fetch" test has to mock
  it, and the "no fetch at desktop" test is trivially green unless it also asserts the phone case.
- **CR4 (file lengths): addressed.** D8 plans a new `MobileNavSheetFolders.css` with its own lock test and new jest
  files.
- The round-1 notes on left drift (padding moved onto the pinned wrapper), on the delete confirm and InlineError sitting
  inside `FolderHeader` (confirmed in `FolderHeader.tsx`), on shrink-to-fit, on the focus class, on the save-failure
  InlineError, on Unfiled-only-with-items and on the named mutations are all folded in.

**Fresh checks of my own:**

- The overview tables are tables at 390 px. There is no phone card layout in `SourceListTable.css`,
  `PipelineListTable.css` or `ConnectorsPage.css` (the only media queries are `hover`, `pointer` and touch-padding
  rules), so the D1 target is the right element. `ConnectorsPage.css:56-79` documents an intrinsic-width leak, and
  `container-type: inline-size` zeroes the intrinsic inline size, which works in D1's favour there. D1's width check
  still covers it.
- `FolderedTableBodies.tsx` uses the `folder-table__header-cell` class for both the folder header **and the Unfiled
  header** (`<h3 class="dashboard-list__folder-static-title">`). See note 1.
- The sheet's list branch (`MobileNavSheet.tsx:255-320`) renders more than item buttons. Each row carries a
  `secondaryAction` button (the dashboards "Share", from `MobileShell.tsx`). After the items comes a `footerAction` row:
  the dashboards create affordance `buildOwnDashboardAction` (`usePickerSelection.ts:117`), which the "Top-anchored
  item picker" and "Section-appropriate create action" requirements rely on. D4 and D6 do not say what the grouped
  branch does with either. See CR2.
- The spec deltas are well formed. The MODIFIED "Same sheet mechanism for section item navigation" is a faithful copy
  of `openspec/specs/mobile-dashboard-sheet/spec.md:73` plus the disclosure allowance. A disclosure is not on the
  "Top-anchored item picker" forbidden list (rename, delete, duplicate, import, export, actions-menu).
- Grantee scoping (D7): the folder state is per user (`resourceFolders[kind]`, `dashboardFolders`), and the
  `assignments` maps belong to the caller. Grouping by that state cannot surface the owner's folders. This is sound.

### Verdict: REFUTE

### Change Requests

1. **The reveal set outlives the open session, and that contradicts the spec.** `useFolderReveal`'s
   `revealedFolderIds` is cleared only by `endReveal`. Neither a key change nor D5's "closing resets the key" clears it.
   Here is a sequence the spec covers:
   1. Open the sheet on pipeline A in folder F (saved collapsed). F is revealed.
   2. Tap pipeline B in folder G (saved collapsed). The sheet closes and navigates.
   3. Reopen the sheet. G is revealed, and F is still in the set, so F shows expanded.

   F is saved collapsed and does not hold the active item. That fails the ADDED scenario "Collapse state matches the
   side list" ("WHEN a folder is saved collapsed and does not hold the active item THEN … collapsed") and the
   requirement's "for that open session". The desktop side list accumulates in the same way, so "same as the side list"
   and the scenario cannot both hold. Pick one:
   - **Option (a), preferred:** scope the reveal to the session. Each open starts with an empty set, for example by
     remounting the reveal state on each open or by owning it in the folder-list component that mounts only while the
     sheet is open (then say how the first reveal fires, since the hook never reveals at mount). Add a jest case for
     the A→B sequence.
   - **Option (b):** keep the side list's accumulation, and reword the scenario and "for that open session" to match.

   D5, the spec and the jest test must state the same rule.
2. **Say what the grouped branch keeps of today's list.** D4 hands the list to a new `MobileNavSheetFolderList` and
   promises "unchanged DOM" only for the flat branch. It must also state that the grouped branch:
   - renders the same item row: the `--active` class and `aria-pressed`, the active dot, the subtitle ("Shared"),
     `onSelect` followed by `onClose`, and the `secondaryAction` button (dashboards "Share");
   - still renders the `footerAction` row (dashboards "build my own" create affordance) once, after the groups;
   - still takes the `isEmpty` → `EmptyState` branch when `items` is empty, even if the caller has folders. Today the
     rule "at least one folder" alone would show empty folder headers instead of the required EmptyState.

   Plan how the row is shared without duplicating it and without growing `MobileNavSheet.tsx` (339 lines) past ~400.
   For example, extract the row into its own component file used by both branches. Add jest cases for Share, the
   footer row and the EmptyState under a grouped model, and a mutation (drop the `secondaryAction` from the grouped
   branch) that one of them catches.

### Non-blocking notes

1. **The Unfiled header shares `.folder-table__header-cell`.** D1 moves that cell's padding onto a new inner wrapper. The
   Unfiled `<h3>` header must get the same wrapper, or it loses its padding at 1280 px and is not pinned at 390 px. The
   1280 px screenshot diff would catch the first problem, but say so in D1.
2. **The folder-level `actionError` extra row** (`FolderedTableBodies.tsx:116-122`, `itemId === folder.id`) is not
   inside `FolderHeader`, so D1 does not pin it. Its text starts at x=0 of the scrolled table. If it wraps across a
   wider-than-viewport cell, part of it is off-screen. The spec's "inline error shown in the header" arguably excludes
   it. The executor should look at it at 390 px and report it.
3. **jsdom and `useIsPhoneShell`.** Every "fetch only at phone width" jest test must mock `matchMedia` and assert both
   branches. Otherwise the desktop assertion passes vacuously.
4. **The open-focus effect** (`MobileNavSheet.tsx:79-81`) targets `.mobile-nav-sheet__item--active`, then the first
   `.mobile-nav-sheet__item`. With reveal-on-open the active row is visible. If it is unfiled or in an expanded folder,
   that holds too. Keep the class on the shared row (CR2).
