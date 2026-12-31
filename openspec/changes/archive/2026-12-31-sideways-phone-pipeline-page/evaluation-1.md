## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: d99e4eec635ed6332ca3154954cc40bbfe1f5e15, base 37eb84ab50e8be93d94681fea15e845e9ad264a0.

### Phase 1: Spec Review — PASS

Issues: none.

- Run buttons clear the navigation at 667x375 with draft and notice: pills end at 299, navigation starts at 307 (`evidence/measured-after.txt`).
- Whole step rows are visible between notice and action bar; seen in my own run too.
- The new browser test was red on the old code for both assertions (`evidence/red-overlap.txt`) and is green now (5.7 s).
- Upright phones: I compared the before and after box files again with `cmp`. All 36 upright files and the three 844x390 files are identical;
  only the 27 sideways files differ. The product code changed only in comments after that measurement (76a0c2a10 to HEAD).
- Run buttons, their order and states, and the notice's wording are untouched. No file of HEL-2258 is touched.
- Spec delta, design and tasks match the code. `CONSTRAINTS` is empty.

### Phase 2: Code Review — PASS

Issues: none.

- Gates (all REUSED on this commit; I read the end of each logged run and its `exit status: 0`): lint, format, test (root 1451 tests, frontend
  1471 suites / 14689 tests), build. `check:test-rules` run by me: OK.
- The `PipelineMobileLayout.tsx` diff is one wrapper plus indentation; nothing else moved. The executor's scripted edit left no stray change.
- New CSS uses tokens only. File sizes are within the limits.

### Phase 3: UI Review — FAIL

Issue:

1. **Keyboard focus disappears under the pinned notice (667x375, draft and notice).** The notice is `position: sticky` over the new scroll area,
   but the area has no `scroll-padding-top`, so the browser scrolls a focused control to the area's top edge, under the notice. Going back
   through the list with Shift+Tab, the visible height of the focused control is:

   | Focused control | This change | With `scroll-padding-top: 58px` injected | Old layout (emulated with CSS) |
   | --- | --- | --- | --- |
   | Run to update | **0 of 28 px** | 28 of 28 | 24 of 28 |
   | Step 3 and Step 6 | 14 of 60 | 60 of 60 | 24 of 60 |
   | Step 1 and Step 4 | 20 of 60 | 60 of 60 | 24 of 60 |
   | + Add transformation step | 12 of 44 | 44 of 44 | 24 of 44 |

   "Run to update" starts a run on a billed source, and it is focused with nothing on the screen showing it. A fully covered focused control fails
   WCAG 2.4.11. It is new with this change: before it, no element lay over the list.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2310/evidence/.concertino/scratch/HEL-2310/evaluator/probe2/run.log` and
   `AS-IS-run-to-update.png` in the same folder (screenshot taken while "Run to update" has focus).
   Forward Tab is fine: every control was fully visible.

Checked and fine (own run, `/home/matt/Development/helio/.concertino/runs/HEL-2310/evidence/.concertino/scratch/HEL-2310/evaluator/probe/run1.log`):

- Dark and light at 667x375, without a draft and with draft and notice, at the top and scrolled; 390x844 in both themes with the notice.
- A long refused-save message through the real error notice, both themes: opaque, Dismiss works. At 667x375 the notice ends at 182 and the bar
  starts at 255; at 568x320 its last line is cut at the bar, the limit that design.md records.
- The page actions menu and the source card's menu open above notice and run buttons.
- A step sheet opened while scrolled: the list keeps its position (400) and focus returns to the step row.
- Turning the phone while scrolled: header, tabs and list are in place upright; back sideways the area is usable. Turning with the sheet open works.
- 1440, 1100 and 768 px: no sideways overflow. No page errors. Three console messages for failed requests: the 422 I injected, one 401 and one 404
  that I did not trace; this change makes no requests.

### Overall: FAIL

### Change Requests

1. `frontend/src/features/pipelines/ui/mobile/PipelineMobile.sideways.css`, inside the existing media block: keep focused controls clear of the
   pinned notice, only while one is shown. For example:

   ```css
   /* A control scrolled into view by keyboard focus stops below the pinned one-line notice. */
   .mobile-scroll:has(> .draft-notice) {
     scroll-padding-top: calc(var(--control-sm) + var(--space-2) * 3 + 2px);
   }
   ```

   That is the one-line notice's 46px plus its 8px margin. `scroll-padding` and `:has()` are both already used in this frontend.
   Done when, at 667x375 with the "This pipeline changed" notice, Shift+Tab from Discard back to "Run to update" shows each focused control whole. My
   probe can be run again: `.concertino/scratch/HEL-2310/evaluator/probe2/focus.spec.ts` in the main checkout, "AS-IS" lines (it also injects its
   own padding for the "PADDED" lines, so read "AS-IS" only). No new browser test is asked for. Upright phones are not affected, because the
   rule is inside the sideways media block.

### Non-blocking Suggestions

- A longer notice (two or more lines) will still cover part of a focused row with a fixed padding. That is acceptable for this small fix; one clause in
  design.md's risk about long notices would record it.
- `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts` is at 398 lines, so anything added there needs a split.
