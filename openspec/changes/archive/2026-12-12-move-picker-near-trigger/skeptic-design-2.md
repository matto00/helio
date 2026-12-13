## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 66f1049f2f852e44ded10486df9321d263b6226d. There are no implementation commits; the change dir is
untracked. No servers were started. Every finding below comes from reading the tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/move-picker-near-trigger/HEL-2097`.
- **Round-1 CR2 (sheet vs compact touch rules): resolved.** D5a scopes the compact rules away from the sheet. It also
  names the proofs: `::after` content `none`, full-width rows of at least 44 px, and the sheet's own gap token, plus a
  mutation.
- **Round-1 CR3 (no-folder geometry): resolved in substance.**
  - D7(a) is concrete: the sources table's `offsetWidth` equals its wrapper's `clientWidth`. The wrapper
    `.source-list-table__scroll` has no padding (`SourceListTable.css:111-118`, `:207-217`) and the table is
    `width: 100%`, so the check holds on unchanged code.
  - Under the named mutation (drop `--foldered` from `SourceListTable.css:28-32`), the table becomes 840 px inside a
    wrapper of about 342 px, so the check goes red.
  - Pipelines and connectors are scoped separately, each with its own mutation.
- **Round-1 CR1 (open focus): only partly resolved. See CR1 below.**
  - The passive-effect option is correct. MovePicker is Modal's parent, and passive mount effects run child-first, so
    MovePicker's effect runs after Modal's `showModal()` (`Modal.tsx:122-152`). This also holds under the StrictMode
    re-run.
  - The `autoFocus` option is wrong.
- **D3 red proof would go red:**
  - In the layout-effect-only mutation, `focus()` is called on a descendant of a closed `<dialog>`, so it does nothing.
  - `showModal()` then runs the dialog focusing steps. They land on the first focusable descendant in the header: the
    `tabIndex=-1` `<h2>` (`Modal.tsx:265`) or the Close `IconButton`. Neither is the first option.
- **D3 close paths, timing:**
  - Modal's unmount cleanup (`Modal.tsx:163-174`) closes the dialog and restores focus synchronously in the commit.
  - A deferred `focusOpenerOrRoot` (one frame) runs after that. It works for the group's Escape, the Cancel button and
    the X button (`Modal.tsx:271-277` → `onClose`).
  - `focusAfterPick` is rAF-based (`moveFocus.ts:49-83`), so it already runs after the restore.
- **D0:** `App.tsx:103-104` (`showRail = !isPhoneShell`, `showList = showRail && ...`) is unchanged. There are 3 JSX
  `MovePicker` sites: `FolderedTableBodies.tsx:67`, `ResourceContextList.tsx:175` and `DashboardListRow.tsx:180`.
  `MobileNavSheet` renders none.
- **Modal guard:** `modalDialogRegistry.ts` registers only through `Modal`. A sheet built on `Modal` (or on anything
  that composes it) satisfies `modalDialogRegistry.guard.test.ts`.
- **D6:** the spec only logs the count (`e2e/hel2078-deeplink-pipelines-list.spec.ts:56,107`). HEL-2078's red run
  recorded `requests=0` at 390 px (`archive/2026-12-12-folders-phone-header-and-sheet/red-run-fold-ins-before-implementation.txt:15`).
  An assertion of exactly 1 is well defined and can fail. Reverting HEL-2078's list load gives 0, which is a valid red.
- **NEW: React's `autoFocus` never reaches the DOM.** In `frontend/node_modules/react-dom` 19.3.1,
  `cjs/react-dom-client.development.js`:
  - `setProp` has `case "autoFocus": break;` (line ~21870), so no `autofocus` attribute is ever written.
  - `commitMount` calls `domElement.focus()` when `newProps.autoFocus` is set (line ~23932). That runs in the
    layout/commit phase, which is the same phase as today's `useLayoutEffect`.
  - `Modal.tsx:97-106` itself records that a native `autoFocus` approach "proved unreliable".
- **NEW: a shared phone bottom sheet exists and the design does not mention it.**
  - `frontend/src/shared/motion/BottomSheet.tsx` (HEL-1582) composes `Modal` and adds the phone presentation.
    `BottomSheet.css:5-60` gives it: bottom-anchored, top radius, `--app-surface`, a grab handle, swipe, and
    token-timed entrance and exit.
  - DESIGN.md §10 (lines 1449-1478) documents it as the shared bottom sheet.
  - Its consumers are `MobileStepSheet`, `AskDrawer` and `RefinementDialog`.
  - D2 instead plans a new `.move-sheet` bottom-anchored style in a new `MovePicker.css`.

### Verdict: REFUTE

The approach holds: a sheet at phone width on top of `Modal`, focus rules kept, and fold-ins with real red proofs. Two
decisions are wrong as written, and one is ambiguous. Each would cost an execution cycle or ship off-pattern UI.

### Change Requests

1. **D3 "Open" and tasks.md 2.2: remove the `autoFocus` option. It reproduces the defect it is meant to fix.**
   - The claim that `autoFocus` is "honoured by the native dialog focusing steps" is false for React 19.3.1.
   - React never writes the `autofocus` attribute (`setProp` `case "autoFocus": break;`). It calls `.focus()` in
     `commitMount` during the commit, before Modal's passive `showModal()`. That is exactly the no-op the D3 mutation
     targets.
   - Revise D3 and task 2.2 so that the mechanism is the sheet-mode passive `useEffect` in MovePicker, or another
     mechanism that provably runs after `showModal()`, such as a ref callback on the open dialog that is not
     commit-phase. Do not name `autoFocus`.
   - C15's e2e red→green proof stays as written.

2. **D2: decide the sheet against DESIGN.md §10's shared `BottomSheet`, and make D3 match that decision.**
   - D2 hand-rolls a `.move-sheet` bottom-anchored presentation (new `MovePicker.css`). §10 already defines the app's
     phone bottom sheet (`shared/motion/BottomSheet.tsx`/`.css`): radius, surface, grab handle, swipe, and Full,
     Subtle and Off motion. A one-off sheet with a different shape, no handle and no token motion is off-pattern.
   - The likely reason not to use it as-is is that `BottomSheet` is full height (`height: calc(100dvh - var(--space-4))`),
     which is wrong for a list of a few folders. The design must say so and choose one of these:
     - (a) use `BottomSheet`, with an additive, default-off content-height option in the shared primitive. Then guard
       that option with its CSS-text test and a phone e2e height assertion, as §10 requires for its width rule.
     - (b) justify a separate sheet, and state which §10 properties it still matches. At minimum: top radius
       `--app-radius-lg`, `--app-surface`, entrance on `--motion-duration-move`/`--motion-ease-out` with the Subtle and
       Off variants, and full width at 768 px and below. Name the e2e assertions that check them.
   - If (a), D3's close timing must be rewritten. `BottomSheet` keeps the dialog open through its exit animation and
     calls `onClosed` afterwards, so "defer `focusOpenerOrRoot` one frame" would run while the opener is still inert.
     The focus return must key off `onClosed` (or off the dialog having closed), and the pick path must be checked the
     same way. `focusAfterPick`'s 10-frame budget may expire during a Full-motion exit and fall back to the table root.
   - Update the e2e list in D8 for whichever option is chosen. Under (a) that includes a swipe-dismiss close path.

3. **D5: make the scope and the proof agree.**
   - D5 says to apply the `::after` expander "to the shared picker (all in-place surfaces)". The owner's item is
     HEL-2078 D11's table picker. The named proof is one bisection "at a coarse-pointer width above 768 px" on no
     named surface. The fallback ("keep D11's painted boxes") only exists for the tables.
   - Revise to one of these:
     - (a) scope D5 to the table picker under `.folder-table__pin`;
     - (b) keep the wider scope, and name the bisection per surface (sources and pipelines side lists and dashboards
       list at 1024 px coarse, plus the three tables), with each surface's fallback.
   - Either way, state that the Cancel expander's selector is scoped to `.dashboard-list__move`.
     `.dashboard-list__delete-cancel-btn` is shared with the folder-confirm buttons, which already carry painted
     `height: 44px` under the same gate (`DashboardList.folders.css:140-142`). An unscoped `::after` would put both
     mechanisms on those buttons.

### Non-blocking notes

- **D7(b) for sources reads garbled.** "Equal to each other's single-line baseline" is unclear, and it is unnecessary,
  because (a) already goes red under the named mutation. Either drop it, or make it concrete: seed single-line names,
  record the row height, and assert equality within 0.5 px.
- **D7 for pipelines and connectors takes its baseline from `611952caa^`**, which needs a detached worktree (allowed
  by C1) with its own servers. Measuring on current HEAD and confirming it equals `611952caa^` is cheaper. If they
  differ because HEL-2078 changed the geometry on purpose, the new check would be red on unchanged code. Record which
  baseline is authoritative.
- **D5a's mutation proof is vacuous if D5 falls back to painted boxes.** A painted `min-width/min-height: 44px` on a
  full-width row that is already at least 44 px changes nothing measurable. Say that the D5a red is required only for
  the `::after` branch.
- **The backdrop tap is a fourth close path in sheet mode** (`Modal.tsx:244-247` → `onClose`), and it is the most
  common way to dismiss a sheet on a phone. It goes through `cancel()` like the others. Add it to the e2e close-path
  list.
- **In sheet mode the group keeps `.dashboard-list__move`'s flex-wrap/padding base** (`DashboardList.folders.css:170-176`).
  The sheet styles must override it to a column of full-width rows. This is executor detail, but the 390 px screenshots
  should show it.
