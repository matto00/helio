## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 66f1049f2f852e44ded10486df9321d263b6226d. There are no implementation commits; the change dir is
untracked. No servers were started. Every finding below comes from reading the tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/move-picker-near-trigger/HEL-2097`.
- **Round-2 CR1 (`autoFocus`): resolved.** D3 now names a sheet-mode passive `useEffect` in MovePicker and explicitly
  rules out `autoFocus` (React 19 `commitMount`). That effect runs after `Modal`'s `showModal()` (`Modal.tsx`
  `[open]` effect; child passive effects run first). The C15 e2e red→green proof against the layout-effect-only
  mutation is kept. Task 2.2 matches.
- **Round-2 CR2 (shared `BottomSheet`): the choice is resolved, but the ordering it relies on is not. See CR1.**
  - D2 picks option (a): `BottomSheet` with an additive, default-off content-height option, guarded by a CSS-text
    test and a 390 px e2e height assertion. This is consistent with DESIGN.md §10 (DESIGN.md:141-167).
  - The current `.ui-modal.bottom-sheet` sets `height: calc(100dvh - var(--space-4))` (`BottomSheet.css:12`), so the
    option is needed.
  - D8 adds the swipe-down and backdrop close paths.
- **Round-2 CR3 (D5 scope): resolved.**
  - D5 covers only the table picker, and every selector stays under `.folder-table__pin .dashboard-list__move`. That
    keeps the folder-confirm buttons' painted `height: 44px` (`DashboardList.folders.css:140-145`) separate.
  - The proof is a per-table `elementFromPoint` bisection at 1024 px with a coarse pointer. There is precedent for it:
    `hel2078-folder-header-pinned.spec.ts:238-239` uses `viewport 1024` with `hasTouch: true` and asserts
    `matchMedia("(pointer: coarse)")`.
  - Vertical overlap with the item row is not a risk. The group's "Move to" title row (`width: 100%`) sits between the
    item row and the first row of chips (`DashboardList.folders.css:170-182`).
- **Round-2 notes: addressed.**
  - D7(b) for sources is dropped.
  - The pipelines and connectors baseline is now HEAD.
  - D5a's red is scoped to the `::after` branch.
  - The backdrop tap has been added.
  - The flex-wrap/padding override is noted in D2.
- **D0 re-derived:**
  - `App.tsx:103-104`: `showRail = !isPhoneShell` and `showList = showRail && ...`.
  - `DashboardList` and `ResourceContextList` are rendered only from `ContextListBody.tsx`.
  - There are 3 JSX `<MovePicker` sites: `FolderedTableBodies.tsx:67`, `ResourceContextList.tsx:175` and
    `DashboardListRow.tsx:180`.
  - At 390 px, only the three tables reach the picker.
- **Import boundary:** `shared/` already imports `useIsPhoneShell` from `app/shell` (`shared/chrome/DataSectionTabs.tsx:4`,
  `usePickerFolders.ts:3`), so MovePicker reading it follows precedent.
- **D4:** `DashboardListRow.tsx:180` passes no `label`, so the group is the generic "Move to". The fix is real.
- **Spec deltas:** both MODIFIED headers match the live `openspec/specs/resource-folders/spec.md:149,166` verbatim.
- **D3 close ordering, checked against the actual `BottomSheet` exit:**
  - `BottomSheet.exit` (`BottomSheet.tsx:62-78`) calls `onClosed` from `finish`. Under Full motion, `finish` comes from
    `settleSheet` → `afterTransition`, a **`transitionend` listener** (`sheetMotion.ts:37-41`). Under Subtle it comes
    from `fadeSheet`, the same listener on `opacity`. Under Off it runs synchronously.
  - The prop contract says: "Set it `false` in `onClosed`" (`BottomSheet.tsx:10,17`). The dialog is still open when
    `onClosed` runs. It closes only when React commits the `open=false` change (or an unmount) and `Modal`'s effect or
    cleanup runs `dialog.close()` and its focus restore (`Modal.tsx` `[open]` effect and the unmount cleanup).
  - D3 plans this sequence: from `onClosed`, call the call site's `onCancel`/`onPick`, then start the HEL-2079 chain
    "on the next animation frame, i.e. after the dialog has closed and Modal's restore has run".
  - That ordering is not guaranteed:
    1. `transitionend` is dispatched in the frame's rendering steps, before that frame's animation-frame callbacks run.
       A rAF registered inside the handler therefore runs in the same frame.
    2. The state update `onCancel`/`onPick` makes from a native `transitionend` handler gets React's default event
       priority. That render is a Scheduler (MessageChannel) task, not a microtask, so it commits after that rAF.
    3. The rAF's `focusOpenerOrRoot` then calls `focus()` on an opener that is still inert under the open modal. That
       call does nothing, and because the opener was found, there is no root fallback.
    4. The commit follows. `Modal`'s cleanup restores focus to the element captured at open.
  - On the connectors table the opener is an `ActionsMenu` item (`ConnectorRow.tsx:68,138`). The menu item that held
    focus is removed in the same commit that mounts the picker (HEL-2079 `probe.md`: focus is not on the picker), and
    in sheet mode the first-option focus moves to a passive effect. So the element `Modal` captures is `body`, and
    Cancel, Escape, X, backdrop and swipe under Full motion all leave focus on `body`.
  - That breaks the requirement's own scenario "Cancel and Escape return focus to the opener" (connector "Stripe").
  - For sources and pipelines (direct buttons) the restore happens to land on the opener, so those tables pass by
    luck. The pick path is mostly recovered later by `focusAfterPick`'s `settled` re-run.
- **D6, D7:** unchanged from round 2 and still sound. Round 2 checked them against the tree.

### Verdict: REFUTE

The plan is close. One D3 mechanism relies on an ordering that the shared sheet does not provide. That gap would ship
(or cost a cycle on) a HEL-2079 regression on the connectors table under the default motion level. A second item is a
small task/design contradiction.

### Change Requests

1. **D3 and task 2.2: run the HEL-2079 focus chain and the call-site callbacks only after the dialog has provably
   closed. Do not run them in a rAF scheduled from `onClosed`.**
   - Under Full and Subtle motion, `onClosed` runs from a `transitionend` listener (`sheetMotion.ts:37-41`). A rAF
     scheduled there can run before React commits the close (evidence above). The opener is then still inert, and
     `Modal`'s later restore leaves focus on `body` for an `ActionsMenu` opener (connectors).
   - Specify a mechanism whose ordering holds by construction. Option (a) is the one recommended here:
     - Follow `BottomSheet`'s documented contract. In `onClosed`, MovePicker flips its own `open` state to `false` (the
       call site keeps it mounted).
     - In a MovePicker passive effect keyed on that closed state, call `onCancel` + `focusOpenerOrRoot`, or call
       `onPick` + `focusAfterPick(scope, itemId, folderId, settled)`, with the scope captured before the close.
     - That effect runs after `Modal`'s `[open]` effect has run `dialog.close()` and its restore in the same commit,
       because child passive effects run first. That is the same reasoning D3 already uses for open focus.
   - Option (b): any other mechanism that runs after `dialog.open === false` and after `Modal`'s restore, stated with
     why it holds.
   - Either way, update D3's wording ("which unmount the picker, closing the dialog") to match.
   - **Proof:**
     - The D8 close-path e2e (Escape, Cancel, X, backdrop, swipe) runs on the **connectors** table, whose opener is an
       `ActionsMenu` item, under the **default Full motion**. One close path is also run under Off.
     - The red evidence records the mutation "call `onCancel` then rAF `focusOpenerOrRoot` directly from `onClosed`"
       on connectors Escape and Cancel under Full motion.
     - If that mutation does not go red, record the observed order (the `onClosed` rAF versus `dialog.open` turning
       false), so the claim is measured rather than asserted.
   - The first recorded outcome must win. A second tap on an option during the exit animation must not replace a pick
     that is already recorded.

2. **tasks.md 1.2 contradicts D8.** It says "all three close paths". D3 and D8 require five: Escape, the Cancel
   button, the X button, a backdrop tap and a swipe-down. Make task 1.2 list the five, so the red run covers the paths
   the design names.

### Non-blocking notes

- **Spec wording.** The "keeps keyboard focus" requirement says only "Closing the picker with Cancel or Escape SHALL
  return focus". In sheet mode, consider "Cancel, Escape, or any other dismissal of the sheet (its close button, the
  backdrop, a swipe)". That way the contract covers the paths D3 adds.
- **Inherited type in the sheet.** The dialog stays inside the table cell, so it inherits the table's text styles
  (for example `.source-list-table { font-size: var(--text-sm) }`, `SourceListTable.css:12`). Pipelines and connectors
  may differ. Give the sheet group its own `font-size`/`color` tokens, so the sheet looks the same on all three tables.
  Compare the 390 px screenshots across tables.
- **Escape focus position.** Focus can be on the header X (outside the group) when Escape is pressed. In that case
  Escape reaches `Modal`'s native `cancel` listener, not the group's `onKeyDown`. Both routes must end in the same
  close request. One e2e Escape press from the X button would cover it.
