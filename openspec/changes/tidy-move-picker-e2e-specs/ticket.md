# HEL-2114: Tidy the Move to picker e2e specs after the phone sheet

## Description

Found while delivering HEL-2097, which made the Move to picker open as a bottom sheet at 768 px and below. Two test-only tidies:

1. **Slim the overlapping 390 px test.** The 390 px test in `e2e/hel2078-move-picker-pinned.spec.ts` now covers ground the new hel2097 sheet specs already cover. Trim the overlap. Keep HEL-2078's own guarantees, such as the deep-link test that asserts exactly 1 pipeline-list request.
2. **Fix the Cancel at-rest read.** In `e2e/hel2097-move-picker-sheet-states.spec.ts`, around lines 91-94, Cancel's "at rest" colours are read while its hover-out transition is still running. No current assertion uses that background, so nothing fails today, but any future assertion on it would be flaky. Wait for the transition to end, or disable transitions, before reading.

## Acceptance criteria

* Coverage is unchanged: list each guarantee moved or removed, and where it is now asserted.
* The at-rest read happens after the transition settles. Prove it with a mutation that asserts on the at-rest background.
* Spec runtime does not grow.
