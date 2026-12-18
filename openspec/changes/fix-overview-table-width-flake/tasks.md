## Standing Constraints

- [C1] A pinned clock is anchored to the seeded pipeline's server `updatedAt` (and lastRunAt if shown), never a hard-coded constant; install it only in the no-folder test, after login.
- [C2] The 20-repeat acceptance run may narrow to "each table keeps its base geometry" with `--grep` (both widths, 2 workers) if the whole file would exceed the 600 s Bash timeout; the whole spec file still runs at least once.

## 1. Tests: red and probe

- [x] 1.1 Run the unmodified spec at 375 and 390 px with `--repeat-each` high enough to fail locally (2 workers); save the runner output whole and commit it as `.txt` before any fix (never failed locally: 40/40 passed, evidence/red-unmodified-spec-repeat20.txt)
- [x] 1.2 Probe: log unrounded table/scroller widths, nowrap cell text, `document.fonts.status`; record the numbers as committed evidence
- [x] 1.3 Experiment: pin the page clock to two elapsed times and show whether the width changes with the relative-time text alone; name the cause (H1-H4 in design.md) (H1 confirmed)

## 2. Tests: fix

- [x] 2.1 If H1: pin the page clock in the no-folder test before the pages render; verify rows still render and the text is the same on every run
- [x] 2.2 Re-measure and state the expected pipelines width under the fixed clock; correct the "base min-width" comment
- [x] 2.3 If a residual fraction remains, compare the unrounded width with a stated tolerance (<= 1 px) and say why (no residual fraction: unrounded rect equals offsetWidth, 700, so the exact compare stays)
- [x] 2.4 If the probe names H2/H3/H4 instead: stop and report so the plan can be revised before product code (not applicable, H1 held)

## 3. Tests: proof

- [x] 3.1 Mutation: a temporary rule that widens and one that narrows the pipelines table makes the test fail; revert; record both runs
- [x] 3.2 Run the full spec file with `--repeat-each=20` at 375 and 390 px, 2 workers; save the runner output as evidence and verify 0 failures (target test x20 at both widths, 40 passed; whole file once, 12 passed, per C2)
- [x] 3.3 Lint, typecheck and prettier pass on the changed files

## 4. Cycle 2: evaluation-1.md change requests

- [x] 4.1 Wait for the table's primary web font before any width is read (H4: fallback face measures 705 at "5 seconds ago")
- [x] 4.2 Prove it: a runner-written run with font requests aborted fails the wait (evidence/mutation-block-fonts.txt); mutation patches recorded in evidence/mutations.md
- [x] 4.3 Correct the spec comments: CI's 699 is the "7 seconds ago" label; stability comes from the fixed clock, not a 2-9 s range
- [x] 4.4 Record the font-timing cause (H4) in design.md D4
- [x] 4.5 Re-run `--repeat-each=20` at 375 and 390 px, 2 workers (40 passed, evidence/green-repeat20-with-font-wait.txt) and the whole file once (12 passed)
