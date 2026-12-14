# HEL-2133: Fix the DatasetRowGrid "one focusable tab stop on initial render" jest test that fails on CI

## Description

`frontend/src/features/sources/ui/DatasetRowGridFocusAndConflict.test.tsx` "DatasetRowGrid keyboard entry ... ›
exactly one gridcell is a real, focusable tab stop on initial render, before any click" failed twice on main on
2026-12-13: after HEL-2108 (fda8dbe48) and after HEL-2118 (00f2dfed6, job 151292483941, frontend-jest leg 1). Both
times it found 0 cells with `tabindex="0"` where it expects 1 (line ~49), and the file took 23-25 s. The first failure
passed on a rerun.

## Acceptance criteria

* Find the root cause before changing anything. For example: the assertion running before the grid's rows or roving
  tab stop are rendered on a slow worker, a leaked timer or state from an earlier test in the file, or a real
  render-order bug where the grid briefly has no tab stop. Record the evidence.
* If the product briefly has no tab stop, fix the product; if the test reads too early, wait on the condition the
  product guarantees. No longer timeouts or retries.
* A probe that reproduces the failure (for example a slowed worker or a delayed rows response) is red before the fix
  and green after, and the file passes repeated runs with 3 workers.
