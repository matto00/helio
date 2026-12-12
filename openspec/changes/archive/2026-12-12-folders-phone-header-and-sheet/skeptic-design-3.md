## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD b0c27d808a9b9bc9c9bf3a0cd4d913011420e20f (the change dir is untracked). Spawn-cwd guard: READY. Lane
constraints read. No servers started.

### What I verified (with evidence)

**Change requests from round 2:**

- **CR1 (the reveal set outlived the open session): addressed.** D5 now picks option (a). The reveal state lives in
  `MobileNavSheetFolderList`. That component mounts only while the sheet is open: `MobileNavSheet.tsx` returns
  `if (!open) return null;` just before its handlers (around line 146), so a new `useState` initializer runs on each
  open. The design explains how the first reveal fires without `useFolderReveal`'s no-reveal-at-mount behaviour: the
  initializer seeds the set, and an adjust-while-rendering step keyed on the resolved active folder id covers folders
  that load late. The spec ("Each time the sheet opens … for that open session") matches D5. The jest plan includes the
  A→B sequence and the late-arrival case. Task 3.3's mutation "use useFolderReveal's persistent set" fails the reopen
  case, because `useFolderReveal` seeds `useState(revealKey)` and never reveals at mount (`useFolderReveal.ts`).
- **CR2 (what the grouped branch keeps): addressed.** In D4:
  - The row is extracted unchanged into `MobileNavSheetRow.tsx`. It keeps `--active`, `aria-pressed`, the dot, the
    subtitle, select-then-close and `secondaryAction`.
  - The footer row renders once, after all groups.
  - The precedence is stated: no items means `EmptyState`, even when the caller has folders.
  - Jest covers Share, the footer row and EmptyState.
  - Mutation 3.3 drops `secondaryAction`.

  The spec scenarios "Grouped rows keep today's row behaviour" and "An empty section still shows the empty state" lock
  this. `MobileNavSheet.tsx` (339 lines) shrinks.
- The round-2 notes are folded in. D1 now names the Unfiled `<h3>` header and the folder-level `actionError` row
  (`FolderedTableBodies.tsx:116-122`, confirmed). D4 requires the `matchMedia` mock to assert both branches. D6 keeps
  the header off `.mobile-nav-sheet__item`.

**Fresh checks of my own:**

- **The D4 data plumbing exists as described.**
  - `fetchDashboardFolders` and `setDashboardFolderCollapsed` exist in `dashboardFoldersSlice.ts`. The fetch has an
    `idle|failed` condition, so a repeated dispatch is deduped. The collapse is optimistic with rollback.
  - The dashboard state is `{folders, assignments: dashboardId→folderId}`, and `useDashboardListView.ts:51-57` resolves
    filings to missing folders as unfiled. That is the rule D4 says it reimplements.
  - `useResourceFolders.ts` also fetches in a mount effect, which confirms why D4 avoids calling it.
  - `usePickerSelection` already exposes `activeItemId` for every picker and sets the "Shared" subtitle for shared
    pipelines and dashboards.
  - `useIsPhoneShell` (`app/shell/useIsPhoneShell.ts`) returns false without `matchMedia`, so the test must mock it, as
    D4 says.
  - A `shared/` → `app/shell` import already exists (`shared/chrome/DataSectionTabs.tsx:4`), and `usePickerSelection`
    already imports from `features/*`, so the new hook breaks no layering.
- **D1's `container-type` risk is smaller than the design assumes.** `.source-list-table__scroll` (`SourceListTable.css`,
  the "confirm row" block near line 188) and `PipelineListTable.css:107` already have `container-type: inline-size` in
  production at every width. The sources table also already pins a colspan extra cell with
  `position: sticky; left: var(--space-3); max-width: calc(100cqw - 2 * var(--space-3))`. Only the connectors wrapper
  is new. It is already `position: relative` (`ConnectorsPage.css:76`), so it is already the containing block for
  absolutely positioned descendants. Layout containment therefore changes nothing for the `::after` hit strips inside
  it. `ActionsMenu` is portalled with fixed positioning, so containment cannot trap it. `MovePicker` is in-flow (plain
  buttons, no positioning), so HEL-2097 is not made worse by containment.
- **Side-list parity.** `ResourceContextList.tsx:290-293` toggles with `endReveal(folder.id); setCollapsed(folder.id,
  collapsed)`. That is the same rule D5 gives for a tap during the session: flip, save, drop from the set.
- **Ticket AC coverage.**
  - AC1: D1 and D3 cover the three overview tables. D2 explains why dashboards has no phone folder header: `App.tsx`
    has `showRail = !isPhoneShell`, so the case is met through the sheet. Tap targets are covered by D3 plus the
    1024 px coarse check on the side lists.
  - AC2: D4–D7 cover the sheet. Connectors are explained as having no picker.
  - AC3: tasks 1.1–1.3 and 3.2–3.4 cover both themes, 390 and 1280 px, and red-first.
  - Grantee scoping (lane constraint, HEL-2077): D7, with a spec scenario plus jest and e2e.
  - Out-of-scope tickets are kept out of scope.
- **Placeholders and contradictions.** I found no TODO or TBD. D1's "unscoped vs scoped to 768px" choice is conditional,
  but it has a concrete decision criterion (1280 px screenshots match in both themes), so it does not block
  implementation. The tasks map one-to-one onto D1–D8.

### Verdict: CONFIRM

### Non-blocking notes

1. **The Risks section is stale.** Its "reveal re-keys when the folder arrives (existing `useFolderReveal` behaviour)"
   contradicts D5, which deliberately does not use `useFolderReveal`. The behaviour it describes is the same as D5's
   adjust-while-rendering step. Reword it so an executor does not reach for the hook.
2. **Reuse the existing pin pattern.** The sources table already pins a colspan cell (`source-list-table__extra-cell >
   *`, sticky plus `100cqw`), and two of the three wrappers already carry `container-type`. D1 should reuse or share
   that pattern rather than invent a parallel one, and cite it. This also makes the "1280 px unchanged" condition very
   likely to hold unscoped.
3. **Tapping a revealed folder makes a redundant save.** When a folder is saved collapsed and shown expanded only by the
   reveal, a tap saves `collapsed: true`, which is unchanged. The side list does the same, so this is parity and
   acceptable. A test asserting "exactly one save per tap" must expect it.
4. **Coarse pointer in e2e.** The 390 px touch-floor assertions need an emulated coarse pointer (`hasTouch`/`isMobile`),
   or rules gated only on `(pointer: coarse)` will not apply in a default Playwright 390 px viewport. Rules gated on
   `(max-width: 768px), (pointer: coarse)`, like `ActionsMenu.css:107`, apply either way. The spec text says "under a
   coarse pointer", so the e2e must set it.
5. **Re-run the existing sheet and folder e2e specs.** Run `hel1668-phone-sheet` (lane constraint C11: a failure there is
   a finding) and the HEL-2035 folder e2e specs as regression checks alongside the new spec. Task 3.2 names only the new
   spec.
