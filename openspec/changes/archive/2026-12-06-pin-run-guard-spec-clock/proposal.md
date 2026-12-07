## Why

`ApiRoutesCorsExposeRunGuardSpec` row 7 is flaky (`6 was not equal to 4` on PR #1390 CI). The pipeline-run guard buckets
submissions into epoch-aligned 60 s windows, and the spec's request loop reads the real wall clock, so a loop that
straddles a minute boundary is admitted by two windows and the 429 arrives late. The flake costs CI reruns and hides
real failures of the HEL-1990 CORS guarantee the row protects.

## What Changes

- Row 7 drives the guard with a fixed instant chosen mid-window, so every request in the loop lands in one window
  regardless of when the test runs. The assertion is unchanged: the 429 arrives at exactly budget + 1 (`sent shouldBe 4`)
  with a `Retry-After` a cross-origin caller can read.
- A boundary mutation proves it: a "wall clock" that crosses a window boundary mid-loop turns the old shape red and leaves
  the new shape green. The red run is committed as evidence before the fix.
- The other `ApiRoutesCorsExpose*` specs are checked for the same weakness; any shown red at a boundary is fixed the same
  way, the rest are listed with the reason they are not exposed.
- No production behaviour change. Test-only by design (see design.md D1).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only; no spec-level behaviour changes (`skip_specs: true`).

## Impact

- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeRunGuardSpec.scala` (and any sibling spec proven exposed).
- Possibly a small shared test-support helper under `backend/src/test/scala/com/helio/testsupport/`.
- No production code, schema, migration, API or frontend change.

## Non-goals

- Changing the guard's windowing (epoch-aligned fixed windows are the documented HEL-505 design, not a defect).
- Loosening row 7's assertion (no `sent should be <= 6`, no retries).
- Other flakes (HEL-2004's `SourceRows*` specs, HEL-1864's SQL path).
