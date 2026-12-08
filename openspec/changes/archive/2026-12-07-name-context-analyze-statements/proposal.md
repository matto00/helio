## Why

`PipelineContextAnalyzeQueryCountSpec` bounds the statements `GET /api/pipelines/context-analyze` runs with a bare
number (`(large._1 + large._2) should be <= 16`). Any new read can be absorbed by bumping the number, and nothing says
what each statement is. HEL-2003 built the tools to name them (`CountingDataSource`'s recording overload,
`StatementLog`, `StatementLabel`) and converted `OutputHistoryQueryCountSpec`; this change applies the same pattern
here.

## What Changes

- `PipelineContextAnalyzeQueryCountSpec` wraps both pools with the recording `CountingDataSource.wrap(ds, counter,
  log, pool)` overload, so every counted statement is also recorded with its pool and SQL text.
- The `<= 16` cap is replaced by a named expected-statement list (`ContextAnalyzeStatements`), one comment per entry
  naming the code that issues it; the cap is the list's size. The observed statements at 10 and at 200 pipelines must
  each equal the list exactly (multiset), and the spec fails naming every unexpected or missing statement.
- `large shouldBe small` stays verbatim.
- The other test in the spec and `DashboardListStatementCountSpec` are unchanged.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change: archive with `--skip-specs`.

## Impact

Backend test sources only: `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineContextAnalyzeQueryCountSpec.scala`
(currently 101 lines; stays well under 400). No production code, schema, API or migration change. The test-support
helpers (`CountingDataSource`, `StatementLabel`, `StatementLog`) are reused unchanged unless the observed SQL shows a
label collision that hides a distinction (see design D2).

## Non-goals

- `ProvenanceServiceSpec`'s caps (a different counting mechanism).
- Changing the route's real statement count or any production code.
