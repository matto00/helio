## Context

`frontend/src/shared/folders/MovePicker.tsx` (91 lines) is rendered in place by six surfaces: `DashboardListRow`
(dashboards list), `ResourceContextList` (sources and pipelines side lists) and `FolderedTableBodies` (sources,
pipelines and connectors overview tables; the picker sits in an extra `<tr>` pinned by `.folder-table__pin`, HEL-2078).
HEL-2079 (66f1049f2) made it own focus: open focuses the first enabled option, Escape/Cancel return focus to the opener
(`focusOpenerOrRoot`), a pick runs `focusAfterPick` against the scope found from the picker's own DOM node
(`scopeOf(groupRef.current)`: nearest `[data-move-scope]` or `<table>`). At 390 px the picker opens under the row (on
tables pinned to the scroller's left edge), not at the Move to control, and never names the item.

Constraints read in the tree:
- `modalDialogRegistry.ts`: every native `<dialog>` must go through the shared `Modal` (a guard test enforces it).
- `Modal` renders its `<dialog>` in place (no portal), opens it with `showModal()`, traps Tab, routes Escape (`cancel`)
  to `onClose`, and on close restores focus to the element focused when it opened.
- `useIsPhoneShell()` is the one phone-width signal (`(max-width: 768px)`).
- DESIGN.md §3: full-width picker rows "grow the box" (`min-height: 44px`); compact painted buttons use a sized `::after`
  expander under `(max-width: 768px), (pointer: coarse)` with a gap of twice the per-side extent; never `min-height:
  44px` on a compact button.
- `FolderedTableBodies.css` carries HEL-2078 D11: painted 44x44 option/Cancel boxes in the pinned table picker.

## Goals / Non-Goals

**Goals:** at phone width the picker unambiguously names the item on every surface that shows it; desktop rendering
unchanged; all HEL-2079 focus behaviour kept; the three owner fold-ins (hit areas, deep-link count, no-folder geometry).

**Non-Goals:** changing what the picker does (targets, current-folder marking, move semantics), drag-and-drop, the phone
nav sheet's own folder list (HEL-2078 D4), backend.

## Decisions

**D0. Which surfaces open the picker at 390 px (read from the tree, design gate round 1).** `App.tsx` sets
`showRail = !isPhoneShell` and `showList = showRail && ...`; `ContextListBody` (which hosts `DashboardList` and
`ResourceContextList`) renders only when `showList` is true, and the phone nav sheet renders no `MovePicker` (HEL-2079
`probe.md`). So under the phone shell query only the three overview tables (sources, pipelines, connectors) can open the
picker; the dashboards list and the two side lists are desktop-only surfaces. Sheet mode therefore runs only on the
three tables, and the MobileNavSheet nested-dialog case cannot occur. The red run (task 1.1) re-confirms this in the
running app; if any list surface is in fact reachable at 390 px, it gets the same sheet (the mechanism is in the shared
`MovePicker`, so no per-surface work) and the e2e covers it.

**D1. Sheet, not "next to the trigger", at the phone shell width.** The ticket allows either. Next-to-trigger on the
tables needs the picker positioned against a control in the right-most column of a sideways-scrolling table, inside a
container-query scroller (`container-type: inline-size` applies layout containment, so a `position: fixed` descendant
would be contained by the scroller, not the viewport); it would still not name the item. A modal sheet is the phone
idiom, lands in the top layer regardless of containment or overflow, and names the item. The mechanism lives in the
shared `MovePicker`, so it applies wherever the picker is rendered at phone width (today: the three tables, D0).
Alternative rejected: absolutely positioned popover in the actions cell (clipped by `overflow-x: auto`, and placement
differs per surface).

**D2. Built on the shared `BottomSheet` (DESIGN.md §10), rendered in place.** `shared/motion/BottomSheet.tsx` is the
app's phone bottom sheet (composes `Modal`; radius, surface, grab handle, swipe-dismiss, Full/Subtle/Off token motion;
consumers MobileStepSheet, AskDrawer, RefinementDialog). It is full height today
(`height: calc(100dvh - var(--space-4))`), which is wrong for a list of a few folders, so it gains an **additive,
default-off content-height option** (e.g. a `fit` prop adding a modifier class that sets `height: auto` with the same
`max-height`); every existing consumer is unchanged. The option is guarded by a CSS-text test in `BottomSheet`'s tests
(as §10 does for its width rule) and by a 390 px e2e assertion that the move sheet's height is less than the viewport
height and its bottom edge is at the viewport bottom. If §10 or `BottomSheet` turn out to make a content-height sheet
unworkable, the executor stops and reports rather than hand-rolling a one-off sheet.

