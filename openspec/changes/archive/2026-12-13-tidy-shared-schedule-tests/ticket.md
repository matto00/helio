# HEL-2115: Tidy the shared-schedule tests and the pipeline-schedules source item schema

## Description

Three small tidies left over from HEL-2096 (shared pipelines' schedules in the grantee side list).

1. **RLS spec assertion order.** `PipelineScheduleSharedListRlsRoutesSpec` checks roles before names. If a pipeline leaks, the failure does not say which one. Assert the pipeline names first.
2. **Unbacked e2e comment.** The HEL-2096 e2e spec has a comment saying the side list makes "one schedule read", but nothing asserts it. Add an assertion that counts the requests, or remove the comment.
3. **Schema mismatch (predates HEL-2096).** In the pipeline-schedules list response schema, the `source` item still requires `nextRunAt`. The route omits null values, so a valid response can fail the schema. Make it optional, as HEL-2096 already did for the pipeline items' `nextRunAt` and `lastRunAt`. Add a test with a source that has no next run.

## Acceptance criteria

* A leak in the RLS spec fails with a message that names the leaked pipeline.
* The "one schedule read" claim is either asserted or gone.
* A source item with no `nextRunAt` validates against the schema, and a test proves it.
