## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `19d6203be22f60d3581b89d9b4272d3beb6810de`. The worktree is main plus the untracked change dir. No app
servers were started. I ran one headless Chromium probe with `setContent`, which needs no server and no DB.

### What I verified (with evidence)

- **Spawn cwd guard:** `assert-cwd.sh` printed `READY ambient=... branch=task/tidy-move-picker-e2e-specs/HEL-2114`.
- **Round-1 change requests are addressed in the artifacts.** The Helper citations are now `12-16`, `30-61` (Archive at 59)
  and `91-101`, and they match `e2e/support/hel2097MovePicker.ts` (132 lines). G6 now cites `Sheet:60`. G1 records the
  LONG-name difference for the sources cell (`Sheet:30, 49`). G8 and G9 are marked Moved. G4 has a `scrollLeft > 0`
  read-back and an explicit throw, and task 3.2 (a) and (b) can both go red. The `Locator` import is on the dead-code list.
  Pinned's `seed` is replaced by `seedTable`.
- **D1 Pinned column re-checked independently** against `e2e/hel2078-move-picker-pinned.spec.ts` (215 lines).
  G1 79-98, G2 35-67/99, G3 100-102, G4 104-112, G5 113-118, G6 119-120, G7 123-125/146, G8 135-137, G9 138-141,
  G10 143, G11 144, G12 147-148, G13 132-134, G14 150-152 and G15 153-155 are all correct. I found no assertion or side
  effect in the 390 px test that the table leaves out. One incidental difference is not listed: Pinned scopes the group
  under `main`, while Sheet scopes it under the dialog. This is a locator scope, not a guarantee. See the notes.
- **D1 Sheet column re-checked** against `e2e/hel2097-move-picker-sheet.spec.ts` (231 lines). 23-28, 42-44, 47-50, 55, 60,
  92, 93-94, 98, 99-106, 108, 109, 110-111, 117-119, 125-134 and 136-137 all say what the table claims. G16 (dark-theme
  filing dropped) is justified: nothing on the `PUT /folder` path depends on the theme.
- **G8/G9 premise is wrong: Pinned's scroller is `.ui-modal__body`, not the dialog.** D1 G8 says "scroller is the dialog
  itself, per Pinned:13-14", and D2 therefore compares each control against `m.rect`, the dialog's rect. Pinned's
  `scrollerBox` (69-77) walks `parentElement` up from the group until computed `overflowX === "auto"`. The group is
  rendered inside `<div className="ui-modal__body">` (`frontend/src/shared/ui/Modal.tsx:280`). That div sets only
  `overflow-y: auto` (`frontend/src/shared/ui/Modal.css:195`). Under the CSS rule, a `visible` overflow-x paired with a
  non-visible overflow-y computes to `auto`, so the walk stops at the body, one level inside the dialog. I confirmed this
  with a headless probe, run twice with the same output. The probe is
  `/home/matt/Development/helio/.concertino/scratch/HEL-2114/skeptic-overflow-probe.cjs`: a `<dialog>` containing
  `.body{overflow-y:auto}` containing `[role=group]`. Both runs printed
  `{"bodyOverflowX":"auto","dialogOverflowX":"auto","found":"body"}`. Pinned's own header comment (13-14) states the
  same wrong premise, and the design copied it.
  - The difference matters. The body is the clipping scroll container. A control that overflows the body is clipped,
    and the dialog-rect check would still pass, because the dialog is the body's ancestor. Sheet:98 does not cover the
    gap either. It measures the *dialog's* `scrollWidth`, and a body that overflows internally does not widen its
    ancestor's scroll extent. Today the two rects are horizontally equal only because `.ui-modal` has `padding: 0`
    (`Modal.css:2`) and the phone sheet removes the side borders (`BottomSheet.css:15-17`). The same full-width CSS
    accident was the round-1 objection to the viewport check. Moving the bound from the viewport to the dialog closes
    half of that gap and leaves the other half open.
