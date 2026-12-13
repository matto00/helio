## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: 611952caa8d5c34f363613e59bb21d1f56771cde (change dir untracked; artifacts read from the worktree).

### What I verified (with evidence)

- **Surface enumeration (six, not five): CONFIRMED.** `grep -rn MovePicker frontend/src` (non-test) gives exactly three
  render sites: `features/folders/ui/FolderedTableBodies.tsx:67` (sources, pipelines, connectors tables),
  `app/shell/ResourceContextList.tsx:174` (sources and pipelines side lists), `features/dashboards/ui/DashboardListRow.tsx:176`
  (dashboards list). Six surfaces. No `MobileShell` render site, so the phone sheet is not a surface.
- **Openers: CONFIRMED.** Tables use a "Move to" button with `aria-label="Move <name>"` (`SourceListTable.tsx:218-221`,
  `PipelineListTable.tsx:254-257`); connectors, both side lists and dashboards use an `ActionsMenu` item "Move to…"
  (`ConnectorRow.tsx:68`, `ResourceContextList.tsx:156-162`, `DashboardList.tsx` menuItems).
- **"ActionsMenu returns focus to the trigger before item.onClick runs": REFUTED by the tree.**
  `ActionsMenu.handleItemClick` (`shared/chrome/ActionsMenu.tsx`) is `close(); item.onClick();`, and
  `usePortalPopover.close` (`hooks/usePortalPopover.ts:286-288`) is only `setIsOpen(false)`. Focus is returned to the
  trigger only on Escape (`usePortalPopover.ts:94-99`) and on a Shift+Tab focus-out from the panel (`:175-181`). After
  Enter on "Move to…", the focused menu-item button is removed in the same React commit that mounts the picker, so
  focus is on `body` when `MovePicker` mounts, not on the trigger. This breaks D2's "on mount it records the currently
  focused element as the opener" and D4's "focus the recorded opener if still connected" (`document.body` is
  connected) on four of the six surfaces. It also falsifies D4's rationale ("a keyboard user is left on the opener").
- **ActionsMenu marker hook:** the prop is `triggerAttributes?: Record<\`data-${string}\`, string>`
  (`ActionsMenu.tsx:63`, already used by `PanelCardHeader.tsx:216`), not `triggerProps` as D2 says. It works for
  `data-move-opener`; only the name in D2 is wrong.
- **What can hide a moved item:** tables have no filter or pagination (`SourcesPage`, `PipelinesPage` and
  `ConnectorsPage` have no query/filter). Side-list filter: the name is unchanged, and a folder group hidden for
  having no matches (`ResourceContextList.tsx` `.filter(group => normalized.length === 0 || group.rows.length > 0)`)
  re-appears once it holds the moved match. Dashboards `isOutsideFilter` pins the active row regardless of folder.
  `useFolderReveal` reveals a collapsed folder when the route's open item is moved into it (render-time state
  adjustment, same commit), which shows the item, so it helps. Unfiled cannot collapse (`UnfiledGroup` has no
  disclosure). D1's claim that a collapsed destination is the only hiding case holds.
- **Move contract:** both `useResourceFolders.move` (`useResourceFolders.ts:70-83`) and `useDashboardListState.handleMove`
  (`:85-93`) are optimistic in the slice and **catch the failure and resolve**. They never reject. A picker given
  their promise cannot tell success from failure.
- **Header plumbing paths:** there are three. The tables render `FolderHeader` directly (`FolderedTableBodies.tsx`). The
  resource side lists use `FolderGroup`, which spreads `FolderHeaderProps` into `FolderHeader`, so a new prop flows
  through. Dashboards use `DashboardFolderGroup` (`features/dashboards/ui/DashboardFolderGroup.tsx`), which has its
  own closed prop list and does not forward arbitrary header props. It needs its own edit, and it is not in the
  proposal's Impact list.
- **D1 step 2 (destination header instead of the opener):** defensible. When the destination is collapsed the row
  unmounts (`FolderGroup`: `{header.expanded && children}`; tables: `!folder.collapsed && inFolder.map(...)`), so the
  literal "control that opened the picker" no longer exists. The deviation is stated and explained, as the AC asks.
  Accepted.
