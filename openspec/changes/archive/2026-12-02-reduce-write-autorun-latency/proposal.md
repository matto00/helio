## Why

A dataset write reaches its auto-run submission only on the next 30 s scheduler tick after the 5 s debounce
elapses. The lane baseline (default config, n=26) is p50 19.3 s, p95 28.9 s, max 29.2 s, and the structural
worst case is about 35 s (`.concertino/runs/HEL-1167/evidence/baseline-latency.md`). On 2026-12-02 the owner
set the target: p95 write->run-submission of about 6 s, measured the same way, using a per-instance deadline
wake that runs the same atomic claim, with the 5 s debounce default kept.

## What Changes

- When a dataset write arms a debounce row (`upsertDebounce`), the instance that armed it schedules a one-shot, in-process wake at the row's `fire_at`. The wake runs the same atomic claim statement the
  tick uses (`UPDATE ... RETURNING`), scoped to rows a write armed for that pipeline (`pipeline_id = ? AND
  guard_retry_count = 0`), then the firer's existing per-row handling and `PipelineRunService.submit`. Nothing
  is submitted any other way.
- The wake is a Pekko typed actor with per-pipeline timer keys (a later arm for the same pipeline replaces the
  earlier timer). No `Thread.sleep`, no blocking in the actor.
- The scheduler tick is unchanged: same 30 s cadence for scheduled pipelines, and it still claims due debounce
  rows, so it remains the backstop (an instance that died before its wake, a restart, a wake dropped before the
  actor was wired).
- `DATASET_WRITE_DEBOUNCE_SECONDS` keeps its default of 5. No new environment variable.
- CLAUDE.md: the `DATASET_WRITE_DEBOUNCE_SECONDS` row's latency sentence is updated to the measured result.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `dataset-write-auto-run`: a due auto-run is submitted at its debounce deadline by the arming instance (tick as
  backstop). The HEL-1504 guard re-arm does NOT wake: retries stay tick-spaced, so that requirement is unchanged. The
  already-running requirement is modified: the follow-up fires on the first fire attempt after the run (a tick or
  the arming instance's queued deadline attempt).

## Impact

- Backend: `PipelineAutoRunDebounceRepository` (an armed-row listener), a new wake actor and its late-bound target,
  `PipelineAutoRunDebounceFirer` (a write-scoped entry point reusing its per-row handling),
  `PipelineSchedulerService` (exposes it), `Main.scala` wiring.
- `ApiRoutes.scala` (already over the ~400-line limit) is NOT touched: the wake is wired through the repository
  instance `Main` already passes in.
- No migration, no API or schema change, no frontend change.
