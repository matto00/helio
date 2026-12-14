## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed HEAD:** f929362e45a1431365b9c86998aedd5f69ea6d86

**Input:** a change request from the PR #1479 CI run (`/home/matt/Development/helio/.concertino/scratch/HEL-2054/ci-finding-cycle2.md`). `e2e/hel1605-row-delete-confirm.spec.ts:205` (test I19) failed: press 2 of a double-tap landed on a DIV.

**The cycle-2 fix (f929362e4):**
- A scoped `margin-inline-start: auto` on `.ui-confirm-inline__actions`, in two places:
  - `frontend/src/features/pipelines/ui/PipelineListTable.css`, inside `.pipeline-list-table__extra-cell`.
  - `frontend/src/features/sources/ui/SourceListTable.css`, inside `.source-list-table__extra-cell`.
- `e2e/hel2054-confirm-row-narrow.spec.ts` gains an alignment argument. The settings confirm still asserts left-aligned; the sources-list confirm now asserts the pair ends at the line end.
- A task 4.1 record in the archived tasks.md.
- `e2e/hel1605-row-delete-confirm.spec.ts` is unmodified.

**A miss of mine in cycle 1:** my cycle-1 review did not run `hel1605`, which is geometry-tuned to this list-row confirm. That is how this regression got through my PASS. This cycle runs every spec in `e2e/` that drives the pipelines or sources list-row confirm.

### Phase 1: Spec Review — PASS

**Root cause, verified by my own probe.** Setup: the running app at 375 x 700 with I19's exact fixture, the same two pipeline names (my own throwaway user). Steps:
1. Scroll the table to its end and the page to the top.
2. Open A's confirm.
3. Record the centre of B's Delete button.
4. Press B's Delete once.
5. Call `elementFromPoint` at the recorded point.

I compared three layouts, switched by a style injected in the browser (no code edit):

| Layout | Pair x-range | Press 2 lands on |
| --- | --- | --- |
| main, before HEL-2054 | 215-335, beside the prompt | **Cancel** |
| cycle 1 (pair left-aligned) | 32-152, stacked | **`DIV.ui-confirm-inline`** (the CI failure) |
| cycle 2 (this fix) | 215-335, stacked | **Cancel** |

The recorded point was (316, 380) on main and (316, 398) in the other two layouts. So the cause is what the executor said: the left-aligned stacked pair moved away from Delete's x-position, which sits at the row's right edge. The fix restores the I19 property. The I19 test itself is unchanged, so the property is not weakened.

**HEL-2054 acceptance criteria still hold:**
- Labels stay on one line, and the pair still sits below the prompt (`actionsTop` > `labelBottom`).
- `hel2054` passes, and it now also asserts the line-end position on the sources list.
- The executor's after-table rows for sites 02 and 03 were re-measured (after2): no label breaks and no page overflow.

**Alignment wording:**
- The archived spec only says "together on a line below the prompt", so a line-end pair in these two callers meets it.
- The shared default stays left-aligned. The `ConfirmInline.css` comment saying "left-aligned" is still true for the shared rule.
- Each caller override carries its reason in a comment.

**Scope:** limited to the two list-row callers. No other caller is touched.

**Planning artifacts:** cycle 1's non-blocking note is resolved. `proposal.md`, `design.md`, `specs/` and the skeptic reports are now committed in the archive.

### Phase 2: Code Review — PASS

**Gates, run fresh by me on HEAD after `npm ci`:**
- `npm run lint`: clean, with zero warnings.
- `npm run format:check`: clean.
- `npm run typecheck`: clean.
- `npm test`: root 134 of 134 suites and frontend 1207 of 1207 suites pass.
- `npm --prefix frontend run build`: OK.

**E2E: 33 of 33 passed (2.3 min, 2 workers, lane DB `helio_hel2054`).** I ran these files in full:
- `hel1605-row-delete-confirm` (7 tests, I19 included)
- `hel2054-confirm-row-narrow`
- `hel2010-source-warning-spacing`
- `hel1574-shell-rail-folders-and-phone`, which drives the pipelines and sources row Delete confirm at 375, 820 and 1280.
- `hel2078-overview-widths`, the overview pages at 375-1280 in both themes.

I did not run four other specs that `e2e/` grep surfaced:
- `hel1752`, `hel1733` and `hel1905` only click "Confirm delete" inside the Output editor and sheet, not the list rows.
- `hel1605` is the I19 spec itself, run above.

**Can the scoped rule misplace the pair when the row has not wrapped?**
- **Pipelines list at 1280:** the confirm measured the same with the rule and with it neutralised. The row is 25 px tall, the label spans 344-854 and the actions 862-982. The row is `inline-flex`, sized to its content inside the absolutely positioned extra cell, so an unwrapped row has no free space for the auto margin to take.
- **Sources list at 390, short name, unwrapped:** the row is 25 px and the pair sits directly beside the prompt with no stray gap. The auto margin only takes effect once the row wraps to the cell's max-width.

**Code quality:** the rule is a single tokenless declaration with a comment explaining why. It uses descendant selectors that match how other callers style the row. There is no magic value.

### Phase 3: UI Review — PASS

Checked in the running app on the lane servers.

**Pipelines list at 390, long name, wrapped:**
- The prompt is two lines, left-aligned.
- The Delete/Cancel pair is right-aligned on the next line, ending at the cell edge (x 230-350), directly under the row's own Share/Delete column. This matches the action column of the rows above and below.
- It looks coherent in both themes and the page does not scroll sideways.
- Screenshots:
  - ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/eval/c2-pipelines-390-dark.png
  - ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/eval/c2-pipelines-390-light.png

**Sources list at 390, short name, unwrapped:** a single-line prompt with the pair beside it, unchanged. Screenshot: ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/eval/c2-sources-390-dark.png

**Pipelines list at 1280:** unchanged, measured above.

**Light/dark parity:** confirmed. `hel2078` also covers both themes at 390, 700, 768, 1100 and 1280.

**DESIGN.md:** a right-aligned pair under a left-aligned prompt in a list row's action area follows the row's own action column. This is a deliberate, caller-scoped exception to the shared default, not a token or mechanical violation. Further subjective cohesion is the skeptic's call.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- Already in scope of HEL-2051, not this PR: the sources table at 390 squeezes its Name, Location and Used-by columns, visible in c2-sources-390-dark.png.
- The two list-row rules are duplicates, one per stylesheet. Each list owns its own CSS, so this is acceptable. If a third list row needs it, consider a shared modifier class on `ConfirmInline` (for example an `align="end"` prop) instead of a third copy.