- **G4 (D2):** the opener's nearest `overflow-x: auto` ancestor is the table scroller. No root or `body` overflow rule
  exists in `frontend/src` CSS, so mutation 3.2 (b) (start the walk at `document.body`) reaches `null` and throws, as
  intended. Mutation (a) is red because `scrollLeft` is 0 at load. The read-back also guards against the walk choosing
  the wrong node: a non-overflowing ancestor reads 0.
- **G11 (D2):** an explicit `b.w >= 43.5` restores Pinned:144. Sheet:109 is relative to the group width only. Mutation
  3.2 (d) is failable.
- **D3 settle:** Cancel's transition is real. `.dashboard-list__delete-cancel-btn` transitions `background-color`,
  `border-color` and `color` over `--app-transition` (`features/dashboards/ui/DashboardList.rows.css:94-110`). The sheet
  goes from `transparent` (`MovePicker.css:39`) to `--app-surface-soft` in light or `--app-surface-strong` in dark on
  hover (62-81). The `:hover` poll followed by an await of `getAnimations()[i].finished` is sound for three reasons.
  `getAnimations()` flushes style, so a transition triggered by the hover change is listed. A finite transition cannot
  hang. The `.catch` handles a cancelled transition. Keeping transitions enabled is right, because the hover read must
  measure the real fill. Replacing `waitForTimeout(400)` makes the test faster and deterministic.
- **D4 mutation:** it will be red before the fix. At States:90-92 the at-rest read follows `mouse.move(5, 5)` by one
  `evaluate` round trip, well inside a 160 ms `ease`. The only alternative is that the hover state has not yet flipped,
  and then the read returns the hover fill, which is also red. HEL-2097 `skeptic-final-2.md:100` independently observed
  the logged at-rest bg as the hover fill. The "stop if not red" clause covers the premise. Running the green check with
  `--repeat-each 3` is adequate. The current assertions (States:96-98) do not use bg, which matches the ticket.
- **D5 runtime:** sound. Six seeded browser tests go. One evaluate, four expects and a ~160 ms settle replace a 400 ms
  wait.
- **Scope and contracts:** AC1 maps to D1, AC2 to D3/D4 and AC3 to D5. There is no scope drift. No API or schema delta
  applies (test-only, `skip_specs`).

### Verdict: REFUTE

One factual error in the AC 1 deliverable. Because of it, the "Moved" G8/G9 checks are weaker than the Pinned checks
they replace. The fix costs a few lines. Everything else is sound.

### Change Requests

1. **Fix the G8/G9 scroller premise (design.md D1 rows G8/G9, D2, task 2.3; mutation 3.2 (c)).** Pinned's scroller is the
   group's nearest computed `overflow-x: auto` ancestor, which is `.ui-modal__body` (`Modal.tsx:280`, `Modal.css:195`;
   probe output above). It is not the dialog. Make two changes:
   - In Sheet's `sheet.evaluate`, measure that ancestor with the same walk Pinned uses (start at the group's
     `parentElement`, throw on none) and return its `left` and `right`.
   - Assert `b.left >= scroller.left - 0.5` and `b.right <= scroller.right + 0.5` against it. Asserting against
     `m.rect` is not enough.

   Correct the "scroller is the dialog itself, per Pinned:13-14" wording in D1. Keep the existing viewport checks
   (Sheet:110-111). Task 3.2 (c)'s mutation then shrinks the scroller bound.

### Non-blocking notes

- D3/D4: `cancelRest` (States:72), the baseline that the D4 mutation compares against, is read without a settle. It is
  almost certainly at rest, because Cancel was never hovered before that point. Still, `settled(cancel, false)` before
  it would cost nothing and would remove the only remaining unsettled read in the comparison. If the `--repeat-each 3`
  green run is unstable, look there first.
- D1 could add one line: Pinned found the group under `main` (the sheet renders in place, `MovePicker.css:2`), while
  Sheet finds it under the dialog. This is locator scope, not a guarantee, and nothing is lost.
- The Pinned header rewrite (task 2.4) should not carry forward the wrong "the scroller ... is the dialog's own"
  sentence.
