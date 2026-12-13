## Why

HEL-2096 left three loose ends: the shared-schedule RLS spec does not name a leaked pipeline in its failure, an e2e comment claims "one schedule read" with nothing asserting it, and the pipeline-schedules list response schema still requires a source item's `nextRunAt`, although the backend omits it when it is `None` (spray-json), so a valid response can fail the contract.

## What Changes

- `PipelineScheduleSharedListRlsRoutesSpec`: every role assertion is preceded by an assertion on the listed pipeline NAMES (as a multiset, so a duplicated item is caught too) whose failure message names each extra (leaked) and missing pipeline; roles are compared only after names match.
- `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts`: the "one schedule read" comment is either backed by a request count (schedule-list GETs counted with `page.on("request")` after the side list settles) if that count is true and stable, or removed.
- `schemas/pipelines/pipeline-schedule-list-response.schema.json`: `nextRunAt` is dropped from the `source` item's `required` list (it stays `["string","null"]`, date-time), matching the pipeline item. A schema test proves a source item with no `nextRunAt` validates (red on the current schema first).
- The canonical `pipeline-schedule-list-api` spec states that a null source `nextRunAt` is omitted on the wire.
- No production code change: the backend serializer (`Option` omitted) and the frontend normalizer (`?? null`) already agree.

## Capabilities

### New Capabilities

### Modified Capabilities
- `pipeline-schedule-list-api`: the source entry's `nextRunAt` is optional on the wire (omitted when null).

## Impact

Tests (one ScalaTest spec, one schema test, one Playwright spec) and one JSON schema. No migration, no API behavior change.
