# HEL-2109: Root-cause the intermittent empty status message in hel1819-form-live-region-gap

## Description

The e2e test `e2e/hel1819-form-live-region-gap.spec.ts:201` ("a status message and an alert message render in flow in
the same live regions") failed twice on 2026-12-12. Both times the form's status region was empty, and both times it
passed when rerun.

* Main CI after HEL-2078 (611952caa, run 49032421961): e2e leg 1.
* HEL-2079's PR CI (matto00/helio#1443): the same test, with main green at the same base.

Neither diff touched the form panel or its live regions. Two failures in one day is past candidate-flake territory.
(Driver brief: also failed on HEL-2094's PR #1445, job 150875728760, and on main after HEL-2099, run 49053094522, job
150886537532.)

## Acceptance criteria

* Find the root cause with a probe that reproduces the empty status region. For example, run it with `--repeat-each`
  under CPU load, or log the timing between the submit response and the status render.
* Fix whichever is wrong: the test (for example, a race in how it waits for the status text) or the product (for
  example, a status message that is lost when it arrives before the region mounts).
* Show the failure red before the fix and green after it, across repeated runs.
* Remove the test from the C11 candidate-flake list in lane briefs once it is fixed (the PR states that the C11
  candidate-flake line for this test is obsolete, so the driver removes it).
