## Why

The `InsightRefreshGrantRecheckSpec` case for a failed render-start access check claims "claim released" but makes its
follow-up refresh on a fresh `InsightRenderService`, whose in-flight set is empty, so it would pass even if the failure
path never released the claim. A stuck claim would make every later refresh of that Output answer `started: false`
until the process restarts. HEL-1897's mutation m3 covers only the refusal path.

## What Changes

- Rewrite that one test so the failing re-check and the follow-up refresh run on ONE service instance, with a
  `PipelineRepository` whose `currentWriteAccessInternal` fails on its first call only and delegates afterwards.
- The follow-up refresh asserts `Right(InsightRefreshAccepted(id, started = true))` and that the render reaches the model.
- Rename the test so its name states exactly what it proves.
- Record a mutation run (release removed on the failure path only) showing the new test red and the old test green;
  the mutation is never committed.
- No production code, schema, migration or API change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change; `skip_specs: true`.

## Impact

- `backend/src/test/scala/com/helio/services/insights/InsightRefreshGrantRecheckSpec.scala` only.
- Evidence under `.concertino/runs/HEL-1916/evidence/`.
