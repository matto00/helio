# HEL-1993: Make ApiRoutesCorsExposeRunGuardSpec row 7 independent of the run-guard window boundary

## Description

`ApiRoutesCorsExposeRunGuardSpec` row 7 ("answer a 429 whose Retry-After a cross-origin caller can read, at exactly its
budget + 1") is flaky. It failed once on the CI for PR matto00/helio#1390 (HEL-1857) with `6 was not equal to 4`, then
passed on rerun.

### Why

The pipeline-run guard counts requests in a fixed 60 s window aligned to the clock
(`PipelineRunGuardRepository.bucketStart`). The test sends dry-run requests in a loop until it gets a 429 and expects
the 4th to be refused (budget 3). If the loop crosses a minute boundary, the old window admits some requests and the new
window admits 3 more, so the 429 arrives later. In the failing run, the test finished at 12:29:00.888 UTC, just after a
boundary.

### Fix

Give the guard a fixed clock in this spec, so every request falls in one window. Do not loosen the assertion.

## Acceptance criteria

- [ ] Row 7 no longer depends on wall-clock time: the guard sees a fixed or controlled clock in this spec.
- [ ] The spec still asserts the 429 arrives at exactly budget + 1, with a readable `Retry-After`.
- [ ] A mutation that moves the clock across a window boundary mid-loop turns the old test shape red and leaves the new
  one green (or the test proves boundary independence another way).

## Driver brief (owner-ruled scope additions, 2026-12-07)

- Test-only unless the probe shows otherwise. If a production change is unavoidable, it is a defaulted seam with no
  behaviour change. If the guard's own window logic is wrong (not the test), stop and escalate.
- Run the full spec file at least 30 times sequentially (`nice -n 19`) with zero failures, and record it.
- Same family: check the other `ApiRoutesCorsExpose*` specs that hit a clock-aligned limiter; fix only those shown red at
  a boundary, list the rest.

origin_kind: followup
origin_ticket: HEL-1857
