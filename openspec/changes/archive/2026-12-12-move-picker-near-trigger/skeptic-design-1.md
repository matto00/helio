## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 66f1049f2f852e44ded10486df9321d263b6226d (no implementation commits yet). No servers started; every
finding below is read from the tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/move-picker-near-trigger/HEL-2097`.
- **Modal renders in place, so `scopeOf` still works (D2): confirmed.** `frontend/src/shared/ui/Modal.tsx:260-285`
  returns a bare `<dialog>`, with no `createPortal`. The top layer changes where the dialog paints, not where it sits in
  the DOM, so `groupRef.current.closest("[data-move-scope]")` or `closest("table")` (`moveFocus.ts:103-105`) still
  resolves. A `<dialog>` inside the `<td>` of `.folder-table__extra-row` is valid markup.
- **Modal focus restore:** `Modal.tsx:122-152` captures `document.activeElement` in a passive `useEffect` and then calls
  `showModal()`. The unmount cleanup at `:163-174` closes the dialog and focuses that captured element. MovePicker
  closes by unmounting: every call site's `onCancel`/`onPick` sets `movingId` to null. So the cleanup path is the one
  that runs.
- **Escape:** MovePicker's group `onKeyDown` calls `preventDefault` and `cancel()` (`MovePicker.tsx:58-63`). Modal's
  `cancel` listener (`Modal.tsx:192-201`) also routes to `onClose`. Either path ends in one `cancel()`.
- **Which surfaces are reachable at 390 px:** `App.tsx:103-104` has `showRail = !isPhoneShell` and
  `showList = showRail && ...`. `ContextListBody`, which hosts `DashboardList` and `ResourceContextList`, renders only
  when `showList` is true. The HEL-2079 probe found that the phone sheet renders no `MovePicker`. So under the phone
  shell query, which is the same query D2 uses for sheet mode, only the three overview tables can open the picker. Sheet
  mode never runs on the dashboards list or the side lists, and the MobileNavSheet nested-dialog risk cannot happen.
- **Call sites:** there are 3 JSX sites, not "six call sites" as tasks 2.3 and proposal Impact say. They are
  `FolderedTableBodies.tsx:67`, `ResourceContextList.tsx:175` and `DashboardListRow.tsx:180`, and they serve 6
  surfaces. The dashboards site passes no `label` (`DashboardListRow.tsx:180-186`), which confirms D4.
- **ActionsMenu openers leave focus on `body`:** per the HEL-2079 `probe.md`, the focused menu item is removed in the
  same commit that mounts the picker. Modal would therefore capture `body` as `previouslyFocused` for menu-opened
  pickers. This only matters for the in-place surfaces, because those are the ones with menu openers, and sheet mode
  never runs there (see above).
- **D11 rule:** `FolderedTableBodies.css:42-48` applies `min-width/min-height: 44px` to
  `.folder-table__pin .dashboard-list__move .dashboard-list__move-option` and to `...delete-cancel-btn`, under
  `(max-width: 768px), (pointer: coarse)`. That selector matches by ancestry.
- **DESIGN.md §3 (lines 365-418):** "grow the box" covers picker rows. Compact painted buttons use a sized `::after`.
  The gap rule carries the same gate. The bisection uses `>= 44 - samplingStep`. D2 and D5 cite these correctly.
- **D6:** `e2e/hel2078-deeplink-pipelines-list.spec.ts:56,107` only `console.log` the count. HEL-2078's fold-in red
  run recorded `requests=0` at 390 px and `requests=1` at 1280 px
  (`archive/2026-12-12-folders-phone-header-and-sheet/red-run-fold-ins-before-implementation.txt:15,21`). Asserting
  `toHaveLength(1)` is well defined and can fail. D6 is testable as written.
- **The I14 regression D7 must catch:** the last commit in squash 611952caa is "Apply the sources phone min-width only
  to tables that have folders". The rule now at `SourceListTable.css:28-32` is
  `@media (max-width: 640px) { .source-list-table--foldered { min-width: 840px } }`, and its comment says a table with
  no folders "must not change row heights: HEL-1605's page-scroll geometry depends on them".

### Verdict: REFUTE

The approach is sound: a sheet at the phone width, built on `Modal` in place, with focus rules kept. Three decisions are
wrong or untestable as written.

### Change Requests

1. **D3, the "Open" bullet, is wrong: the first option will not get focus in sheet mode.** D3 says the only way
   initial focus can be stolen is `titleKey`. In the tree, MovePicker focuses its first option in a
   **`useLayoutEffect`** (`MovePicker.tsx:40-44`). That runs in the layout phase, before any passive effect. Modal calls
   `showModal()` in a passive `useEffect` (`Modal.tsx:122-135`). So when MovePicker calls `first.focus()`, the
   `<dialog>` is still closed, which means `display: none`, so the call does nothing. `showModal()` then runs the
   native dialog focusing steps, which do not pick our option. Focus would land on Modal's header Close button, which is
   the first focusable element, or on the dialog itself.

   The revision must name a mechanism that runs after `showModal()`. Two options:
   - a sheet-mode passive `useEffect` in MovePicker. Child effects run before parent effects, and Modal is the parent of
     the group but the child of MovePicker, so MovePicker's passive effect runs after Modal's.
   - `autoFocus` on the first enabled option, which the native focusing steps honour.

   The revision must also require the proof in **e2e**. jsdom does not apply `display: none` focusability, so the
   planned jest case "first option focused" (D8) would pass against the broken code. Record the red e2e result against
   a plain `useLayoutEffect` build.

2. **D5 and the sheet collide, and the design does not resolve it.** D2 keeps the group's DOM ancestry; that is what
   makes `scopeOf` work. As a result, every `(max-width: 768px), (pointer: coarse)` compact-control rule also matches the
   sheet's options and Cancel at 390 px:
   - D11's `.folder-table__pin .dashboard-list__move ...` painted 44x44 boxes, if D5 falls back to them;
   - D5's new `::after` expanders and the raised `gap`, if D5 lands.

   At 390 px, then, the sheet's full-width "grow the box" rows would also carry compact `::after` expanders and a
   tiling gap, or painted `min-width` boxes. That breaks DESIGN.md §3's rule that the two mechanisms are not a
   preference. The design must say:
   - how the sheet is excluded, for example compact rules scoped to `:not(.move-sheet *)` or explicit `.move-sheet`
     overrides of `::after`, `gap` and `min-width`;
   - which test proves it: the sheet rows have no `::after` box (`content: none`, or an expander width of 0) and the
     sheet's gap is the sheet's own token, at 390 px.

3. **D7 does not define "base geometry", and its stated checks would stay green under the real regression.** D7 lists
   three checks: "no `.folder-table__pin`", "no sideways page scroll", and "mirror I14". Now apply the regression CI
   actually caught, which is dropping `--foldered` from `SourceListTable.css:29` so that every sources table under
   640 px gets `min-width: 840px`. A table with no folders then still has no pin, and the page still does not scroll
   sideways, because the table scroller is its own containing block. Only the row-height and table-width effect breaks
   I14. The revision must:
   - (a) define base geometry as concrete numbers, for example the table's width equals its scroller's `clientWidth`
     (no inner horizontal overflow) and the body rows' heights equal a baseline taken before folders were added;
   - (b) name that exact mutation, removing `--foldered` from the `@media (max-width: 640px)` rule, as D7's red proof;
   - (c) state which of the three tables each check applies to. The pipelines and connectors tables have no
     equivalent rule, so say what "base" means for them, or scope the check to sources with a stated reason.

### Non-blocking notes

- At 390 px the sheet only ever opens on the three tables (see evidence). Record this in design.md now rather than
  leaving it to the red run. Then simplify these places to the surfaces that actually reach sheet mode:
  - the spec's "every surface ... wherever reachable" wording;
  - D1's "one mechanism for all six surfaces";
  - the MobileNavSheet nested-dialog risk.

  The dashboards label (D4) and D5 hit areas still apply to the in-place lists.
- Tasks 2.3 and proposal Impact say "six call sites". There are three JSX sites serving six surfaces.
- In sheet mode, `FolderedTableBodies` still renders `.folder-table__extra-row`, and `.folder-table__pin--extra` adds
  `var(--space-2)` bottom padding. That leaves an empty band under the row behind the backdrop. Consider not adding
  that padding when the content is a sheet. It is minor, but the 390 px screenshots will show it.
- In sheet mode, the Cancel path's synchronous `focusOpenerOrRoot` runs while the dialog is still open, so the opener is
  inert. D3 already leaves the deferral to the executor. Make sure the e2e covers both the Escape path (group keydown)
  and the Modal Close (X) button path. The X button is a new close path that HEL-2079 never had.
- If the viewport crosses 768 px while the picker is open, MovePicker switches between Modal and in-place rendering,
  which runs Modal's unmount restore. This is an edge case and needs no test, but the code should not throw.
