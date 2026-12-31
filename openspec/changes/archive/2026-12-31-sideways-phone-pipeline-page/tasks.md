## 1. Red first

- [x] 1.1 Add the browser test of design D5 and run it on today's code. Save the raw output as `evidence/red-overlap.txt`. Both the overlap
      assertion and the step-row assertion must be shown red (use `expect.soft` or two runs). Commit before any product code. The test
      carries the `@layout` label; "whole" is measured from the sticky notice's bottom, not from the scroll area's top.

## 2. The fix

- [x] 2.1 Wrap header, notices, tabs and body in `.mobile-scroll` in `PipelineMobileLayout.tsx` (D1); correct its header comment.
- [x] 2.2 Add the `.mobile-scroll` rules and the sticky notice in a new `PipelineMobile.sideways.css`, imported by `PipelineMobile.css` (D1, D2).
- [x] 2.3 List `.mobile-scroll` in `tableScrollerInventory.ts` (D4); run its guard tests.
- [x] 2.4 One sentence in `DESIGN.md` where it describes the phone run bar.

## 3. Proof

- [x] 3.1 The browser test is green; save the output as `evidence/green-overlap.txt` with its duration.
- [x] 3.2 Run the before/after box comparison of D6 on the final code; save the comparison result as `evidence/upright-comparison.txt` and the
      measurements as `evidence/measured-after.txt`. All 36 upright files identical, 844x390 identical.
- [x] 3.3 Look at screenshots in both themes at 667x375 (top, scrolled, error notice), and at 390x844.
- [x] 3.4 Run the browser specs that read this page's geometry: the four `hel1582-mobile-pipeline-*` files, `hel1685-draft-polish`,
      `hel2288-billed-samples-on-request`, `hel1750-actions-menu-viewport-fit`. Jest for the pipelines feature and `shared/ui`, typecheck, lint, format.

## Standing Constraints
