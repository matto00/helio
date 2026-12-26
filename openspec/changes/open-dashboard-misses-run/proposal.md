## Why

A dashboard that is opening or reconnecting can miss a pipeline run that finishes at that moment and then shows old data with
no hint. It surfaced as a flaky e2e test. The traces of three failed CI runs (51791138037, 51816740500, 51824757211) all
show the run overlapping the moment between the `runs/latest` answer and the `run-events` stream opening, with no rows read
afterwards. The test is right; the app misses the run.

## What Changes

- The dashboard reads the latest run after its event stream is open, so a run that ended just before is found. On the very
  first connect it also reads it before opening, as today, to have something to compare with.
- A run found that way is announced when its own event arrives, or after 2 seconds if none does, because its rows may still be
  being stored.
- A run that was only noted as "already there" when the dashboard opened is still announced if its own event arrives later.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `pipeline-run-sse`: when a dashboard reconciles, and when a run counts as already delivered.

## Impact

`frontend/src/features/panels/services/pipelineRunFanout.ts` and its tests; one new e2e spec. One more small request per
pipeline the first time a page opens a dashboard with it; none on a return or a reconnect.

## Non-goals

- No backend, API, schema or migration change, and no change to the e2e test that exposed this.
- Known remaining gaps, for HEL-2273: a run that finishes after the cards read their rows and before the first look at the
  latest run; a run announced while a card's rows are still loading; a client subscribing at the exact moment the backend
  ends a run; for a client that reads rows by itself, a run recorded as succeeded before its rows are stored.
