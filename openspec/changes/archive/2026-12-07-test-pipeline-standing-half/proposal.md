## Why

`hasPipelineFedPanels` (HEL-2002) applies the HEL-1863 standing predicate, which has a dashboard half and a pipeline
half. `DashboardPipelineFedFlagSpec` only has cases that fail the dashboard half; every removed case uses an Output on
its creator's own pipeline, so the pipeline half always passes. Dropping the pipeline half from the flag statement
would leave every flag test green.

## What Changes

- Add `DashboardPipelineFedFlagSpec` cases where the Output's creator (user B) holds an `editor` grant on the
  dashboard (dashboard half passes) and created the Output on a pipeline owned by user A:
  - no grant on the pipeline: flag `false`, panel list `outputAccess: "removed"`;
  - a `viewer` grant on the pipeline: still `false` / `removed`;
  - a positive control, an `editor` grant on the pipeline: flag `true`, panel list no `outputAccess` (live), proving
    the fixture fails only the pipeline half.
- Record mutation reds: the pipeline half dropped from the shared `OutputStanding.Predicate`, and dropped only from
  the flag statement (`pipelineFedDashboardIds`). Restore after each.
- Test-only. No production code, schema, or API change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None (test coverage only; `skip_specs: true`).

## Impact

`backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPipelineFedFlagSpec.scala` only.
`DashboardListStatementCountSpec` is untouched (no statement changes).

## Non-goals

- Changing the predicate, the flag statement, or the panel list.
- Pipeline-half cases for the other predicate callers (`liveOutputIds`, `DashboardChangesRepository`).
