## Why

`OutputHistoryQueryCountSpec` bounds the statements the history routes run with bare numbers (`AuthenticatedBound = 7`,
`PublicBound = 10`). Any new read can be absorbed by bumping the number, and nothing says what each statement is
(HEL-1863 did exactly that, 9 -> 10, with only a comment).

## What Changes

- The test-only `CountingDataSource` proxy can also record a label for every statement it counts, derived from the
  SQL text the statement was prepared/executed with (statement kind plus leading table or function). Its existing
  count-only `wrap(ds, counter)` stays unchanged, so `DashboardListStatementCountSpec` and
  `PipelineContextAnalyzeQueryCountSpec` keep exactly their current guarantees.
- `OutputHistoryQueryCountSpec` replaces both bare bounds with named expected-statement lists; each cap is the list's
  length, and the spec fails naming any observed statement not in the list (and any listed statement that no longer
  runs).
- The few-vs-many-points equality assertions stay unchanged.
- An inventory of every other hand-set statement cap in the backend tests, for follow-up triage.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change: `skip_specs: true`.

## Impact

Backend test sources only: `backend/src/test/scala/com/helio/testsupport/CountingDataSource.scala` (or a sibling
helper) and `backend/src/test/scala/com/helio/api/routes/pipelines/OutputHistoryQueryCountSpec.scala`. No production
code, schema, API or migration change.

## Non-goals

- Converting other count specs (`PipelineContextAnalyzeQueryCountSpec` `<= 16`, `ProvenanceServiceSpec` reads, etc.):
  inventoried for follow-up triage only.
- Changing any route's real statement count.
