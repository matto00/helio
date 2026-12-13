## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD `66f1049f2f852e44ded10486df9321d263b6226d` (planning artifacts untracked in the change dir). Design
review only. No running-app check was needed: every claim below rests on file contents in the live tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/move-picker-near-trigger/HEL-2097`.
- **Round-3 CR1 (close ordering) is resolved.** D3 now says that `onClosed` sets MovePicker's own sheet `open` to
  false, and that a MovePicker passive effect keyed on the closed state runs `onCancel`/`onPick` and then the HEL-2079
  focus chains. I checked this against the tree:
  - `BottomSheet.tsx` keeps `Modal` open through `exit()` and calls `onClosed` from `finish`.
  - In `Modal.tsx`, the `[open]` effect's `else` branch runs `dialog.close()` and then
    `previouslyFocusedRef.current?.focus()`.
  - BottomSheet → Modal are children of MovePicker. Their passive effects therefore run before MovePicker's in the
    commit that flips `open`, so the ordering holds by construction.
  - `requestClose` already returns early while `exitingRef` is set. That is consistent with "the first recorded
    outcome wins".
  - The proof (connectors table, an `ActionsMenu` opener, default Full motion, plus one path under Off) and the named
    rAF mutation match the CR.
- **Round-3 CR2 is resolved.** Task 1.2 lists all five close paths (Escape, also from the header X; Cancel; X;
  backdrop; swipe).
- **Round-3 non-blocking notes are folded in.** The spec delta now covers "any other dismissal of the sheet". D2 sets
  sheet `font-size`/`color` tokens and compares the three tables in screenshots. D3 routes Escape from the header X
  through `Modal`'s native `cancel` listener.
- **Round-2 CRs stay resolved.**
  - `autoFocus` is now explicitly excluded.
  - Open focus runs in a sheet-mode passive effect in MovePicker, the parent of Modal, so it runs after `showModal()`
    (`Modal.tsx` `[open]` effect). C15 requires e2e red-then-green.
  - D2 uses the shared `BottomSheet` with an additive default-off `fit`. The base it changes is
    `height: calc(100dvh - var(--space-4))` in `BottomSheet.css`, as D2 says.
  - D5 is scoped to `.folder-table__pin .dashboard-list__move`. The folder-confirm Cancel's painted `height: 44px` at
    `DashboardList.folders.css:140-142` is correctly kept out of scope.
- **D0 holds in the tree.**
  - `App.tsx:103-104`: `showRail = !isPhoneShell` and `showList = showRail && ...`.
  - `ContextListBody` is the only renderer of `DashboardList`/`ResourceContextList` (`ContextListBody.tsx:31-35`).
  - `MovePicker` has exactly three JSX call sites: `FolderedTableBodies.tsx:67`, `ResourceContextList.tsx:175`,
    `DashboardListRow.tsx:180`.
- **`useIsPhoneShell` is synchronous** (`useSyncExternalStore`, `useIsPhoneShell.ts:28`), so MovePicker never mounts in
  the wrong mode first. `shared/chrome/*` already imports it, so `shared/` → `app/shell` has precedent.
- **D4 claim verified.** `DashboardListRow.tsx:180-186` passes no `label`. The other two call sites pass
  `Move ${name} to folder`.
- **No portal, so the scope survives.** `Modal` renders `<dialog>` in place, so `scopeOf()`'s `closest("table")` still
  resolves from inside the sheet. `moveFocus.ts` needs no change.
- **D5a is necessary.** The D11 rule (`FolderedTableBodies.css:42-48`) would match the sheet's rows, because the sheet
  is a DOM descendant of `.folder-table__pin`.
- **D7 is grounded.**
  - `SourceListTable.css:28-31` holds the `--foldered`-only 640 px `min-width: 840px` rule.
  - The connectors table has an unconditional `min-width: 880px` (`ConnectorsPage.css:42`). D7's "else the recorded
    width" branch covers it.
- **No pull-to-refresh collision with a swipe.** `usePullToRefresh` is used only by `MobilePanelStack`, so a swipe on a
  sheet header inside a table page cannot reach it.
- **The touch-target tooling bisects one axis per call.** `e2e/support/touchTargetProbe.ts:197`: `bisectHitExtent(page,
  locator, axis, ...)`. Coarse-pointer emulation has precedent (`hasTouch` in `hel2078-move-picker-pinned.spec.ts:82`
  and others).
- **The HEL-2078 floor that D5 replaces is two-dimensional.** `hel2078-move-picker-pinned.spec.ts:139-141` asserts
  width and height >= 43.5, explicitly "so a short name such as 'Q1' clears it too", on a fixture with options Raw,
  Finance, Q1.

### Verdict: REFUTE

Two small, specific gaps. Both are text edits to the artifacts.

### Change Requests

1. **D5 (and tasks 2.5 / 3.1): state that the `::after` replacement keeps 44 px in BOTH axes, and make the proof
   bisect both axes on a short label.**
   - D5 allows "a full-width strip for a labelled button". On a label narrower than 44 px (HEL-2078's fixture has
     "Q1"), a strip gives a horizontal hit extent equal to the painted width, which is less than 44. The painted boxes
     D5 replaces guarantee 44 px width for exactly that case (`hel2078-move-picker-pinned.spec.ts:139-141`).
   - D5 says only "an `elementFromPoint` bisection (`>= 44 - step`)". `bisectHitExtent` takes a single `axis`, so a
     vertical-only bisection would pass with strips and certify the regression.
   - D5's own mutation ("removing ... the gap turns the bisection red") only goes red on the horizontal axis, between
     a narrow option and its neighbour. So the axis is load-bearing but not stated.
   - Required:
     - Use the centred 44x44 expander on the options and Cancel (drop the strip option, or allow it only for a button
       whose painted width is already >= 44).
     - Bisect each option and Cancel on both `x` and `y` on each of the three tables at 1024 px under a coarse pointer.
     - Use a fixture with at least one short-label option (e.g. "Q1") adjacent to another option.
     - Record the gap-removal mutation red on the horizontal axis of that short option.
   - The fallback condition ("cannot reach 44 without overlapping") applies to both axes.

2. **Plan the DESIGN.md §10 update for the shared `BottomSheet` API change (missing contract update).**
   - DESIGN.md §10 (around line 1449) is the binding documentation of `BottomSheet`. It gives its prop signature
     (`<BottomSheet open title onClosed onRequestClose? headerActions? size?>`), says it is "full height minus
     `--space-4`", and lists its consumers.
   - D2/task 2.0 add a default-off content-height option. D3/task 2.0 likely add a request-close mechanism. MovePicker
     becomes a new consumer.
   - No task updates §10. That leaves the binding doc describing an API that no longer matches the primitive, and the
     next consumer will not find `fit`.
   - Add a task (under 2.0 or 3.3) to update §10:
     - the signature with the new prop(s);
     - one sentence on when a content-height sheet is right (a short list such as the Move to picker) and that its
       `max-height` is unchanged;
     - the request-close mechanism, if one is added;
     - the guard (the CSS-text test plus the phone height e2e, matching how §10 documents its width rule);
     - MovePicker in the consumers list.

### Non-blocking notes

- **D6.** HEL-2078's archived evidence records the 390 px pipeline-list count only on the red side (`requests=0`,
  `red-run-fold-ins-before-implementation.txt:15`). The current green value at 390 px is unmeasured. If task 1.2's run
  finds a count other than 1 at HEAD (for example a dev-StrictMode double fetch), that is a defect the owner's "exactly
  1" makes in scope. Say so in D6, so the executor does not loosen the assertion.
- **Spec wording.** The modified requirement says above phone width the picker renders "as it did before (same
  placement, same size)", then says the coarse-pointer table picker's size mechanism changes. The following clause
  qualifies it, and the scenario is pinned to 1280 px with a fine pointer. Consider "with a fine pointer" in the body
  sentence too.
- **Long names.** The sheet title is `Move <item name> to`, and the dialog inherits text properties from its table
  cell. Seed one long item name in the 390 px e2e, or check it in the screenshots, so a title overflowing the 390 px
  sheet would be seen.
