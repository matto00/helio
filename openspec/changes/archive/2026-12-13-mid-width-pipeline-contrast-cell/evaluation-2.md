## Evaluation Report — Cycle 2 (evaluation-2.md)

- **Reviewed:** HEAD bd07d7d08e7588d10e2f50d6bace206e9a28a230 against base bd4fff4198f59098fc67044ff08a6b73b879df09. I
  resolved the base live; HEAD already contains it.
- **New since cycle 1:** commit bd07d7d08. It follows up the three change requests in `evaluation-1.md`.

### Cycle 1 change requests, verified against ground truth

1. **Out-of-slot invariant: done, and I reproduced its red.**
   - What it does: `outOfSlotIdentities` in `e2e/support/state-surface-contrast-guard-disclosure-spine.ts` records
     tag, first class and aria-label for every stamped element outside `.spine-body__live-output`. `probeOpenDisclosure`
     takes that list before the toggle is clicked, takes it again after the second `stampDocument`, and `toEqual`s the
     two. The failure message names both counts.
   - My red: a mutation different from the executor's, uncommitted, then restored with `git checkout`. In
     `SpineOutputSlot.tsx` I added `{disclosureOpen && <button type="button">evaluator-extra</button>}` just before the
     slot div. Both themes failed with "opening the Output disclosure at 1160px (dark|light) changed the interactive
     elements OUTSIDE the Output slot (before: 40, after: 41)", and the diff showed the extra `button[n/a]`.
   - This agrees with `outside-slot-mutation-run.txt`, which used a different mutation site in
     `PipelineSpineLayout.tsx` and got the same 40 -> 41 result. `git status` was clean afterwards.
2. **design.md D3b and the spec delta: aligned.**
   - D3b records the final slot-scoped decision, the runtime and `MAX_ELEMENTS_PER_VIEW` reasons, and the effect on the
     partition guarantee, which the invariant enforces.
   - The ADDED requirement now promises a pass over the opened Output section, plus a failure naming counts if anything
     outside it changes. That matches the code.
3. **Stale header comment: fixed** (`state-surface-contrast-guard-narrow.ts:53`).

Non-blocking items from cycle 1:
- `red-run.txt` no longer says "verbatim" and states the omitted clause.
- `measurements.md` §4 records the ~32 s cold figure.

### Runtime (AC3), re-measured on a warm server

- **Setup:** I started the servers (lane DB) and ran the new part three times back to back, 2 workers, nice 19. Run 1
  was the first after start-up.

| Run | Light | Dark | Wall |
| --- | ----- | ---- | ---- |
| 1   | 28.7 s | 28.7 s | 29.4 s |
| 2   | 27.4 s | 27.3 s | 28.0 s |
| 3   | 28.2 s | 28.1 s | 28.8 s |

- **Earlier comparison points:** in cycle 1, under lighter load, the same cells ran 25.7 s inside a combined run, next
  to 26.9/28.0 s for the existing 1000 cells. The invariant adds two `page.evaluate` calls, which cost almost nothing.
  The spread is machine load from the concurrent lanes, not the new code.
- **Judgement:** warm per-cell time of about 27-29 s is inside the ~30 s budget, though close to it. It is on par with
  the existing 1000 compact cells, so "kept small" holds. The executor's 29.3-30.4 s right after a restart fits the
  cold/warm spread I measured (32 s cold in cycle 1).

### Phase 1: Spec Review — PASS

- **AC1, AC2, AC3:** met. AC1 and AC2 were verified in cycle 1 and are unchanged. AC3 is re-measured above.
- **Open-pass scope:** the code, design.md D3b and the spec delta now agree, and the code enforces the premise the
  scoping rests on.
- **Constraint C1:** honoured; nothing was narrowed or excluded.
- **Tasks and handoff:** tasks are all ticked, and `files-modified.md` is accurate.

### Phase 2: Code Review — PASS

- **Gates:**
  - `eslint --max-warnings=0` on the changed e2e files: clean.
  - `prettier --check` on `e2e/support` and the change dir: clean.
  - `tsc --noEmit -p e2e/tsconfig.json`: clean.
  - No `frontend/**` or `backend/**` file changed, so the frontend/backend gate set does not apply.
- **File sizes:** the narrow file is 261 lines and the helper about 155, both under ~400.
- **Code quality:** the invariant compares an identity list rather than a bare count, so a swap (one control gone,
  another added) also fails. The code is small and readable.

### Phase 3: UI Review — N/A

No UI-trigger path changed. The application was exercised through the guard runs above, and every unmutated run passed.

### Overall: PASS

### Non-blocking Suggestions

- **Misplaced doc comment** in `e2e/support/state-surface-contrast-guard-disclosure-spine.ts`:
  - `outOfSlotIdentities` was inserted between `probeOpenDisclosure`'s JSDoc block (the "OPEN-disclosure pass ... Scope:
    the Output slot only" comment, lines ~69-82) and the function.
  - The long rationale now sits directly above `outOfSlotIdentities`'s own one-line JSDoc, so editors attach neither to
    `probeOpenDisclosure`.
  - Fix: move `outOfSlotIdentities` (with its one-liner) above that block. Optionally add one sentence to the block
    saying the premise is now enforced by the identity check.
- **Long comment line** at `e2e/support/state-surface-contrast-guard-narrow.ts:53` (164 characters). Prettier does not
  wrap comments; re-wrap it to the file's ~120-column comment width.