`MovePicker` reads `useIsPhoneShell()`. When true it renders `<BottomSheet fit title={`Move ${itemName} to`} ...>`
containing the same `role="group"` with the same options and Cancel; when false it renders exactly today's markup.
`BottomSheet`/`Modal` are not portaled, so the group's DOM ancestry is unchanged and `scopeOf(groupRef.current)` still
finds the table scope: `moveFocus.ts` is not changed. In the sheet the group overrides `.dashboard-list__move`'s
flex-wrap/padding base to a column of full-width rows, options and Cancel with `min-height: 44px` (DESIGN.md §3 picker
rows), tokens only (sheet styles in a new `MovePicker.css` or alongside the group's existing styles). Because the dialog
stays inside the table cell it inherits the table's text styles (e.g. `.source-list-table { font-size: var(--text-sm) }`),
so the sheet group sets its own `font-size`/`color` tokens and looks identical on all three tables (compared in the
390 px screenshots). The visible group
title "Move to" is not repeated inside the sheet (the sheet title names the item); the group keeps its `aria-label`. In
sheet mode the
table's extra row must not leave an empty band under the item's row: `FolderedTableBodies` either renders the sheet
without the `.folder-table__pin--extra` padding or the padding is zeroed when the pin holds a sheet (executor's choice,
shown in the 390 px screenshots). If the viewport crosses 768 px while the picker is open, MovePicker switches between
modes (Modal unmount restore runs); the code must not throw, no test required.

**D3. Focus and close ordering with `BottomSheet`.** `BottomSheet` keeps the dialog open through its exit animation
and calls `onClosed` afterwards (the consumer then sets `open` false); `Modal` closes the dialog and restores focus to the
element focused at open (for an `ActionsMenu` opener that capture is `body`, HEL-2079 `probe.md`) when `open` turns false
or on unmount. While the dialog is open the opener is inert. HEL-2079's rules must win, so in sheet mode **nothing that
moves focus or unmounts the picker runs until the dialog has closed**:
- Every close path (Escape — whether pressed inside the group or on the header X, where it reaches `Modal`'s native
  `cancel` listener —, the Cancel button, the X button, a backdrop tap, a swipe-down) goes through the sheet's one close
  request. MovePicker records the outcome (cancel, or pick of folder F); **the first recorded outcome wins**: a second
  tap on an option during the exit animation does not replace a recorded pick. The table scope is captured (from
  `groupRef`) when the outcome is recorded, before the close.
- Ordering by construction (not a rAF from `onClosed`: under Full/Subtle motion `onClosed` runs from a `transitionend`
  listener, and a rAF scheduled there can run before React commits the close, leaving the opener inert and `Modal`'s
  later restore landing on `body` for an `ActionsMenu` opener): following `BottomSheet`'s documented contract, MovePicker
  keeps its own sheet `open` state and, in `onClosed`, sets it `false` (the call site keeps MovePicker mounted). A
  MovePicker **passive effect keyed on that closed state** then calls `onCancel` + `focusOpenerOrRoot(scope, itemId)`, or
  `onPick(F)` + `focusAfterPick(scope, itemId, F, settled)`. That effect runs after `Modal`'s `[open]` effect has run
  `dialog.close()` and its focus restore in the same commit (child passive effects run first), so the HEL-2079 target
  wins and `focusAfterPick`'s 10-frame budget does not start during the exit animation. The call-site callbacks then
  unmount MovePicker as today. The move request is therefore sent after the exit (at most `--motion-duration-move`;
  immediate under Off). Proof: the D8 close-path e2e runs on the **connectors** table (an `ActionsMenu` opener) under
  the default **Full** motion for all five paths (plus one path under Off), and the red evidence records the mutation
  "call `onCancel` then rAF `focusOpenerOrRoot` directly from `onClosed`" on connectors Escape and Cancel under Full; if
  that mutation does not go red, the evidence records the observed order (`onClosed` rAF vs `dialog.open` turning false)
  so the claim is measured, not asserted.
- The in-sheet Cancel and the option buttons need to trigger that same animated close. `BottomSheet` exposes no
  programmatic close today; the executor adds an additive, default-off way to request it (e.g. a request-close handle
  or prop) without changing other consumers, or, if that is not feasible, closes those two paths by setting `open`
  false (no exit animation) and records why. Either way the focus/move ordering above holds.
- Open: today MovePicker focuses its first option in a `useLayoutEffect`, which runs BEFORE `Modal`'s passive
  `useEffect` calls `showModal()`; while the dialog is still closed (`display: none`) that `focus()` is a no-op, and the
  native dialog focusing steps then land on the header Close button or the dialog. In sheet mode the first-option focus
  runs in a **sheet-mode passive `useEffect` in MovePicker** (MovePicker is the sheet's parent, so its passive effect runs
  after `Modal`'s `showModal()`), or another mechanism that provably runs after `showModal()`. Not `autoFocus`: React
  19 never writes the `autofocus` attribute and calls `.focus()` in `commitMount`, before `showModal()`, which is the
  same no-op (and `Modal.tsx` records `autoFocus` as unreliable). Do not pass `titleKey`. The in-place mode keeps its
  `useLayoutEffect` unchanged. **Proof must be e2e** (jsdom does not make a `display: none` element unfocusable, so a
  jest "first option focused" case passes against the broken code): the red run records first-option focus failing at
  390 px against a build that only wraps the group in the sheet with the layout-effect focus (a mutation), and the fix
  makes it green.
- Close paths in sheet mode, each covered by e2e at 390 px and each returning focus to the opener: Escape, the Cancel
  button, the X button, a backdrop tap and a swipe-down on the sheet header (the last three are paths HEL-2079 never
  had). The pick path is proven for the expanded-folder, collapsed-folder and failed-move targets.
- The dashboards list's opener is an `ActionsMenu` trigger: the opener rule is "the control that opened it", unchanged.

**D4. `itemName` prop.** `MovePicker` gains a required `itemName: string`; each of the three JSX call sites
(`FolderedTableBodies`, `ResourceContextList`, `DashboardListRow`, serving the six surfaces) passes the item's display
name. The dashboards call site also passes `label={`Move ${dashboard.name} to folder`}` (the HEL-2079 lane's note that
it still carries the generic "Move to" label — verify, then fix). Other surfaces' group names are unchanged.

**D5. Hit areas (owner item 1), scoped to the table picker.** The owner's item is HEL-2078 D11, the overview-table
picker only. Under the touch gate `(max-width: 768px), (pointer: coarse)`, D11's painted `min-width/min-height: 44px` on
`.folder-table__pin .dashboard-list__move .dashboard-list__move-option` and `... .dashboard-list__delete-cancel-btn`
(`FolderedTableBodies.css`) is replaced by a centred 44x44 `::after` expander (`position: relative`; no full-width
strip, because a strip on a label narrower than 44 px, e.g. "Q1", gives a horizontal hit extent below 44 px, which the
painted boxes guarantee today) with the group `gap` (both axes, since options wrap) raised under the same gate to twice
the per-side extent. The replacement must keep a 44 px hit extent in BOTH axes; size each axis's gap from that axis's
measured control dimension (a row/column `gap` pair if they differ), never wider than the tiling point (DESIGN.md §3).
Every selector stays under `.folder-table__pin .dashboard-list__move`, so the Cancel expander never reaches the
folder-confirm buttons that share `.dashboard-list__delete-cancel-btn` and already carry a painted `height: 44px`
(`DashboardList.folders.css`). The side-list and dashboards-list pickers are not touched. Since the table picker is in
place only above 768 px (sheet at and below), the proof is an `elementFromPoint` bisection (`>= 44 - step`) on BOTH
the `x` and `y` axes of each option and Cancel on each of the three tables at 1024 px with a coarse pointer (touch
emulation), with a fixture whose folders include at least one short-label option ("Q1") adjacent to another option,
plus `expectTapExpander` in jest. If the bisection cannot reach 44 on either axis without overlapping neighbours on any
table, keep D11's painted boxes for all three and record the measurement in `design.md` (the owner said "switch if it
keeps the 44 px target"). Mutations: removing the expander turns the bisection red; removing the gap turns the
horizontal-axis bisection of the short "Q1" option red (record both).

**D5a. The sheet is excluded from every compact-control touch rule.** Because the sheet keeps the group's DOM ancestry
(D2), any `(max-width: 768px), (pointer: coarse)` rule on `.dashboard-list__move-option` / the picker's Cancel (D11's
painted boxes under `.folder-table__pin`, or D5's `::after` expanders and raised `gap`) would also match the sheet's
full-width rows at 390 px, mixing the two DESIGN.md §3 mechanisms. The compact rules are scoped so they never apply
inside the sheet (e.g. selectors that exclude `.bottom-sheet` descendants, or explicit sheet overrides setting
`::after { content: none }`, the sheet's own `gap` token and `min-width: auto`). Proof at 390 px (e2e): each sheet
option and Cancel has no `::after` box (computed `content` is `none`, or its width is 0), each row is full sheet width
and >= 44 px tall, and the sheet group's computed `gap` is the sheet's own token, not the compact tiling gap. A
mutation removing the exclusion turns it red — required only on the `::after` branch of D5; if D5 falls back to the
painted boxes, the painted `min-width/min-height` on a full-width >= 44 px row changes nothing measurable, so the
exclusion is still written but its proof is the computed-style check alone, stated as such.

**D6. Deep-link count (owner item 2).** In `e2e/hel2078-deeplink-pipelines-list.spec.ts` replace the logged count with
`expect(listRequests).toHaveLength(1)` at 390 and 1280 px; red-proof by a mutation that issues a second list fetch (or
by asserting the old code path) and record it. HEL-2078 recorded the 390 px count only on its red side (`requests=0`);
the green value at HEAD is unmeasured. If task 1.2's run finds a count other than 1 at HEAD (e.g. a double fetch),
that is a defect in scope here (the owner's "exactly 1"): fix it, never loosen the assertion.

**D6a. DESIGN.md §10 is updated with the `BottomSheet` API change.** §10 documents `BottomSheet`'s signature, says it is
"full height minus `--space-4`" and lists its consumers. This change updates it: the signature with the new prop(s);
one sentence on when a content-height sheet is right (a short list such as the Move to picker) and that its
`max-height` is unchanged; the request-close mechanism if one is added; the guard (the CSS-text test plus the phone
height e2e, as §10 documents its width rule); and MovePicker in the consumers list.

**Long names.** The 390 px e2e seeds one long item name and asserts the sheet title does not overflow the sheet
(wraps or truncates within its width).

**D7. No-folder geometry (owner item 3).** The regression CI caught: HEL-2078's sources phone rule
`@media (max-width: 640px) { .source-list-table--foldered { min-width: 840px } }` (`SourceListTable.css`) briefly
applied to every sources table, widening a folder-less table to 840 px and changing its row heights, which broke
`hel1605-row-delete-confirm` "375px: I14" (page-scroll geometry that depends on row heights). Neither "no pin" nor "no
sideways page scroll" detects that (the table scroller is its own containing block). In
`e2e/hel2078-overview-widths.spec.ts` add, at 375 and 390 px, for a user with NO folders:
- **Sources (the table that has the folder-only phone rule):** "base geometry" is the table's `offsetWidth` equal to
  its scroll wrapper's `clientWidth` (no inner horizontal overflow, i.e. not widened to 840 px). Red proof: the exact
  mutation "remove `--foldered` from the `@media (max-width: 640px)` selector" (so `.source-list-table { min-width:
  840px }`) turns this check red; record it.
- **Pipelines and connectors:** they have no folder-only width rule. The authoritative baseline is the current HEAD of
  this branch before any implementation commit (HEL-2078 changed only foldered tables on purpose, so HEAD is the base
  for a folder-less table): the executor measures, at 375 and 390 px with no folders, each table's `offsetWidth`
  relative to its scroll wrapper's `clientWidth`, records the numbers in the red evidence, and the check asserts that
  relation (width equals the wrapper's `clientWidth` if that holds, else the recorded width). Red proof: a mutation
  adding a `min-width` to the unfoldered pipelines (and, separately, connectors) table turns it red.

**D8. Tests.** Jest: `MovePicker.test.tsx` gains sheet-mode cases (matchMedia mocked true): dialog named "Move <name>
to", Escape/Cancel call `onCancel` and focus the opener, pick calls `onPick`; desktop mode renders
no dialog (unchanged DOM); first-option focus in sheet mode is NOT claimed by jest (D3). E2e: a new
`e2e/hel2097-move-picker-sheet.spec.ts` (split if over ~400 lines) covering the three tables at 390 px × light/dark
(plus any list surface the red run finds reachable): sheet visible inside the viewport, title names the item, D5a
checks, the D2 content-height check, first option focused, Escape, Cancel, the X button, a backdrop tap and a
swipe-down each return focus to the opener, a pick files the item
and focus lands per HEL-2079 (moved item's opener; collapsed folder's toggle); and at 1280 px, both themes, on all six
surfaces, no dialog and the picker's rect relative to its row equals the pre-change value (record the baseline in the
red run). Existing `hel2078-*` and `hel2079-*` specs must stay green; where a hel2078/hel2079 390 px test
asserts the old in-place placement, it is updated to the sheet with a recorded reason, never deleted.

## Risks / Trade-offs

- [Nested dialogs] ruled out by D0 (no picker inside the phone nav sheet); re-confirmed by the red run.
- [Focus race with `Modal` restore and the sheet's exit animation] → D3, proven in e2e at 390 px on every table for
  every close path and the pick targets.
- [Move sent after the exit animation] → a deliberate, bounded delay (`--motion-duration-move`, zero under Off).
- [Desktop drift from the hit-area change] → gated to the touch query only; 1280 fine-pointer geometry asserted unchanged.
- [e2e shard time] → keep the new spec small: one seeded user per surface group, parameterised by theme.

## Implementation Notes (executor)

- D5 outcome: the expander is kept. Measured at 1024 px, coarse pointer, on all three tables: painted options 25 px
  high (Cancel 24 px), "Q1" 31 px wide; with a 44 px centred `::after` and `gap: var(--space-5) var(--space-3)` (20 px
  rows, 12 px columns) every control bisects to 44 px (`x`) and 44 px (`y`) at a 0.5 px step (the Q1 x-axis is 44 with
  the 12 px column gap and 37 with no gap). The painted-box fallback is not needed.
- D2/D3 mechanism: `BottomSheet` gains `fit` and `closeRef` (an additive, default-off request-close handle). The
  empty extra-row band is removed with `.folder-table__pin--extra:has(> .move-picker-sheet) { padding: 0 }`.
- Known edge (not fixed, harmless): when the viewport crosses 768 px with the picker open, MovePicker switches between
  the in-place group and the sheet; focus then lands on the sheet title, not the first option, because the `[phone]`
  effect re-runs before the switched-in `Modal` has finished focusing.
- Task 1.2 note: the hook refused the red commit of `MovePicker.sheet.test.tsx` (a TS error, the missing `itemName`
  prop), so that jest file was committed with the implementation; its red is recorded in `red-run.txt`.

## Migration Plan

Frontend-only; no data or API change. Rollback is a revert.

## Open Questions

None blocking. Which surfaces are reachable at 390 px is determined by the red run (task 1) and recorded in the
red-run evidence; the requirement covers every one that is.