- **D4 focus-on-open:** warranted. Because of the finding above, on the four menu surfaces focus is on `body` the moment
  the picker mounts, and Escape on the group can never fire without it. Its scroll risk against HEL-2078's pinned
  picker is named, with a guard (HEL-2078's 390 px specs) and a fallback (`preventScroll`).
- **HEL-2078 compatibility:** its D11 (touch floor) and the pinned `.folder-table__pin--extra` placement are untouched
  by a data-attribute and focus-only change. Its design line 111 explicitly leaves "no focus change (HEL-2079)" to this
  ticket. 4.2 re-runs its specs.

### Verdict: REFUTE

The approach (markers plus one helper in the shared picker) is sound and in scope. Two mechanisms rest on premises the
tree contradicts, and they would ship focus to `body` or to the wrong place on real surfaces. Each is a small artifact
revision.

### Change Requests

1. **Correct the ActionsMenu premise and make opener resolution marker-first (design Context bullet 2, D2, D4).** Replace
   the claim that `usePortalPopover` returns focus to the trigger before `onClick`, and cite `ActionsMenu.handleItemClick`
   and `usePortalPopover.close`. The opener must be resolved by `data-move-opener="<itemId>"` inside the recorded scope.
   Do not capture `document.activeElement` on mount, or never accept `body` (or any node outside the scope) as the
   recorded opener. Cancel and Escape must focus that marker-resolved opener. Fix D4's rationale to match. Also name the
   real prop, `triggerAttributes` (not `triggerProps`). Add to the D6 jest list: "picker mounted while focus is on
   `body` (the menu case); Cancel and Escape still land on the marked opener."
2. **Make the failure path match the real move contract (D3, D6, both spec deltas).** Both `move` and `handleMove`
   resolve on failure and roll back. D3's trigger ("if `document.activeElement` is `body` when the promise settles")
   misses a failed move into a **collapsed** folder. There, focus sits on the destination header, which still exists
   after rollback, so it stays on a folder the item is not in. That contradicts the spec's "when the move fails and the
   item stays where it was, to the control that opened the picker." Revise D3 so that on settle, if focus is still on
   the element the picker placed it on, or on `body`, it re-runs the full D1 resolution. This also avoids taking focus
   from a user who moved on. Then replace the D6 jest case "rejected promise" with one that models the real contract: a
   promise that resolves, plus a rollback re-render. Cover both an expanded and a collapsed destination.
3. **Cover the three folder-header plumbing paths (D2, D6, tasks 3.3, proposal Impact).** Add
   `DashboardFolderGroup.tsx` to the Impact list and task 3.3. It must forward the `data-move-folder` marker; it does
   not spread `FolderHeaderProps`. In D6, require the collapsed-destination e2e on each header path: a table
   (`FolderHeader` direct), a resource side list (`FolderGroup`) and the dashboards list (`DashboardFolderGroup`).
   Otherwise a missing dashboards marker silently degrades to step 4 (the list root) and stays green.
4. **Prove the failed-move scenario end to end (D6).** The spec has a failed-move scenario, but D6 has no e2e for it.
   Add at least one keyboard-only e2e that fails the move request (`page.route` on the folder-assignment `PUT`) on one
   table and one side list. Assert that focus is on the original opener (by accessible name) and that the inline error
   shows. Its red run must fail on focus, not on a missing marker. Locate controls by role and name, never by the new
   `data-move-*` attributes, so the pre-fix red run fails for the right reason. State that rule in D6 for every spec.

### Non-blocking notes

- D1 step 4 puts `tabIndex={-1}` on a `<section>` or `<table>`. Check that its focus outline follows DESIGN.md (or
  suppress it for programmatic focus only) in both themes.
- D3's "retry up to 10 frames": say that each frame runs the whole D1 chain, so a collapsed destination resolves on
  frame 1 instead of after waiting out step 1.
- The dashboards picker's generic "Move to" group label is HEL-2097's concern, as D5 says. Keep it noted there.
