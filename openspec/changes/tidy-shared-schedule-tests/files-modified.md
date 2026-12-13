- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineScheduleSharedListRlsRoutesSpec.scala` — names-first multiset helper (extra/missing/duplicated) before every role assertion
- `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts` — asserts the side list's single `include=shared` schedule read
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineScheduleListRoutesSpec.scala` — route-produced test: source with no next run has no `nextRunAt` key and validates against the schema (committed red, b774952f7, before the schema edit)
- `schemas/pipelines/pipeline-schedule-list-response.schema.json` — `nextRunAt` no longer required on the source item; description updated (later commit)
- `openspec/changes/tidy-shared-schedule-tests/**` — change artifacts and red/green evidence .txt files

Commit order note (C12): the schema item's red test + `evidence/red-4-schema-source-nextrunat.txt` are committed on their own (b774952f7) before the schema edit. The RLS item's baseline evidence (red-1, red-2) was committed together with its helper change (a5f271e81), after the baseline runs were recorded.
