## Standing Constraints

- [C1] Geometry assertions read only an atomic settled snapshot: all cells' rects in one page.evaluate, two consecutive identical snapshots, no running CSSTransition on grid items; tolerances never widened.
- [C2] The md block waits for a processed width in [1100, 1440) before reading width, settling, asserting or screenshotting.

## 1. Probe (root cause)

- [x] 1.1 Commit the CI trace frame-snapshot evidence (processed width 1440 -> 1408, item widths/translates, read timing) as a .txt in the change dir; verify the file exists in the commit
- [x] 1.2 Local probe (cpuThrottle.ts, repeat-each, 2 workers) logging boxes, transforms, running transitions, processed width and settled boxes, plus why the first width is 1440 (record only); verify by a committed .txt log
- [x] 1.3 Root-cause note in the change dir citing 1.1/1.2 (or escalate if settled geometry violates the assertions); verify the note exists

## 2. Tests

- [x] 2.1 Commit the red run before the fix: deterministic mid-transition-read mutation failing the current assertions (.txt); verify the commit precedes 2.2
- [x] 2.2 Add the atomic settled-snapshot helper under e2e/support/ per C1; verify by its use in 2.3/2.4
- [x] 2.3 md block: wait for [1100, 1440) per C2, then helper; lg block: helper; tolerances unchanged; verify the diff has no relaxed comparison
- [x] 2.4 Mutation: overlapping stored md layout still fails the fixed assertions; verify by committed .txt
- [x] 2.5 Determinism: full spec file, --workers=2, repeat-each >= 20 per theme, unthrottled and throttled, all green; verify by committed .txt logs
- [x] 2.6 Lint/format/typecheck pass on touched e2e files; verify by command output
- [ ] 2.7 PR description states hel1587-public-viewer-layout:211 and :259 are cleared from the flake list; verify in the PR body
