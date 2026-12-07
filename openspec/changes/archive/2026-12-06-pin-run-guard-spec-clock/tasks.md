## Standing Constraints

## 1. Probe

### Tests

- [x] 1.1 Confirm `incrementRateIfUnderLimit` is overridable and is the only place the guard reads time on the dry-run path; record the probe in scratch (confirmed by source read: non-final class and method, single call site `PipelineRunExecutor.scala:154`; and by the spec compiling and running with the override)
- [x] 1.2 Confirm the fixture starts a fresh embedded Postgres per spec and no scheduler tick runs `cleanupOldWindows` in it (`cleanupOldWindows` is called only from `PipelineSchedulerService`, which `ApiRoutes` does not build; 30 green runs with a 2026 pin)

## 2. Red first

### Tests

- [x] 2.1 Apply the D2 stepping-clock mutation to the CURRENT (unpinned) row 7 and run the full spec file: red with `6 was not equal to 4`; commit the output as `.txt` (evidence/red-old-shape-stepping-clock.txt)

## 3. Fix

### Tests

- [x] 3.1 Pin the guard's `now` in row 7 via the spec's `pipelineRunGuardRepoFor` override (D1); assertion unchanged (`sent shouldBe 4`, `assertReadableRefusal`)
- [x] 3.2 Re-run the same stepping-clock mutation against the new shape: green, 429 at request 4; record it (evidence/green-new-shape-stepping-clock.txt)
- [x] 3.3 Full spec file green without the mutation

## 4. Family

### Tests

- [x] 4.1 Check every `ApiRoutesCorsExpose*` spec for a clock-aligned window dependency; fix any shown red at a boundary, list the rest with reasons in `.concertino/runs/HEL-1993/evidence/` (family-check.md: none exposed)

## 5. Verification

### Tests

- [x] 5.1 Run the full `ApiRoutesCorsExposeRunGuardSpec` file >= 30 times sequentially (`nice -n 19 sbt -J-Xmx3g`, non-caching), zero failures, each run shown to execute its tests; record a summary in evidence (repeat-runs.md)
- [x] 5.2 Run the backend gates the change touches (scalafmt/code-quality check, the `ApiRoutesCorsExpose*` specs) and confirm no production file changed
