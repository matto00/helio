## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD `66f1049f2f852e44ded10486df9321d263b6226d`. The planning artifacts are untracked in the change dir.
This was a design review only. I made no running-app check: every claim below rests on file contents in the live tree.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ... branch=bug/move-picker-near-trigger/HEL-2097`.
- **Round-4 CR1 (hit areas in both axes) is resolved.**
  - D5 now uses only a centred 44x44 expander. The strip is dropped, and the design explains why: a strip on "Q1"
    would be narrower than 44 px.
  - D5 states that 44 px must hold in BOTH axes. The proof bisects `x` and `y` for each option and Cancel on all three
    tables at 1024 px under a coarse pointer, with a fixture that has a short "Q1" option next to another option.
  - Two mutations are named: removing the expander, and removing the gap (red on the "Q1" x-axis).
  - The painted-box fallback now applies to either axis.
  - Tasks 2.5 and 3.1 carry all of this.
  - This matches the floor it replaces (`FolderedTableBodies.css` D11 block: `min-width` and `min-height` both 44 px).
- **Round-4 CR2 (DESIGN.md §10 contract update) is resolved.**
  - D6a and task 2.7 update the §10 signature (DESIGN.md:1449 lists `<BottomSheet open title onClosed onRequestClose?
    headerActions? size?>`).
  - They also cover the content-height guidance, the request-close mechanism, the guard (CSS-text test plus phone
    e2e, the same pattern §10 uses for its width rule) and the consumers list.
- **All round-4 non-blocking notes are folded in.**
  - D6: a count other than 1 at HEAD is a defect to fix, never a reason to loosen the assertion.
  - The spec body now says "with a fine pointer".
  - A long-name e2e check was added. It matters: the dialog inherits text properties such as `white-space` from its
    table cell.
- **The D3 ordering still holds against the tree.**
  - `BottomSheet.exit` → `finish` → `onClosed` (`BottomSheet.tsx`).
  - Modal's `[open]` effect runs `dialog.close()` and then `previouslyFocusedRef.current?.focus()`, and nulls the ref
    (`Modal.tsx:144-150`). So the later unmount (`:170`) does not restore focus a second time over HEL-2079's target.
  - Child passive effects run before MovePicker's own, which gives the order by construction.
  - `requestClose` returns early while `exitingRef` is set, which fits "first outcome wins".
  - `afterTransition` has a `setTimeout(durationMs*2)` fallback (`sheetMotion.ts:41`). `onClosed` therefore always
    fires, even when no `transitionend` arrives (for example in jsdom).
- **New-angle checks (nothing blocking found).**
  - **Event bubbling from the in-place dialog.** The sheet's `<dialog>` stays inside a folder `<tbody>` that carries
    `drag.targetProps` (`FolderedTableBodies.tsx`). Those handlers are HTML5 DnD only (`useFolderDrag.ts`:
    `onDragOver`/`onDragLeave`/`onDrop`), so a pointer swipe or tap in the sheet cannot trigger a drop.
  - The dialog sits in its own extra `<tr>`, not inside the item row, so row handlers do not see its clicks.
  - **Containment.** `.folder-table__pin` is sticky with `width: 100cqi` inside an inline-size container. A
    `showModal()` dialog is in the top layer, so its containing block is the viewport. D1's reasoning holds.
  - **BottomSheet base height.** It is set only under `@media (max-width: 768px)` (`BottomSheet.css:5-13`), which is the
    same width MovePicker uses for sheet mode. An additive `fit` modifier is well-scoped.
  - **DESIGN.md §3** (DESIGN.md:365-372) names "picker rows" under "grow the box" and forbids `min-height: 44px` on a
    compact button. D2 (sheet rows) and D5/D5a (compact table chips) each sit under the correct mechanism.
  - **Spec delta.** Both MODIFIED requirement titles match the live spec exactly
    (`openspec/specs/resource-folders/spec.md:149,166`).
- **Testability.** Every decision has a named proof and a named mutation that would turn it red:
  - D2: CSS-text test plus the height/bottom-edge e2e.
  - D3: e2e open-focus red against the layout-effect-only mutation (C15), and the rAF-from-`onClosed` mutation on
    connectors under Full, with an observed-order fallback.
  - D5: two-axis bisection, with expander and gap mutations.
  - D5a: computed-style check, plus a mutation on the `::after` branch.
  - D6: a second-fetch mutation.
  - D7: the exact `--foldered` removal mutation, plus a min-width mutation on pipelines and on connectors (connectors
    already has `min-width: 880px` at `ConnectorsPage.css:42`, which the "else the recorded width" branch covers).

### Verdict: CONFIRM

### Non-blocking notes

- **D8 wording.** D8 lists "first option focused" among the jest sheet-mode cases, then says jest does not claim it.
  Keeping such a case is harmless, but the evaluator must not cite it as the C15 proof. Consider dropping it from the
  jest list so the two sentences no longer read as a contradiction.
- **D5 gap size.** "Twice the per-side extent" differs per axis: horizontal is (44 − width)/2 for "Q1", vertical is
  (44 − height)/2. The two-axis bisection will catch an undersized gap. DESIGN.md §3 forbids widening a gap past the
  tiling point, so the executor should size each axis's gap from its measured control dimension (a row/column `gap`
  pair if they differ).
- **Task numbering.** In `tasks.md`, 2.7 comes before 2.6. This is cosmetic.
